package com.royenterprise.aibusiness.data.local.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "due_customers",
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["workspaceId", "customerName"]),
        Index(value = ["workspaceId", "status"])
    ]
)
data class DueCustomerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val workspaceId: Long,
    val sheetRowNumber: Int? = null, // 1-based row in sheet for write-back
    val customerName: String,
    val phone: String = "",
    val dueAmount: Double = 0.0,
    val paidAmount: Double = 0.0,
    val remainingAmount: Double = 0.0,
    val workDescription: String = "",
    val dueDate: String = "", // ISO yyyy-MM-dd or raw sheet value
    val lastReminderDate: String = "",
    val status: String = "DUE", // DUE, PARTIAL, PAID, OVERDUE, PROMISED
    val notes: String = "",
    val matchedContactId: String = "",
    val matchedContactName: String = "",
    val matchedPhone: String = "",
    val needsContactConfirmation: Boolean = false,
    val lastSyncedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun computedRemaining(): Double = (dueAmount - paidAmount).coerceAtLeast(0.0)
}
