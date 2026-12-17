package com.royenterprise.aibusiness.data.local.db.dao

import androidx.room.*
import com.royenterprise.aibusiness.data.local.db.entity.ProductItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ProductItemDao {
    @Query("SELECT * FROM product_items WHERE workspaceId = :workspaceId ORDER BY updatedAt DESC")
    fun observeByWorkspace(workspaceId: Long): Flow<List<ProductItemEntity>>

    @Query("SELECT * FROM product_items WHERE workspaceId = :workspaceId AND stockStatus != 'OUT_OF_STOCK' ORDER BY updatedAt DESC")
    fun observeInStock(workspaceId: Long): Flow<List<ProductItemEntity>>

    @Query("SELECT * FROM product_items WHERE workspaceId = :workspaceId")
    suspend fun getByWorkspace(workspaceId: Long): List<ProductItemEntity>

    @Query("SELECT * FROM product_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ProductItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProductItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ProductItemEntity>)

    @Update
    suspend fun update(entity: ProductItemEntity)

    @Delete
    suspend fun delete(entity: ProductItemEntity)

    @Query("DELETE FROM product_items WHERE workspaceId = :workspaceId")
    suspend fun deleteByWorkspace(workspaceId: Long)

    @Query("SELECT COUNT(*) FROM product_items WHERE workspaceId = :workspaceId")
    fun observeCount(workspaceId: Long): Flow<Int>
}
