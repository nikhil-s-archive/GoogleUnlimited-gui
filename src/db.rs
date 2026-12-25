use crate::config::restrict_file_permissions;
use anyhow::{Context, Result};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashSet;
use std::path::Path;
use std::time::Duration;

#[derive(Debug, Clone)]
pub struct UploadRecord {
    pub path: String,
    pub media_key: String,
    pub uploaded_at: String,
    pub file_name: String,
    pub file_size: u64,
    pub content_hash: String,
}

#[derive(Debug, Clone)]
pub struct RetryRecord {
    pub path: String,
    pub attempts: u32,
    pub last_attempt: Option<String>,
}

#[derive(Debug, Clone)]
pub struct LogRecord {
    #[allow(dead_code)]
    pub id: i64,
    pub timestamp: String,
    pub level: String,
    pub message: String,
}

#[derive(Debug, Clone, Default)]
pub struct DbStats {
    pub total_uploads: u64,
    pub total_bytes: u64,
    pub pending_retries: u64,
    #[allow(dead_code)]
    pub log_count: u64,
}

pub struct Database {
    conn: Connection,
}

impl Database {
    /// Opens (or creates) `gphotos.db` with the exact same schema as the original scripts.
    pub fn open(path: &Path) -> Result<Self> {
        let conn = Connection::open(path)
            .with_context(|| format!("Failed to open SQLite database {}", path.display()))?;
        conn.busy_timeout(Duration::from_secs(5))?;
        conn.execute_batch(
            "PRAGMA journal_mode=WAL;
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
             CREATE INDEX IF NOT EXISTS idx_logs_ts       ON logs(timestamp);
             CREATE INDEX IF NOT EXISTS idx_logs_level    ON logs(level);
             CREATE INDEX IF NOT EXISTS idx_uploads_file  ON uploads(file_name, file_size);
             CREATE INDEX IF NOT EXISTS idx_uploads_hash  ON uploads(content_hash);",
        )
        .context("Failed to initialize gphotos.db schema")?;

        restrict_file_permissions(path);
        Ok(Self { conn })
    }

    pub fn is_uploaded(
        &self,
        path: &str,
        file_name: &str,
        file_size: u64,
        content_hash: Option<&str>,
    ) -> Result<bool> {
        let by_path: Option<i64> = self
            .conn
            .query_row(
                "SELECT 1 FROM uploads WHERE path = ?1 LIMIT 1",
                params![path],
                |r| r.get(0),
            )
            .optional()?;
        if by_path.is_some() {
            return Ok(true);
        }

        if let Some(hash) = content_hash {
            if !hash.is_empty() {
                let by_hash: Option<i64> = self
                    .conn
                    .query_row(
                        "SELECT 1 FROM uploads WHERE content_hash = ?1 LIMIT 1",
                        params![hash],
                        |r| r.get(0),
                    )
                    .optional()?;
                if by_hash.is_some() {
                    return Ok(true);
                }
            }
        }

        let by_name_size: Option<i64> = self
            .conn
            .query_row(
                "SELECT 1 FROM uploads WHERE file_name = ?1 AND file_size = ?2 LIMIT 1",
                params![file_name, file_size as i64],
                |r| r.get(0),
            )
            .optional()?;
        Ok(by_name_size.is_some())
    }

    pub fn save_upload(
        &self,
        path: &str,
        media_key: &str,
        file_name: &str,
        file_size: u64,
        content_hash: &str,
    ) -> Result<()> {
        self.conn.execute(
            "INSERT OR REPLACE INTO uploads(path, media_key, file_name, file_size, content_hash, uploaded_at)
             VALUES (?1, ?2, ?3, ?4, ?5, datetime('now','localtime'))",
            params![path, media_key, file_name, file_size as i64, content_hash],
        )?;
        self.conn
            .execute("DELETE FROM retry_queue WHERE path = ?1", params![path])?;
        Ok(())
    }

    pub fn save_retry(&self, path: &str, attempts: u32) -> Result<()> {
        self.conn.execute(
            "INSERT OR REPLACE INTO retry_queue(path, attempts, last_attempt)
             VALUES (?1, ?2, datetime('now','localtime'))",
            params![path, attempts],
        )?;
        Ok(())
    }

    pub fn get_retry_attempts(&self, path: &str) -> Result<u32> {
        let attempts: Option<u32> = self
            .conn
            .query_row(
                "SELECT attempts FROM retry_queue WHERE path = ?1",
                params![path],
                |r| r.get(0),
            )
            .optional()?;
        Ok(attempts.unwrap_or(0))
    }

    pub fn remove_retry(&self, path: &str) -> Result<()> {
        self.conn
            .execute("DELETE FROM retry_queue WHERE path = ?1", params![path])?;
        Ok(())
    }

    pub fn list_pending_retries(&self) -> Result<Vec<RetryRecord>> {
        let mut stmt = self.conn.prepare(
            "SELECT path, attempts, last_attempt FROM retry_queue ORDER BY last_attempt ASC",
        )?;
        let rows = stmt
            .query_map([], |r| {
                Ok(RetryRecord {
                    path: r.get(0)?,
                    attempts: r.get::<_, i64>(1)?.max(0) as u32,
                    last_attempt: r.get(2)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(rows)
    }

    pub fn write_log(&self, level: &str, message: &str) -> Result<()> {
        self.conn.execute(
            "INSERT INTO logs(level, message) VALUES (?1, ?2)",
            params![level, message],
        )?;
        Ok(())
    }

    #[allow(dead_code)]
    pub fn recent_uploads(&self, limit: usize) -> Result<Vec<UploadRecord>> {
        let mut stmt = self.conn.prepare(
            "SELECT path, COALESCE(media_key, ''), uploaded_at, COALESCE(file_name, ''), COALESCE(file_size, 0), COALESCE(content_hash, '')
             FROM uploads ORDER BY uploaded_at DESC LIMIT ?1",
        )?;
        let rows = stmt
            .query_map(params![limit as i64], |r| {
                Ok(UploadRecord {
                    path: r.get(0)?,
                    media_key: r.get(1)?,
                    uploaded_at: r.get(2)?,
                    file_name: r.get(3)?,
                    file_size: r.get::<_, i64>(4)?.max(0) as u64,
                    content_hash: r.get(5)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(rows)
    }

    pub fn all_uploads(&self) -> Result<Vec<UploadRecord>> {
        let mut stmt = self.conn.prepare(
            "SELECT path, COALESCE(media_key, ''), uploaded_at, COALESCE(file_name, ''), COALESCE(file_size, 0), COALESCE(content_hash, '')
             FROM uploads ORDER BY uploaded_at DESC",
        )?;
        let rows = stmt
            .query_map([], |r| {
                Ok(UploadRecord {
                    path: r.get(0)?,
                    media_key: r.get(1)?,
                    uploaded_at: r.get(2)?,
                    file_name: r.get(3)?,
                    file_size: r.get::<_, i64>(4)?.max(0) as u64,
                    content_hash: r.get(5)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(rows)
    }

    pub fn recent_logs(&self, limit: usize, level_filter: Option<&str>) -> Result<Vec<LogRecord>> {
        if let Some(level) = level_filter {
            let mut stmt = self.conn.prepare(
                "SELECT id, timestamp, level, message FROM logs
                 WHERE level = ?1 ORDER BY id DESC LIMIT ?2",
            )?;
            let rows = stmt
                .query_map(params![level, limit as i64], |r| {
                    Ok(LogRecord {
                        id: r.get(0)?,
                        timestamp: r.get(1)?,
                        level: r.get(2)?,
                        message: r.get(3)?,
                    })
                })?
                .collect::<rusqlite::Result<Vec<_>>>()?;
            return Ok(rows);
        }

        let mut stmt = self.conn.prepare(
            "SELECT id, timestamp, level, message FROM logs ORDER BY id DESC LIMIT ?1",
        )?;
        let rows = stmt
            .query_map(params![limit as i64], |r| {
                Ok(LogRecord {
                    id: r.get(0)?,
                    timestamp: r.get(1)?,
                    level: r.get(2)?,
                    message: r.get(3)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        Ok(rows)
    }

    pub fn stats(&self) -> Result<DbStats> {
        let total_uploads: i64 = self
            .conn
            .query_row("SELECT COUNT(*) FROM uploads", [], |r| r.get(0))?;
        let total_bytes: i64 = self.conn.query_row(
            "SELECT COALESCE(SUM(file_size), 0) FROM uploads",
            [],
            |r| r.get(0),
        )?;
        let pending_retries: i64 = self
            .conn
            .query_row("SELECT COUNT(*) FROM retry_queue", [], |r| r.get(0))?;
        let log_count: i64 = self
            .conn
            .query_row("SELECT COUNT(*) FROM logs", [], |r| r.get(0))?;
        Ok(DbStats {
            total_uploads: total_uploads.max(0) as u64,
            total_bytes: total_bytes.max(0) as u64,
            pending_retries: pending_retries.max(0) as u64,
            log_count: log_count.max(0) as u64,
        })
    }

    pub fn clear_retry_queue(&self) -> Result<()> {
        self.conn.execute("DELETE FROM retry_queue", [])?;
        Ok(())
    }

    pub fn clear_logs(&self) -> Result<()> {
        self.conn.execute("DELETE FROM logs", [])?;
        Ok(())
    }

    pub fn is_skipped(&self, path: &str) -> Result<bool> {
        let found: Option<i64> = self
            .conn
            .query_row(
                "SELECT 1 FROM skipped_items WHERE path = ?1 LIMIT 1",
                params![path],
                |r| r.get(0),
            )
            .optional()?;
        Ok(found.is_some())
    }

    pub fn mark_skipped(&self, path: &str) -> Result<()> {
        self.conn.execute(
            "INSERT OR REPLACE INTO skipped_items(path, skipped_at) VALUES (?1, datetime('now','localtime'))",
            params![path],
        )?;
        self.conn
            .execute("DELETE FROM retry_queue WHERE path = ?1", params![path])?;
        Ok(())
    }

    pub fn unmark_skipped(&self, path: &str) -> Result<()> {
        self.conn
            .execute("DELETE FROM skipped_items WHERE path = ?1", params![path])?;
        Ok(())
    }

    pub fn all_skipped(&self) -> Result<HashSet<String>> {
        let mut stmt = self.conn.prepare("SELECT path FROM skipped_items")?;
        let rows = stmt
            .query_map([], |r| r.get::<_, String>(0))?
            .collect::<rusqlite::Result<HashSet<_>>>()?;
        Ok(rows)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn db_roundtrip_dedup_and_retries() {
        let tmp = std::env::temp_dir().join(format!("gu_test_{}.db", std::process::id()));
        let _ = std::fs::remove_file(&tmp);

        let db = Database::open(&tmp).unwrap();
        assert!(!db.is_uploaded("/a/img.jpg", "img.jpg", 12345, Some("abc")).unwrap());

        db.save_retry("/a/img.jpg", 1).unwrap();
        assert_eq!(db.get_retry_attempts("/a/img.jpg").unwrap(), 1);

        db.save_upload("/a/img.jpg", "MK123", "img.jpg", 12345, "abc")
            .unwrap();
        assert!(db.is_uploaded("/a/img.jpg", "img.jpg", 12345, Some("abc")).unwrap());
        assert!(db.is_uploaded("/other/img.jpg", "img.jpg", 12345, None).unwrap());
        assert!(db.is_uploaded("/renamed.jpg", "renamed.jpg", 999, Some("abc")).unwrap());
        assert_eq!(db.list_pending_retries().unwrap().len(), 0);

        let stats = db.stats().unwrap();
        assert_eq!(stats.total_uploads, 1);
        assert_eq!(stats.total_bytes, 12345);

        assert!(!db.is_skipped("/a/skip.jpg").unwrap());
        db.mark_skipped("/a/skip.jpg").unwrap();
        assert!(db.is_skipped("/a/skip.jpg").unwrap());
        assert!(db.all_skipped().unwrap().contains("/a/skip.jpg"));
        db.unmark_skipped("/a/skip.jpg").unwrap();
        assert!(!db.is_skipped("/a/skip.jpg").unwrap());

        let _ = std::fs::remove_file(&tmp);
    }
}
