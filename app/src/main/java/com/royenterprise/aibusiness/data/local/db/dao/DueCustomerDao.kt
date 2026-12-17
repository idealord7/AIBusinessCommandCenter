package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.*
import com.royenterprise.aibusiness.data.local.db.entity.DueCustomerEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DueCustomerDao {
    @Query("SELECT * FROM due_customers WHERE workspaceId = :workspaceId ORDER BY CASE status WHEN 'OVERDUE' THEN 0 WHEN 'DUE' THEN 1 WHEN 'PARTIAL' THEN 2 WHEN 'PROMISED' THEN 3 ELSE 4 END, dueAmount DESC")
    fun observeByWorkspace(workspaceId: Long): Flow<List<DueCustomerEntity>>

    @Query("SELECT * FROM due_customers WHERE workspaceId = :workspaceId AND status != 'PAID' ORDER BY dueAmount DESC")
    fun observeOutstanding(workspaceId: Long): Flow<List<DueCustomerEntity>>

    @Query("SELECT * FROM due_customers WHERE workspaceId = :workspaceId")
    suspend fun getByWorkspace(workspaceId: Long): List<DueCustomerEntity>

    @Query("SELECT * FROM due_customers WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DueCustomerEntity?

    @Query("SELECT * FROM due_customers WHERE workspaceId = :workspaceId AND customerName = :name LIMIT 1")
    suspend fun findByName(workspaceId: Long, name: String): DueCustomerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DueCustomerEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<DueCustomerEntity>)

    @Update
    suspend fun update(entity: DueCustomerEntity)

    @Query("DELETE FROM due_customers WHERE workspaceId = :workspaceId")
    suspend fun deleteByWorkspace(workspaceId: Long)

    @Query("SELECT SUM(remainingAmount) FROM due_customers WHERE workspaceId = :workspaceId AND status != 'PAID'")
    fun observeTotalOutstanding(workspaceId: Long): Flow<Double?>

    @Query("SELECT COUNT(*) FROM due_customers WHERE workspaceId = :workspaceId AND status != 'PAID'")
    fun observeOutstandingCount(workspaceId: Long): Flow<Int>

    @Query("SELECT * FROM due_customers WHERE workspaceId = :workspaceId AND status != 'PAID' AND (lastReminderDate IS NULL OR lastReminderDate = '' OR lastReminderDate < :beforeDate) ORDER BY dueAmount DESC LIMIT :limit")
    suspend fun getDueForReminder(workspaceId: Long, beforeDate: String, limit: Int): List<DueCustomerEntity>
}
