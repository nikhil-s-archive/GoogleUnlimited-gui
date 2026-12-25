package com.googleunlimited.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.googleunlimited.app.model.DbStats
import com.googleunlimited.app.model.LogRecord
import com.googleunlimited.app.model.RetryRecord
import com.googleunlimited.app.model.UploadRecord

/**
 * SQLite database using the EXACT same schema as GoogleUnlimited desktop `gphotos.db`.
 */
class GPhotosDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        ensureSchema(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) {
            ensureSchema(db)
        }
    }

    private fun ensureSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS uploads (
                path         TEXT PRIMARY KEY,
                media_key    TEXT,
                uploaded_at  TEXT NOT NULL DEFAULT (datetime('now','localtime')),
                file_name    TEXT,
                file_size    INTEGER,
                content_hash TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS retry_queue (
                path         TEXT PRIMARY KEY,
                attempts     INTEGER NOT NULL DEFAULT 0,
                last_attempt TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS logs (
                id        INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp TEXT NOT NULL DEFAULT (datetime('now','localtime')),
                level     TEXT NOT NULL,
                message   TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS skipped_items (
                path       TEXT PRIMARY KEY,
                skipped_at TEXT NOT NULL DEFAULT (datetime('now','localtime'))
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_logs_ts ON logs(timestamp)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_logs_level ON logs(level)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_uploads_file ON uploads(file_name, file_size)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_uploads_hash ON uploads(content_hash)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ensureSchema(db)
    }

    fun isUploaded(
        path: String,
        fileName: String,
        fileSize: Long,
        contentHash: String?
    ): Boolean {
        val db = readableDatabase
        db.rawQuery("SELECT 1 FROM uploads WHERE path = ? LIMIT 1", arrayOf(path)).use { c ->
            if (c.moveToFirst()) return true
        }
        if (!contentHash.isNullOrEmpty()) {
            db.rawQuery(
                "SELECT 1 FROM uploads WHERE content_hash = ? LIMIT 1",
                arrayOf(contentHash)
            ).use { c ->
                if (c.moveToFirst()) return true
            }
        }
        if (fileName.isNotEmpty() && fileSize > 0L) {
            db.rawQuery(
                "SELECT 1 FROM uploads WHERE file_name = ? AND file_size = ? LIMIT 1",
                arrayOf(fileName, fileSize.toString())
            ).use { c ->
                if (c.moveToFirst()) return true
            }
        }
        return false
    }

    fun saveUpload(
        path: String,
        mediaKey: String,
        fileName: String,
        fileSize: Long,
        contentHash: String
    ) {
        val db = writableDatabase
        val now = MediaConstants.formatDbTimestamp(System.currentTimeMillis())
        val cv = ContentValues().apply {
            put("path", path)
            put("media_key", mediaKey)
            put("uploaded_at", now)
            put("file_name", fileName)
            put("file_size", fileSize)
            put("content_hash", contentHash)
        }
        db.insertWithOnConflict("uploads", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("retry_queue", "path = ?", arrayOf(path))
    }

    fun saveRetry(path: String, attempts: Int) {
        val db = writableDatabase
        val now = MediaConstants.formatDbTimestamp(System.currentTimeMillis())
        val cv = ContentValues().apply {
            put("path", path)
            put("attempts", attempts)
            put("last_attempt", now)
        }
        db.insertWithOnConflict("retry_queue", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getRetryAttempts(path: String): Int {
        readableDatabase.rawQuery(
            "SELECT attempts FROM retry_queue WHERE path = ?",
            arrayOf(path)
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun removeRetry(path: String) {
        writableDatabase.delete("retry_queue", "path = ?", arrayOf(path))
    }

    fun listPendingRetries(): List<RetryRecord> {
        val out = mutableListOf<RetryRecord>()
        readableDatabase.rawQuery(
            "SELECT path, attempts, last_attempt FROM retry_queue ORDER BY last_attempt ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += RetryRecord(
                    path = c.getString(0) ?: "",
                    attempts = c.getInt(1).coerceAtLeast(0),
                    lastAttempt = if (c.isNull(2)) null else c.getString(2)
                )
            }
        }
        return out
    }

    fun writeLog(level: String, message: String) {
        val cv = ContentValues().apply {
            put("timestamp", MediaConstants.formatDbTimestamp(System.currentTimeMillis()))
            put("level", level)
            put("message", message)
        }
        writableDatabase.insert("logs", null, cv)
    }

    fun allUploads(): List<UploadRecord> {
        val out = mutableListOf<UploadRecord>()
        readableDatabase.rawQuery(
            """
            SELECT path, COALESCE(media_key, ''), uploaded_at, COALESCE(file_name, ''),
                   COALESCE(file_size, 0), COALESCE(content_hash, '')
            FROM uploads ORDER BY uploaded_at DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                out += UploadRecord(
                    path = c.getString(0) ?: "",
                    mediaKey = c.getString(1) ?: "",
                    uploadedAt = c.getString(2) ?: "",
                    fileName = c.getString(3) ?: "",
                    fileSize = c.getLong(4).coerceAtLeast(0L),
                    contentHash = c.getString(5) ?: ""
                )
            }
        }
        return out
    }

    fun recentLogs(limit: Int = 200, levelFilter: String? = null): List<LogRecord> {
        val out = mutableListOf<LogRecord>()
        val query = if (levelFilter != null) {
            "SELECT id, timestamp, level, message FROM logs WHERE level = ? ORDER BY id DESC LIMIT ?"
        } else {
            "SELECT id, timestamp, level, message FROM logs ORDER BY id DESC LIMIT ?"
        }
        val args = if (levelFilter != null) {
            arrayOf(levelFilter, limit.toString())
        } else {
            arrayOf(limit.toString())
        }
        readableDatabase.rawQuery(query, args).use { c ->
            while (c.moveToNext()) {
                out += LogRecord(
                    id = c.getLong(0),
                    timestamp = c.getString(1) ?: "",
                    level = c.getString(2) ?: "INFO",
                    message = c.getString(3) ?: ""
                )
            }
        }
        return out
    }

    fun stats(): DbStats {
        val db = readableDatabase
        var totalUploads = 0L
        var totalBytes = 0L
        var pendingRetries = 0L
        var logCount = 0L
        db.rawQuery("SELECT COUNT(*), COALESCE(SUM(file_size), 0) FROM uploads", null).use { c ->
            if (c.moveToFirst()) {
                totalUploads = c.getLong(0).coerceAtLeast(0L)
                totalBytes = c.getLong(1).coerceAtLeast(0L)
            }
        }
        db.rawQuery("SELECT COUNT(*) FROM retry_queue", null).use { c ->
            if (c.moveToFirst()) pendingRetries = c.getLong(0).coerceAtLeast(0L)
        }
        db.rawQuery("SELECT COUNT(*) FROM logs", null).use { c ->
            if (c.moveToFirst()) logCount = c.getLong(0).coerceAtLeast(0L)
        }
        return DbStats(
            totalUploads = totalUploads,
            totalBytes = totalBytes,
            pendingRetries = pendingRetries,
            logCount = logCount
        )
    }

    fun isSkipped(path: String): Boolean {
        readableDatabase.rawQuery(
            "SELECT 1 FROM skipped_items WHERE path = ? LIMIT 1",
            arrayOf(path)
        ).use { c ->
            return c.moveToFirst()
        }
    }

    fun markSkipped(path: String) {
        val db = writableDatabase
        val now = MediaConstants.formatDbTimestamp(System.currentTimeMillis())
        val cv = ContentValues().apply {
            put("path", path)
            put("skipped_at", now)
        }
        db.insertWithOnConflict("skipped_items", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("retry_queue", "path = ?", arrayOf(path))
    }

    fun unmarkSkipped(path: String) {
        writableDatabase.delete("skipped_items", "path = ?", arrayOf(path))
    }

    fun allSkipped(): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery("SELECT path FROM skipped_items", null).use { c ->
            while (c.moveToNext()) {
                val p = c.getString(0)
                if (!p.isNullOrEmpty()) out.add(p)
            }
        }
        return out
    }

    fun clearRetryQueue() {
        writableDatabase.delete("retry_queue", null, null)
    }

    fun clearLogs() {
        writableDatabase.delete("logs", null, null)
    }

    companion object {
        const val DB_NAME = "gphotos.db"
        const val DB_VERSION = 2

        @Volatile
        private var instance: GPhotosDatabase? = null

        fun getInstance(context: Context): GPhotosDatabase {
            return instance ?: synchronized(this) {
                instance ?: GPhotosDatabase(context.applicationContext).also { instance = it }
            }
        }
    }
}
