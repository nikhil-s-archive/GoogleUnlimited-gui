import Foundation
import SQLite3

private let SQLITE_TRANSIENT = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

/// SQLite database using the EXACT same schema as GoogleUnlimited desktop & Android `gphotos.db`.
final class GPhotosDatabase {
    static let shared = GPhotosDatabase()

    private var db: OpaquePointer?
    private let queue = DispatchQueue(label: "com.googleunlimited.app.sqlite", qos: .utility)

    var databaseURL: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return docs.appendingPathComponent("gphotos.db")
    }

    private init() {
        open()
    }

    deinit {
        if let db { sqlite3_close(db) }
    }

    private func open() {
        queue.sync {
            let path = databaseURL.path
            if sqlite3_open_v2(path, &db, SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX, nil) != SQLITE_OK {
                return
            }
            sqlite3_busy_timeout(db, 5000)
            let schema = """
            PRAGMA journal_mode=WAL;
            PRAGMA synchronous=NORMAL;
            CREATE TABLE IF NOT EXISTS uploads (
                path         TEXT PRIMARY KEY,
                media_key    TEXT,
                uploaded_at  TEXT NOT NULL DEFAULT (datetime('now','localtime')),
                file_name    TEXT,
                file_size    INTEGER,
                content_hash TEXT
            );
            CREATE TABLE IF NOT EXISTS retry_queue (
                path         TEXT PRIMARY KEY,
                attempts     INTEGER NOT NULL DEFAULT 0,
                last_attempt TEXT
            );
            CREATE TABLE IF NOT EXISTS logs (
                id        INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp TEXT NOT NULL DEFAULT (datetime('now','localtime')),
                level     TEXT NOT NULL,
                message   TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS skipped_items (
                path       TEXT PRIMARY KEY,
                skipped_at TEXT NOT NULL DEFAULT (datetime('now','localtime'))
            );
            CREATE INDEX IF NOT EXISTS idx_logs_ts      ON logs(timestamp);
            CREATE INDEX IF NOT EXISTS idx_logs_level   ON logs(level);
            CREATE INDEX IF NOT EXISTS idx_uploads_file ON uploads(file_name, file_size);
            CREATE INDEX IF NOT EXISTS idx_uploads_hash ON uploads(content_hash);
            """
            sqlite3_exec(db, schema, nil, nil, nil)
        }
    }

    private func bindText(_ stmt: OpaquePointer?, index: Int32, value: String) {
        sqlite3_bind_text(stmt, index, value, -1, SQLITE_TRANSIENT)
    }

    private func colText(_ stmt: OpaquePointer?, index: Int32) -> String {
        guard let cStr = sqlite3_column_text(stmt, index) else { return "" }
        return String(cString: cStr)
    }

    func isUploaded(path: String, fileName: String, fileSize: Int64, contentHash: String?) -> Bool {
        queue.sync {
            guard let db else { return false }
            if exists(db: db, sql: "SELECT 1 FROM uploads WHERE path = ? LIMIT 1", bind: { stmt in
                self.bindText(stmt, index: 1, value: path)
            }) {
                return true
            }
            if let hash = contentHash, !hash.isEmpty {
                if exists(db: db, sql: "SELECT 1 FROM uploads WHERE content_hash = ? LIMIT 1", bind: { stmt in
                    self.bindText(stmt, index: 1, value: hash)
                }) {
                    return true
                }
            }
            if !fileName.isEmpty && fileSize > 0 {
                if exists(db: db, sql: "SELECT 1 FROM uploads WHERE file_name = ? AND file_size = ? LIMIT 1", bind: { stmt in
                    self.bindText(stmt, index: 1, value: fileName)
                    sqlite3_bind_int64(stmt, 2, fileSize)
                }) {
                    return true
                }
            }
            return false
        }
    }

    private func exists(db: OpaquePointer, sql: String, bind: (OpaquePointer?) -> Void) -> Bool {
        var stmt: OpaquePointer?
        defer { sqlite3_finalize(stmt) }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return false }
        bind(stmt)
        return sqlite3_step(stmt) == SQLITE_ROW
    }

    func saveUpload(path: String, mediaKey: String, fileName: String, fileSize: Int64, contentHash: String) {
        queue.sync {
            guard let db else { return }
            let now = MediaConstants.formatDbTimestamp()
            let sql = """
            INSERT OR REPLACE INTO uploads (path, media_key, uploaded_at, file_name, file_size, content_hash)
            VALUES (?, ?, ?, ?, ?, ?);
            """
            var stmt: OpaquePointer?
            if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, index: 1, value: path)
                bindText(stmt, index: 2, value: mediaKey)
                bindText(stmt, index: 3, value: now)
                bindText(stmt, index: 4, value: fileName)
                sqlite3_bind_int64(stmt, 5, fileSize)
                bindText(stmt, index: 6, value: contentHash)
                sqlite3_step(stmt)
            }
            sqlite3_finalize(stmt)
            deleteByPath(db: db, table: "retry_queue", path: path)
        }
    }

    func saveRetry(path: String, attempts: Int) {
        queue.sync {
            guard let db else { return }
            let now = MediaConstants.formatDbTimestamp()
            let sql = "INSERT OR REPLACE INTO retry_queue (path, attempts, last_attempt) VALUES (?, ?, ?);"
            var stmt: OpaquePointer?
            if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, index: 1, value: path)
                sqlite3_bind_int(stmt, 2, Int32(attempts))
                bindText(stmt, index: 3, value: now)
                sqlite3_step(stmt)
            }
            sqlite3_finalize(stmt)
        }
    }

    func getRetryAttempts(path: String) -> Int {
        queue.sync {
            guard let db else { return 0 }
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, "SELECT attempts FROM retry_queue WHERE path = ?", -1, &stmt, nil) == SQLITE_OK else {
                return 0
            }
            bindText(stmt, index: 1, value: path)
            return sqlite3_step(stmt) == SQLITE_ROW ? Int(sqlite3_column_int(stmt, 0)) : 0
        }
    }

    func removeRetry(path: String) {
        queue.sync {
            guard let db else { return }
            deleteByPath(db: db, table: "retry_queue", path: path)
        }
    }

    private func deleteByPath(db: OpaquePointer, table: String, path: String) {
        var stmt: OpaquePointer?
        if sqlite3_prepare_v2(db, "DELETE FROM \(table) WHERE path = ?", -1, &stmt, nil) == SQLITE_OK {
            bindText(stmt, index: 1, value: path)
            sqlite3_step(stmt)
        }
        sqlite3_finalize(stmt)
    }

    func listPendingRetries() -> [RetryRecord] {
        queue.sync {
            guard let db else { return [] }
            var out: [RetryRecord] = []
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql = "SELECT path, attempts, last_attempt FROM retry_queue ORDER BY last_attempt ASC"
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return [] }
            while sqlite3_step(stmt) == SQLITE_ROW {
                let p = colText(stmt, index: 0)
                let attempts = max(0, Int(sqlite3_column_int(stmt, 1)))
                let last = sqlite3_column_type(stmt, 2) == SQLITE_NULL ? nil : colText(stmt, index: 2)
                out.append(RetryRecord(path: p, attempts: attempts, lastAttempt: last))
            }
            return out
        }
    }

    func isSkipped(path: String) -> Bool {
        queue.sync {
            guard let db else { return false }
            return exists(db: db, sql: "SELECT 1 FROM skipped_items WHERE path = ? LIMIT 1") { stmt in
                self.bindText(stmt, index: 1, value: path)
            }
        }
    }

    func markSkipped(path: String) {
        queue.sync {
            guard let db else { return }
            let now = MediaConstants.formatDbTimestamp()
            let sql = "INSERT OR REPLACE INTO skipped_items (path, skipped_at) VALUES (?, ?);"
            var stmt: OpaquePointer?
            if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, index: 1, value: path)
                bindText(stmt, index: 2, value: now)
                sqlite3_step(stmt)
            }
            sqlite3_finalize(stmt)
            deleteByPath(db: db, table: "retry_queue", path: path)
        }
    }

    func unmarkSkipped(path: String) {
        queue.sync {
            guard let db else { return }
            deleteByPath(db: db, table: "skipped_items", path: path)
        }
    }

    func allSkipped() -> Set<String> {
        queue.sync {
            guard let db else { return [] }
            var out: Set<String> = []
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            guard sqlite3_prepare_v2(db, "SELECT path FROM skipped_items", -1, &stmt, nil) == SQLITE_OK else { return [] }
            while sqlite3_step(stmt) == SQLITE_ROW {
                let p = colText(stmt, index: 0)
                if !p.isEmpty { out.insert(p) }
            }
            return out
        }
    }

    func writeLog(level: String, message: String) {
        queue.sync {
            guard let db else { return }
            let now = MediaConstants.formatDbTimestamp()
            let sql = "INSERT INTO logs (timestamp, level, message) VALUES (?, ?, ?);"
            var stmt: OpaquePointer?
            if sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK {
                bindText(stmt, index: 1, value: now)
                bindText(stmt, index: 2, value: level)
                bindText(stmt, index: 3, value: message)
                sqlite3_step(stmt)
            }
            sqlite3_finalize(stmt)
        }
    }

    func allUploads() -> [UploadRecord] {
        queue.sync {
            guard let db else { return [] }
            var out: [UploadRecord] = []
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql = """
            SELECT path, COALESCE(media_key, ''), uploaded_at, COALESCE(file_name, ''),
                   COALESCE(file_size, 0), COALESCE(content_hash, '')
            FROM uploads ORDER BY uploaded_at DESC
            """
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return [] }
            while sqlite3_step(stmt) == SQLITE_ROW {
                out.append(UploadRecord(
                    path: colText(stmt, index: 0),
                    mediaKey: colText(stmt, index: 1),
                    uploadedAt: colText(stmt, index: 2),
                    fileName: colText(stmt, index: 3),
                    fileSize: max(0, sqlite3_column_int64(stmt, 4)),
                    contentHash: colText(stmt, index: 5)
                ))
            }
            return out
        }
    }

    func recentLogs(limit: Int = 200, levelFilter: String? = nil) -> [LogRecord] {
        queue.sync {
            guard let db else { return [] }
            var out: [LogRecord] = []
            var stmt: OpaquePointer?
            defer { sqlite3_finalize(stmt) }
            let sql: String
            if levelFilter != nil {
                sql = "SELECT id, timestamp, level, message FROM logs WHERE level = ? ORDER BY id DESC LIMIT ?"
            } else {
                sql = "SELECT id, timestamp, level, message FROM logs ORDER BY id DESC LIMIT ?"
            }
            guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return [] }
            if let lvl = levelFilter {
                bindText(stmt, index: 1, value: lvl)
                sqlite3_bind_int(stmt, 2, Int32(limit))
            } else {
                sqlite3_bind_int(stmt, 1, Int32(limit))
            }
            while sqlite3_step(stmt) == SQLITE_ROW {
                out.append(LogRecord(
                    id: sqlite3_column_int64(stmt, 0),
                    timestamp: colText(stmt, index: 1),
                    level: colText(stmt, index: 2),
                    message: colText(stmt, index: 3)
                ))
            }
            return out
        }
    }

    func stats() -> DbStats {
        queue.sync {
            guard let db else { return DbStats() }
            var totalUploads: Int64 = 0
            var totalBytes: Int64 = 0
            var pendingRetries: Int64 = 0
            var logCount: Int64 = 0

            var stmt: OpaquePointer?
            if sqlite3_prepare_v2(db, "SELECT COUNT(*), COALESCE(SUM(file_size), 0) FROM uploads", -1, &stmt, nil) == SQLITE_OK {
                if sqlite3_step(stmt) == SQLITE_ROW {
                    totalUploads = max(0, sqlite3_column_int64(stmt, 0))
                    totalBytes = max(0, sqlite3_column_int64(stmt, 1))
                }
            }
            sqlite3_finalize(stmt)

            stmt = nil
            if sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM retry_queue", -1, &stmt, nil) == SQLITE_OK {
                if sqlite3_step(stmt) == SQLITE_ROW { pendingRetries = max(0, sqlite3_column_int64(stmt, 0)) }
            }
            sqlite3_finalize(stmt)

            stmt = nil
            if sqlite3_prepare_v2(db, "SELECT COUNT(*) FROM logs", -1, &stmt, nil) == SQLITE_OK {
                if sqlite3_step(stmt) == SQLITE_ROW { logCount = max(0, sqlite3_column_int64(stmt, 0)) }
            }
            sqlite3_finalize(stmt)

            return DbStats(totalUploads: totalUploads, totalBytes: totalBytes, pendingRetries: pendingRetries, logCount: logCount)
        }
    }

    func clearRetryQueue() {
        queue.sync {
            guard let db else { return }
            sqlite3_exec(db, "DELETE FROM retry_queue;", nil, nil, nil)
        }
    }

    func clearLogs() {
        queue.sync {
            guard let db else { return }
            sqlite3_exec(db, "DELETE FROM logs;", nil, nil, nil)
        }
    }
}
