use anyhow::{Context, Result};
use sha2::{Digest, Sha256};
use std::fs::{self, File};
use std::io::Read;
use std::path::{Path, PathBuf};
use walkdir::WalkDir;

/// Exact 41 supported media extensions matching GoogleUnlimited desktop, Android & iOS.
pub const SUPPORTED_EXTENSIONS: &[&str] = &[
    // Standard photos & images (14)
    "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "tiff", "tif", "svg", "ico",
    "jfif", "avif",
    // Camera RAW formats (11)
    "dng", "raw", "cr2", "cr3", "nef", "arw", "orf", "rw2", "pef", "srw", "raf",
    // Videos (16)
    "mp4", "mov", "mkv", "avi", "m4v", "3gp", "3g2", "wmv", "webm", "mpg", "mpeg", "mts", "m2ts",
    "ts", "flv", "vob",
];

const VIDEO_EXTENSIONS: &[&str] = &[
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

pub fn is_video_file(path: &Path) -> bool {
    path.extension()
        .and_then(|e| e.to_str())
        .map(|e| VIDEO_EXTENSIONS.contains(&e.to_lowercase().as_str()))
        .unwrap_or(false)
}

pub fn is_media_file(path: &Path) -> bool {
    if !path.is_file() {
        return false;
    }
    if let Ok(meta) = fs::symlink_metadata(path) {
        if meta.file_type().is_symlink() {
            return false;
        }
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
        Some(ext) => SUPPORTED_EXTENSIONS.contains(&ext.to_lowercase().as_str()),
        None => false,
    }
}

pub fn scan_folder(folder: &Path, min_file_size_bytes: u64, exclude_pattern: &str) -> Vec<(PathBuf, u64)> {
    if folder.is_file() {
        if is_media_file(folder) {
            if let Ok(meta) = fs::metadata(folder) {
                if meta.len() >= min_file_size_bytes {
                    return vec![(folder.to_path_buf(), meta.len())];
                }
            }
        }
        return Vec::new();
    }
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
        if !is_media_file(path) {
            continue;
        }
        let Ok(meta) = fs::metadata(path) else { continue };
        let size = meta.len();
        if size >= min_file_size_bytes {
            files.push((path.to_path_buf(), size));
        }
    }

    files.sort_by(|a, b| a.0.cmp(&b.0));
    files
}

pub fn compute_sha256(path: &Path) -> Result<String> {
    let mut file = File::open(path)
        .with_context(|| format!("Failed to open {} for SHA-256 hashing", path.display()))?;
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

pub fn format_duration(secs: u64) -> String {
    let h = secs / 3600;
    let m = (secs % 3600) / 60;
    let s = secs % 60;
    if h > 0 {
        format!("{h}h {m:02}m {s:02}s")
    } else if m > 0 {
        format!("{m}m {s:02}s")
    } else {
        format!("{s}s")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn supported_extensions_is_41() {
        assert_eq!(SUPPORTED_EXTENSIONS.len(), 41);
    }

    #[test]
    fn format_bytes_works() {
        assert_eq!(format_bytes(512), "512 B");
        assert_eq!(format_bytes(2048), "2.0 KB");
        assert_eq!(format_bytes(5 * 1024 * 1024), "5.00 MB");
    }
}
