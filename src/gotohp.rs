use crate::config::AppPaths;
use crate::media::compute_sha256;
use anyhow::{anyhow, bail, Context, Result};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread;
use std::time::{Duration, Instant};

#[derive(Debug, Clone)]
pub struct AccountInfo {
    pub email: String,
    pub active: bool,
    #[allow(dead_code)]
    pub raw_line: String,
}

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
    pub timed_out: bool,
}

pub fn find_gotohp_bin(root_dir: &Path) -> Option<PathBuf> {
    let candidates = if cfg!(target_os = "windows") {
        vec!["gotohp-cli-x64.exe", "gotohp-cli.exe"]
    } else if cfg!(target_os = "macos") {
        vec!["gotohp-cli-macos-universal", "gotohp-cli"]
    } else if cfg!(target_arch = "aarch64") {
        vec!["gotohp-cli_arm64", "gotohp-cli_amd64", "gotohp-cli"]
    } else {
        vec!["gotohp-cli_amd64", "gotohp-cli_arm64", "gotohp-cli"]
    };

    for name in candidates {
        let p = root_dir.join(name);
        if p.is_file() {
            return Some(p);
        }
    }
    None
}

pub fn trusted_checksum(binary_name: &str) -> Option<&'static str> {
    match binary_name {
        "gotohp-cli-macos-universal" => {
            Some("d697e23c648881cf5e7db7b93f815f6d3dcbd9d7718a40d0edffee90456b0557")
        }
        "gotohp-cli_amd64" => {
            Some("945021d5dbc36a96f53121eb4f907ace39d9457cea1b43107ed1986441b29030")
        }
        "gotohp-cli-x64.exe" => {
            Some("c272a285a03aeea02a909f0b74d36f84c4a29c235c8dee47f7de75c83f15d2b1")
        }
        "gotohp-x64.exe" => {
            Some("5c3f757b9e6b2ffd83934b59274136cf4e67c000265e2eaaa4f34dca6a821088")
        }
        _ => None,
    }
}

pub fn verify_binary_integrity(bin_path: &Path) -> Result<String> {
    if !bin_path.is_file() {
        bail!("gotohp-cli binary not found at {}", bin_path.display());
    }
    let name = bin_path
        .file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_default();
    let actual = compute_sha256(bin_path)?;
    match trusted_checksum(&name) {
        Some(expected) if actual.eq_ignore_ascii_case(expected) => {
            let short: String = actual.chars().take(16).collect();
            Ok(format!("Verified {name} (SHA-256: {short}...)"))
        }
        Some(expected) => bail!(
            "SHA-256 mismatch for {name}!\nExpected: {expected}\nActual:   {actual}"
        ),
        None => {
            let short: String = actual.chars().take(16).collect();
            Ok(format!("No pinned checksum for {name} (SHA-256: {short}...)"))
        }
    }
}

fn base_command(bin: &Path, paths: &AppPaths) -> Command {
    let mut cmd = Command::new(bin);
    if paths.gotohp_config_path.is_file() {
        cmd.arg("--config").arg(&paths.gotohp_config_path);
    }
    cmd.current_dir(&paths.root_dir);
    cmd
}

/// Builds `gotohp-cli upload` arguments locked to HIGHEST (original) quality.
/// Explicitly NEVER passes `--saver` or `--use-quota`.
pub fn build_upload_args(file_path: &Path, opts: &UploadOptions, config_path: Option<&Path>) -> Vec<String> {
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

    // IMPORTANT: Never pass --saver or --use-quota.
    // Uploads always use Original (highest) quality under Pixel unlimited rules.
    args.push(file_path.to_string_lossy().to_string());
    args
}

pub fn list_accounts(paths: &AppPaths) -> Result<Vec<AccountInfo>> {
    let bin = find_gotohp_bin(&paths.root_dir)
        .ok_or_else(|| anyhow!("gotohp-cli binary not found in {}", paths.root_dir.display()))?;
    let output = base_command(&bin, paths)
        .args(["creds", "list"])
        .output()
        .context("Failed to execute gotohp-cli creds list")?;

    let text = format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    );
    Ok(parse_creds_list(&text))
}

fn parse_creds_list(text: &str) -> Vec<AccountInfo> {
    let mut accounts = Vec::new();
    for line in text.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        if let Some(email) = extract_email(trimmed) {
            let active = trimmed.contains('*');
            accounts.push(AccountInfo {
                email,
                active,
                raw_line: trimmed.to_string(),
            });
        }
    }
    accounts
}

fn extract_email(s: &str) -> Option<String> {
    for token in s.split(|c: char| c.is_whitespace() || c == ',' || c == ';' || c == '(' || c == ')' || c == '[' || c == ']') {
        let t = token.trim_matches(|c: char| c == '*' || c == ':' || c == '"' || c == '\'');
        if let Some((local, domain)) = t.split_once('@') {
            if !local.is_empty() && domain.contains('.') && !domain.ends_with('.') && !domain.starts_with('.') {
                return Some(t.to_string());
            }
        }
    }
    None
}

pub fn add_account(paths: &AppPaths, token: &str) -> Result<String> {
    let token = token.trim();
    if token.is_empty() {
        bail!("OAuth token cannot be empty");
    }
    let bin = find_gotohp_bin(&paths.root_dir)
        .ok_or_else(|| anyhow!("gotohp-cli binary not found in {}", paths.root_dir.display()))?;

    let mut cmd = base_command(&bin, paths);
    cmd.args(["creds", "add", token])
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());

    // Keep config file permissions restricted before/after
    let output = cmd.output().context("Failed to run gotohp-cli creds add")?;
    crate::config::restrict_file_permissions(&paths.gotohp_config_path);

    let combined = format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    )
    .trim()
    .to_string();

    if output.status.success() {
        Ok(if combined.is_empty() {
            "Account added successfully.".to_string()
        } else {
            combined
        })
    } else {
        bail!(
            "Failed to add account: {}",
            if combined.is_empty() {
                "unknown error".to_string()
            } else {
                combined
            }
        )
    }
}

pub fn set_active_account(paths: &AppPaths, email: &str) -> Result<()> {
    let bin = find_gotohp_bin(&paths.root_dir)
        .ok_or_else(|| anyhow!("gotohp-cli binary not found in {}", paths.root_dir.display()))?;
    let output = base_command(&bin, paths)
        .args(["creds", "set", email])
        .output()
        .context("Failed to run gotohp-cli creds set")?;
    crate::config::restrict_file_permissions(&paths.gotohp_config_path);
    if !output.status.success() {
        bail!(
            "Failed to set active account: {}",
            String::from_utf8_lossy(&output.stderr).trim()
        );
    }
    Ok(())
}

pub fn remove_account(paths: &AppPaths, email: &str) -> Result<()> {
    let bin = find_gotohp_bin(&paths.root_dir)
        .ok_or_else(|| anyhow!("gotohp-cli binary not found in {}", paths.root_dir.display()))?;
    let output = base_command(&bin, paths)
        .args(["creds", "remove", email])
        .output()
        .context("Failed to run gotohp-cli creds remove")?;
    crate::config::restrict_file_permissions(&paths.gotohp_config_path);
    if !output.status.success() {
        bail!(
            "Failed to remove account: {}",
            String::from_utf8_lossy(&output.stderr).trim()
        );
    }
    Ok(())
}

pub fn upload_file_highest_quality<F>(
    paths: &AppPaths,
    file_path: &Path,
    file_size: u64,
    opts: &UploadOptions,
    stop_flag: &AtomicBool,
    mut on_progress: F,
) -> UploadOutcome
where
    F: FnMut(f32, u64, Duration),
{
    let start = Instant::now();
    let Some(bin) = find_gotohp_bin(&paths.root_dir) else {
        return UploadOutcome {
            success: false,
            media_key: String::new(),
            error: "gotohp-cli binary not found".to_string(),
            duration: start.elapsed(),
            timed_out: false,
        };
    };

    let cfg = paths
        .gotohp_config_path
        .is_file()
        .then_some(paths.gotohp_config_path.as_path());
    let args = build_upload_args(file_path, opts, cfg);

    // Hard runtime safety guarantee: NEVER upload in compressed Storage Saver mode
    // and NEVER count uploads against account quota.
    if args.iter().any(|a| a == "--saver" || a == "--use-quota") {
        return UploadOutcome {
            success: false,
            media_key: String::new(),
            error: "Refused non-original quality upload flag".to_string(),
            duration: start.elapsed(),
            timed_out: false,
        };
    }

    let mut cmd = Command::new(&bin);
    cmd.args(&args)
        .current_dir(&paths.root_dir)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());

    let mut child = match cmd.spawn() {
        Ok(c) => c,
        Err(e) => {
            return UploadOutcome {
                success: false,
                media_key: String::new(),
                error: format!("Failed to spawn gotohp-cli: {e}"),
                duration: start.elapsed(),
                timed_out: false,
            };
        }
    };

    let pid = child.id();
    let initial_read = read_process_io_bytes(pid);
    let timeout_secs = (file_size / 51_200).max(600);
    let timeout = Duration::from_secs(timeout_secs);
    let est_total_secs = (file_size as f64 / 3_145_728.0).max(3.0);

    let mut timed_out = false;
    loop {
        match child.try_wait() {
            Ok(Some(_)) => break,
            Ok(None) => {
                let elapsed = start.elapsed();
                if elapsed >= timeout || stop_flag.load(Ordering::Relaxed) {
                    timed_out = elapsed >= timeout;
                    let _ = child.kill();
                    break;
                }

                let current_read = read_process_io_bytes(pid);
                let delta = current_read.saturating_sub(initial_read);
                let (ratio, uploaded_bytes) = if delta > 0 && file_size > 0 {
                    let clamped = delta.min(file_size);
                    let r = (clamped as f32 / file_size as f32).clamp(0.01, 0.99);
                    (r, clamped)
                } else {
                    let e = elapsed.as_secs_f64();
                    let r = if e < est_total_secs {
                        ((e / est_total_secs) * 0.90).clamp(0.01, 0.90)
                    } else {
                        let over = e - est_total_secs;
                        let denom = est_total_secs.max(30.0);
                        0.90 + 0.09 * (1.0 - (-over / denom).exp())
                    } as f32;
                    let bytes = (file_size as f64 * r as f64) as u64;
                    (r, bytes)
                };

                on_progress(ratio, uploaded_bytes, elapsed);
                thread::sleep(Duration::from_millis(200));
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
            format!("Timed out after {}s", timeout_secs)
        } else if stop_flag.load(Ordering::Relaxed) {
            "Cancelled by user".to_string()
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

    let _ = std::io::stdout().flush();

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
    fn upload_args_never_use_saver_or_quota() {
        let opts = UploadOptions {
            album: Some("Vacation".to_string()),
            account: Some("user@gmail.com".to_string()),
            proxy: None,
            threads: 4,
            force: false,
            date_from_filename: true,
            pair_live_photos: false,
            exclude_pattern: None,
        };
        let args = build_upload_args(Path::new("/photos/a.jpg"), &opts, None);
        assert!(args.contains(&"--no-tui".to_string()));
        assert!(!args.contains(&"--saver".to_string()));
        assert!(!args.contains(&"--use-quota".to_string()));
        assert!(args.contains(&"--album".to_string()));
        assert!(args.contains(&"Vacation".to_string()));
    }

    #[test]
    fn parse_creds_extracts_active_account() {
        let sample = "Accounts:\n  * user@gmail.com\n    second@example.com\n";
        let list = parse_creds_list(sample);
        assert_eq!(list.len(), 2);
        assert_eq!(list[0].email, "user@gmail.com");
        assert!(list[0].active);
        assert_eq!(list[1].email, "second@example.com");
        assert!(!list[1].active);
    }

    #[test]
    fn extract_json_string_works() {
        let out = r#"{"success": true, "mediaKey": "AF1QipXYZ"}"#;
        assert_eq!(extract_json_string(out, "mediaKey"), Some("AF1QipXYZ".to_string()));
    }
}
