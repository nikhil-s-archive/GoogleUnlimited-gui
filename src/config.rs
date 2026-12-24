use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::collections::HashSet;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SelectedFolder {
    pub path: PathBuf,
    pub enabled: bool,
    #[serde(default)]
    pub album: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppSettings {
    /// Explicitly selected folders ONLY. Starts empty — never auto-adds default user folders.
    #[serde(default)]
    pub selected_folders: Vec<SelectedFolder>,
    /// Minimum media file size in bytes (default: 10 KB, matching original scripts).
    #[serde(default = "default_min_file_size")]
    pub min_file_size_bytes: u64,
    /// Periodic safety sweep interval in minutes (0 disables periodic sweep).
    #[serde(default = "default_sweep_interval_mins")]
    pub sweep_interval_mins: u64,
    /// Optional default album name when a folder doesn't specify one.
    #[serde(default)]
    pub default_album: String,
    /// Whether to pass --date-from-filename to gotohp-cli.
    #[serde(default)]
    pub date_from_filename: bool,
    /// Whether to delete local file after verified upload (disabled by default for safety).
    #[serde(default)]
    pub delete_after_upload: bool,
    /// Optional proxy URL passed to gotohp-cli (--proxy).
    #[serde(default)]
    pub proxy_url: String,
    /// Upload threads passed to gotohp-cli (-t). Defaults to 3.
    #[serde(default = "default_upload_threads")]
    pub upload_threads: u32,
    /// Pair Apple Live Photos (--pair-live-photos).
    #[serde(default)]
    pub pair_live_photos: bool,
    /// Optional exclude directory pattern (-e), e.g. "@eaDir".
    #[serde(default)]
    pub exclude_pattern: String,
    /// Selected account email override (empty = use active gotohp account).
    #[serde(default)]
    pub active_account: String,
    /// Automatically start watching selected folders when the GUI opens.
    #[serde(default)]
    pub auto_start_watch: bool,
}

fn default_min_file_size() -> u64 {
    10 * 1024
}

fn default_sweep_interval_mins() -> u64 {
    15
}

fn default_upload_threads() -> u32 {
    3
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            selected_folders: Vec::new(),
            min_file_size_bytes: default_min_file_size(),
            sweep_interval_mins: default_sweep_interval_mins(),
            default_album: String::new(),
            date_from_filename: false,
            delete_after_upload: false,
            proxy_url: String::new(),
            upload_threads: default_upload_threads(),
            pair_live_photos: false,
            exclude_pattern: String::new(),
            active_account: String::new(),
            auto_start_watch: false,
        }
    }
}

impl AppSettings {
    pub fn enabled_folders(&self) -> Vec<SelectedFolder> {
        self.selected_folders
            .iter()
            .filter(|f| f.enabled)
            .cloned()
            .collect()
    }

    pub fn add_folder(&mut self, path: PathBuf) -> bool {
        let normalized = normalize_path(&path);
        if self
            .selected_folders
            .iter()
            .any(|f| normalize_path(&f.path) == normalized)
        {
            return false;
        }
        self.selected_folders.push(SelectedFolder {
            path: normalized,
            enabled: true,
            album: String::new(),
        });
        true
    }

    pub fn remove_folder(&mut self, idx: usize) {
        if idx < self.selected_folders.len() {
            self.selected_folders.remove(idx);
        }
    }
}

#[derive(Debug, Clone)]
pub struct AppPaths {
    pub root_dir: PathBuf,
    pub db_path: PathBuf,
    pub settings_path: PathBuf,
    pub watch_dirs_path: PathBuf,
    pub gotohp_config_path: PathBuf,
}

impl AppPaths {
    pub fn detect() -> Self {
        let root_dir = detect_root_dir();
        Self {
            db_path: root_dir.join("gphotos.db"),
            settings_path: root_dir.join("gu_settings.json"),
            watch_dirs_path: root_dir.join("watch_dirs.txt"),
            gotohp_config_path: root_dir.join("gotohp.config"),
            root_dir,
        }
    }

    pub fn load_settings(&self) -> AppSettings {
        if self.settings_path.is_file() {
            if let Ok(content) = fs::read_to_string(&self.settings_path) {
                if let Ok(mut settings) = serde_json::from_str::<AppSettings>(&content) {
                    if settings.upload_threads == 0 {
                        settings.upload_threads = default_upload_threads();
                    }
                    return settings;
                }
            }
        }

        // First run: import explicit folders from watch_dirs.txt ONLY if it exists.
        // Never auto-add default user folders (Pictures, Downloads, etc.).
        let mut settings = AppSettings::default();
        if self.watch_dirs_path.is_file() {
            for p in read_watch_dirs_txt(&self.watch_dirs_path) {
                settings.add_folder(p);
            }
        }
        settings
    }

    pub fn save_settings(&self, settings: &AppSettings) -> Result<()> {
        let json = serde_json::to_string_pretty(settings)
            .context("Failed to serialize application settings")?;
        fs::write(&self.settings_path, json).with_context(|| {
            format!(
                "Failed to write settings file {}",
                self.settings_path.display()
            )
        })?;
        restrict_file_permissions(&self.settings_path);

        // Keep watch_dirs.txt synchronized with enabled selected folders
        self.write_watch_dirs_txt(settings)?;
        Ok(())
    }

    fn write_watch_dirs_txt(&self, settings: &AppSettings) -> Result<()> {
        let mut lines = vec![
            "# Managed by GoogleUnlimited Rust GUI (selected folders only)".to_string(),
            "# Only enabled directories listed below are monitored and backed up.".to_string(),
        ];
        for folder in &settings.selected_folders {
            if folder.enabled {
                lines.push(folder.path.to_string_lossy().to_string());
            } else {
                lines.push(format!("# [disabled] {}", folder.path.to_string_lossy()));
            }
        }
        lines.push(String::new());
        fs::write(&self.watch_dirs_path, lines.join("\n")).with_context(|| {
            format!(
                "Failed to write watch_dirs.txt at {}",
                self.watch_dirs_path.display()
            )
        })?;
        restrict_file_permissions(&self.watch_dirs_path);
        Ok(())
    }
}

fn detect_root_dir() -> PathBuf {
    let cwd = std::env::current_dir().unwrap_or_else(|_| PathBuf::from("."));
    if contains_gotohp_or_db(&cwd) {
        return cwd;
    }

    if let Ok(exe) = std::env::current_exe() {
        let mut dir = exe.parent();
        for _ in 0..4 {
            if let Some(d) = dir {
                if contains_gotohp_or_db(d) {
                    return d.to_path_buf();
                }
                dir = d.parent();
            } else {
                break;
            }
        }
        if let Some(parent) = exe.parent() {
            return parent.to_path_buf();
        }
    }

    cwd
}

fn contains_gotohp_or_db(dir: &Path) -> bool {
    let markers = [
        "gotohp-cli_amd64",
        "gotohp-cli_arm64",
        "gotohp-cli-macos-universal",
        "gotohp-cli-x64.exe",
        "gphotos.db",
        "gotohp.config",
    ];
    markers.iter().any(|m| dir.join(m).exists())
}

pub fn normalize_path(path: &Path) -> PathBuf {
    fs::canonicalize(path).unwrap_or_else(|_| path.to_path_buf())
}

/// Safely expands `~`, `~/...`, `$VAR`, and `${VAR}` without executing shell expressions.
pub fn expand_watch_path(raw: &str) -> PathBuf {
    let trimmed = raw.trim();
    let mut remaining = trimmed.to_string();

    if remaining == "~" {
        if let Some(home) = dirs::home_dir() {
            return home;
        }
    } else if let Some(rest) = remaining.strip_prefix("~/") {
        if let Some(home) = dirs::home_dir() {
            remaining = format!("{}/{}", home.to_string_lossy(), rest);
        }
    }

    let chars: Vec<char> = remaining.chars().collect();
    let mut expanded = String::with_capacity(remaining.len());
    let mut i = 0;

    while i < chars.len() {
        if chars[i] == '$' && i + 1 < chars.len() {
            if chars[i + 1] == '{' {
                if let Some(close_rel) = chars[i + 2..].iter().position(|&c| c == '}') {
                    let name: String = chars[i + 2..i + 2 + close_rel].iter().collect();
                    if is_valid_env_name(&name) {
                        if let Ok(val) = std::env::var(&name) {
                            expanded.push_str(&val);
                        } else {
                            expanded.push_str(&format!("${{{name}}}"));
                        }
                        i = i + 2 + close_rel + 1;
                        continue;
                    }
                }
            } else if is_env_start(chars[i + 1]) {
                let start = i + 1;
                let mut end = start + 1;
                while end < chars.len() && is_env_char(chars[end]) {
                    end += 1;
                }
                let name: String = chars[start..end].iter().collect();
                if let Ok(val) = std::env::var(&name) {
                    expanded.push_str(&val);
                } else {
                    expanded.push('$');
                    expanded.push_str(&name);
                }
                i = end;
                continue;
            }
        }
        expanded.push(chars[i]);
        i += 1;
    }

    PathBuf::from(expanded)
}

fn is_env_start(c: char) -> bool {
    c.is_ascii_alphabetic() || c == '_'
}

fn is_env_char(c: char) -> bool {
    c.is_ascii_alphanumeric() || c == '_'
}

fn is_valid_env_name(name: &str) -> bool {
    let mut chars = name.chars();
    match chars.next() {
        Some(c) if is_env_start(c) => chars.all(is_env_char),
        _ => false,
    }
}

pub fn read_watch_dirs_txt(path: &Path) -> Vec<PathBuf> {
    let Ok(content) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        let expanded = expand_watch_path(trimmed);
        let norm = normalize_path(&expanded);
        if seen.insert(norm.clone()) {
            out.push(norm);
        }
    }
    out
}

#[cfg(unix)]
pub fn restrict_file_permissions(path: &Path) {
    use std::os::unix::fs::PermissionsExt;
    if path.exists() {
        let _ = fs::set_permissions(path, fs::Permissions::from_mode(0o600));
    }
}

#[cfg(not(unix))]
pub fn restrict_file_permissions(_path: &Path) {}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_settings_has_no_selected_folders() {
        let s = AppSettings::default();
        assert!(
            s.selected_folders.is_empty(),
            "App must NOT auto-select default folders"
        );
    }

    #[test]
    fn add_folder_deduplicates() {
        let mut s = AppSettings::default();
        let p = PathBuf::from("/tmp");
        assert!(s.add_folder(p.clone()));
        assert!(!s.add_folder(p));
        assert_eq!(s.selected_folders.len(), 1);
    }

    #[test]
    fn expand_watch_path_handles_env_vars_safely() {
        std::env::set_var("GU_TEST_VAR", "/custom/media");
        assert_eq!(
            expand_watch_path("$GU_TEST_VAR/Photos"),
            PathBuf::from("/custom/media/Photos")
        );
        assert_eq!(
            expand_watch_path("${GU_TEST_VAR}/Videos"),
            PathBuf::from("/custom/media/Videos")
        );
        assert_eq!(
            expand_watch_path("$GU_NONEXISTENT_XYZ/a"),
            PathBuf::from("$GU_NONEXISTENT_XYZ/a")
        );
        assert_eq!(
            expand_watch_path("$(whoami)/photos"),
            PathBuf::from("$(whoami)/photos")
        );
    }
}
