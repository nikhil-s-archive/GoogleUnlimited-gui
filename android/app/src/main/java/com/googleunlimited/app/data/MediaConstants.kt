package com.googleunlimited.app.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Exact 41 supported media extensions matching GoogleUnlimited desktop & scripts.
 */
object MediaConstants {
    val SUPPORTED_EXTENSIONS: Set<String> = linkedSetOf(
        // Standard photos & images (14)
        "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "tiff", "tif", "svg", "ico",
        "jfif", "avif",
        // Camera RAW formats (11)
        "dng", "raw", "cr2", "cr3", "nef", "arw", "orf", "rw2", "pef", "srw", "raf",
        // Videos (16)
        "mp4", "mov", "mkv", "avi", "m4v", "3gp", "3g2", "wmv", "webm", "mpg", "mpeg", "mts", "m2ts",
        "ts", "flv", "vob"
    )

    val EXCLUDED_EXTENSIONS: Set<String> = setOf(
        "db", "db-wal", "db-shm", "config", "tmp", "crdownload", "part", "bak", "log"
    )

    val VIDEO_EXTENSIONS: Set<String> = setOf(
        "mp4", "mov", "mkv", "avi", "m4v", "3gp", "3g2", "wmv", "webm", "mpg", "mpeg", "mts", "m2ts",
        "ts", "flv", "vob"
    )

    val RAW_EXTENSIONS: Set<String> = setOf(
        "dng", "raw", "cr2", "cr3", "nef", "arw", "orf", "rw2", "pef", "srw", "raf"
    )

    fun extensionOf(pathOrName: String): String {
        val clean = pathOrName.substringBefore('?').substringAfterLast('/').substringAfterLast('\\')
        val dot = clean.lastIndexOf('.')
        return if (dot in 0 until clean.lastIndex) clean.substring(dot + 1).lowercase(Locale.ROOT) else ""
    }

    fun isSupportedMediaName(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.ROOT)
        if (EXCLUDED_EXTENSIONS.any { lower.endsWith(".$it") }) return false
        val ext = extensionOf(lower)
        return ext.isNotEmpty() && ext in SUPPORTED_EXTENSIONS
    }

    fun isVideo(pathOrName: String): Boolean = extensionOf(pathOrName) in VIDEO_EXTENSIONS

    fun isRaw(pathOrName: String): Boolean = extensionOf(pathOrName) in RAW_EXTENSIONS

    fun isGif(pathOrName: String): Boolean = extensionOf(pathOrName) == "gif"

    fun isScreenshot(pathOrName: String): Boolean {
        val lower = pathOrName.lowercase(Locale.ROOT)
        return lower.contains("screenshot") || lower.contains("screen_shot") || lower.contains("screen shot")
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        val b = bytes.toDouble()
        return when {
            b >= gb -> String.format(Locale.US, "%.2f GB", b / gb)
            b >= mb -> String.format(Locale.US, "%.2f MB", b / mb)
            b >= kb -> String.format(Locale.US, "%.1f KB", b / kb)
            else -> "$bytes B"
        }
    }

    fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return ""
        val totalSecs = durationMs / 1000L
        val h = totalSecs / 3600L
        val m = (totalSecs % 3600L) / 60L
        val s = totalSecs % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun formatDbTimestamp(epochMillis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return fmt.format(Date(epochMillis))
    }

    fun formatGooglePhotosDate(dateKey: String): String {
        if (dateKey.isBlank() || dateKey == "Unknown") return "Unknown date"
        val parsed = runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateKey)
        }.getOrNull() ?: return dateKey

        val today = Calendar.getInstance()
        val target = Calendar.getInstance().apply { time = parsed }

        if (today.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
            today.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
        ) {
            return "Today"
        }

        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
            yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
        ) {
            return "Yesterday"
        }

        return if (today.get(Calendar.YEAR) == target.get(Calendar.YEAR)) {
            SimpleDateFormat("EEE, MMM d", Locale.US).format(parsed)
        } else {
            SimpleDateFormat("EEE, MMM d, yyyy", Locale.US).format(parsed)
        }
    }

    fun shortFolderName(path: String): String {
        val trimmed = path.trimEnd('/', '\\')
        if (trimmed.isEmpty()) return path
        val decoded = trimmed.substringAfterLast("%3A").substringAfterLast('/')
        return decoded.ifBlank { trimmed }
    }
}
