package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "workspaces")
data class WorkspaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String = "BUSINESS", // BUSINESS or PERSONAL
    val brandTone: String = "Professional, friendly, trustworthy",
    val primaryLanguage: String = "bn", // bn, en, bn+en
    val secondaryLanguage: String = "en",

    // Workspace Brain / Memory Rules (injected into AI prompts)
    val brandIdentity: String = "",
    val writingStyleRules: String = "",
    val allowedTopics: String = "",
    val forbiddenTopics: String = "",
    val targetAudience: String = "",
    val keyProductsAndOffers: String = "",
    val competitorNotes: String = "",

    val googleSheetId: String = "",
    val googleSheetUrl: String = "",
    val dueLedgerTab: String = "Due Ledger",
    val productCatalogTab: String = "Product Catalog",
    val appsScriptWebhookUrl: String = "",
    val googleAccessToken: String = "", // optional user-supplied OAuth token; prefer secure vault in production
    val whatsappBridgeUrl: String = "",
    val whatsappSessionMode: String = "WEBVIEW", // WEBVIEW or BRIDGE
    val facebookPageIds: String = "", // comma-separated or JSON
    val instagramAccountIds: String = "",
    val youtubeChannelIds: String = "",
    val whatsappAccountLabel: String = "",
    val dailyReminderHour: Int = 9,
    val dailyReminderMinute: Int = 0,
    val dailyPostHour: Int = 11,
    val dailyPostMinute: Int = 0,
    val autoPostEnabled: Boolean = false,
    val approvalBeforeSendEnabled: Boolean = true,
    val dailyMessageCap: Int = 30,
    val minDelaySeconds: Int = 20,
    val maxDelaySeconds: Int = 90,
    val backgroundAutomationEnabled: Boolean = true,
    val lastBackgroundRunAt: Long = 0L,
    val lastBackgroundStatus: String = "IDLE", // IDLE, RUNNING, OK, ERROR
    val lastBackgroundSummary: String = "",
    val isActive: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun brainPromptBlock(): String = buildString {
        appendLine("Workspace Brain / Memory Rules:")
        appendLine("- Workspace: $name ($type)")
        appendLine("- Brand tone: $brandTone")
        if (brandIdentity.isNotBlank()) appendLine("- Brand identity: $brandIdentity")
        if (writingStyleRules.isNotBlank()) appendLine("- Writing/style rules: $writingStyleRules")
        appendLine("- Language: $primaryLanguage primary, $secondaryLanguage secondary")
        if (targetAudience.isNotBlank()) appendLine("- Target audience: $targetAudience")
        if (keyProductsAndOffers.isNotBlank()) appendLine("- Key products/offers: $keyProductsAndOffers")
        if (allowedTopics.isNotBlank()) appendLine("- Allowed topics/claims: $allowedTopics")
        if (forbiddenTopics.isNotBlank()) appendLine("- Forbidden topics/claims (DO NOT make): $forbiddenTopics")
        if (competitorNotes.isNotBlank()) appendLine("- Competitor notes/angles: $competitorNotes")
        appendLine("- Safety: no unverified claims, no spammy/fake urgency, respect platform rules.")
    }
}
