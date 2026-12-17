package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "scheduled_posts",
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["status"]),
        Index(value = ["scheduledAt"])
    ]
)
data class ScheduledPostEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long,
    val productId: Long? = null,
    val platform: String, // FACEBOOK_PAGE, INSTAGRAM, YOUTUBE, WHATSAPP_STATUS
    val targetAccountId: String = "",
    val title: String = "",
    val caption: String = "",
    val hashtags: String = "",
    val mediaLocalPath: String = "",
    val mediaUrl: String = "",
    val voiceLocalPath: String = "",
    val scheduledAt: Long = 0L,
    val status: String = "DRAFT", // DRAFT, PENDING_APPROVAL, APPROVED, SCHEDULED, POSTED, FAILED
    val pipelineStage: String = "IDEA_RESEARCH", // IDEA_RESEARCH, DRAFT_ASSET_READY, QUALITY_CHECKED, SCHEDULED, POSTED
    val qualityStatus: String = "NOT_CHECKED", // NOT_CHECKED, APPROVED, NEEDS_REVIEW, REJECTED
    val qualityReport: String = "",
    val approvalRequired: Boolean = true,
    val autoPost: Boolean = false,
    val errorMessage: String = "",
    val analyticsNotes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
