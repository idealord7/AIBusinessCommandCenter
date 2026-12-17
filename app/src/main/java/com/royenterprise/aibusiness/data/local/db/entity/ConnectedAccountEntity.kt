package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "connected_accounts",
    indices = [Index(value = ["workspaceId", "platform"])]
)
data class ConnectedAccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long,
    val platform: String, // FACEBOOK_PAGE, INSTAGRAM, YOUTUBE, WHATSAPP
    val accountLabel: String,
    val accountIdOrHandle: String = "",
    val pageIdOrChannelId: String = "",
    val accessToken: String = "",
    val sessionMode: String = "", // WEBVIEW / BRIDGE / OAUTH / MANUAL
    val status: String = "NEEDS_LOGIN", // CONNECTED, NEEDS_LOGIN, TOKEN_SAVED
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
