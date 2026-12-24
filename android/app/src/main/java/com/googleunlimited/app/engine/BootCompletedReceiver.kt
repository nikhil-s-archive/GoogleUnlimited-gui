package com.googleunlimited.app.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.googleunlimited.app.data.SettingsRepository

/**
 * Re-arms automatic background photo & video backup after device reboot
 * or app upgrade so new media keeps backing up without opening the app.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val settings = SettingsRepository(context).load()
            BackupWorker.ensureBackgroundBackupScheduled(context, settings)
        }
    }
}
