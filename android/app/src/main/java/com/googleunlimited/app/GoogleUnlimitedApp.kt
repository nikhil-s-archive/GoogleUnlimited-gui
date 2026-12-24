package com.googleunlimited.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.googleunlimited.app.data.SettingsRepository
import com.googleunlimited.app.engine.BackupWorker

class GoogleUnlimitedApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        BackupWorker.ensureBackgroundBackupScheduled(this, SettingsRepository(this).load())
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_BACKUP,
                getString(R.string.notif_channel_backup),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_backup_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_BACKUP = "gu_backup_channel"
    }
}
