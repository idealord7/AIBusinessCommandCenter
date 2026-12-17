package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "product_items",
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["workspaceId", "productId"], unique = false)
    ]
)
data class ProductItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long,
    val sheetRowNumber: Int? = null,
    val productId: String = "",
    val productName: String,
    val category: String = "",
    val price: Double = 0.0,
    val stockStatus: String = "IN_STOCK", // IN_STOCK, LOW_STOCK, OUT_OF_STOCK
    val description: String = "",
    val referenceImageUrl: String = "",
    val keywords: String = "", // hashtags/keywords comma-separated
    val lastGeneratedAssetPath: String = "",
    val lastGeneratedCaption: String = "",
    val lastSyncedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
