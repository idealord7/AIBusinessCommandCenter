package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.royenterprise.aibusiness.data.local.db.entity.AuditLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AuditLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: AuditLogEntity): Long

    @Query("SELECT * FROM audit_logs WHERE (:workspaceId IS NULL OR workspaceId = :workspaceId) ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(workspaceId: Long?, limit: Int = 200): Flow<List<AuditLogEntity>>

    @Query("DELETE FROM audit_logs WHERE createdAt < :before")
    suspend fun deleteOlderThan(before: Long)
}
