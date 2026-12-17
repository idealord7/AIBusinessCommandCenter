package com.royenterprise.aibusiness.workers

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.royenterprise.aibusiness.MainActivity
import com.royenterprise.aibusiness.R
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.local.db.dao.DueCustomerDao
import com.royenterprise.aibusiness.data.local.db.dao.ProductItemDao
import com.royenterprise.aibusiness.data.local.db.dao.ScheduledPostDao
import com.royenterprise.aibusiness.data.local.db.dao.WorkspaceDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.security.AiProviderRouter
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max

/**
 * Daily autonomous scheduler:
 * 1. Picks products from catalog for the active workspace.
 * 2. Uses AI router to research/generate caption + promo prompt.
 * 3. Creates scheduled post queue entries (auto-post or approval-first).
 * 4. Builds a morning briefing notification (dues, calendar/posts summary).
 * 5. Re-schedules itself for the next configured run time.
 */
@HiltWorker
class DailySchedulerWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val workspaceDao: WorkspaceDao,
    private val dueCustomerDao: DueCustomerDao,
    private val productItemDao: ProductItemDao,
    private val scheduledPostDao: ScheduledPostDao,
    private val auditLogDao: AuditLogDao,
    private val aiProviderRouter: AiProviderRouter,
    private val qualityController: com.royenterprise.aibusiness.domain.usecase.QualityController
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        ensureChannels()

        val workspace = workspaceDao.getActive() ?: run {
            postNotification(
                id = NOTIF_ID_BRIEFING,
                title = "AI Business Command Center",
                text = "No active workspace. Open the app to set up Roy Enterprise or your personal profile.",
                channelId = CHANNEL_SCHEDULER
            )
            return Result.success()
        }

        return runCatching {
            val briefing = buildMorningBriefing(workspace)
            val generated = generateDailyContent(workspace)

            val text = buildString {
                append("Dues: ${briefing.outstandingCount} (৳${briefing.outstandingTotal})")
                append(" • Ready posts: ${briefing.pendingPosts}")
                append(" • New drafts: $generated")
            }

            postNotification(
                id = NOTIF_ID_BRIEFING,
                title = "Morning Briefing — ${workspace.name}",
                text = text,
                channelId = CHANNEL_SCHEDULER,
                longText = briefing.longText + "\n\nAuto-created draft posts: $generated"
            )

            auditLogDao.insert(
                AuditLogEntity(
                    workspaceId = workspace.id,
                    type = "DAILY_SCHEDULER",
                    message = "Daily scheduler completed. Outstanding=${briefing.outstandingCount}, drafts=$generated",
                    status = "SUCCESS"
                )
            )

            // Schedule next run at configured time.
            WorkerScheduler.scheduleDailyBriefing(appContext, workspace.dailyReminderHour, workspace.dailyReminderMinute)
            Result.success()
        }.getOrElse { e ->
            auditLogDao.insert(
                AuditLogEntity(
                    workspaceId = workspace.id,
                    type = "DAILY_SCHEDULER",
                    message = "Daily scheduler failed: ${e.message}",
                    status = "ERROR"
                )
            )
            postNotification(
                id = NOTIF_ID_BRIEFING,
                title = "Daily Scheduler Error",
                text = e.message ?: "Unknown error while running daily automation.",
                channelId = CHANNEL_SCHEDULER
            )
            Result.retry()
        }
    }

    private data class MorningBriefing(
        val outstandingCount: Int,
        val outstandingTotal: String,
        val pendingPosts: Int,
        val longText: String
    )

    private suspend fun buildMorningBriefing(workspace: WorkspaceEntity): MorningBriefing {
        val dues = dueCustomerDao.getByWorkspace(workspace.id).filter { it.status != "PAID" }
        val outstandingTotal = dues.sumOf { it.remainingAmount.takeIf { v -> v > 0 } ?: (it.dueAmount - it.paidAmount).coerceAtLeast(0.0) }
        val topDues = dues.sortedByDescending { it.remainingAmount }.take(3)
        // Non-reactive count for worker: compute from pending posts query by reading all workspace posts via DAO is not exposed;
        // we use a lightweight DB call pattern. For now we count drafts/pending by checking due auto posts as a proxy.
        val pendingQueueCount = runCatching {
            scheduledPostDao.getDueAutoPosts(System.currentTimeMillis() + 365L * 24 * 60 * 60 * 1000).count { it.workspaceId == workspace.id }
        }.getOrDefault(0)

        val dueLines = if (topDues.isEmpty()) "No outstanding dues." else topDues.joinToString("\n") {
            "- ${it.customerName}: ৳${formatAmount(it.remainingAmount)} (${it.status})"
        }
        val longText = buildString {
            appendLine("Workspace: ${workspace.name}")
            appendLine("Outstanding dues: ${dues.size} (৳${formatAmount(outstandingTotal)})")
            appendLine("Top due follow-ups:")
            appendLine(dueLines)
            appendLine()
            appendLine("Today's automation:")
            appendLine("- Due reminder queue ready for review")
            appendLine("- Product content drafts generated (approval mode: ${if (workspace.approvalBeforeSendEnabled) "ON" else "OFF"})")
            appendLine("- Check Calendar for follow-ups and scheduled posts")
        }
        return MorningBriefing(
            outstandingCount = dues.size,
            outstandingTotal = formatAmount(outstandingTotal),
            pendingPosts = pendingQueueCount,
            longText = longText
        )
    }

    private suspend fun generateDailyContent(workspace: WorkspaceEntity): Int {
        val products = productItemDao.getByWorkspace(workspace.id)
            .filter { it.stockStatus != "OUT_OF_STOCK" }
            .shuffled()
            .take(2)
        if (products.isEmpty()) return 0

        var created = 0
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        for (product in products) {
            val prompt = buildString {
                appendLine("Create a social media post for a local business.")
                appendLine(workspace.brainPromptBlock())
                appendLine("Product: ${product.productName}")
                appendLine("Category: ${product.category}")
                appendLine("Price: ${product.price}")
                appendLine("Stock: ${product.stockStatus}")
                appendLine("Description: ${product.description}")
                appendLine("Keywords: ${product.keywords}")
                appendLine("Reference image URL: ${product.referenceImageUrl}")
                appendLine()
                appendLine("Return: 1) a catchy caption, 2) 8-12 hashtags, 3) a short voiceover script, 4) WhatsApp Status text. Keep it sales-focused, respectful, and factual.")
            }

            val ai = aiProviderRouter.generateText(
                prompt = prompt,
                taskType = AiProviderRouter.TaskType.CAPTION_WRITING,
                systemPrompt = "You are an expert Bengali/English social media marketer for small local businesses. Output plain text."
            )

            val content = when (ai) {
                is AiProviderRouter.AiResult.Success -> ai.data
                is AiProviderRouter.AiResult.Error -> fallbackCaption(product.productName, workspace.name)
            }

            val scheduledAt = nextSlotMillis(workspace.dailyPostHour, workspace.dailyPostMinute)
            val basePost = ScheduledPostEntity(
                workspaceId = workspace.id,
                productId = product.id,
                platform = "FACEBOOK_PAGE",
                title = "${product.productName} promo ($today)",
                caption = content,
                hashtags = product.keywords,
                mediaLocalPath = "",
                mediaUrl = product.referenceImageUrl,
                scheduledAt = scheduledAt,
                status = "DRAFT",
                pipelineStage = "DRAFT_ASSET_READY",
                qualityStatus = "NOT_CHECKED",
                approvalRequired = workspace.approvalBeforeSendEnabled,
                autoPost = workspace.autoPostEnabled,
                analyticsNotes = "Auto-drafted by DailySchedulerWorker"
            )
            val quality = qualityController.checkPost(basePost, workspace)
            val finalStatus = when {
                quality.status == "REJECTED" -> "DRAFT"
                quality.status == "NEEDS_REVIEW" -> "PENDING_APPROVAL"
                workspace.autoPostEnabled && !workspace.approvalBeforeSendEnabled -> "SCHEDULED"
                else -> "PENDING_APPROVAL"
            }
            val finalStage = when (finalStatus) {
                "SCHEDULED" -> "SCHEDULED"
                "PENDING_APPROVAL" -> "QUALITY_CHECKED"
                else -> "DRAFT_ASSET_READY"
            }
            val post = basePost.copy(
                status = finalStatus,
                pipelineStage = finalStage,
                qualityStatus = quality.status,
                qualityReport = quality.report,
                caption = quality.normalizedCaption.ifBlank { content }
            )
            scheduledPostDao.upsert(post)
            created++
        }
        return created
    }

    private fun fallbackCaption(productName: String, businessName: String): String {
        return "$productName এখন $businessName-এ পাওয়া যাচ্ছে। আজই অর্ডার করুন!\n\n$productName is now available at $businessName. Order today! #${
            productName.replace(" ", "")
        } #${businessName.replace(" ", "")} #LocalBusiness #Offer"
    }

    private fun nextSlotMillis(hour: Int, minute: Int): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_SCHEDULER, "Daily Scheduler", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Daily briefing and automation updates"
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_REMINDERS, "Due Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Customer due reminders and follow-ups"
                }
            )
        }
    }

    private fun postNotification(
        id: Int,
        title: String,
        text: String,
        channelId: String,
        longText: String? = null
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(longText ?: text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        NotificationManagerCompat.from(appContext).notify(id, builder.build())
    }

    private fun formatAmount(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.US, "%.2f", value)

    companion object {
        const val WORK_NAME = "daily_scheduler_worker"
        const val CHANNEL_SCHEDULER = "daily_scheduler"
        const val CHANNEL_REMINDERS = "due_reminders"
        const val NOTIF_ID_BRIEFING = 1001
    }
}
