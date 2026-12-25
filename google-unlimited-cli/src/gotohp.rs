use anyhow::{bail, Context, Result};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::thread;
use std::time::{Duration, Instant};

#[derive(Debug, Clone)]
pub struct UploadOptions {
    pub album: Option<String>,
    pub account: Option<String>,
    pub proxy: Option<String>,
    pub threads: u32,
    pub force: bool,
    pub date_from_filename: bool,
    pub pair_live_photos: bool,
    pub exclude_pattern: Option<String>,
}

#[derive(Debug, Clone)]
pub struct UploadOutcome {
    pub success: bool,
    pub media_key: String,
    pub error: String,
    pub duration: Duration,
    #[allow(dead_code)]
    pub timed_out: bool,
}

pub fn find_gotohp_bin(explicit: Option<&Path>) -> Option<PathBuf> {
    if let Some(p) = explicit {
        if p.is_file() {
            return Some(p.to_path_buf());
        }
    }

    let names = if cfg!(target_os = "windows") {
        vec!["gotohp-cli-x64.exe", "gotohp-cli.exe"]
    } else if cfg!(target_os = "macos") {
        vec!["gotohp-cli-macos-universal", "gotohp-cli"]
    } else if cfg!(target_arch = "aarch64") {
        vec!["gotohp-cli_arm64", "gotohp-cli_amd64", "gotohp-cli"]
    } else {
        vec!["gotohp-cli_amd64", "gotohp-cli_arm64", "gotohp-cli"]
    };

    let mut search_dirs = Vec::new();
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            search_dirs.push(dir.to_path_buf());
        }
    }
    if let Ok(cwd) = std::env::current_dir() {
        search_dirs.push(cwd);
    }

    for dir in search_dirs {
        for name in &names {
            let candidate = dir.join(name);
            if candidate.is_file() {
                return Some(candidate);
            }
        }
    }

    // Fallback: check PATH for `gotohp-cli`
    if let Ok(path_var) = std::env::var("PATH") {
        for dir in std::env::split_paths(&path_var) {
            for name in &names {
                let candidate = dir.join(name);
                if candidate.is_file() {
                    return Some(candidate);
                }
            }
        }
    }

    None
}

/// Builds `gotohp-cli upload` args locked to HIGHEST (Original) quality.
/// Explicitly NEVER includes `--saver` or `--use-quota`.
pub fn build_upload_args(
    file_path: &Path,
    opts: &UploadOptions,
    config_path: Option<&Path>,
) -> Vec<String> {
    let mut args = Vec::new();
    if let Some(cfg) = config_path {
        args.push("--config".to_string());
        args.push(cfg.to_string_lossy().to_string());
    }
    args.push("upload".to_string());
    args.push("--no-tui".to_string());
    args.push("--log-level".to_string());
    args.push("info".to_string());
    args.push("--threads".to_string());
    args.push(opts.threads.max(1).to_string());

    if opts.force {
        args.push("--force".to_string());
    }
    if opts.date_from_filename {
        args.push("--date-from-filename".to_string());
    }
    if opts.pair_live_photos {
        args.push("--pair-live-photos".to_string());
    }
    if let Some(album) = opts.album.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        args.push("--album".to_string());
        args.push(album.to_string());
    }
    if let Some(account) = opts.account.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        args.push("--account".to_string());
        args.push(account.to_string());
    }
    if let Some(proxy) = opts.proxy.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        args.push("--proxy".to_string());
        args.push(proxy.to_string());
    }
    if let Some(excl) = opts
        .exclude_pattern
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        args.push("--exclude".to_string());
        args.push(excl.to_string());
    }

    args.push(file_path.to_string_lossy().to_string());
    args
}

pub fn add_account(bin: &Path, config_path: &Path, token: &str) -> Result<String> {
    let clean = token.trim();
    if clean.is_empty() {
        bail!("Auth token cannot be empty");
    }

    ensure_executable(bin);
    let output = Command::new(bin)
        .args(["--config", &config_path.to_string_lossy(), "creds", "add", clean])
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .output()
        .with_context(|| format!("Failed to execute {} creds add", bin.display()))?;

    crate::db::restrict_file_permissions(config_path);

    let combined = format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    )
    .trim()
    .to_string();

    if output.status.success() {
        Ok(if combined.is_empty() {
            "Auth token saved successfully.".to_string()
        } else {
            combined
        })
    } else {
        bail!(
            "Failed to register auth token: {}",
            if combined.is_empty() {
                format!("exit code {:?}", output.status.code())
            } else {
                combined
            }
        )
    }
}

pub fn list_accounts(bin: &Path, config_path: &Path) -> Result<String> {
    ensure_executable(bin);
    let output = Command::new(bin)
        .args(["--config", &config_path.to_string_lossy(), "creds", "list"])
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .output()
        .with_context(|| format!("Failed to execute {} creds list", bin.display()))?;

    Ok(format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    )
    .trim()
    .to_string())
}

pub fn upload_file_highest_quality<F>(
    bin: &Path,
    config_path: Option<&Path>,
    file_path: &Path,
    file_size: u64,
    opts: &UploadOptions,
    mut on_tick: F,
) -> UploadOutcome
where
    F: FnMut(f32, u64, Duration),
{
    ensure_executable(bin);
    let start = Instant::now();
    let args = build_upload_args(file_path, opts, config_path);

    // Hard runtime safety lock: never allow compressed or quota-consuming flags.
    if args.iter().any(|a| a == "--saver" || a == "--use-quota") {
        return UploadOutcome {
            success: false,
            media_key: String::new(),
            error: "Refused non-original quality upload flag".to_string(),
            duration: start.elapsed(),
            timed_out: false,
        };
    }

    let mut child = match Command::new(bin)
        .args(&args)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
    {
        Ok(c) => c,
        Err(e) => {
            return UploadOutcome {
                success: false,
                media_key: String::new(),
                error: format!("Failed to spawn {}: {e}", bin.display()),
                duration: start.elapsed(),
                timed_out: false,
            };
        }
    };

    let pid = child.id();
    let initial_read = read_process_io_bytes(pid);
    let timeout_secs = (file_size / 51_200).max(600);
    let timeout = Duration::from_secs(timeout_secs);
    let est_total_secs = (file_size as f64 / 3_145_728.0).max(2.0);
    let mut timed_out = false;

    loop {
        match child.try_wait() {
            Ok(Some(_)) => break,
            Ok(None) => {
                let elapsed = start.elapsed();
                if elapsed >= timeout {
                    timed_out = true;
                    let _ = child.kill();
                    break;
                }
                let current_read = read_process_io_bytes(pid);
                let delta = current_read.saturating_sub(initial_read);
                let (ratio, bytes) = if delta > 0 && file_size > 0 {
                    let clamped = delta.min(file_size);
                    ((clamped as f32 / file_size as f32).clamp(0.01, 0.99), clamped)
                } else {
                    let e = elapsed.as_secs_f64();
                    let r = if e < est_total_secs {
                        ((e / est_total_secs) * 0.90).clamp(0.01, 0.90)
                    } else {
                        let over = e - est_total_secs;
                        0.90 + 0.09 * (1.0 - (-over / est_total_secs.max(30.0)).exp())
                    } as f32;
                    (r, (file_size as f64 * r as f64) as u64)
                };
                on_tick(ratio, bytes, elapsed);
                thread::sleep(Duration::from_millis(250));
            }
            Err(e) => {
                let _ = child.kill();
                return UploadOutcome {
                    success: false,
                    media_key: String::new(),
                    error: format!("Wait error: {e}"),
                    duration: start.elapsed(),
                    timed_out: false,
                };
            }
        }
    }

    let output = match child.wait_with_output() {
        Ok(o) => o,
        Err(e) => {
            return UploadOutcome {
                success: false,
                media_key: String::new(),
                error: format!("Failed to read output: {e}"),
                duration: start.elapsed(),
                timed_out,
            };
        }
    };

    let duration = start.elapsed().max(Duration::from_secs(1));
    let combined = format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    );

    let media_key = extract_json_string(&combined, "mediaKey").unwrap_or_default();
    let mut err_msg = extract_json_string(&combined, "error").unwrap_or_default();
    if err_msg.is_empty() {
        err_msg = extract_json_string(&combined, "message").unwrap_or_default();
    }

    let json_success = combined.contains("\"success\":true")
        || combined.contains("\"success\": true")
        || !media_key.is_empty();

    let success = output.status.success() && !timed_out && err_msg.is_empty() && json_success;
    if !success && err_msg.is_empty() {
        err_msg = if timed_out {
            format!("Timed out after {timeout_secs}s")
        } else {
            let tail: Vec<&str> = combined
                .lines()
                .map(str::trim)
                .filter(|l| !l.is_empty())
                .rev()
                .take(2)
                .collect();
            if tail.is_empty() {
                format!("Exit code {:?}", output.status.code())
            } else {
                tail.into_iter().rev().collect::<Vec<_>>().join(" | ")
            }
        };
    }

    UploadOutcome {
        success,
        media_key,
        error: err_msg,
        duration,
        timed_out,
    }
}

fn extract_json_string(text: &str, key: &str) -> Option<String> {
    let needle = format!("\"{key}\"");
    let pos = text.find(&needle)?;
    let rest = &text[pos + needle.len()..];
    let colon = rest.find(':')?;
    let after_colon = rest[colon + 1..].trim_start();
    let after_quote = after_colon.strip_prefix('"')?;
    let end = after_quote.find('"')?;
    Some(after_quote[..end].to_string())
}

#[cfg(unix)]
fn ensure_executable(bin: &Path) {
    use std::os::unix::fs::PermissionsExt;
    if let Ok(meta) = std::fs::metadata(bin) {
        let mode = meta.permissions().mode();
        if mode & 0o111 == 0 {
            let _ = std::fs::set_permissions(bin, std::fs::Permissions::from_mode(0o755));
        }
    }
}

#[cfg(not(unix))]
fn ensure_executable(_bin: &Path) {}

#[cfg(target_os = "linux")]
fn read_process_io_bytes(pid: u32) -> u64 {
    let Ok(content) = std::fs::read_to_string(format!("/proc/{pid}/io")) else {
        return 0;
    };
    let mut read_bytes = 0u64;
    let mut rchar = 0u64;
    for line in content.lines() {
        if let Some(v) = line.strip_prefix("read_bytes:") {
            read_bytes = v.trim().parse().unwrap_or(0);
        } else if let Some(v) = line.strip_prefix("rchar:") {
            rchar = v.trim().parse().unwrap_or(0);
        }
    }
    rchar.max(read_bytes)
}

#[cfg(not(target_os = "linux"))]
fn read_process_io_bytes(_pid: u32) -> u64 {
    0
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn never_uses_saver_or_quota() {
        let opts = UploadOptions {
            album: Some("Cloud".to_string()),
            account: None,
            proxy: None,
            threads: 4,
            force: false,
            date_from_filename: false,
            pair_live_photos: false,
            exclude_pattern: None,
        };
        let args = build_upload_args(Path::new("/tmp/a.jpg"), &opts, None);
        assert!(!args.contains(&"--saver".to_string()));
        assert!(!args.contains(&"--use-quota".to_string()));
        assert!(args.contains(&"--no-tui".to_string()));
    }
}
