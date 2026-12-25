package com.googleunlimited.app.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.googleunlimited.app.data.CollectionFilter
import com.googleunlimited.app.data.CredentialStore
import com.googleunlimited.app.data.DeviceBucket
import com.googleunlimited.app.data.GPhotosDatabase
import com.googleunlimited.app.data.GalleryBuilder
import com.googleunlimited.app.data.MediaConstants
import com.googleunlimited.app.data.MediaScanner
import com.googleunlimited.app.data.SettingsRepository
import com.googleunlimited.app.engine.BackupRuntimeState
import com.googleunlimited.app.engine.BackupWorker
import com.googleunlimited.app.engine.GotohpEngine
import com.googleunlimited.app.model.AccountInfo
import com.googleunlimited.app.model.ActiveUploadInfo
import com.googleunlimited.app.model.AppSettings
import com.googleunlimited.app.model.DbStats
import com.googleunlimited.app.model.FolderStats
import com.googleunlimited.app.model.GalleryGroup
import com.googleunlimited.app.model.GalleryItem
import com.googleunlimited.app.model.LocalMediaItem
import com.googleunlimited.app.model.LogFilter
import com.googleunlimited.app.model.LogRecord
import com.googleunlimited.app.model.MediaSortOrder
import com.googleunlimited.app.model.MediaStatusFilter
import com.googleunlimited.app.model.RetryRecord
import com.googleunlimited.app.model.SelectedFolder
import com.googleunlimited.app.model.SessionCounts
import com.googleunlimited.app.model.UploadRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MainUiState(
    val settings: AppSettings = AppSettings(),
    val accounts: List<AccountInfo> = emptyList(),
    val stats: DbStats = DbStats(),
    val uploads: List<UploadRecord> = emptyList(),
    val skippedPaths: Set<String> = emptySet(),
    val localFiles: List<LocalMediaItem> = emptyList(),
    val retries: List<RetryRecord> = emptyList(),
    val logs: List<LogRecord> = emptyList(),
    val logFilter: LogFilter = LogFilter.ALL,
    val searchQuery: String = "",
    val activeFilter: CollectionFilter = CollectionFilter.All,
    val statusFilter: MediaStatusFilter = MediaStatusFilter.ALL,
    val sortOrder: MediaSortOrder = MediaSortOrder.NEWEST,
    val selectedPaths: Set<String> = emptySet(),
    val gridColumns: Int = 3,
    val galleryItems: List<GalleryItem> = emptyList(),
    val galleryGroups: List<GalleryGroup> = emptyList(),
    val folderStats: Map<String, FolderStats> = emptyMap(),
    val deviceBuckets: List<DeviceBucket> = emptyList(),
    val isScanningLocal: Boolean = false,
    val isBackupRunning: Boolean = false,
    val backupStatusText: String = "Ready",
    val activeUpload: ActiveUploadInfo? = null,
    val queueCount: Int = 0,
    val sessionCounts: SessionCounts = SessionCounts(),
    val engineAvailable: Boolean = false,
    val engineSummary: String = "",
    val accountMessage: Pair<Boolean, String>? = null,
    val toastMessage: Pair<Boolean, String>? = null,
    val hasMediaPermission: Boolean = false
) {
    val activeAccount: AccountInfo?
        get() = accounts.firstOrNull { it.active } ?: accounts.firstOrNull()

    val isSelectionMode: Boolean
        get() = selectedPaths.isNotEmpty()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = GPhotosDatabase.getInstance(application)
    private val settingsRepo = SettingsRepository(application)
    private val credStore = CredentialStore(application)
    private val scanner = MediaScanner(application)
    private val engine = GotohpEngine(application, credStore)

    private val _state = MutableStateFlow(
        MainUiState(
            settings = settingsRepo.load(),
            engineAvailable = engine.isAvailable(),
            engineSummary = engine.engineSummary()
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        observeBackupState()
        refreshAll()
        startPeriodicDbRefresh()
    }

    private fun observeBackupState() {
        viewModelScope.launch {
            BackupRuntimeState.running.collect { running ->
                _state.update { it.copy(isBackupRunning = running) }
                if (!running) refreshDbData()
            }
        }
        viewModelScope.launch {
            BackupRuntimeState.statusText.collect { text ->
                _state.update { it.copy(backupStatusText = text) }
            }
        }
        viewModelScope.launch {
            BackupRuntimeState.activeUpload.collect { info ->
                _state.update { it.copy(activeUpload = info) }
            }
        }
        viewModelScope.launch {
            BackupRuntimeState.queueCount.collect { count ->
                _state.update { it.copy(queueCount = count) }
            }
        }
        viewModelScope.launch {
            BackupRuntimeState.session.collect { counts ->
                _state.update { it.copy(sessionCounts = counts) }
            }
        }
    }

    private fun startPeriodicDbRefresh() {
        viewModelScope.launch {
            while (true) {
                delay(5000L)
                if (_state.value.isBackupRunning) {
                    refreshDbData()
                }
            }
        }
    }

    fun onPermissionStatusChanged(granted: Boolean) {
        _state.update { it.copy(hasMediaPermission = granted) }
        if (granted) {
            BackupWorker.ensureBackgroundBackupScheduled(getApplication(), _state.value.settings)
            scanLocalMedia()
            discoverBuckets()
        }
    }

    fun refreshAll() {
        refreshDbData()
        refreshAccounts()
        scanLocalMedia()
        if (_state.value.hasMediaPermission) {
            discoverBuckets()
        }
    }

    fun refreshDbData() {
        viewModelScope.launch(Dispatchers.IO) {
            val filter = _state.value.logFilter.dbParam
            val stats = runCatching { db.stats() }.getOrDefault(DbStats())
            val uploads = runCatching { db.allUploads() }.getOrDefault(emptyList())
            val skippedPaths = runCatching { db.allSkipped() }.getOrDefault(emptySet())
            val retries = runCatching { db.listPendingRetries() }.getOrDefault(emptyList())
            val logs = runCatching { db.recentLogs(200, filter) }.getOrDefault(emptyList())
            _state.update { prev ->
                val items = GalleryBuilder.buildItems(
                    uploads,
                    prev.localFiles,
                    prev.activeFilter,
                    prev.searchQuery,
                    prev.statusFilter,
                    prev.sortOrder,
                    skippedPaths
                )
                prev.copy(
                    stats = stats,
                    uploads = uploads,
                    skippedPaths = skippedPaths,
                    retries = retries,
                    logs = logs,
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
                )
            }
        }
    }

    fun refreshAccounts() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = engine.listAccounts()
            _state.update {
                it.copy(
                    accounts = list,
                    engineAvailable = engine.isAvailable(),
                    engineSummary = engine.engineSummary()
                )
            }
        }
    }

    fun scanLocalMedia() {
        if (_state.value.isScanningLocal) return
        val settings = _state.value.settings
        val shouldBrowseAll = settings.backupAllMedia || settings.selectedFolders.isEmpty()
        _state.update { it.copy(isScanningLocal = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val local = if (shouldBrowseAll) {
                scanner.scanAllDeviceMedia(
                    minFileSizeBytes = settings.minFileSizeBytes,
                    excludePattern = settings.excludePattern
                )
            } else {
                scanner.scanSelectedFolders(
                    folders = settings.selectedFolders,
                    minFileSizeBytes = settings.minFileSizeBytes,
                    excludePattern = settings.excludePattern
                )
            }
            val statsMap = local.groupBy { it.folderPath }.mapValues { (_, folderItems) ->
                FolderStats(
                    count = folderItems.size,
                    totalBytes = folderItems.fold(0L) { acc, item -> acc + item.fileSize }
                )
            }
            _state.update { prev ->
                val items = GalleryBuilder.buildItems(
                    prev.uploads,
                    local,
                    prev.activeFilter,
                    prev.searchQuery,
                    prev.statusFilter,
                    prev.sortOrder,
                    prev.skippedPaths
                )
                prev.copy(
                    isScanningLocal = false,
                    localFiles = local,
                    folderStats = statsMap,
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
                )
            }
        }
    }

    fun discoverBuckets() {
        val minSize = _state.value.settings.minFileSizeBytes
        viewModelScope.launch(Dispatchers.IO) {
            val buckets = scanner.discoverDeviceBuckets(minSize)
            _state.update { it.copy(deviceBuckets = buckets) }
        }
    }

    fun itemsForFilter(filter: CollectionFilter, query: String = ""): List<GalleryItem> {
        val s = _state.value
        return GalleryBuilder.buildItems(s.uploads, s.localFiles, filter, query, s.statusFilter, s.sortOrder, s.skippedPaths)
    }

    fun groupsForFilter(filter: CollectionFilter, query: String = ""): List<GalleryGroup> {
        val s = _state.value
        return GalleryBuilder.groupByDate(itemsForFilter(filter, query), s.sortOrder)
    }

    fun setSearchQuery(query: String) {
        _state.update { prev ->
            val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, prev.activeFilter, query, prev.statusFilter, prev.sortOrder, prev.skippedPaths)
            prev.copy(
                searchQuery = query,
                galleryItems = items,
                galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
            )
        }
    }

    fun setActiveFilter(filter: CollectionFilter) {
        _state.update { prev ->
            val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, filter, prev.searchQuery, prev.statusFilter, prev.sortOrder, prev.skippedPaths)
            prev.copy(
                activeFilter = filter,
                galleryItems = items,
                galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
            )
        }
    }

    fun setStatusFilter(statusFilter: MediaStatusFilter) {
        _state.update { prev ->
            val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, prev.activeFilter, prev.searchQuery, statusFilter, prev.sortOrder, prev.skippedPaths)
            prev.copy(
                statusFilter = statusFilter,
                galleryItems = items,
                galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
            )
        }
    }

    fun setSortOrder(sortOrder: MediaSortOrder) {
        _state.update { prev ->
            val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, prev.activeFilter, prev.searchQuery, prev.statusFilter, sortOrder, prev.skippedPaths)
            prev.copy(
                sortOrder = sortOrder,
                galleryItems = items,
                galleryGroups = GalleryBuilder.groupByDate(items, sortOrder)
            )
        }
    }

    fun toggleItemSelection(path: String) {
        _state.update { prev ->
            val next = if (path in prev.selectedPaths) prev.selectedPaths - path else prev.selectedPaths + path
            prev.copy(selectedPaths = next)
        }
    }

    fun toggleGroupSelection(items: List<GalleryItem>) {
        val groupPaths = items.map { it.path }.toSet()
        _state.update { prev ->
            val allSelected = groupPaths.isNotEmpty() && groupPaths.all { it in prev.selectedPaths }
            val next = if (allSelected) prev.selectedPaths - groupPaths else prev.selectedPaths + groupPaths
            prev.copy(selectedPaths = next)
        }
    }

    fun selectAllItems(items: List<GalleryItem>) {
        _state.update { it.copy(selectedPaths = items.map { item -> item.path }.toSet()) }
    }

    fun selectNotBackedUp(items: List<GalleryItem>) {
        val unbacked = items.filter { !it.uploaded && !it.skipped }.map { it.path }.toSet()
        if (unbacked.isEmpty()) {
            showToast("All items here are already backed up or skipped!")
            return
        }
        _state.update { it.copy(selectedPaths = unbacked) }
    }

    fun skipSelectedItems() {
        val paths = _state.value.selectedPaths.toList()
        if (paths.isEmpty()) return
        clearSelection()
        viewModelScope.launch(Dispatchers.IO) {
            for (p in paths) {
                runCatching { db.markSkipped(p) }
            }
            val nextSkipped = runCatching { db.allSkipped() }.getOrDefault(_state.value.skippedPaths + paths)
            val retries = runCatching { db.listPendingRetries() }.getOrDefault(_state.value.retries)
            _state.update { prev ->
                val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, prev.activeFilter, prev.searchQuery, prev.statusFilter, prev.sortOrder, nextSkipped)
                prev.copy(
                    skippedPaths = nextSkipped,
                    retries = retries,
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
                )
            }
            withContext(Dispatchers.Main) {
                showToast("Skipped ${paths.size} item(s) from auto-backup")
            }
        }
    }

    fun unskipSelectedItems() {
        val paths = _state.value.selectedPaths.toList()
        if (paths.isEmpty()) return
        clearSelection()
        viewModelScope.launch(Dispatchers.IO) {
            for (p in paths) {
                runCatching { db.unmarkSkipped(p) }
            }
            val nextSkipped = runCatching { db.allSkipped() }.getOrDefault(_state.value.skippedPaths - paths.toSet())
            _state.update { prev ->
                val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, prev.activeFilter, prev.searchQuery, prev.statusFilter, prev.sortOrder, nextSkipped)
                prev.copy(
                    skippedPaths = nextSkipped,
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
                )
            }
            withContext(Dispatchers.Main) {
                showToast("Restored ${paths.size} item(s) to auto-backup")
            }
        }
    }

    fun toggleSkipItem(path: String) {
        val currentlySkipped = path in _state.value.skippedPaths
        viewModelScope.launch(Dispatchers.IO) {
            if (currentlySkipped) {
                runCatching { db.unmarkSkipped(path) }
            } else {
                runCatching { db.markSkipped(path) }
            }
            val nextSkipped = runCatching { db.allSkipped() }.getOrDefault(
                if (currentlySkipped) _state.value.skippedPaths - path else _state.value.skippedPaths + path
            )
            val retries = runCatching { db.listPendingRetries() }.getOrDefault(_state.value.retries)
            _state.update { prev ->
                val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, prev.activeFilter, prev.searchQuery, prev.statusFilter, prev.sortOrder, nextSkipped)
                prev.copy(
                    skippedPaths = nextSkipped,
                    retries = retries,
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items, prev.sortOrder)
                )
            }
            withContext(Dispatchers.Main) {
                showToast(
                    if (currentlySkipped) "Included in auto-backup" else "Skipped from auto-backup"
                )
            }
        }
    }

    fun skipCurrentUpload() {
        BackupWorker.skipCurrent()
        showToast("Skipping current upload...")
    }

    fun clearSelection() {
        _state.update { it.copy(selectedPaths = emptySet()) }
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        val updated = _state.value.settings.copy(autoStartWatch = enabled)
        updateSettings(updated)
        showToast(if (enabled) "Auto-backup turned ON" else "Auto-backup turned OFF (manual upload mode)")
    }

    fun uploadSelectedItems(
        sourceItems: List<GalleryItem>,
        albumOverride: String? = null,
        force: Boolean = false
    ) {
        val chosenPaths = _state.value.selectedPaths
        val toUpload = sourceItems.filter { it.path in chosenPaths }
        if (toUpload.isEmpty()) {
            showToast("Select at least one photo or video", isError = true)
            return
        }
        val localItems = toUpload.map { item ->
            LocalMediaItem(
                path = item.path,
                contentUri = item.contentUri,
                fileName = item.fileName,
                fileSize = item.fileSize,
                modifiedAt = item.dateTime,
                folderPath = item.folderPath,
                folderName = item.folderName,
                mimeType = item.mimeType,
                durationMs = item.durationMs
            )
        }
        BackupWorker.enqueueSelectedItems(
            context = getApplication(),
            items = localItems,
            albumOverride = albumOverride,
            force = force,
            allowMetered = true
        )
        clearSelection()
        val albumNote = albumOverride?.trim()?.takeIf { it.isNotEmpty() }?.let { " to \"$it\"" }.orEmpty()
        showToast("Uploading ${localItems.size} selected item(s)$albumNote (Original Quality)")
    }

    fun uploadSingleItem(item: GalleryItem, albumOverride: String? = null, force: Boolean = false) {
        val localItem = LocalMediaItem(
            path = item.path,
            contentUri = item.contentUri,
            fileName = item.fileName,
            fileSize = item.fileSize,
            modifiedAt = item.dateTime,
            folderPath = item.folderPath,
            folderName = item.folderName,
            mimeType = item.mimeType,
            durationMs = item.durationMs
        )
        BackupWorker.enqueueSelectedItems(
            context = getApplication(),
            items = listOf(localItem),
            albumOverride = albumOverride,
            force = force,
            allowMetered = true
        )
        val albumNote = albumOverride?.trim()?.takeIf { it.isNotEmpty() }?.let { " to \"$it\"" }.orEmpty()
        showToast("Uploading ${item.fileName}$albumNote (Original Quality)")
    }

    /**
     * Resolves URIs picked from Android's native multi-media Photo Picker
     * (`PickMultipleVisualMedia`) and uploads ONLY those exact files immediately.
     */
    fun uploadPickedUris(uris: List<Uri>, albumOverride: String? = null) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            val resolved = uris.mapNotNull { uri ->
                var name = ""
                var size = 0L
                val mime = resolver.getType(uri).orEmpty()
                runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                            if (nameIdx >= 0) name = c.getString(nameIdx).orEmpty()
                            if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
                        }
                    }
                }
                if (name.isBlank()) {
                    val ext = if (mime.startsWith("video/")) "mp4" else "jpg"
                    name = "picked_${System.currentTimeMillis()}.$ext"
                }
                LocalMediaItem(
                    path = uri.toString(),
                    contentUri = uri.toString(),
                    fileName = name,
                    fileSize = size.coerceAtLeast(1L),
                    modifiedAt = MediaConstants.formatDbTimestamp(System.currentTimeMillis()),
                    folderPath = "Picked",
                    folderName = "Picked",
                    mimeType = mime
                )
            }
            withContext(Dispatchers.Main) {
                if (resolved.isNotEmpty()) {
                    BackupWorker.enqueueSelectedItems(
                        context = getApplication(),
                        items = resolved,
                        albumOverride = albumOverride,
                        force = false,
                        allowMetered = true
                    )
                    showToast("Uploading ${resolved.size} picked item(s) (Original Quality)")
                } else {
                    showToast("Could not read selected media", isError = true)
                }
            }
        }
    }

    fun setGridColumns(columns: Int) {
        _state.update { it.copy(gridColumns = columns.coerceIn(2, 6)) }
    }

    fun setLogFilter(filter: LogFilter) {
        _state.update { it.copy(logFilter = filter) }
        refreshDbData()
    }

    fun addFolderFromBucket(bucket: DeviceBucket) {
        val current = _state.value.settings
        val folder = SelectedFolder(
            path = bucket.path,
            displayName = bucket.displayName,
            enabled = true,
            isSafUri = false
        )
        val updated = settingsRepo.addFolder(current, folder)
        if (updated != null) {
            _state.update { it.copy(settings = updated) }
            showToast("Added ${bucket.displayName}")
            scanLocalMedia()
        } else {
            showToast("Folder is already selected", isError = true)
        }
    }

    fun addFolderFromSafUri(uri: Uri, displayName: String) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags)
        }.onFailure {
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val current = _state.value.settings
        val folder = SelectedFolder(
            path = uri.toString(),
            displayName = displayName.ifBlank { "Selected Folder" },
            enabled = true,
            isSafUri = true
        )
        val updated = settingsRepo.addFolder(current, folder)
        if (updated != null) {
            _state.update { it.copy(settings = updated) }
            showToast("Added ${folder.displayName}")
            scanLocalMedia()
        } else {
            showToast("Folder is already selected", isError = true)
        }
    }

    fun toggleFolderEnabled(path: String) {
        val current = _state.value.settings
        val updated = current.copy(
            selectedFolders = current.selectedFolders.map {
                if (it.path == path) it.copy(enabled = !it.enabled) else it
            }
        )
        updateSettings(updated)
    }

    fun updateFolderAlbum(path: String, album: String) {
        val current = _state.value.settings
        val updated = current.copy(
            selectedFolders = current.selectedFolders.map {
                if (it.path == path) it.copy(album = album) else it
            }
        )
        updateSettings(updated)
    }

    fun removeFolder(path: String) {
        val updated = settingsRepo.removeFolder(_state.value.settings, path)
        _state.update { it.copy(settings = updated) }
        showToast("Removed folder")
        scanLocalMedia()
    }

    fun updateSettings(newSettings: AppSettings) {
        settingsRepo.save(newSettings)
        _state.update { it.copy(settings = newSettings) }
        BackupWorker.ensureBackgroundBackupScheduled(getApplication(), newSettings)
        scanLocalMedia()
    }

    fun completeSetup() {
        val updated = _state.value.settings.copy(setupCompleted = true)
        updateSettings(updated)
        if (updated.autoStartWatch && updated.hasBackupSource()) {
            startBackupNow(force = false)
        }
    }

    fun toggleBackup() {
        if (_state.value.isBackupRunning) {
            BackupWorker.stopAll(getApplication())
            showToast("Backup stopped")
        } else {
            startBackupNow(force = false)
        }
    }

    fun startBackupNow(force: Boolean = false, retriesOnly: Boolean = false) {
        val s = _state.value.settings
        if (!s.hasBackupSource()) {
            showToast("Enable All Media or select at least one folder first", isError = true)
            return
        }
        BackupWorker.enqueueNow(
            context = getApplication(),
            wifiOnly = s.wifiOnly,
            chargingOnly = s.chargingOnly,
            force = force,
            retriesOnly = retriesOnly
        )
        showToast(
            when {
                retriesOnly -> "Retrying pending uploads (Original Quality)"
                force -> "Force re-scan queued (Original Quality)"
                s.backupAllMedia -> "Backing up all photos & videos (Original Quality)"
                else -> "Backup started (Original Quality)"
            }
        )
    }

    fun clearRetryQueue() {
        viewModelScope.launch(Dispatchers.IO) {
            db.clearRetryQueue()
            refreshDbData()
        }
        showToast("Cleared retry queue")
    }

    fun clearLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            db.clearLogs()
            refreshDbData()
        }
        showToast("Cleared activity logs")
    }

    fun connectWithOAuthToken(token: String, emailHint: String = "", onSuccess: () -> Unit = {}) {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) {
            _state.update { it.copy(accountMessage = false to "OAuth token cannot be empty") }
            showToast("OAuth token cannot be empty", isError = true)
            return
        }

        // Fast path: save locally into EncryptedSharedPreferences immediately (<10ms)
        // and navigate away from the login screen right away with zero blocking.
        val tempEmail = emailHint.trim().ifBlank { "google-account" }
        val localAcc = engine.saveAccountLocally(cleanToken, tempEmail)
        val localAccounts = credStore.listAccounts()
        val updatedSettings = _state.value.settings.copy(activeAccount = localAcc.email).also(settingsRepo::save)
        _state.update {
            it.copy(
                accounts = localAccounts,
                settings = updatedSettings,
                accountMessage = true to "Signed in! Syncing account in background..."
            )
        }
        showToast("Signed in!")
        onSuccess()

        // Background registration with libgotohp.so (strict 12s timeout, never blocks UI).
        viewModelScope.launch(Dispatchers.IO) {
            val result = engine.registerTokenWithEngine(cleanToken, tempEmail)
            val refreshedList = credStore.listAccounts()
            val finalActive = refreshedList.firstOrNull { it.active }?.email.orEmpty()
            val finalSettings = if (finalActive.isNotBlank() && finalActive != _state.value.settings.activeAccount) {
                _state.value.settings.copy(activeAccount = finalActive).also(settingsRepo::save)
            } else {
                _state.value.settings
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { msg ->
                    _state.update {
                        it.copy(
                            accounts = refreshedList,
                            settings = finalSettings,
                            accountMessage = true to msg
                        )
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            accounts = refreshedList,
                            accountMessage = false to (err.message ?: "Saved token locally; engine sync pending")
                        )
                    }
                }
            }
        }
    }

    fun setActiveAccount(email: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = engine.setActiveAccount(email)
            withContext(Dispatchers.Main) {
                res.onSuccess {
                    val updated = _state.value.settings.copy(activeAccount = email)
                    settingsRepo.save(updated)
                    _state.update { it.copy(settings = updated) }
                    refreshAccounts()
                    showToast("Active: $email")
                }.onFailure { err ->
                    showToast(err.message ?: "Could not switch account", isError = true)
                }
            }
        }
    }

    fun removeAccount(email: String) {
        viewModelScope.launch(Dispatchers.IO) {
            engine.removeAccount(email)
            withContext(Dispatchers.Main) {
                refreshAccounts()
                showToast("Removed $email")
            }
        }
    }

    fun clearAccountMessage() {
        _state.update { it.copy(accountMessage = null) }
    }

    fun showToast(message: String, isError: Boolean = false) {
        _state.update { it.copy(toastMessage = isError to message) }
    }

    fun consumeToast() {
        _state.update { it.copy(toastMessage = null) }
    }
}
