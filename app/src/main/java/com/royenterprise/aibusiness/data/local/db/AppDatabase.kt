package com.royenterprise.aibusiness.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import com.royenterprise.aibusiness.data.local.db.dao.*
import com.royenterprise.aibusiness.data.local.db.entity.*

@Database(
    entities = [
        WorkspaceEntity::class,
        DueCustomerEntity::class,
        ProductItemEntity::class,
        ScheduledPostEntity::class,
        AuditLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun dueCustomerDao(): DueCustomerDao
    abstract fun productItemDao(): ProductItemDao
    abstract fun scheduledPostDao(): ScheduledPostDao
    abstract fun auditLogDao(): AuditLogDao
}
