package com.royenterprise.aibusiness.domain.usecase

import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import com.royenterprise.aibusiness.security.AiProviderRouter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class QualityController @Inject constructor(
    private val aiProviderRouter: AiProviderRouter
) {
    data class QualityResult(
        val status: String, // APPROVED, NEEDS_REVIEW, REJECTED
        val report: String,
        val normalizedCaption: String
    )

    fun ruleBasedCheck(post: ScheduledPostEntity, workspace: WorkspaceEntity): QualityResult {
        val issues = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val caption = post.caption.trim()

        if (caption.isBlank()) issues += "Caption is empty."
        if (caption.length < 20) warnings += "Caption is very short; may reduce engagement."
        if (caption.length > 2200) warnings += "Caption is very long for some platforms."

        val forbidden = workspace.forbiddenTopics.split(",").map { it.trim() }.filter { it.isNotBlank() }
        val hitForbidden = forbidden.filter { term -> caption.contains(term, ignoreCase = true) }
        if (hitForbidden.isNotEmpty()) issues += "Contains forbidden topic/claim: ${hitForbidden.joinToString()}"

        val riskyPatterns = listOf("100% guaranteed", "guaranteed cure", "no risk", "fake", "scam", "অসাধ্য", "১০০% নিশ্চিত")
        val riskyHits = riskyPatterns.filter { caption.contains(it, ignoreCase = true) }
        if (riskyHits.isNotEmpty()) warnings += "Risky/unverified claim wording: ${riskyHits.joinToString()}"

        val spamPatterns = listOf("buy now!!!", "click now!!!", "dm now!!!", "inbox now!!!")
        val spamHits = spamPatterns.filter { caption.contains(it, ignoreCase = true) }
        if (spamHits.isNotEmpty()) warnings += "Spammy phrasing detected: ${spamHits.joinToString()}"

        if (post.platform == "WHATSAPP_STATUS" && caption.length > 700) warnings += "WhatsApp Status text may be too long."

        val status = when {
            issues.isNotEmpty() -> "REJECTED"
            warnings.isNotEmpty() -> "NEEDS_REVIEW"
            else -> "APPROVED"
        }
        val report = buildString {
            appendLine("Quality Controller Result: $status")
            if (issues.isNotEmpty()) {
                appendLine("Issues:")
                issues.forEach { appendLine("- $it") }
            }
            if (warnings.isNotEmpty()) {
                appendLine("Warnings:")
                warnings.forEach { appendLine("- $it") }
            }
            if (issues.isEmpty() && warnings.isEmpty()) {
                appendLine("- Clear format and no forbidden/risky patterns detected by rules.")
            }
            appendLine("- Reminder: verify offers, prices, stock, and claims before publishing.")
        }.trim()

        return QualityResult(status = status, report = report, normalizedCaption = caption)
    }

    suspend fun checkPost(post: ScheduledPostEntity, workspace: WorkspaceEntity): QualityResult {
        val base = ruleBasedCheck(post, workspace)
        // Optional AI-assisted review when text exists and API is configured.
        if (post.caption.isBlank()) return base
        val ai = aiProviderRouter.generateText(
            prompt = buildString {
                appendLine("Review this social post draft for a local business before publishing.")
                appendLine(workspace.brainPromptBlock())
                appendLine("Platform: ${post.platform}")
                appendLine("Title: ${post.title}")
                appendLine("Caption:")
                appendLine(post.caption)
                appendLine()
                appendLine("Return a short quality review with: PASS/NEEDS_REVIEW/REJECT, reasons, and a safer improved caption if needed.")
            },
            taskType = AiProviderRouter.TaskType.TEXT_GENERATION,
            systemPrompt = "You are a strict but practical social media quality controller. Avoid unverified claims and spam."
        )
        return when (ai) {
            is AiProviderRouter.AiResult.Success -> {
                val text = ai.data
                val aiStatus = when {
                    text.contains("REJECT", ignoreCase = true) -> "REJECTED"
                    text.contains("NEEDS_REVIEW", ignoreCase = true) || text.contains("NEEDS REVIEW", ignoreCase = true) -> "NEEDS_REVIEW"
                    text.contains("PASS", ignoreCase = true) -> "APPROVED"
                    else -> base.status
                }
                val mergedStatus = when {
                    base.status == "REJECTED" || aiStatus == "REJECTED" -> "REJECTED"
                    base.status == "NEEDS_REVIEW" || aiStatus == "NEEDS_REVIEW" -> "NEEDS_REVIEW"
                    else -> "APPROVED"
                }
                base.copy(status = mergedStatus, report = base.report + "\n\nAI Review:\n" + text.take(1500))
            }
            is AiProviderRouter.AiResult.Error -> base.copy(report = base.report + "\n\nAI review unavailable: ${ai.message}")
        }
    }
}
