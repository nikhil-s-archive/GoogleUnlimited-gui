package com.googleunlimited.app.engine

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.googleunlimited.app.GoogleUnlimitedApp
import com.googleunlimited.app.data.CredentialStore
import com.googleunlimited.app.data.GPhotosDatabase
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.data.MediaScanner
import com.googleunlimited.app.data.SettingsRepository
import com.googleunlimited.app.model.ActiveUploadInfo
import com.googleunlimited.app.model.AppSettings
import com.googleunlimited.app.model.LocalMediaItem
import com.googleunlimited.app.model.SessionCounts
import com.googleunlimited.app.model.UploadOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object BackupRuntimeState {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _statusText = MutableStateFlow("Ready")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _activeUpload = MutableStateFlow<ActiveUploadInfo?>(null)
    val activeUpload: StateFlow<ActiveUploadInfo?> = _activeUpload.asStateFlow()

    private val _queueCount = MutableStateFlow(0)
    val queueCount: StateFlow<Int> = _queueCount.asStateFlow()

    private val _session = MutableStateFlow(SessionCounts())
    val session: StateFlow<SessionCounts> = _session.asStateFlow()

    val stopRequested = AtomicBoolean(false)
    val skipCurrentRequested = AtomicBoolean(false)

    @Volatile
    var currentStopFlag: AtomicBoolean? = null

    fun skipCurrentUpload() {
        skipCurrentRequested.set(true)
        currentStopFlag?.set(true)
    }

    fun setRunning(value: Boolean) { _running.value = value }
    fun setStatus(text: String) { _statusText.value = text }
    fun setActiveUpload(info: ActiveUploadInfo?) { _activeUpload.value = info }
    fun setQueueCount(count: Int) { _queueCount.value = count }
    fun setSession(counts: SessionCounts) { _session.value = counts }
}

/**
 * WorkManager worker that automatically backs up ALL device photos & videos in the background
 * (when `backupAllMedia` is enabled — the default on Android) OR ONLY enabled user-selected
 * folders (folder-scoped mode), deduplicating via SHA-256 against `gphotos.db`, uploading in
 * Original Quality via `GotohpEngine`, and re-arming the real-time MediaStore ContentUri trigger.
 */
class BackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val db = GPhotosDatabase.getInstance(applicationContext)
        val settingsRepo = SettingsRepository(applicationContext)
        val credStore = CredentialStore(applicationContext)
        val scanner = MediaScanner(applicationContext)
        val engine = GotohpEngine(applicationContext, credStore)

        val settings = settingsRepo.load()
        val enabledFolders = settings.enabledFolders()
        val force = inputData.getBoolean(KEY_FORCE, false)
        val retriesOnly = inputData.getBoolean(KEY_RETRIES_ONLY, false)
        val selectedOnly = inputData.getBoolean(KEY_SELECTED_ONLY, false)
        val albumOverride = inputData.getString(KEY_ALBUM_OVERRIDE)?.trim().orEmpty()
        val fromContentTrigger = inputData.getBoolean(KEY_FROM_CONTENT_TRIGGER, false)

        if (!selectedOnly && !settings.hasBackupSource()) {
            BackupRuntimeState.setStatus("Idle — enable All Media or select folders")
            return Result.success()
        }

        if (!engine.isAvailable()) {
            val msg = "gotohp engine (libgotohp.so) is not bundled yet. Run android/scripts/build_gotohp_android.sh."
            db.writeLog("WARN", msg)
            BackupRuntimeState.setStatus("Engine binary missing")
            if (!selectedOnly && settings.autoStartWatch && settings.realtimeContentTrigger) {
                scheduleContentUriObserver(applicationContext, settings)
            }
            return Result.success()
        }

        engine.syncStoredTokensIfNeeded()

        BackupRuntimeState.stopRequested.set(false)
        BackupRuntimeState.setRunning(true)
        val scanLabel = when {
            selectedOnly -> "selected items"
            settings.backupAllMedia -> "all photos & videos"
            else -> "${enabledFolders.size} selected folder(s)"
        }
        setForeground(createForegroundInfo("Preparing $scanLabel..."))
        BackupRuntimeState.setStatus("Preparing $scanLabel...")

        var uploaded = 0L
        var failed = 0L
        var skipped = 0L

        try {
            val retryPaths = if (retriesOnly) {
                db.listPendingRetries().filter { it.attempts < 3 }.map { it.path }.toSet()
            } else {
                emptySet()
            }

            val items = if (selectedOnly) {
                readAndClearSelectedQueue(applicationContext)
            } else {
                val scanned = if (settings.backupAllMedia) {
                    scanner.scanAllDeviceMedia(
                        minFileSizeBytes = settings.minFileSizeBytes,
                        excludePattern = settings.excludePattern
                    )
                } else {
                    scanner.scanSelectedFolders(
                        folders = enabledFolders,
                        minFileSizeBytes = settings.minFileSizeBytes,
                        excludePattern = settings.excludePattern
                    )
                }
                if (retriesOnly) scanned.filter { it.path in retryPaths } else scanned
            }

            BackupRuntimeState.setQueueCount(items.size)
            val triggerTag = when {
                selectedOnly -> " [manual selection]"
                fromContentTrigger -> " [auto-detected new media]"
                else -> ""
            }
            db.writeLog(
                "INFO",
                "Backup started$triggerTag: ${items.size} candidate(s) from $scanLabel (Original Quality)."
            )

            for ((index, item) in items.withIndex()) {
                if (isStopped || BackupRuntimeState.stopRequested.get()) {
                    db.writeLog("INFO", "Backup stopped by user.")
                    break
                }

                val remaining = (items.size - index - 1).coerceAtLeast(0)
                BackupRuntimeState.setQueueCount(remaining)

                if (!selectedOnly && !force && db.isSkipped(item.path)) {
                    skipped += 1
                    BackupRuntimeState.setSession(SessionCounts(uploaded, failed, skipped))
                    continue
                }

                val contentHash = scanner.computeSha256(item).orEmpty()
                if (!force && db.isUploaded(item.path, item.fileName, item.fileSize, contentHash.ifBlank { null })) {
                    skipped += 1
                    BackupRuntimeState.setSession(SessionCounts(uploaded, failed, skipped))
                    continue
                }

                val ownerFolder = enabledFolders.firstOrNull { it.path == item.folderPath }
                val album = albumOverride
                    .ifBlank { ownerFolder?.album?.trim().orEmpty() }
                    .ifBlank { settings.defaultAlbum.trim() }
                val opts = UploadOptions(
                    album = album.ifBlank { null },
                    account = settings.activeAccount.trim().ifBlank { credStore.getActiveAccount()?.email },
                    proxy = settings.proxyUrl.trim().ifBlank { null },
                    threads = settings.uploadThreads,
                    force = force,
                    dateFromFilename = settings.dateFromFilename,
                    pairLivePhotos = settings.pairLivePhotos,
                    excludePattern = settings.excludePattern.trim().ifBlank { null }
                )

                BackupRuntimeState.setStatus("Backing up: ${item.fileName}")
                setForeground(createForegroundInfo("Backing up ${item.fileName} (Original Quality)"))

                val stagedFile = scanner.materializeToTempFile(item)
                val isTempFile = stagedFile != null && stagedFile.absolutePath.startsWith(applicationContext.cacheDir.absolutePath)
                if (stagedFile == null) {
                    failed += 1
                    val attempts = db.getRetryAttempts(item.path) + 1
                    if (attempts >= 3) db.removeRetry(item.path) else db.saveRetry(item.path, attempts)
                    db.writeLog("WARN", "Unreadable file (attempt $attempts/3): ${item.fileName}")
                    BackupRuntimeState.setSession(SessionCounts(uploaded, failed, skipped))
                    continue
                }

                BackupRuntimeState.skipCurrentRequested.set(false)
                val itemStopFlag = AtomicBoolean(false)
                BackupRuntimeState.currentStopFlag = itemStopFlag
                val outcome = try {
                    engine.uploadFileHighestQuality(
                        file = stagedFile,
                        fileSize = item.fileSize,
                        opts = opts,
                        stopFlag = itemStopFlag
                    ) { ratio, uploadedBytes, elapsedSecs ->
                        BackupRuntimeState.setActiveUpload(
                            ActiveUploadInfo(
                                fileName = item.fileName,
                                path = item.path,
                                totalBytes = item.fileSize,
                                uploadedBytes = uploadedBytes,
                                progress = ratio,
                                elapsedSecs = elapsedSecs,
                                folderAlbum = album
                            )
                        )
                    }
                } finally {
                    BackupRuntimeState.currentStopFlag = null
                    if (isTempFile) runCatching { stagedFile.delete() }
                    BackupRuntimeState.setActiveUpload(null)
                }

                val wasSkippedByUser = BackupRuntimeState.skipCurrentRequested.getAndSet(false)
                if (isStopped || BackupRuntimeState.stopRequested.get()) {
                    db.writeLog("INFO", "Backup stopped by user.")
                    break
                }
                if (wasSkippedByUser) {
                    skipped += 1
                    db.writeLog("INFO", "SKIPPED by user: ${item.fileName}")
                    BackupRuntimeState.setSession(SessionCounts(uploaded, failed, skipped))
                    continue
                }

                if (outcome.success) {
                    uploaded += 1
                    val secs = (outcome.durationMs / 1000.0).coerceAtLeast(1.0)
                    val speed = MediaConstants.formatBytes((item.fileSize / secs).toLong())
                    db.saveUpload(
                        path = item.path,
                        mediaKey = outcome.mediaKey,
                        fileName = item.fileName,
                        fileSize = item.fileSize,
                        contentHash = contentHash
                    )
                    if (selectedOnly) {
                        db.unmarkSkipped(item.path)
                    }
                    db.writeLog(
                        "OK",
                        "SUCCESS | ${item.fileName} (${MediaConstants.formatBytes(item.fileSize)} in ${"%.1f".format(secs)}s, $speed/s, Original Quality)"
                    )

                    if (settings.deleteAfterUpload) {
                        val deleted = deleteLocalItem(item.path, item.contentUri)
                        if (deleted) {
                            db.writeLog("INFO", "DELETED | ${item.fileName} (after verified upload)")
                        } else {
                            db.writeLog("WARN", "Could not delete local file after upload: ${item.fileName}")
                        }
                    }
                } else {
                    failed += 1
                    val attempts = db.getRetryAttempts(item.path) + 1
                    if (outcome.timedOut) {
                        db.writeLog("ERROR", "TIMEOUT | ${item.fileName}: ${outcome.error}")
                    }
                    if (attempts >= 3) {
                        db.removeRetry(item.path)
                        db.writeLog("ERROR", "GAVE UP after $attempts attempts: ${item.fileName} (${outcome.error})")
                    } else {
                        db.saveRetry(item.path, attempts)
                        db.writeLog("WARN", "FAILED upload (${outcome.error}) — attempt $attempts/3: ${item.fileName}")
                    }
                }

                BackupRuntimeState.setSession(SessionCounts(uploaded, failed, skipped))
            }

            BackupRuntimeState.setStatus("Done ($uploaded backed up, $skipped skipped, $failed failed)")
            return Result.success()
        } finally {
            BackupRuntimeState.setRunning(false)
            BackupRuntimeState.setActiveUpload(null)
            BackupRuntimeState.setQueueCount(0)
            // Always re-arm real-time MediaStore trigger so future photos & videos auto-backup
            val latest = settingsRepo.load()
            if (latest.autoStartWatch && latest.realtimeContentTrigger && latest.hasBackupSource() && !BackupRuntimeState.stopRequested.get()) {
                scheduleContentUriObserver(applicationContext, latest)
            }
        }
    }

    private fun deleteLocalItem(path: String, contentUri: String): Boolean {
        return runCatching {
            when {
                path.startsWith("content://") -> {
                    DocumentFile.fromSingleUri(applicationContext, Uri.parse(path))?.delete() == true
                }
                File(path).isFile -> File(path).delete()
                contentUri.startsWith("content://") -> {
                    applicationContext.contentResolver.delete(Uri.parse(contentUri), null, null) > 0
                }
                else -> false
            }
        }.getOrDefault(false)
    }

    private fun createForegroundInfo(text: String): ForegroundInfo {
        val notification: Notification = NotificationCompat.Builder(
            applicationContext,
            GoogleUnlimitedApp.CHANNEL_BACKUP
        )
            .setContentTitle("Google Photos Backup")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIF_ID, notification)
        }
    }

    companion object {
        const val WORK_NAME_ONE_TIME = "gu_backup_once"
        const val WORK_NAME_SELECTED = "gu_backup_selected"
        const val WORK_NAME_PERIODIC = "gu_backup_periodic"
        const val WORK_NAME_CONTENT_TRIGGER = "gu_backup_content_trigger"
        const val KEY_FORCE = "force"
        const val KEY_RETRIES_ONLY = "retries_only"
        const val KEY_SELECTED_ONLY = "selected_only"
        const val KEY_ALBUM_OVERRIDE = "album_override"
        const val KEY_FROM_CONTENT_TRIGGER = "from_content_trigger"
        private const val SELECTED_QUEUE_FILE = "selected_upload_queue.json"
        private const val NOTIF_ID = 4201
        private val queueJson = Json { ignoreUnknownKeys = true }

        private fun selectedQueueFile(context: Context): File =
            File(context.applicationContext.filesDir, SELECTED_QUEUE_FILE)

        private fun writeSelectedQueue(context: Context, items: List<LocalMediaItem>) {
            runCatching {
                selectedQueueFile(context).writeText(queueJson.encodeToString(items))
            }
        }

        private fun readAndClearSelectedQueue(context: Context): List<LocalMediaItem> {
            val file = selectedQueueFile(context)
            if (!file.isFile) return emptyList()
            return try {
                val raw = file.readText()
                queueJson.decodeFromString<List<LocalMediaItem>>(raw)
            } catch (_: Exception) {
                emptyList()
            } finally {
                runCatching { file.delete() }
            }
        }

        /**
         * Uploads ONLY the specified photos/videos in Original Quality, even when
         * auto-backup is turned OFF. Stages items to a private JSON file so large
         * multi-select batches (100s+ of files) never hit WorkManager's 10KB Data limit.
         */
        fun enqueueSelectedItems(
            context: Context,
            items: List<LocalMediaItem>,
            albumOverride: String? = null,
            force: Boolean = false,
            allowMetered: Boolean = true
        ) {
            if (items.isEmpty()) return
            writeSelectedQueue(context, items)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED)
                .build()

            val data = workDataOf(
                KEY_SELECTED_ONLY to true,
                KEY_FORCE to force,
                KEY_ALBUM_OVERRIDE to (albumOverride?.trim().orEmpty())
            )

            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setConstraints(constraints)
                .setInputData(data)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_SELECTED,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        /**
         * Single entry point used on app startup, boot completed, app upgrade,
         * setup completion, and settings changes.
         */
        fun ensureBackgroundBackupScheduled(context: Context, settings: AppSettings) {
            val wm = WorkManager.getInstance(context)
            if (!settings.autoStartWatch || !settings.hasBackupSource()) {
                wm.cancelUniqueWork(WORK_NAME_PERIODIC)
                wm.cancelUniqueWork(WORK_NAME_CONTENT_TRIGGER)
                return
            }
            schedulePeriodic(context, settings.sweepIntervalMins, settings.wifiOnly, settings.chargingOnly)
            if (settings.realtimeContentTrigger) {
                scheduleContentUriObserver(context, settings)
            } else {
                wm.cancelUniqueWork(WORK_NAME_CONTENT_TRIGGER)
            }
        }

        /**
         * Arms a WorkManager ContentUri trigger watching MediaStore Images & Videos.
         * Android wakes BackupWorker automatically shortly after any new photo or video
         * is captured or saved — even when the app is closed or swiped away.
         */
        fun scheduleContentUriObserver(context: Context, settings: AppSettings) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresCharging(settings.chargingOnly)
                .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
                .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(10L, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(60L, TimeUnit.SECONDS)
                .build()

            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_FROM_CONTENT_TRIGGER to true))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_CONTENT_TRIGGER,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun enqueueNow(
            context: Context,
            wifiOnly: Boolean,
            chargingOnly: Boolean,
            force: Boolean = false,
            retriesOnly: Boolean = false
        ) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresCharging(chargingOnly)
                .build()

            val request = OneTimeWorkRequestBuilder<BackupWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_FORCE to force, KEY_RETRIES_ONLY to retriesOnly))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_ONE_TIME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun schedulePeriodic(
            context: Context,
            intervalMins: Int,
            wifiOnly: Boolean,
            chargingOnly: Boolean
        ) {
            val wm = WorkManager.getInstance(context)
            if (intervalMins <= 0) {
                wm.cancelUniqueWork(WORK_NAME_PERIODIC)
                return
            }
            val safeMins = intervalMins.coerceAtLeast(15).toLong()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresCharging(chargingOnly)
                .build()

            val req = PeriodicWorkRequestBuilder<BackupWorker>(safeMins, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            wm.enqueueUniquePeriodicWork(
                WORK_NAME_PERIODIC,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        fun skipCurrent() {
            BackupRuntimeState.skipCurrentUpload()
        }

        fun stopAll(context: Context) {
            BackupRuntimeState.stopRequested.set(true)
            BackupRuntimeState.currentStopFlag?.set(true)
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_ONE_TIME)
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_SELECTED)
            BackupRuntimeState.setRunning(false)
            BackupRuntimeState.setActiveUpload(null)
            BackupRuntimeState.setStatus("Stopped")
        }
    }
}
