package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "ai_chat_messages",
    indices = [Index(value = ["workspaceId"]), Index(value = ["createdAt"])]
)
data class AiChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long,
    val role: String, // user | brain | system
    val text: String,
    val attachmentsJson: String = "[]", // [{name,uri,mime,size,path}]
    val delegatedTo: String = "",
    val status: String = "DONE", // PENDING | DONE | ERROR
    val createdAt: Long = System.currentTimeMillis()
)
