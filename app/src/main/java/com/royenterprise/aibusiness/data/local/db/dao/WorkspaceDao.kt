package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.*
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM workspaces ORDER BY isActive DESC, updatedAt DESC")
    fun observeAll(): Flow<List<WorkspaceEntity>>

    @Query("SELECT * FROM workspaces WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<WorkspaceEntity?>

    @Query("SELECT * FROM workspaces WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): WorkspaceEntity?

    @Query("SELECT * FROM workspaces WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<WorkspaceEntity?>

    @Query("SELECT * FROM workspaces WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): WorkspaceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(workspace: WorkspaceEntity): Long

    @Update
    suspend fun update(workspace: WorkspaceEntity)

    @Query("UPDATE workspaces SET isActive = 0")
    suspend fun clearActive()

    @Transaction
    suspend fun setActive(workspaceId: Long) {
        clearActive()
        activate(workspaceId)
    }

    @Query("UPDATE workspaces SET isActive = 1, updatedAt = :now WHERE id = :workspaceId")
    suspend fun activate(workspaceId: Long, now: Long = System.currentTimeMillis())

    @Delete
    suspend fun delete(workspace: WorkspaceEntity)

    @Query("SELECT COUNT(*) FROM workspaces")
    suspend fun count(): Int

    @Query("SELECT * FROM workspaces ORDER BY isActive DESC, updatedAt DESC")
    suspend fun getAllOnce(): List<WorkspaceEntity>
}
