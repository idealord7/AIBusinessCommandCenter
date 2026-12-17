package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sub_brain_status")
data class SubBrainStatusEntity(
    @PrimaryKey val subBrainName: String,
    val workspaceId: Long? = null,
    val lastAction: String = "",
    val lastRunAt: Long = 0L,
    val status: String = "IDLE", // IDLE, RUNNING, OK, ERROR
    val lastError: String = "",
    val healthNote: String = ""
)
