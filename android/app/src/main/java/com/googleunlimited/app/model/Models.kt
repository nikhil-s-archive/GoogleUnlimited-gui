package com.googleunlimited.app.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SelectedFolder(
    val path: String,
    val displayName: String,
    val enabled: Boolean = true,
    val album: String = "",
    val isSafUri: Boolean = false
)

@Serializable
data class AppSettings(
    @SerialName("selected_folders")
    val selectedFolders: List<SelectedFolder> = emptyList(),
    @SerialName("min_file_size_bytes")
    val minFileSizeBytes: Long = 10L * 1024L,
    @SerialName("sweep_interval_mins")
    val sweepIntervalMins: Int = 15,
    @SerialName("default_album")
    val defaultAlbum: String = "",
    @SerialName("date_from_filename")
    val dateFromFilename: Boolean = false,
    @SerialName("delete_after_upload")
    val deleteAfterUpload: Boolean = false,
    @SerialName("proxy_url")
    val proxyUrl: String = "",
    @SerialName("upload_threads")
    val uploadThreads: Int = 3,
    @SerialName("pair_live_photos")
    val pairLivePhotos: Boolean = false,
    @SerialName("exclude_pattern")
    val excludePattern: String = "",
    @SerialName("active_account")
    val activeAccount: String = "",
    @SerialName("auto_start_watch")
    val autoStartWatch: Boolean = true,
    @SerialName("backup_all_media")
    val backupAllMedia: Boolean = true,
    @SerialName("realtime_content_trigger")
    val realtimeContentTrigger: Boolean = true,
    @SerialName("wifi_only")
    val wifiOnly: Boolean = true,
    @SerialName("charging_only")
    val chargingOnly: Boolean = false,
    @SerialName("setup_completed")
    val setupCompleted: Boolean = false
) {
    fun enabledFolders(): List<SelectedFolder> = selectedFolders.filter { it.enabled }

    fun hasBackupSource(): Boolean = backupAllMedia || enabledFolders().isNotEmpty()
}

@Serializable
data class AccountInfo(
    val email: String,
    val active: Boolean = false,
    val source: String = "in-app",
    val addedAt: Long = System.currentTimeMillis()
)

data class UploadRecord(
    val path: String,
    val mediaKey: String,
    val uploadedAt: String,
    val fileName: String,
    val fileSize: Long,
    val contentHash: String
)

data class RetryRecord(
    val path: String,
    val attempts: Int,
    val lastAttempt: String?
)

data class LogRecord(
    val id: Long,
    val timestamp: String,
    val level: String,
    val message: String
)

data class DbStats(
    val totalUploads: Long = 0L,
    val totalBytes: Long = 0L,
    val pendingRetries: Long = 0L,
    val logCount: Long = 0L
)

@Serializable
data class LocalMediaItem(
    val path: String,
    val contentUri: String,
    val fileName: String,
    val fileSize: Long,
    val modifiedAt: String,
    val folderPath: String,
    val folderName: String,
    val mimeType: String = "",
    val durationMs: Long = 0L
)

enum class MediaStatusFilter(val label: String) {
    ALL("All"),
    NOT_BACKED_UP("Not backed up"),
    BACKED_UP("Backed up"),
    SKIPPED("Skipped"),
    PHOTOS_ONLY("Photos"),
    VIDEOS_ONLY("Videos")
}

enum class MediaSortOrder(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    LARGEST("Largest")
}

data class GalleryItem(
    val path: String,
    val contentUri: String,
    val fileName: String,
    val fileSize: Long,
    val dateTime: String,
    val uploaded: Boolean,
    val skipped: Boolean = false,
    val mediaKey: String,
    val contentHash: String,
    val folderPath: String = "",
    val folderName: String = "",
    val mimeType: String = "",
    val durationMs: Long = 0L
)

data class GalleryGroup(
    val dateKey: String,
    val heading: String,
    val items: List<GalleryItem>
)

data class ActiveUploadInfo(
    val fileName: String,
    val path: String,
    val totalBytes: Long,
    val uploadedBytes: Long,
    val progress: Float,
    val elapsedSecs: Float,
    val folderAlbum: String = ""
)

data class UploadOptions(
    val album: String? = null,
    val account: String? = null,
    val proxy: String? = null,
    val threads: Int = 3,
    val force: Boolean = false,
    val dateFromFilename: Boolean = false,
    val pairLivePhotos: Boolean = false,
    val excludePattern: String? = null
)

data class UploadOutcome(
    val success: Boolean,
    val mediaKey: String = "",
    val error: String = "",
    val durationMs: Long = 0L,
    val timedOut: Boolean = false
)

enum class LogFilter(val label: String, val dbParam: String?) {
    ALL("All", null),
    OK("OK", "OK"),
    INFO("Info", "INFO"),
    WARN("Warn", "WARN"),
    ERROR("Error", "ERROR")
}

data class SessionCounts(
    val uploaded: Long = 0L,
    val failed: Long = 0L,
    val skipped: Long = 0L
)

data class FolderStats(
    val count: Int = 0,
    val totalBytes: Long = 0L
)
