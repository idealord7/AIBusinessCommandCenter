package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.*
import com.royenterprise.aibusiness.data.local.db.entity.ConnectedAccountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ConnectedAccountDao {
    @Query("SELECT * FROM connected_accounts WHERE workspaceId = :workspaceId ORDER BY platform, updatedAt DESC")
    fun observeByWorkspace(workspaceId: Long): Flow<List<ConnectedAccountEntity>>

    @Query("SELECT * FROM connected_accounts WHERE workspaceId = :workspaceId AND platform = :platform ORDER BY updatedAt DESC")
    fun observeByWorkspaceAndPlatform(workspaceId: Long, platform: String): Flow<List<ConnectedAccountEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ConnectedAccountEntity): Long

    @Delete
    suspend fun delete(entity: ConnectedAccountEntity)

    @Query("DELETE FROM connected_accounts WHERE workspaceId = :workspaceId")
    suspend fun deleteByWorkspace(workspaceId: Long)
}
