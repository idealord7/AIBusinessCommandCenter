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
import com.royenterprise.aibusiness.data.local.db.dao.MainBrainDao
import com.royenterprise.aibusiness.data.local.db.dao.ProductItemDao
import com.royenterprise.aibusiness.data.local.db.dao.ScheduledPostDao
import com.royenterprise.aibusiness.data.local.db.dao.WorkspaceDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import com.royenterprise.aibusiness.data.local.db.entity.SubBrainStatusEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.security.AiProviderRouter
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Runs for ALL workspaces where background automation is enabled.
 * Each workspace is processed independently using its own config/rules.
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
    private val mainBrainDao: MainBrainDao,
    private val aiProviderRouter: AiProviderRouter,
    private val qualityController: com.royenterprise.aibusiness.domain.usecase.QualityController
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        ensureChannels()
        val workspaces = workspaceDao.getAllOnce().filter { it.backgroundAutomationEnabled }
        if (workspaces.isEmpty()) {
            postNotification(NOTIF_ID_BRIEFING, "AI Business Command Center", "No workspaces with background automation enabled.", CHANNEL_SCHEDULER)
            return Result.success()
        }

        var successCount = 0
        val summaries = mutableListOf<String>()
        for (workspace in workspaces) {
            val result = runCatching { processWorkspace(workspace) }
            if (result.isSuccess) {
                successCount++
                summaries += "${workspace.name}: ${result.getOrNull().orEmpty()}"
            } else {
                val err = result.exceptionOrNull()?.message ?: "Unknown error"
                summaries += "${workspace.name}: ERROR - $err"
                markWorkspaceRun(workspace, "ERROR", err)
                markSubBrain(workspace.id, "Social & Growth Sub-Brain", "Background run failed", "ERROR", err)
                auditLogDao.insert(AuditLogEntity(workspaceId = workspace.id, type = "DAILY_SCHEDULER", message = "Background run failed: $err", status = "ERROR"))
            }
        }

        postNotification(
            id = NOTIF_ID_BRIEFING,
            title = "Background Automation Complete",
            text = "Processed $successCount/${workspaces.size} workspace(s).",
            channelId = CHANNEL_SCHEDULER,
            longText = summaries.joinToString("\n")
        )

        // Re-schedule next global run (uses earliest next slot from active or defaults).
        val active = workspaceDao.getActive() ?: workspaces.first()
        WorkerScheduler.scheduleDailyBriefing(appContext, active.dailyReminderHour, active.dailyReminderMinute)
        return Result.success()
    }

    private suspend fun processWorkspace(workspace: WorkspaceEntity): String {
        markWorkspaceRun(workspace, "RUNNING", "Background automation running...")
        markSubBrain(workspace.id, "CRM & Due Reminder Sub-Brain", "Checking dues", "RUNNING")
        markSubBrain(workspace.id, "Social & Growth Sub-Brain", "Generating drafts", "RUNNING")
        markSubBrain(workspace.id, "Quality & Safety Guard Sub-Brain", "Applying quality/safety checks", "RUNNING")

        val briefing = buildMorningBriefing(workspace)
        val generated = generateDailyContent(workspace)

        markSubBrain(workspace.id, "CRM & Due Reminder Sub-Brain", "Due check complete (${briefing.outstandingCount} outstanding)", "OK")
        markSubBrain(workspace.id, "Social & Growth Sub-Brain", "Draft generation complete ($generated drafts)", "OK")
        markSubBrain(workspace.id, "Quality & Safety Guard Sub-Brain", "Quality gate applied for generated drafts", "OK")

        val summary = "Dues ${briefing.outstandingCount} (৳${briefing.outstandingTotal}), drafts $generated"
        markWorkspaceRun(workspace, "OK", summary)
        auditLogDao.insert(
            AuditLogEntity(
                workspaceId = workspace.id,
                type = "DAILY_SCHEDULER",
                message = "Background automation completed. $summary",
                status = "SUCCESS"
            )
        )
        return summary
    }

    private suspend fun markWorkspaceRun(workspace: WorkspaceEntity, status: String, summary: String) {
        workspaceDao.update(
            workspace.copy(
                lastBackgroundRunAt = System.currentTimeMillis(),
                lastBackgroundStatus = status,
                lastBackgroundSummary = summary.take(300),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun markSubBrain(workspaceId: Long, name: String, action: String, status: String, error: String = "") {
        mainBrainDao.upsertSubBrainStatus(
            SubBrainStatusEntity(
                workspaceId = workspaceId,
                subBrainName = name,
                lastAction = action,
                lastRunAt = System.currentTimeMillis(),
                status = status,
                lastError = error,
                healthNote = if (status == "ERROR") "Needs attention" else if (status == "RUNNING") "Executing" else "Healthy"
            )
        )
    }

    private data class MorningBriefing(
        val outstandingCount: Int,
        val outstandingTotal: String,
        val longText: String
    )

    private suspend fun buildMorningBriefing(workspace: WorkspaceEntity): MorningBriefing {
        val dues = dueCustomerDao.getByWorkspace(workspace.id).filter { it.status != "PAID" }
        val outstandingTotal = dues.sumOf { it.remainingAmount.takeIf { v -> v > 0 } ?: (it.dueAmount - it.paidAmount).coerceAtLeast(0.0) }
        val topDues = dues.sortedByDescending { it.remainingAmount }.take(3)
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
        return MorningBriefing(dues.size, formatAmount(outstandingTotal), longText)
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
                analyticsNotes = "Auto-drafted by DailySchedulerWorker for ${workspace.name}"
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
            scheduledPostDao.upsert(
                basePost.copy(
                    status = finalStatus,
                    pipelineStage = finalStage,
                    qualityStatus = quality.status,
                    qualityReport = quality.report,
                    caption = quality.normalizedCaption.ifBlank { content }
                )
            )
            created++
        }
        return created
    }

    private fun fallbackCaption(productName: String, businessName: String): String {
        return "$productName এখন $businessName-এ পাওয়া যাচ্ছে। আজই অর্ডার করুন!\n\n$productName is now available at $businessName. Order today! #${productName.replace(" ", "")} #${businessName.replace(" ", "")} #LocalBusiness #Offer"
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
            nm.createNotificationChannel(NotificationChannel(CHANNEL_SCHEDULER, "Daily Scheduler", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Daily briefing and automation updates"
            })
            nm.createNotificationChannel(NotificationChannel(CHANNEL_REMINDERS, "Due Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Customer due reminders and follow-ups"
            })
        }
    }

    private fun postNotification(id: Int, title: String, text: String, channelId: String, longText: String? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(appContext, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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
