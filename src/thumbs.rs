use crossbeam_channel::{unbounded, Receiver, Sender};
use eframe::egui::ColorImage;
use image::imageops::FilterType;
use sha2::{Digest, Sha256};
use std::fs;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::thread;
use std::time::UNIX_EPOCH;

const MAX_IMAGE_DECODE_BYTES: u64 = 150 * 1024 * 1024; // 150 MB safety cap for still images

#[derive(Debug, Clone)]
pub struct ThumbRequest {
    pub path: String,
    pub max_dim: u32,
}

#[derive(Debug)]
pub struct ThumbResult {
    pub path: String,
    pub max_dim: u32,
    pub image: Option<ColorImage>,
    pub dimensions: Option<(u32, u32)>,
    pub duration_secs: Option<f64>,
}

/// Asynchronous crash-safe image & video thumbnail decoder pool.
pub struct ThumbnailLoader {
    req_tx: Sender<ThumbRequest>,
    res_rx: Receiver<ThumbResult>,
}

impl ThumbnailLoader {
    pub fn spawn(workers: usize) -> Self {
        let (req_tx, req_rx) = unbounded::<ThumbRequest>();
        let (res_tx, res_rx) = unbounded::<ThumbResult>();

        for _ in 0..workers.max(1) {
            let rx = req_rx.clone();
            let tx = res_tx.clone();
            thread::spawn(move || {
                while let Ok(req) = rx.recv() {
                    let path_copy = req.path.clone();
                    let max_dim = req.max_dim.max(1);
                    let res = catch_unwind(AssertUnwindSafe(|| decode_media(&req.path, max_dim)))
                        .unwrap_or_else(|_| empty_result(&path_copy, max_dim));
                    if tx.send(res).is_err() {
                        break;
                    }
                }
            });
        }

        Self { req_tx, res_rx }
    }

    pub fn request(&self, path: String, max_dim: u32) {
        let _ = self.req_tx.send(ThumbRequest { path, max_dim });
    }

    pub fn try_recv(&self) -> Option<ThumbResult> {
        self.res_rx.try_recv().ok()
    }
}

pub fn can_preview_extension(path: &str) -> bool {
    is_still_image_extension(path) || is_video_extension(path)
}

pub fn is_still_image_extension(path: &str) -> bool {
    let ext = PathBuf::from(path)
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_lowercase())
        .unwrap_or_default();
    matches!(
        ext.as_str(),
        "png" | "jpg" | "jpeg" | "jfif" | "gif" | "webp" | "bmp" | "tif" | "tiff"
    )
}

pub fn is_video_extension(path: &str) -> bool {
    let ext = PathBuf::from(path)
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_lowercase())
        .unwrap_or_default();
    matches!(
        ext.as_str(),
        "mp4"
            | "mov"
            | "mkv"
            | "avi"
            | "m4v"
            | "3gp"
            | "3g2"
            | "wmv"
            | "webm"
            | "mpg"
            | "mpeg"
            | "mts"
            | "m2ts"
            | "ts"
            | "flv"
            | "vob"
    )
}

pub fn is_raw_extension(path: &str) -> bool {
    let ext = PathBuf::from(path)
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_lowercase())
        .unwrap_or_default();
    matches!(
        ext.as_str(),
        "dng" | "raw" | "cr2" | "cr3" | "nef" | "arw" | "orf" | "rw2" | "pef" | "srw" | "raf"
    )
}

pub fn is_gif_extension(path: &str) -> bool {
    PathBuf::from(path)
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.eq_ignore_ascii_case("gif"))
        .unwrap_or(false)
}

pub fn format_duration(secs: f64) -> String {
    if !secs.is_finite() || secs < 0.0 {
        return String::new();
    }
    let total = secs.round() as u64;
    let h = total / 3600;
    let m = (total % 3600) / 60;
    let s = total % 60;
    if h > 0 {
        format!("{h}:{m:02}:{s:02}")
    } else {
        format!("{m}:{s:02}")
    }
}

fn empty_result(path: &str, max_dim: u32) -> ThumbResult {
    ThumbResult {
        path: path.to_string(),
        max_dim,
        image: None,
        dimensions: None,
        duration_secs: None,
    }
}

fn decode_media(path: &str, max_dim: u32) -> ThumbResult {
    let p = PathBuf::from(path);
    if !p.is_file() {
        return empty_result(path, max_dim);
    }

    if is_video_extension(path) {
        return decode_video_thumbnail(path, &p, max_dim);
    }
    if is_still_image_extension(path) {
        return decode_still_image(path, &p, max_dim);
    }
    empty_result(path, max_dim)
}

fn decode_still_image(path: &str, p: &Path, max_dim: u32) -> ThumbResult {
    let Ok(meta) = fs::metadata(p) else {
        return empty_result(path, max_dim);
    };
    if meta.len() == 0 || meta.len() > MAX_IMAGE_DECODE_BYTES {
        return empty_result(path, max_dim);
    }
    let Ok(img) = image::open(p) else {
        return empty_result(path, max_dim);
    };
    image_to_result(path, max_dim, img, None)
}

fn video_cache_path(p: &Path, max_dim: u32) -> Option<PathBuf> {
    let meta = fs::metadata(p).ok()?;
    let mtime = meta
        .modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_secs())
        .unwrap_or(0);
    let key = format!("{}|{}|{}|{}", p.to_string_lossy(), meta.len(), mtime, max_dim);
    let hash = hex::encode(Sha256::digest(key.as_bytes()));
    let dir = dirs::cache_dir()
        .unwrap_or_else(std::env::temp_dir)
        .join("google-unlimited")
        .join("vthumbs");
    let _ = fs::create_dir_all(&dir);
    Some(dir.join(format!("{hash}.jpg")))
}

fn probe_video_duration(p: &Path) -> Option<f64> {
    let out = Command::new("ffprobe")
        .args([
            "-v",
            "error",
            "-show_entries",
            "format=duration",
            "-of",
            "default=noprint_wrappers=1:nokey=1",
        ])
        .arg(p)
        .stdin(Stdio::null())
        .stderr(Stdio::null())
        .output()
        .ok()?;
    if !out.status.success() {
        return None;
    }
    String::from_utf8_lossy(&out.stdout)
        .trim()
        .parse::<f64>()
        .ok()
        .filter(|d| d.is_finite() && *d >= 0.0)
}

fn extract_frame_with_ffmpeg(p: &Path, out_path: &Path, max_dim: u32, seek_secs: f64) -> bool {
    let scale_filter = format!(
        "scale='min({max_dim},iw)':'min({max_dim},ih)':force_original_aspect_ratio=decrease"
    );
    let mut cmd = Command::new("ffmpeg");
    cmd.args(["-hide_banner", "-loglevel", "error", "-y"]);
    if seek_secs > 0.0 {
        cmd.args(["-ss", &format!("{seek_secs:.2}")]);
    }
    cmd.arg("-i")
        .arg(p)
        .args(["-frames:v", "1", "-vf", &scale_filter, "-q:v", "3"])
        .arg(out_path)
        .stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null());

    cmd.status().is_ok_and(|s| s.success())
        && fs::metadata(out_path).is_ok_and(|m| m.len() > 0)
}

fn decode_video_thumbnail(path: &str, p: &Path, max_dim: u32) -> ThumbResult {
    let duration = probe_video_duration(p);
    let seek_secs = duration.map(|d| (d * 0.15).clamp(0.5, 5.0)).unwrap_or(1.0);

    let cache_file = video_cache_path(p, max_dim);
    let target = match &cache_file {
        Some(c) => c.clone(),
        None => return ThumbResult {
            path: path.to_string(),
            max_dim,
            image: None,
            dimensions: None,
            duration_secs: duration,
        },
    };

    // Fast path: reuse cached JPEG frame if already extracted
    let ready = if fs::metadata(&target).is_ok_and(|m| m.len() > 0) {
        true
    } else {
        // Try seeking past intro frame first, then fall back to frame 0 for very short clips
        extract_frame_with_ffmpeg(p, &target, max_dim, seek_secs)
            || extract_frame_with_ffmpeg(p, &target, max_dim, 0.0)
    };

    if !ready {
        return ThumbResult {
            path: path.to_string(),
            max_dim,
            image: None,
            dimensions: None,
            duration_secs: duration,
        };
    }

    let Ok(img) = image::open(&target) else {
        let _ = fs::remove_file(&target);
        return ThumbResult {
            path: path.to_string(),
            max_dim,
            image: None,
            dimensions: None,
            duration_secs: duration,
        };
    };

    image_to_result(path, max_dim, img, duration)
}

fn image_to_result(
    path: &str,
    max_dim: u32,
    img: image::DynamicImage,
    duration_secs: Option<f64>,
) -> ThumbResult {
    let (w, h) = (img.width(), img.height());
    if w == 0 || h == 0 {
        return ThumbResult {
            path: path.to_string(),
            max_dim,
            image: None,
            dimensions: None,
            duration_secs,
        };
    }

    let orig_dims = (w, h);
    let resized = if w > max_dim || h > max_dim {
        img.resize(max_dim, max_dim, FilterType::Triangle)
    } else {
        img
    };

    let rgba = resized.to_rgba8();
    let (rw, rh) = (rgba.width() as usize, rgba.height() as usize);
    if rw == 0 || rh == 0 {
        return ThumbResult {
            path: path.to_string(),
            max_dim,
            image: None,
            dimensions: None,
            duration_secs,
        };
    }

    let color_img = ColorImage::from_rgba_unmultiplied([rw, rh], rgba.as_raw());

    ThumbResult {
        path: path.to_string(),
        max_dim,
        image: Some(color_img),
        dimensions: Some(orig_dims),
        duration_secs,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn format_duration_works() {
        assert_eq!(format_duration(5.2), "0:05");
        assert_eq!(format_duration(83.0), "1:23");
        assert_eq!(format_duration(3725.0), "1:02:05");
    }
}
