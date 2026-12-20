package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.*
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceTabEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkspaceTabDao {
    @Query("SELECT * FROM workspace_tabs WHERE workspaceId = :workspaceId ORDER BY sortOrder ASC, id ASC")
    fun observeByWorkspace(workspaceId: Long): Flow<List<WorkspaceTabEntity>>

    @Query("SELECT * FROM workspace_tabs WHERE workspaceId = :workspaceId ORDER BY sortOrder ASC, id ASC")
    suspend fun getByWorkspace(workspaceId: Long): List<WorkspaceTabEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tab: WorkspaceTabEntity): Long

    @Delete
    suspend fun delete(tab: WorkspaceTabEntity)

    @Query("DELETE FROM workspace_tabs WHERE workspaceId = :workspaceId AND tabId = :tabId")
    suspend fun deleteByTabId(workspaceId: Long, tabId: String)
}
