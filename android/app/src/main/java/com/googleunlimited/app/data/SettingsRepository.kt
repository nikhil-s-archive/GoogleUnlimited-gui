package com.googleunlimited.app.data

import android.content.Context
import com.googleunlimited.app.model.AppSettings
import com.googleunlimited.app.model.SelectedFolder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Persists `AppSettings` in app-private `gu_settings.json` (matching the desktop format)
 * and keeps `watch_dirs.txt` synchronized with enabled selected folders ONLY.
 */
class SettingsRepository(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val settingsFile: File
        get() = File(context.applicationContext.filesDir, "gu_settings.json")

    val watchDirsFile: File
        get() = File(context.applicationContext.filesDir, "watch_dirs.txt")

    fun load(): AppSettings {
        val f = settingsFile
        if (f.isFile) {
            runCatching {
                val parsed = json.decodeFromString<AppSettings>(f.readText())
                return parsed.copy(uploadThreads = parsed.uploadThreads.coerceIn(1, 16))
            }
        }
        // Explicitly NEVER auto-add default folders (DCIM, Pictures, Downloads, etc.).
        return AppSettings()
    }

    fun save(settings: AppSettings) {
        val safe = settings.copy(uploadThreads = settings.uploadThreads.coerceIn(1, 16))
        runCatching {
            settingsFile.writeText(json.encodeToString(safe))
            writeWatchDirsTxt(safe)
        }
    }

    fun addFolder(settings: AppSettings, folder: SelectedFolder): AppSettings? {
        if (settings.selectedFolders.any { it.path == folder.path }) return null
        val updated = settings.copy(selectedFolders = settings.selectedFolders + folder)
        save(updated)
        return updated
    }

    fun removeFolder(settings: AppSettings, path: String): AppSettings {
        val updated = settings.copy(
            selectedFolders = settings.selectedFolders.filterNot { it.path == path }
        )
        save(updated)
        return updated
    }

    private fun writeWatchDirsTxt(settings: AppSettings) {
        val lines = mutableListOf(
            "# Managed by GoogleUnlimited Android",
            if (settings.backupAllMedia) {
                "# Mode: Auto-backup ALL photos & videos (real-time ContentUri + periodic sweep)"
            } else {
                "# Mode: Selected folders only (only enabled directories below are backed up)"
            }
        )
        for (folder in settings.selectedFolders) {
            if (folder.enabled) {
                lines += folder.path
            } else {
                lines += "# [disabled] ${folder.path}"
            }
        }
        watchDirsFile.writeText(lines.joinToString("\n") + "\n")
    }
}
