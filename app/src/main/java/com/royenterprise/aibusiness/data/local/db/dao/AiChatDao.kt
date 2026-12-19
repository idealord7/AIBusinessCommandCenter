package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.royenterprise.aibusiness.data.local.db.entity.AiChatMessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AiChatDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(msg: AiChatMessageEntity): Long

    @Query("SELECT * FROM ai_chat_messages WHERE workspaceId = :workspaceId ORDER BY createdAt ASC")
    fun observeByWorkspace(workspaceId: Long): Flow<List<AiChatMessageEntity>>

    @Query("SELECT * FROM ai_chat_messages WHERE workspaceId = :workspaceId ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(workspaceId: Long, limit: Int = 50): Flow<List<AiChatMessageEntity>>

    @Query("DELETE FROM ai_chat_messages WHERE workspaceId = :workspaceId")
    suspend fun clearWorkspace(workspaceId: Long)
}
