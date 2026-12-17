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
    val isActive: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
