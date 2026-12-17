package com.royenterprise.aibusiness.data.repository

import com.royenterprise.aibusiness.data.local.db.dao.WorkspaceDao
import com.royenterprise.aibusiness.data.local.db.entity.WorkspaceEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkspaceRepository @Inject constructor(
    private val workspaceDao: WorkspaceDao
) {
    fun observeAll(): Flow<List<WorkspaceEntity>> = workspaceDao.observeAll()
    fun observeActive(): Flow<WorkspaceEntity?> = workspaceDao.observeActive()
    suspend fun getActive(): WorkspaceEntity? = workspaceDao.getActive()
    suspend fun getById(id: Long): WorkspaceEntity? = workspaceDao.getById(id)

    suspend fun save(workspace: WorkspaceEntity): Long {
        val id = workspaceDao.upsert(workspace.copy(updatedAt = System.currentTimeMillis()))
        val resolvedId = if (workspace.id == 0L) id else workspace.id
        if (workspaceDao.count() == 1 || workspace.isActive) {
            workspaceDao.setActive(resolvedId)
        }
        ensureActiveWorkspace()
        return resolvedId
    }

    suspend fun setActive(id: Long) = workspaceDao.setActive(id)

    suspend fun ensureActiveWorkspace() {
        val active = workspaceDao.getActive()
        if (active != null) return
        val all = workspaceDao.observeAll().first()
        val first = all.firstOrNull() ?: return
        workspaceDao.setActive(first.id)
    }

    suspend fun delete(workspace: WorkspaceEntity) {
        workspaceDao.delete(workspace)
        ensureActiveWorkspace()
    }
}
