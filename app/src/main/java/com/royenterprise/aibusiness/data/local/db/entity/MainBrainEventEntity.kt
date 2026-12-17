package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "main_brain_events")
data class MainBrainEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long? = null,
    val userCommand: String,
    val decisionSummary: String,
    val delegatedSubBrains: String,
    val resultSummary: String,
    val status: String = "OK", // OK / ERROR
    val createdAt: Long = System.currentTimeMillis()
)
