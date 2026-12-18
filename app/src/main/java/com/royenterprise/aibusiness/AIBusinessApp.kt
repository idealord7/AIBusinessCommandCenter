package com.royenterprise.aibusiness

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.webkit.WebView
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class AIBusinessApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    override fun onCreate() {
        super.onCreate()
        // Best-effort process-level WebView data isolation for last active workspace.
        runCatching {
            val prefs = getSharedPreferences("workspace_session", MODE_PRIVATE)
            val wsId = prefs.getLong("active_workspace_id", 1L).coerceAtLeast(1L)
            WebView.setDataDirectorySuffix("ws_$wsId")
        }
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    "daily_scheduler",
                    getString(R.string.notification_channel_scheduler),
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Daily briefing and automation updates" }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    "due_reminders",
                    getString(R.string.notification_channel_reminders),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "Customer due reminders and follow-ups" }
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    "general",
                    getString(R.string.notification_channel_general),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
    }
}
