use anyhow::{Context, Result};
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread;
use std::time::Duration;
use walkdir::WalkDir;

/// Exact 41 supported media extensions matching GoogleUnlimited's original whitelist.
pub const SUPPORTED_EXTENSIONS: &[&str] = &[
    // Standard photos & images (14)
    "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "tiff", "tif", "svg", "ico",
    "jfif", "avif", // Camera RAW formats (11)
    "dng", "raw", "cr2", "cr3", "nef", "arw", "orf", "rw2", "pef", "srw", "raf",
    // Videos (16)
    "mp4", "mov", "mkv", "avi", "m4v", "3gp", "3g2", "wmv", "webm", "mpg", "mpeg", "mts", "m2ts",
    "ts", "flv", "vob",
];

const EXCLUDED_EXTENSIONS: &[&str] = &[
    "db",
    "db-wal",
    "db-shm",
    "config",
    "tmp",
    "crdownload",
    "part",
    "bak",
    "log",
];

pub fn is_media_file(path: &Path) -> bool {
    if !path.is_file() {
        return false;
    }

    // Skip symlinks and files inside Modules/
    if let Ok(meta) = fs::symlink_metadata(path) {
        if meta.file_type().is_symlink() {
            return false;
        }
    }

    let path_str = path.to_string_lossy();
    if path_str.contains("/Modules/") || path_str.contains("\\Modules\\") {
        return false;
    }

    let lower_name = path
        .file_name()
        .map(|n| n.to_string_lossy().to_lowercase())
        .unwrap_or_default();

    for bad in EXCLUDED_EXTENSIONS {
        if lower_name.ends_with(&format!(".{bad}")) {
            return false;
        }
    }

    match path.extension().and_then(|e| e.to_str()) {
        Some(ext) => {
            let lower = ext.to_lowercase();
            SUPPORTED_EXTENSIONS.contains(&lower.as_str())
        }
        None => false,
    }
}

pub fn is_eligible_media(path: &Path, min_file_size_bytes: u64) -> Option<u64> {
    if !is_media_file(path) {
        return None;
    }
    let meta = fs::metadata(path).ok()?;
    let size = meta.len();
    if size < min_file_size_bytes {
        return None;
    }
    Some(size)
}

pub fn compute_sha256(path: &Path) -> Result<String> {
    let mut file =
        File::open(path).with_context(|| format!("Failed to open {} for hashing", path.display()))?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 64 * 1024];
    loop {
        let n = file.read(&mut buf)?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Readiness {
    Ready,
    StillLockedOrGrowing,
    Missing,
}

/// Checks whether a file has stabilized in size across two samples and is readable.
pub fn wait_for_file_ready(path: &Path, max_wait_secs: u64, stop_flag: &AtomicBool) -> Readiness {
    if !path.is_file() {
        return Readiness::Missing;
    }

    let mut last_size: Option<u64> = None;
    let mut stable_count = 0u32;

    for _ in 0..max_wait_secs {
        if stop_flag.load(Ordering::Relaxed) {
            return Readiness::StillLockedOrGrowing;
        }
        let Ok(meta) = fs::metadata(path) else {
            return Readiness::Missing;
        };
        let size = meta.len();
        if size == 0 {
            thread::sleep(Duration::from_secs(1));
            continue;
        }

        if last_size == Some(size) {
            stable_count += 1;
        } else {
            last_size = Some(size);
            stable_count = 1;
            thread::sleep(Duration::from_secs(1));
            continue;
        }

        if stable_count >= 2 && File::open(path).is_ok() {
            return Readiness::Ready;
        }

        thread::sleep(Duration::from_secs(1));
    }

    Readiness::StillLockedOrGrowing
}

/// Recursively collects eligible media files ONLY inside the specified folder.
/// Never follows symlinks. Respects optional directory exclude substring pattern.
pub fn scan_folder(folder: &Path, min_file_size_bytes: u64, exclude_pattern: &str) -> Vec<PathBuf> {
    if !folder.is_dir() {
        return Vec::new();
    }

    let exclude = exclude_pattern.trim();
    let mut files = Vec::new();

    let walker = WalkDir::new(folder).follow_links(false).into_iter();
    for entry in walker.filter_entry(|e| {
        if e.file_type().is_dir() {
            let name = e.file_name().to_string_lossy();
            if name == "Modules" || (!exclude.is_empty() && name.contains(exclude)) {
                return false;
            }
        }
        true
    }) {
        let Ok(entry) = entry else { continue };
        if !entry.file_type().is_file() {
            continue;
        }
        let path = entry.path();
        if is_eligible_media(path, min_file_size_bytes).is_some() {
            files.push(path.to_path_buf());
        }
    }

    files.sort();
    files
}

/// Counts media files and total bytes in a folder (for UI folder summary).
pub fn folder_media_stats(
    folder: &Path,
    min_file_size_bytes: u64,
    exclude_pattern: &str,
) -> (usize, u64) {
    let files = scan_folder(folder, min_file_size_bytes, exclude_pattern);
    let mut total_bytes = 0u64;
    for f in &files {
        if let Ok(m) = fs::metadata(f) {
            total_bytes = total_bytes.saturating_add(m.len());
        }
    }
    (files.len(), total_bytes)
}

pub fn format_bytes(bytes: u64) -> String {
    const KB: f64 = 1024.0;
    const MB: f64 = 1024.0 * 1024.0;
    const GB: f64 = 1024.0 * 1024.0 * 1024.0;
    let b = bytes as f64;
    if b >= GB {
        format!("{:.2} GB", b / GB)
    } else if b >= MB {
        format!("{:.2} MB", b / MB)
    } else if b >= KB {
        format!("{:.1} KB", b / KB)
    } else {
        format!("{bytes} B")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn supported_extensions_count_is_41() {
        assert_eq!(SUPPORTED_EXTENSIONS.len(), 41);
    }

    #[test]
    fn format_bytes_human_readable() {
        assert_eq!(format_bytes(512), "512 B");
        assert_eq!(format_bytes(2048), "2.0 KB");
        assert_eq!(format_bytes(5 * 1024 * 1024), "5.00 MB");
    }
}
