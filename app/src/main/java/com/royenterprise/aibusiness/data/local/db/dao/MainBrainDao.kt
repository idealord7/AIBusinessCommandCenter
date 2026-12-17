package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.*
import com.royenterprise.aibusiness.data.local.db.entity.MainBrainEventEntity
import com.royenterprise.aibusiness.data.local.db.entity.SubBrainStatusEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MainBrainDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: MainBrainEventEntity)

    @Query("SELECT * FROM main_brain_events WHERE (:workspaceId IS NULL OR workspaceId = :workspaceId) ORDER BY createdAt DESC LIMIT :limit")
    fun observeEvents(workspaceId: Long?, limit: Int = 50): Flow<List<MainBrainEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSubBrainStatus(status: SubBrainStatusEntity)

    @Query("SELECT * FROM sub_brain_status ORDER BY subBrainName ASC")
    fun observeSubBrainStatuses(): Flow<List<SubBrainStatusEntity>>

    @Query("SELECT * FROM sub_brain_status WHERE subBrainName = :name LIMIT 1")
    suspend fun getSubBrainStatus(name: String): SubBrainStatusEntity?
}
