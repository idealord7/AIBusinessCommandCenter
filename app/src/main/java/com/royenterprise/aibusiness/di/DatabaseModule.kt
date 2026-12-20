package com.royenterprise.aibusiness.di

import android.content.Context
import androidx.room.Room
import com.royenterprise.aibusiness.data.local.db.AppDatabase
import com.royenterprise.aibusiness.data.local.db.dao.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "ai_business_command_center.db")
            .fallbackToDestructiveMigration()
            .build()

    @Provides fun provideWorkspaceDao(db: AppDatabase): WorkspaceDao = db.workspaceDao()
    @Provides fun provideDueCustomerDao(db: AppDatabase): DueCustomerDao = db.dueCustomerDao()
    @Provides fun provideProductItemDao(db: AppDatabase): ProductItemDao = db.productItemDao()
    @Provides fun provideScheduledPostDao(db: AppDatabase): ScheduledPostDao = db.scheduledPostDao()
    @Provides fun provideAuditLogDao(db: AppDatabase): AuditLogDao = db.auditLogDao()
    @Provides fun provideConnectedAccountDao(db: AppDatabase): ConnectedAccountDao = db.connectedAccountDao()
    @Provides fun provideMainBrainDao(db: AppDatabase): MainBrainDao = db.mainBrainDao()
    @Provides fun provideAiChatDao(db: AppDatabase): AiChatDao = db.aiChatDao()
    @Provides fun provideWorkspaceTabDao(db: AppDatabase): WorkspaceTabDao = db.workspaceTabDao()
}
