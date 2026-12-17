package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.*
import com.royenterprise.aibusiness.data.local.db.entity.ScheduledPostEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ScheduledPostDao {
    @Query("SELECT * FROM scheduled_posts WHERE workspaceId = :workspaceId ORDER BY scheduledAt DESC, createdAt DESC")
    fun observeByWorkspace(workspaceId: Long): Flow<List<ScheduledPostEntity>>

    @Query("SELECT * FROM scheduled_posts WHERE workspaceId = :workspaceId AND status IN ('PENDING_APPROVAL', 'SCHEDULED', 'APPROVED') ORDER BY scheduledAt ASC")
    fun observePending(workspaceId: Long): Flow<List<ScheduledPostEntity>>

    @Query("SELECT * FROM scheduled_posts WHERE status = 'SCHEDULED' AND scheduledAt <= :now AND autoPost = 1")
    suspend fun getDueAutoPosts(now: Long): List<ScheduledPostEntity>

    @Query("SELECT * FROM scheduled_posts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScheduledPostEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ScheduledPostEntity): Long

    @Update
    suspend fun update(entity: ScheduledPostEntity)

    @Delete
    suspend fun delete(entity: ScheduledPostEntity)

    @Query("SELECT COUNT(*) FROM scheduled_posts WHERE workspaceId = :workspaceId AND status = 'POSTED'")
    fun observePostedCount(workspaceId: Long): Flow<Int>
}
