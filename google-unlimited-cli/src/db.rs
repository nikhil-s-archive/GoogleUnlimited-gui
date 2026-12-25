use anyhow::{Context, Result};
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::HashSet;
use std::path::Path;
use std::time::Duration;

#[derive(Debug, Clone, Default)]
pub struct DbStats {
    pub total_uploads: u64,
    pub total_bytes: u64,
    pub pending_retries: u64,
    pub skipped_items: u64,
    pub log_count: u64,
}

pub struct Database {
    conn: Connection,
}

impl Database {
    /// Opens (or creates) `gphotos.db` with exact schema parity across desktop, Android, and iOS.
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

        if let Some(hash) = content_hash.filter(|h| !h.is_empty()) {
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

        if !file_name.is_empty() && file_size > 0 {
            let by_meta: Option<i64> = self
                .conn
                .query_row(
                    "SELECT 1 FROM uploads WHERE file_name = ?1 AND file_size = ?2 LIMIT 1",
                    params![file_name, file_size as i64],
                    |r| r.get(0),
                )
                .optional()?;
            if by_meta.is_some() {
                return Ok(true);
            }
        }

        Ok(false)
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
            "INSERT OR REPLACE INTO uploads (path, media_key, uploaded_at, file_name, file_size, content_hash)
             VALUES (?1, ?2, datetime('now','localtime'), ?3, ?4, ?5)",
            params![path, media_key, file_name, file_size as i64, content_hash],
        )?;
        self.conn
            .execute("DELETE FROM retry_queue WHERE path = ?1", params![path])?;
        Ok(())
    }

    pub fn get_retry_attempts(&self, path: &str) -> Result<u32> {
        let attempts: Option<i64> = self
            .conn
            .query_row(
                "SELECT attempts FROM retry_queue WHERE path = ?1",
                params![path],
                |r| r.get(0),
            )
            .optional()?;
        Ok(attempts.unwrap_or(0).max(0) as u32)
    }

    pub fn save_retry(&self, path: &str, attempts: u32) -> Result<()> {
        self.conn.execute(
            "INSERT OR REPLACE INTO retry_queue (path, attempts, last_attempt)
             VALUES (?1, ?2, datetime('now','localtime'))",
            params![path, attempts as i64],
        )?;
        Ok(())
    }

    pub fn remove_retry(&self, path: &str) -> Result<()> {
        self.conn
            .execute("DELETE FROM retry_queue WHERE path = ?1", params![path])?;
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
            "INSERT OR REPLACE INTO skipped_items (path, skipped_at)
             VALUES (?1, datetime('now','localtime'))",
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
        let mut stmt = self.conn.prepare("SELECT path FROM skipped_items ORDER BY path")?;
        let rows = stmt.query_map([], |r| r.get::<_, String>(0))?;
        let mut out = HashSet::new();
        for row in rows {
            out.insert(row?);
        }
        Ok(out)
    }

    pub fn write_log(&self, level: &str, message: &str) -> Result<()> {
        self.conn.execute(
            "INSERT INTO logs (timestamp, level, message) VALUES (datetime('now','localtime'), ?1, ?2)",
            params![level, message],
        )?;
        Ok(())
    }

    pub fn stats(&self) -> Result<DbStats> {
        let (total_uploads, total_bytes): (i64, i64) = self.conn.query_row(
            "SELECT COUNT(*), COALESCE(SUM(file_size), 0) FROM uploads",
            [],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
        let pending_retries: i64 =
            self.conn
                .query_row("SELECT COUNT(*) FROM retry_queue", [], |r| r.get(0))?;
        let skipped_items: i64 =
            self.conn
                .query_row("SELECT COUNT(*) FROM skipped_items", [], |r| r.get(0))?;
        let log_count: i64 = self
            .conn
            .query_row("SELECT COUNT(*) FROM logs", [], |r| r.get(0))?;

        Ok(DbStats {
            total_uploads: total_uploads.max(0) as u64,
            total_bytes: total_bytes.max(0) as u64,
            pending_retries: pending_retries.max(0) as u64,
            skipped_items: skipped_items.max(0) as u64,
            log_count: log_count.max(0) as u64,
        })
    }
}

#[cfg(unix)]
pub fn restrict_file_permissions(path: &Path) {
    use std::os::unix::fs::PermissionsExt;
    if path.exists() {
        let _ = std::fs::set_permissions(path, std::fs::Permissions::from_mode(0o600));
    }
}

#[cfg(not(unix))]
pub fn restrict_file_permissions(_path: &Path) {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn db_roundtrip_and_skip() {
        let tmp = std::env::temp_dir().join(format!("gu_cli_test_{}.db", std::process::id()));
        let _ = std::fs::remove_file(&tmp);
        let db = Database::open(&tmp).unwrap();
        assert!(!db.is_uploaded("/a.jpg", "a.jpg", 100, Some("h1")).unwrap());
        db.save_upload("/a.jpg", "MK1", "a.jpg", 100, "h1").unwrap();
        assert!(db.is_uploaded("/a.jpg", "a.jpg", 100, None).unwrap());
        assert!(db.is_uploaded("/copy.jpg", "copy.jpg", 999, Some("h1")).unwrap());

        db.mark_skipped("/b.mp4").unwrap();
        assert!(db.is_skipped("/b.mp4").unwrap());
        assert_eq!(db.stats().unwrap().skipped_items, 1);
        db.unmark_skipped("/b.mp4").unwrap();
        assert!(!db.is_skipped("/b.mp4").unwrap());

        let _ = std::fs::remove_file(&tmp);
    }
}
