package com.royenterprise.aibusiness.domain.usecase

import com.royenterprise.aibusiness.data.local.db.dao.DueCustomerDao
import com.royenterprise.aibusiness.data.local.db.dao.ProductItemDao
import com.royenterprise.aibusiness.data.local.db.dao.ScheduledPostDao
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import com.royenterprise.aibusiness.data.local.db.dao.AuditLogDao
import com.royenterprise.aibusiness.data.repository.WorkspaceRepository
import com.royenterprise.aibusiness.integrations.contacts.ContactMatcher
import com.royenterprise.aibusiness.integrations.whatsapp.WhatsAppSessionManager
import com.royenterprise.aibusiness.security.AiProviderRouter
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MainBrainOrchestrator @Inject constructor(
    private val workspaceRepository: WorkspaceRepository,
    private val dueCustomerDao: DueCustomerDao,
    private val productItemDao: ProductItemDao,
    private val scheduledPostDao: ScheduledPostDao,
    private val auditLogDao: AuditLogDao,
    private val contactMatcher: ContactMatcher,
    private val whatsAppSessionManager: WhatsAppSessionManager,
    private val aiProviderRouter: AiProviderRouter
) {
    data class BrainReply(
        val title: String,
        val message: String,
        val delegatedTo: List<String> = emptyList(),
        val actionsSuggested: List<String> = emptyList()
    )

    suspend fun handleCommand(userText: String): BrainReply {
        val ws = workspaceRepository.getActive()
            ?: return BrainReply(
                title = "Main Brain",
                message = "No active workspace found. Please create/select a workspace first (e.g., Roy Enterprise or Nirmal Roy).",
                delegatedTo = listOf("Main Brain")
            )

        val text = userText.trim()
        val lower = text.lowercase(Locale.getDefault())
        val delegated = mutableListOf<String>()

        val reply = when {
            isDueIntent(lower) -> {
                delegated += "CRM & Due Reminder Sub-Brain"
                delegated += "Quality & Safety Guard Sub-Brain"
                handleDueCommand(ws.id, ws.name)
            }
            isProductIntent(lower) -> {
                delegated += "Product & Media Studio Sub-Brain"
                delegated += "Quality & Safety Guard Sub-Brain"
                handleProductCommand(ws.id, ws.name)
            }
            isSocialIntent(lower) -> {
                delegated += "Social & Growth Sub-Brain"
                delegated += "Quality & Safety Guard Sub-Brain"
                handleSocialCommand(ws.id, ws.name)
            }
            isAnalyticsIntent(lower) -> {
                delegated += "Social & Growth Sub-Brain"
                handleAnalyticsCommand(ws.name)
            }
            isWhatsAppIntent(lower) -> {
                delegated += "CRM & Due Reminder Sub-Brain"
                delegated += "Quality & Safety Guard Sub-Brain"
                handleWhatsAppCommand(ws.name)
            }
            else -> {
                delegated += "Main Brain"
                handleGeneralCommand(text, ws.name, ws.brainPromptBlock())
            }
        }

        auditLogDao.insert(
            AuditLogEntity(
                workspaceId = ws.id,
                type = "MAIN_BRAIN_COMMAND",
                message = "Command: ${text.take(120)} | Delegated: ${delegated.joinToString()}",
                status = "SUCCESS"
            )
        )

        return reply.copy(delegatedTo = delegated)
    }

    private fun isDueIntent(t: String) = listOf("due", "dues", "বকেয়া", "বকেয়া", "reminder", "রিমাইন্ডার", "payment", "পেমেন্ট", "ledger").any { t.contains(it) }
    private fun isProductIntent(t: String) = listOf("product", "প্রোডাক্ট", "banner", "ব্যানার", "caption", "ক্যাপশন", "image", "ছবি", "catalog", "voice", "video").any { t.contains(it) }
    private fun isSocialIntent(t: String) = listOf("post", "পোস্ট", "schedule", "শিডিউল", "facebook", "instagram", "youtube", "status", "স্ট্যাটাস", "queue").any { t.contains(it) }
    private fun isAnalyticsIntent(t: String) = listOf("analytics", "বিশ্লেষণ", "analyze", "analysis", "screenshot", "trend", "competitor", "insight").any { t.contains(it) }
    private fun isWhatsAppIntent(t: String) = listOf("whatsapp", "হোয়াটসঅ্যাপ", "wa", "qr").any { t.contains(it) }

    private suspend fun handleDueCommand(workspaceId: Long, workspaceName: String): BrainReply {
        val dues = dueCustomerDao.getByWorkspace(workspaceId).filter { it.status != "PAID" }
        val total = dues.sumOf { if (it.remainingAmount > 0) it.remainingAmount else (it.dueAmount - it.paidAmount).coerceAtLeast(0.0) }
        val urgent = dues.filter { whatsAppSessionManager.overdueDays(it.dueDate) >= 7 }
        val firm = dues.filter { whatsAppSessionManager.overdueDays(it.dueDate) in 1..6 }
        val gentle = dues.filter { whatsAppSessionManager.overdueDays(it.dueDate) <= 0 }

        val top = dues.sortedByDescending { it.remainingAmount }.take(5)
        val lines = top.joinToString("\n") {
            "- ${it.customerName}: ৳${fmt(it.remainingAmount)} (${toneLabel(it.dueDate)}) ${it.dueDate.ifBlank { "" }}"
        }.ifBlank { "- No outstanding dues found." }

        val msg = buildString {
            appendLine("Workspace: $workspaceName")
            appendLine("Outstanding customers: ${dues.size}")
            appendLine("Total due: ৳${fmt(total)}")
            appendLine("Aging: Gentle=${gentle.size}, Firm=${firm.size}, Urgent=${urgent.size}")
            appendLine()
            appendLine("Top follow-ups:")
            appendLine(lines)
            appendLine()
            appendLine("Safety: duplicate-contact check and approval-before-send remain required before WhatsApp sending.")
        }.trim()

        return BrainReply(
            title = "CRM & Due Reminder Sub-Brain",
            message = msg,
            actionsSuggested = listOf("Open CRM & Dues", "Sync Sheet", "Match contacts", "Send approved reminders")
        )
    }

    private suspend fun handleProductCommand(workspaceId: Long, workspaceName: String): BrainReply {
        val products = productItemDao.getByWorkspace(workspaceId)
        val inStock = products.count { it.stockStatus != "OUT_OF_STOCK" }
        val sample = products.take(5).joinToString("\n") { "- ${it.productName} (${it.stockStatus}) ${if (it.referenceImageUrl.isNotBlank()) "[ref image]" else "[no ref image]"}" }
            .ifBlank { "- No products synced yet." }
        val msg = buildString {
            appendLine("Workspace: $workspaceName")
            appendLine("Catalog products: ${products.size} (in-stock/available: $inStock)")
            appendLine()
            appendLine("Products ready for Studio:")
            appendLine(sample)
            appendLine()
            appendLine("I can guide the Product & Media Studio Sub-Brain to generate: promo image/banner from reference photo, Bengali/English caption, voiceover script, ElevenLabs voice, and queue a post with Quality Gate.")
        }.trim()
        return BrainReply(
            title = "Product & Media Studio Sub-Brain",
            message = msg,
            actionsSuggested = listOf("Open Products & Studio", "Sync catalog", "Generate caption/image/voice", "Queue with Quality Gate")
        )
    }

    private suspend fun handleSocialCommand(workspaceId: Long, workspaceName: String): BrainReply {
        val posts = scheduledPostDao.observeByWorkspace(workspaceId).first()
        val pending = posts.count { it.status in listOf("DRAFT", "PENDING_APPROVAL", "SCHEDULED", "APPROVED") }
        val posted = posts.count { it.status == "POSTED" }
        val recent = posts.take(5).joinToString("\n") { "- ${it.title.ifBlank { it.platform }} | ${it.platform} | ${it.status} | ${it.pipelineStage}" }
            .ifBlank { "- No posts in queue." }
        val msg = buildString {
            appendLine("Workspace: $workspaceName")
            appendLine("Queue items: ${posts.size} (pending: $pending, posted: $posted)")
            appendLine()
            appendLine("Recent queue:")
            appendLine(recent)
            appendLine()
            appendLine("Social & Growth Sub-Brain can prepare FB/IG/YouTube/WhatsApp Status drafts, run Quality Gate, and schedule after approval.")
        }.trim()
        return BrainReply(
            title = "Social & Growth Sub-Brain",
            message = msg,
            actionsSuggested = listOf("Open Social & Auto", "Review queue", "Approve/schedule", "Run scheduler")
        )
    }

    private fun handleAnalyticsCommand(workspaceName: String): BrainReply {
        return BrainReply(
            title = "Social & Growth Sub-Brain",
            message = "Workspace: $workspaceName\n\nUpload a Facebook/Instagram/YouTube screenshot in Social & Auto > Analytics / Screen Analysis. I will analyze metrics, hooks/formats, competitor angles, and next 7-day content recommendations using the workspace brain rules.",
            actionsSuggested = listOf("Open Social & Auto", "Pick screenshot", "Analyze")
        )
    }

    private fun handleWhatsAppCommand(workspaceName: String): BrainReply {
        val state = whatsAppSessionManager.state.value
        return BrainReply(
            title = "CRM & Due Reminder Sub-Brain",
            message = "Workspace: $workspaceName\nWhatsApp mode: ${state.mode}\nSession state: ${state.state}\n${state.lastError.takeIf { it.isNotBlank() }?.let { "Last error: $it" } ?: "No error reported."}\n\nUse Social & Auto to scan QR (WebView mode) or configure Bridge URL. Reminders are safety-gated (duplicate contact check, approval, daily cap, delay).",
            actionsSuggested = listOf("Open Social & Auto", "Scan QR / Set Bridge", "Open CRM & Dues")
        )
    }

    private suspend fun handleGeneralCommand(text: String, workspaceName: String, brain: String): BrainReply {
        val prompt = """
            You are the Main Brain of an AI Business Command Center.
            User gave this command: $text
            Workspace: $workspaceName
            $brain

            Available sub-brains:
            - CRM & Due Reminder Sub-Brain
            - Product & Media Studio Sub-Brain
            - Social & Growth Sub-Brain
            - Quality & Safety Guard Sub-Brain

            Reply in Bengali or English matching the user's language. Be practical. 
            Tell which sub-brain(s) should handle it and give clear next steps.
        """.trimIndent()

        val ai = aiProviderRouter.generateText(prompt, AiProviderRouter.TaskType.RESEARCH)
        val msg = when (ai) {
            is AiProviderRouter.AiResult.Success -> ai.data
            is AiProviderRouter.AiResult.Error -> "I understood your request for workspace '$workspaceName'.\n\nCommand: $text\n\nI can route this to the right sub-brain. Please specify if this is about dues/reminders, product content, social posting, or analytics. (AI polish unavailable: ${ai.message})"
        }
        return BrainReply(title = "Main Brain", message = msg)
    }

    private fun toneLabel(dueDate: String): String {
        val days = whatsAppSessionManager.overdueDays(dueDate)
        return when {
            days >= 7 -> "Urgent"
            days >= 1 -> "Firm"
            else -> "Gentle"
        }
    }

    private fun fmt(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else String.format(Locale.US, "%.2f", v)
}
