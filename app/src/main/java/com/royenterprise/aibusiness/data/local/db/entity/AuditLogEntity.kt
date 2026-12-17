package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "audit_logs",
    indices = [Index(value = ["workspaceId"]), Index(value = ["createdAt"])]
)
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long? = null,
    val type: String, // AI_*, SHEET_SYNC, REMINDER_SENT, POST_SCHEDULED, CONTACT_MATCH, CALENDAR, etc.
    val message: String,
    val status: String = "INFO", // INFO, SUCCESS, ERROR
    val provider: String = "",
    val metadataJson: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
