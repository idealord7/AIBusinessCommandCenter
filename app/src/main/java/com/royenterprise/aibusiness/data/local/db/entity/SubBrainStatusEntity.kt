package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity

@Entity(tableName = "sub_brain_status", primaryKeys = ["workspaceId", "subBrainName"])
data class SubBrainStatusEntity(
    val workspaceId: Long = 0L,
    val subBrainName: String,
    val lastAction: String = "",
    val lastRunAt: Long = 0L,
    val status: String = "IDLE", // IDLE, RUNNING, OK, ERROR
    val lastError: String = "",
    val healthNote: String = ""
)
