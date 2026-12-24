package com.googleunlimited.app

import com.googleunlimited.app.model.AppSettings
import com.googleunlimited.app.model.SelectedFolder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupSettingsTest {

    @Test
    fun androidDefaultsEnableAllMediaBackgroundAutoBackup() {
        val defaults = AppSettings()
        assertTrue(defaults.backupAllMedia)
        assertTrue(defaults.autoStartWatch)
        assertTrue(defaults.realtimeContentTrigger)
        assertTrue(defaults.hasBackupSource())
    }

    @Test
    fun folderScopedModeRequiresEnabledFolder() {
        val folderModeEmpty = AppSettings(backupAllMedia = false, selectedFolders = emptyList())
        assertFalse(folderModeEmpty.hasBackupSource())

        val folderModeEnabled = AppSettings(
            backupAllMedia = false,
            selectedFolders = listOf(SelectedFolder(path = "DCIM/Camera", displayName = "Camera", enabled = true))
        )
        assertTrue(folderModeEnabled.hasBackupSource())
    }
}
