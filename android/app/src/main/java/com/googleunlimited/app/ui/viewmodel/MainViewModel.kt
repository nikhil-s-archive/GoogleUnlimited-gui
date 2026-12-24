package com.googleunlimited.app.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.googleunlimited.app.data.CollectionFilter
import com.googleunlimited.app.data.CredentialStore
import com.googleunlimited.app.data.DeviceBucket
import com.googleunlimited.app.data.GPhotosDatabase
import com.googleunlimited.app.data.GalleryBuilder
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
    val localFiles: List<LocalMediaItem> = emptyList(),
    val retries: List<RetryRecord> = emptyList(),
    val logs: List<LogRecord> = emptyList(),
    val logFilter: LogFilter = LogFilter.ALL,
    val searchQuery: String = "",
    val activeFilter: CollectionFilter = CollectionFilter.All,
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
            val retries = runCatching { db.listPendingRetries() }.getOrDefault(emptyList())
            val logs = runCatching { db.recentLogs(200, filter) }.getOrDefault(emptyList())
            _state.update { prev ->
                val items = GalleryBuilder.buildItems(uploads, prev.localFiles, prev.activeFilter, prev.searchQuery)
                prev.copy(
                    stats = stats,
                    uploads = uploads,
                    retries = retries,
                    logs = logs,
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items)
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
        if (!settings.hasBackupSource()) {
            _state.update { prev ->
                val items = GalleryBuilder.buildItems(prev.uploads, emptyList(), prev.activeFilter, prev.searchQuery)
                prev.copy(
                    localFiles = emptyList(),
                    folderStats = emptyMap(),
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items)
                )
            }
            return
        }
        _state.update { it.copy(isScanningLocal = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val local = if (settings.backupAllMedia) {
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
                val items = GalleryBuilder.buildItems(prev.uploads, local, prev.activeFilter, prev.searchQuery)
                prev.copy(
                    isScanningLocal = false,
                    localFiles = local,
                    folderStats = statsMap,
                    galleryItems = items,
                    galleryGroups = GalleryBuilder.groupByDate(items)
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
        return GalleryBuilder.buildItems(s.uploads, s.localFiles, filter, query)
    }

    fun groupsForFilter(filter: CollectionFilter, query: String = ""): List<GalleryGroup> {
        return GalleryBuilder.groupByDate(itemsForFilter(filter, query))
    }

    fun setSearchQuery(query: String) {
        _state.update { prev ->
            val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, prev.activeFilter, query)
            prev.copy(
                searchQuery = query,
                galleryItems = items,
                galleryGroups = GalleryBuilder.groupByDate(items)
            )
        }
    }

    fun setActiveFilter(filter: CollectionFilter) {
        _state.update { prev ->
            val items = GalleryBuilder.buildItems(prev.uploads, prev.localFiles, filter, prev.searchQuery)
            prev.copy(
                activeFilter = filter,
                galleryItems = items,
                galleryGroups = GalleryBuilder.groupByDate(items)
            )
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
