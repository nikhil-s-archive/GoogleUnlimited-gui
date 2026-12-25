use crate::config::{expand_watch_path, AppPaths, AppSettings};
use crate::db::{Database, DbStats, LogRecord, RetryRecord, UploadRecord};
use crate::gotohp::{
    add_account, find_gotohp_bin, list_accounts, remove_account, set_active_account,
    verify_binary_integrity, AccountInfo,
};
use crate::icons;
use crate::media::{folder_media_stats, format_bytes, scan_folder, SUPPORTED_EXTENSIONS};
use crate::thumbs::{
    can_preview_extension, format_duration, is_gif_extension, is_raw_extension, is_video_extension,
    ThumbnailLoader,
};
use crate::worker::{
    ActiveUploadInfo, QueueProgress, WorkerCommand, WorkerEvent, WorkerHandle,
};
use crossbeam_channel::{unbounded, Receiver, Sender};
use eframe::egui::{
    self, pos2, Align2, Color32, CornerRadius, FontId, Key, Rect, RichText, Sense, Stroke,
    StrokeKind, TextureHandle, Vec2,
};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs;
use std::panic::catch_unwind;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::thread;
use std::time::{Duration, Instant, UNIX_EPOCH};

// Solid Google Photos Dark Mode palette (opaque, high contrast, zero transparency)
const BG_CHROME: Color32 = Color32::from_rgb(19, 19, 20); // #131314
const BG_SURFACE: Color32 = Color32::from_rgb(27, 28, 29); // #1B1C1D
const BG_SEARCH: Color32 = Color32::from_rgb(40, 42, 44); // #282A2C
const BG_CARD: Color32 = Color32::from_rgb(36, 38, 40); // #242628
const BG_CONTROL: Color32 = Color32::from_rgb(48, 50, 54); // #303236
const BG_CONTROL_HOVER: Color32 = Color32::from_rgb(64, 68, 74);
const BG_NAV_ACTIVE: Color32 = Color32::from_rgb(0, 74, 119); // #004A77
const BG_NAV_HOVER: Color32 = Color32::from_rgb(36, 38, 40);
const BG_BADGE: Color32 = Color32::from_rgb(20, 21, 24);
const BORDER_SUBTLE: Color32 = Color32::from_rgb(56, 58, 62);
const BORDER_OUTLINE: Color32 = Color32::from_rgb(112, 117, 122);

const TEXT_PRIMARY: Color32 = Color32::from_rgb(232, 234, 237);
const TEXT_SECONDARY: Color32 = Color32::from_rgb(196, 199, 197);
const TEXT_MUTED: Color32 = Color32::from_rgb(154, 160, 166);
const TEXT_NAV_ACTIVE: Color32 = Color32::from_rgb(194, 231, 255);

const ACCENT_BLUE: Color32 = Color32::from_rgb(168, 199, 250);
const ACCENT_BLUE_SOLID: Color32 = Color32::from_rgb(11, 87, 208);
const ACCENT_GREEN_BG: Color32 = Color32::from_rgb(22, 58, 36);
const ACCENT_GREEN: Color32 = Color32::from_rgb(129, 201, 149);
const ACCENT_AMBER_BG: Color32 = Color32::from_rgb(64, 48, 16);
const ACCENT_AMBER: Color32 = Color32::from_rgb(253, 214, 99);
const ACCENT_RED_BG: Color32 = Color32::from_rgb(72, 28, 28);
const ACCENT_RED: Color32 = Color32::from_rgb(242, 139, 130);

const RADIUS_TILE: u8 = 12;
const RADIUS_LIGHTBOX_IMG: u8 = 14;
const THUMB_MAX_DIM: u32 = 460;
const FULL_MAX_DIM: u32 = 1600;

#[derive(Debug, Clone, PartialEq, Eq)]
enum View {
    Photos,
    Updates,
    ManageFolders,
    Screenshots,
    Videos,
    RawAndGifs,
    RecentlyAdded,
    Folder(PathBuf),
    Accounts,
    Settings,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum LogFilter {
    All,
    Ok,
    Info,
    Warn,
    Error,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum GalleryStatusFilter {
    All,
    NotBackedUp,
    BackedUp,
    Skipped,
}

impl LogFilter {
    fn as_db_param(self) -> Option<&'static str> {
        match self {
            LogFilter::All => None,
            LogFilter::Ok => Some("OK"),
            LogFilter::Info => Some("INFO"),
            LogFilter::Warn => Some("WARN"),
            LogFilter::Error => Some("ERROR"),
        }
    }
}

struct Toast {
    message: String,
    is_error: bool,
    created_at: Instant,
}

#[derive(Debug, Clone)]
struct LocalMediaItem {
    path: String,
    file_name: String,
    file_size: u64,
    modified_at: String,
}

#[derive(Debug, Clone)]
struct GalleryItem {
    path: String,
    file_name: String,
    file_size: u64,
    date_time: String,
    uploaded: bool,
    skipped: bool,
    media_key: String,
    content_hash: String,
}

struct DbSnapshot {
    stats: Option<DbStats>,
    uploads: Option<Vec<UploadRecord>>,
    retries: Option<Vec<RetryRecord>>,
    logs: Option<Vec<LogRecord>>,
    skipped: Option<HashSet<String>>,
}

pub struct GoogleUnlimitedApp {
    paths: AppPaths,
    settings: AppSettings,
    db: Option<Database>,
    worker: WorkerHandle,
    thumb_loader: ThumbnailLoader,

    // Non-blocking background folder picker (prevents Wayland freezes/crashes)
    pick_tx: Sender<Option<PathBuf>>,
    pick_rx: Receiver<Option<PathBuf>>,
    picking_folder: bool,

    // Non-blocking background local-folder scanner (all files in selected folders)
    scan_tx: Sender<Vec<LocalMediaItem>>,
    scan_rx: Receiver<Vec<LocalMediaItem>>,
    scanning_local: bool,
    local_files: Vec<LocalMediaItem>,

    // Non-blocking background DB refresh (prevents UI freezes under SQLite lock)
    db_tx: Sender<DbSnapshot>,
    db_rx: Receiver<DbSnapshot>,
    refreshing_db: bool,

    // Non-blocking background account list refresh (prevents UI freezes on gotohp-cli)
    acct_tx: Sender<Result<Vec<AccountInfo>, String>>,
    acct_rx: Receiver<Result<Vec<AccountInfo>, String>>,
    refreshing_accounts: bool,

    // Non-blocking background folder stats calculator (prevents UI freezes on WalkDir)
    fstats_tx: Sender<(PathBuf, (usize, u64))>,
    fstats_rx: Receiver<(PathBuf, (usize, u64))>,

    view: View,
    watching: bool,
    status_text: String,
    active_upload: Option<ActiveUploadInfo>,
    queue_count: usize,
    queue_progress: QueueProgress,
    session_uploaded: u64,
    session_failed: u64,
    session_skipped: u64,

    // Cached DB data
    stats: DbStats,
    all_uploads: Vec<UploadRecord>,
    retries: Vec<RetryRecord>,
    logs: Vec<LogRecord>,
    log_filter: LogFilter,
    skipped_paths: HashSet<String>,

    // Search, filter, multi-select & gallery state
    search_query: String,
    last_search_query: String,
    focus_search_next: bool,
    gallery_status_filter: GalleryStatusFilter,
    selected_paths: HashSet<String>,
    selection_album_input: String,
    row_height: f32,
    lightbox_path: Option<String>,
    selected_idx: Option<usize>,
    scroll_selected_into_view: bool,
    last_approx_cols: usize,
    pending_scroll_delta: f32,
    scroll_to_top: bool,
    scroll_to_bottom: bool,
    show_help_modal: bool,
    gallery_dirty: bool,
    cached_gallery: Vec<GalleryItem>,
    cached_groups: Vec<(String, String, Vec<GalleryItem>)>, // (date_key, formatted_heading, items)
    thumb_textures: HashMap<String, TextureHandle>,
    thumb_failed: HashSet<String>,
    thumb_requested: HashSet<String>,
    full_textures: HashMap<String, TextureHandle>,
    full_failed: HashSet<String>,
    full_requested: HashSet<String>,
    image_dims: HashMap<String, (u32, u32)>,
    video_durations: HashMap<String, String>,

    // Folder management state
    manual_folder_input: String,
    folder_stats_cache: HashMap<PathBuf, (usize, u64)>,

    // Account state
    accounts: Vec<AccountInfo>,
    oauth_token_input: String,
    account_status: Option<(bool, String)>,

    // Binary info
    gotohp_bin_path: Option<PathBuf>,
    integrity_status: Option<(bool, String)>,

    // Transient toast
    toast: Option<Toast>,
    last_refresh: Instant,
}

impl GoogleUnlimitedApp {
    pub fn new(cc: &eframe::CreationContext<'_>) -> Self {
        apply_google_photos_theme(&cc.egui_ctx);

        let paths = AppPaths::detect();
        let settings = paths.load_settings();
        let db = Database::open(&paths.db_path).ok();
        let gotohp_bin_path = find_gotohp_bin(&paths.root_dir);
        let worker = WorkerHandle::spawn(paths.clone());
        let thumb_loader = ThumbnailLoader::spawn(3);
        let (pick_tx, pick_rx) = unbounded();
        let (scan_tx, scan_rx) = unbounded();
        let (db_tx, db_rx) = unbounded();
        let (acct_tx, acct_rx) = unbounded();
        let (fstats_tx, fstats_rx) = unbounded();

        let mut app = Self {
            paths,
            settings,
            db,
            worker,
            thumb_loader,
            pick_tx,
            pick_rx,
            picking_folder: false,
            scan_tx,
            scan_rx,
            scanning_local: false,
            local_files: Vec::new(),
            db_tx,
            db_rx,
            refreshing_db: false,
            acct_tx,
            acct_rx,
            refreshing_accounts: false,
            fstats_tx,
            fstats_rx,
            view: View::Photos,
            watching: false,
            status_text: "Ready".to_string(),
            active_upload: None,
            queue_count: 0,
            queue_progress: QueueProgress::default(),
            session_uploaded: 0,
            session_failed: 0,
            session_skipped: 0,
            stats: DbStats::default(),
            all_uploads: Vec::new(),
            retries: Vec::new(),
            logs: Vec::new(),
            log_filter: LogFilter::All,
            skipped_paths: HashSet::new(),
            search_query: String::new(),
            last_search_query: String::new(),
            focus_search_next: false,
            gallery_status_filter: GalleryStatusFilter::All,
            selected_paths: HashSet::new(),
            selection_album_input: String::new(),
            row_height: 196.0,
            lightbox_path: None,
            selected_idx: None,
            scroll_selected_into_view: false,
            last_approx_cols: 4,
            pending_scroll_delta: 0.0,
            scroll_to_top: false,
            scroll_to_bottom: false,
            show_help_modal: false,
            gallery_dirty: true,
            cached_gallery: Vec::new(),
            cached_groups: Vec::new(),
            thumb_textures: HashMap::new(),
            thumb_failed: HashSet::new(),
            thumb_requested: HashSet::new(),
            full_textures: HashMap::new(),
            full_failed: HashSet::new(),
            full_requested: HashSet::new(),
            image_dims: HashMap::new(),
            video_durations: HashMap::new(),
            manual_folder_input: String::new(),
            folder_stats_cache: HashMap::new(),
            accounts: Vec::new(),
            oauth_token_input: String::new(),
            account_status: None,
            gotohp_bin_path,
            integrity_status: None,
            toast: None,
            last_refresh: Instant::now(),
        };

        app.refresh_db_data();
        app.refresh_accounts();
        app.trigger_local_scan();

        if app.settings.enabled_folders().is_empty() {
            app.status_text = "Click + to select folders to back up in Original Quality".to_string();
        } else if app.settings.auto_start_watch {
            app.worker
                .send(WorkerCommand::StartWatch(app.settings.clone()));
        }

        app
    }

    fn open_folder_picker_async(&mut self) {
        if self.picking_folder {
            return;
        }
        self.picking_folder = true;
        let tx = self.pick_tx.clone();
        thread::spawn(move || {
            let picked = catch_unwind(|| rfd::FileDialog::new().pick_folder())
                .ok()
                .flatten();
            let _ = tx.send(picked);
        });
    }

    fn poll_folder_picker(&mut self) {
        while let Ok(res) = self.pick_rx.try_recv() {
            self.picking_folder = false;
            if let Some(folder) = res {
                self.add_folder_path(folder);
            }
        }
    }

    fn trigger_local_scan(&mut self) {
        if self.scanning_local {
            return;
        }
        let folders: Vec<PathBuf> = self
            .settings
            .selected_folders
            .iter()
            .map(|f| f.path.clone())
            .collect();
        if folders.is_empty() {
            self.local_files.clear();
            self.gallery_dirty = true;
            return;
        }
        self.scanning_local = true;
        let min_bytes = self.settings.min_file_size_bytes;
        let exclude = self.settings.exclude_pattern.clone();
        let tx = self.scan_tx.clone();
        thread::spawn(move || {
            let mut items = Vec::new();
            let mut seen = HashSet::new();
            for folder in folders {
                for p in scan_folder(&folder, min_bytes, &exclude) {
                    let path_str = p.to_string_lossy().to_string();
                    if !seen.insert(path_str.clone()) {
                        continue;
                    }
                    let Ok(meta) = fs::metadata(&p) else {
                        continue;
                    };
                    let file_name = p
                        .file_name()
                        .map(|n| n.to_string_lossy().to_string())
                        .unwrap_or_default();
                    let modified_at = meta
                        .modified()
                        .ok()
                        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                        .map(|d| format_unix_timestamp(d.as_secs()))
                        .unwrap_or_else(|| "Unknown".to_string());
                    items.push(LocalMediaItem {
                        path: path_str,
                        file_name,
                        file_size: meta.len(),
                        modified_at,
                    });
                }
            }
            let _ = tx.send(items);
        });
    }

    fn poll_local_scan(&mut self) {
        let mut updated = false;
        while let Ok(items) = self.scan_rx.try_recv() {
            self.scanning_local = false;
            self.local_files = items;
            updated = true;
        }
        if updated {
            self.gallery_dirty = true;
        }
    }

    fn ensure_db(&mut self) -> Option<&Database> {
        if self.db.is_none() {
            self.db = Database::open(&self.paths.db_path).ok();
        }
        self.db.as_ref()
    }

    fn show_toast(&mut self, message: impl Into<String>, is_error: bool) {
        self.toast = Some(Toast {
            message: message.into(),
            is_error,
            created_at: Instant::now(),
        });
    }

    fn save_settings(&mut self) {
        if let Err(e) = self.paths.save_settings(&self.settings) {
            self.show_toast(format!("Failed to save settings: {e}"), true);
        } else {
            self.worker
                .send(WorkerCommand::UpdateSettings(self.settings.clone()));
            self.trigger_local_scan();
        }
    }

    fn refresh_db_data(&mut self) {
        if self.refreshing_db {
            return;
        }
        self.refreshing_db = true;
        self.last_refresh = Instant::now();
        let db_path = self.paths.db_path.clone();
        let filter = self.log_filter.as_db_param().map(str::to_string);
        let tx = self.db_tx.clone();
        thread::spawn(move || {
            let snap = match Database::open(&db_path) {
                Ok(db) => DbSnapshot {
                    stats: db.stats().ok(),
                    uploads: db.all_uploads().ok(),
                    retries: db.list_pending_retries().ok(),
                    logs: db.recent_logs(200, filter.as_deref()).ok(),
                    skipped: db.all_skipped().ok(),
                },
                Err(_) => DbSnapshot {
                    stats: None,
                    uploads: None,
                    retries: None,
                    logs: None,
                    skipped: None,
                },
            };
            let _ = tx.send(snap);
        });
    }

    fn poll_db_refresh(&mut self) {
        while let Ok(snap) = self.db_rx.try_recv() {
            self.refreshing_db = false;
            if let Some(s) = snap.stats {
                self.stats = s;
            }
            if let Some(u) = snap.uploads {
                if u.len() != self.all_uploads.len()
                    || u.first().map(|x| &x.path) != self.all_uploads.first().map(|x| &x.path)
                {
                    self.gallery_dirty = true;
                }
                self.all_uploads = u;
            }
            if let Some(r) = snap.retries {
                self.retries = r;
            }
            if let Some(l) = snap.logs {
                self.logs = l;
            }
            if let Some(sk) = snap.skipped {
                if sk != self.skipped_paths {
                    self.skipped_paths = sk;
                    self.gallery_dirty = true;
                }
            }
        }
    }

    fn mark_paths_skipped(&mut self, paths: Vec<String>) {
        if paths.is_empty() {
            return;
        }
        let count = paths.len();
        for p in &paths {
            self.skipped_paths.insert(p.clone());
        }
        self.gallery_dirty = true;
        let db_path = self.paths.db_path.clone();
        thread::spawn(move || {
            if let Ok(db) = Database::open(&db_path) {
                for p in paths {
                    let _ = db.mark_skipped(&p);
                }
            }
        });
        self.show_toast(format!("Skipped {count} item(s) from backup"), false);
    }

    fn unmark_paths_skipped(&mut self, paths: Vec<String>) {
        if paths.is_empty() {
            return;
        }
        let count = paths.len();
        for p in &paths {
            self.skipped_paths.remove(p);
        }
        self.gallery_dirty = true;
        let db_path = self.paths.db_path.clone();
        thread::spawn(move || {
            if let Ok(db) = Database::open(&db_path) {
                for p in paths {
                    let _ = db.unmark_skipped(&p);
                }
            }
        });
        self.show_toast(format!("Unskipped {count} item(s) (included in backup)"), false);
    }

    fn upload_selected_paths(&mut self, paths: Vec<String>, album: String) {
        let local_paths: Vec<PathBuf> = paths
            .into_iter()
            .map(PathBuf::from)
            .filter(|p| p.is_file())
            .collect();
        if local_paths.is_empty() {
            self.show_toast("No local files available in selection", true);
            return;
        }
        self.worker.send(WorkerCommand::UploadSelected {
            settings: self.settings.clone(),
            paths: local_paths,
            album,
            force: false,
        });
    }

    fn refresh_accounts(&mut self) {
        if self.refreshing_accounts {
            return;
        }
        self.refreshing_accounts = true;
        let paths = self.paths.clone();
        let tx = self.acct_tx.clone();
        thread::spawn(move || {
            let res = list_accounts(&paths).map_err(|e| e.to_string());
            let _ = tx.send(res);
        });
    }

    fn poll_accounts_refresh(&mut self) {
        while let Ok(res) = self.acct_rx.try_recv() {
            self.refreshing_accounts = false;
            match res {
                Ok(list) => self.accounts = list,
                Err(e) => {
                    self.account_status = Some((false, format!("Could not list accounts: {e}")));
                }
            }
        }
    }

    fn refresh_folder_stats(&mut self, path: &PathBuf) {
        let p = path.clone();
        let min_bytes = self.settings.min_file_size_bytes;
        let exclude = self.settings.exclude_pattern.clone();
        let tx = self.fstats_tx.clone();
        thread::spawn(move || {
            let stats = folder_media_stats(&p, min_bytes, &exclude);
            let _ = tx.send((p, stats));
        });
    }

    fn poll_folder_stats(&mut self) {
        while let Ok((p, stats)) = self.fstats_rx.try_recv() {
            self.folder_stats_cache.insert(p, stats);
        }
    }

    fn add_folder_path(&mut self, path: PathBuf) {
        if !path.is_dir() {
            self.show_toast(format!("Folder does not exist: {}", path.display()), true);
            return;
        }
        if self.settings.add_folder(path.clone()) {
            self.refresh_folder_stats(&path);
            self.save_settings();
            self.show_toast(format!("Added {}", folder_short_name(&path)), false);
        } else {
            self.show_toast("Folder is already selected", true);
        }
    }

    fn toggle_backup_watch(&mut self) {
        if self.watching {
            self.worker.request_stop_current();
            self.worker.send(WorkerCommand::StopWatch);
        } else if self.settings.enabled_folders().is_empty() {
            self.view = View::ManageFolders;
            self.show_toast("Select at least one folder to back up", true);
        } else {
            self.worker
                .send(WorkerCommand::StartWatch(self.settings.clone()));
        }
    }

    fn switch_view(&mut self, target: View) {
        if self.view != target {
            self.view = target;
            self.gallery_dirty = true;
            self.selected_idx = None;
            self.scroll_to_top = true;
        }
        self.refresh_db_data();
    }

    fn handle_shortcuts(&mut self, ctx: &egui::Context) {
        if self.lightbox_path.is_some() {
            return;
        }
        let typing = ctx.wants_keyboard_input();

        let mut new_view: Option<View> = None;
        let mut trigger_add = false;
        let mut trigger_backup = false;
        let mut trigger_refresh = false;
        let mut open_selected = false;

        ctx.input(|i| {
            if i.key_pressed(Key::Escape) {
                if self.show_help_modal {
                    self.show_help_modal = false;
                } else if !self.search_query.is_empty() {
                    self.search_query.clear();
                    self.gallery_dirty = true;
                } else if self.selected_idx.is_some() {
                    self.selected_idx = None;
                }
                return;
            }

            if i.modifiers.command && i.key_pressed(Key::F) {
                self.focus_search_next = true;
                return;
            }
            if i.modifiers.command && i.key_pressed(Key::Comma) {
                new_view = Some(View::Settings);
                return;
            }
            if i.modifiers.command && i.key_pressed(Key::A) && !typing {
                trigger_add = true;
                return;
            }

            if typing {
                return;
            }

            if i.key_pressed(Key::Slash) {
                self.focus_search_next = true;
            } else if i.key_pressed(Key::Questionmark)
                || (i.modifiers.shift && i.key_pressed(Key::Slash))
            {
                self.show_help_modal = !self.show_help_modal;
            } else if i.key_pressed(Key::Num1) {
                new_view = Some(View::Photos);
            } else if i.key_pressed(Key::Num2) {
                new_view = Some(View::Updates);
            } else if i.key_pressed(Key::Num3) {
                new_view = Some(View::ManageFolders);
            } else if i.key_pressed(Key::Num4) {
                new_view = Some(View::Screenshots);
            } else if i.key_pressed(Key::Num5) {
                new_view = Some(View::Videos);
            } else if i.key_pressed(Key::Num6) {
                new_view = Some(View::RawAndGifs);
            } else if i.key_pressed(Key::Num7) {
                new_view = Some(View::RecentlyAdded);
            } else if i.key_pressed(Key::B) {
                trigger_backup = true;
            } else if i.key_pressed(Key::R) {
                trigger_refresh = true;
            } else if i.key_pressed(Key::Plus) || i.key_pressed(Key::Equals) {
                self.row_height = (self.row_height + 24.0).clamp(110.0, 320.0);
            } else if i.key_pressed(Key::Minus) {
                self.row_height = (self.row_height - 24.0).clamp(110.0, 320.0);
            } else if i.key_pressed(Key::PageDown) {
                self.pending_scroll_delta -= 560.0;
            } else if i.key_pressed(Key::PageUp) {
                self.pending_scroll_delta += 560.0;
            } else if i.key_pressed(Key::Home) {
                self.scroll_to_top = true;
                if !self.cached_gallery.is_empty() && self.is_gallery_view() {
                    self.selected_idx = Some(0);
                }
            } else if i.key_pressed(Key::End) {
                self.scroll_to_bottom = true;
                if !self.cached_gallery.is_empty() && self.is_gallery_view() {
                    self.selected_idx = Some(self.cached_gallery.len() - 1);
                }
            } else if self.is_gallery_view() && !self.cached_gallery.is_empty() {
                let len = self.cached_gallery.len();
                let cols = self.last_approx_cols.max(1);
                if i.key_pressed(Key::ArrowRight) || i.key_pressed(Key::L) {
                    let next = self.selected_idx.map(|idx| (idx + 1).min(len - 1)).unwrap_or(0);
                    self.selected_idx = Some(next);
                    self.scroll_selected_into_view = true;
                } else if i.key_pressed(Key::ArrowLeft) || i.key_pressed(Key::H) {
                    let prev = self.selected_idx.map(|idx| idx.saturating_sub(1)).unwrap_or(0);
                    self.selected_idx = Some(prev);
                    self.scroll_selected_into_view = true;
                } else if i.key_pressed(Key::ArrowDown) || i.key_pressed(Key::J) {
                    if let Some(idx) = self.selected_idx {
                        self.selected_idx = Some((idx + cols).min(len - 1));
                        self.scroll_selected_into_view = true;
                    } else {
                        self.pending_scroll_delta -= 220.0;
                    }
                } else if i.key_pressed(Key::ArrowUp) || i.key_pressed(Key::K) {
                    if let Some(idx) = self.selected_idx {
                        self.selected_idx = Some(idx.saturating_sub(cols));
                        self.scroll_selected_into_view = true;
                    } else {
                        self.pending_scroll_delta += 220.0;
                    }
                } else if i.key_pressed(Key::Enter) || i.key_pressed(Key::Space) {
                    if self.selected_idx.is_some() {
                        open_selected = true;
                    }
                }
            }
        });

        if let Some(v) = new_view {
            self.switch_view(v);
        }
        if trigger_add {
            self.open_folder_picker_async();
        }
        if trigger_backup {
            self.toggle_backup_watch();
        }
        if trigger_refresh {
            self.refresh_db_data();
            self.trigger_local_scan();
            self.show_toast("Refreshed library", false);
        }
        if open_selected {
            if let Some(idx) = self.selected_idx {
                if let Some(item) = self.cached_gallery.get(idx) {
                    self.lightbox_path = Some(item.path.clone());
                }
            }
        }
    }

    fn poll_worker_events(&mut self) {
        let mut need_refresh = false;
        while let Ok(evt) = self.worker.rx.try_recv() {
            match evt {
                WorkerEvent::WatchingChanged(w) => self.watching = w,
                WorkerEvent::StatusText(t) => self.status_text = t,
                WorkerEvent::ActiveUpload(info) => self.active_upload = info,
                WorkerEvent::QueueCount(c) => self.queue_count = c,
                WorkerEvent::QueueProgress(p) => self.queue_progress = p,
                WorkerEvent::SessionCounts {
                    uploaded,
                    failed,
                    skipped,
                } => {
                    self.session_uploaded = uploaded;
                    self.session_failed = failed;
                    self.session_skipped = skipped;
                }
                WorkerEvent::DataUpdated => need_refresh = true,
                WorkerEvent::Toast { is_error, message } => self.show_toast(message, is_error),
            }
        }
        if need_refresh {
            self.refresh_db_data();
        }
    }

    fn poll_thumbnails(&mut self, ctx: &egui::Context) -> bool {
        let mut loaded_any = false;
        while let Some(res) = self.thumb_loader.try_recv() {
            if let Some(dims) = res.dimensions {
                self.image_dims.insert(res.path.clone(), dims);
            }
            if let Some(dur) = res.duration_secs {
                let formatted = format_duration(dur);
                if !formatted.is_empty() {
                    self.video_durations.insert(res.path.clone(), formatted);
                }
            }
            if res.max_dim <= THUMB_MAX_DIM {
                match res.image {
                    Some(color_img) => {
                        if color_img.size[0] > 0 && color_img.size[1] > 0 {
                            let tex = ctx.load_texture(
                                format!("thumb:{}", res.path),
                                color_img,
                                egui::TextureOptions::LINEAR,
                            );
                            self.thumb_textures.insert(res.path, tex);
                        } else {
                            self.thumb_failed.insert(res.path);
                        }
                    }
                    None => {
                        self.thumb_failed.insert(res.path);
                    }
                }
            } else {
                match res.image {
                    Some(color_img) => {
                        if color_img.size[0] > 0 && color_img.size[1] > 0 {
                            let tex = ctx.load_texture(
                                format!("full:{}", res.path),
                                color_img,
                                egui::TextureOptions::LINEAR,
                            );
                            self.full_textures.insert(res.path, tex);
                        } else {
                            self.full_failed.insert(res.path);
                        }
                    }
                    None => {
                        self.full_failed.insert(res.path);
                    }
                }
            }
            loaded_any = true;
        }
        loaded_any
    }

    fn rebuild_gallery_cache_if_needed(&mut self) {
        if self.search_query != self.last_search_query {
            self.last_search_query = self.search_query.clone();
            self.gallery_dirty = true;
        }
        if !self.gallery_dirty {
            return;
        }
        self.gallery_dirty = false;

        let list = self.compute_gallery_items();
        let mut groups: BTreeMap<String, Vec<GalleryItem>> = BTreeMap::new();
        for item in &list {
            let date_key = item
                .date_time
                .split_whitespace()
                .next()
                .unwrap_or("Unknown")
                .to_string();
            groups.entry(date_key).or_default().push(item.clone());
        }

        self.cached_groups = groups
            .into_iter()
            .rev()
            .map(|(k, items)| {
                let heading = format_gphotos_date(&k);
                (k, heading, items)
            })
            .collect();
        self.cached_gallery = list;
    }

    fn compute_gallery_items(&self) -> Vec<GalleryItem> {
        let query = self.search_query.trim().to_lowercase();

        // Build dedup sets from uploaded DB records
        let mut uploaded_paths: HashSet<String> = HashSet::new();
        let mut uploaded_name_size: HashSet<(String, u64)> = HashSet::new();
        let mut combined: Vec<GalleryItem> = Vec::with_capacity(
            self.all_uploads.len() + self.local_files.len(),
        );

        for u in &self.all_uploads {
            uploaded_paths.insert(u.path.clone());
            let name = display_name(u);
            if !name.is_empty() && u.file_size > 0 {
                uploaded_name_size.insert((name.clone(), u.file_size));
            }
            combined.push(GalleryItem {
                path: u.path.clone(),
                file_name: name,
                file_size: u.file_size,
                date_time: u.uploaded_at.clone(),
                uploaded: true,
                skipped: self.skipped_paths.contains(&u.path),
                media_key: u.media_key.clone(),
                content_hash: u.content_hash.clone(),
            });
        }

        // Include ALL local media files from selected folders that are not yet uploaded
        for l in &self.local_files {
            if uploaded_paths.contains(&l.path)
                || (!l.file_name.is_empty()
                    && l.file_size > 0
                    && uploaded_name_size.contains(&(l.file_name.clone(), l.file_size)))
            {
                continue;
            }
            combined.push(GalleryItem {
                path: l.path.clone(),
                file_name: l.file_name.clone(),
                file_size: l.file_size,
                date_time: l.modified_at.clone(),
                uploaded: false,
                skipped: self.skipped_paths.contains(&l.path),
                media_key: String::new(),
                content_hash: String::new(),
            });
        }

        let mut list: Vec<GalleryItem> = combined
            .into_iter()
            .filter(|item| {
                let in_view = match &self.view {
                    View::Photos | View::RecentlyAdded => true,
                    View::Screenshots => {
                        let p = item.path.to_lowercase();
                        p.contains("screenshot")
                            || p.contains("screen_shot")
                            || p.contains("screen shot")
                    }
                    View::Videos => is_video_extension(&item.path),
                    View::RawAndGifs => is_raw_extension(&item.path) || is_gif_extension(&item.path),
                    View::Folder(folder_path) => Path::new(&item.path).starts_with(folder_path),
                    _ => true,
                };
                if !in_view {
                    return false;
                }
                let matches_status = match self.gallery_status_filter {
                    GalleryStatusFilter::All => true,
                    GalleryStatusFilter::NotBackedUp => !item.uploaded && !item.skipped,
                    GalleryStatusFilter::BackedUp => item.uploaded,
                    GalleryStatusFilter::Skipped => item.skipped,
                };
                if !matches_status {
                    return false;
                }
                if query.is_empty() {
                    return true;
                }
                item.file_name.to_lowercase().contains(&query)
                    || item.path.to_lowercase().contains(&query)
                    || item.date_time.to_lowercase().contains(&query)
                    || item.media_key.to_lowercase().contains(&query)
            })
            .collect();

        list.sort_by(|a, b| b.date_time.cmp(&a.date_time));
        if matches!(self.view, View::RecentlyAdded) {
            list.truncate(80);
        }
        list
    }

    fn is_gallery_view(&self) -> bool {
        matches!(
            self.view,
            View::Photos
                | View::Screenshots
                | View::Videos
                | View::RawAndGifs
                | View::RecentlyAdded
                | View::Folder(_)
        )
    }
}

impl eframe::App for GoogleUnlimitedApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.handle_shortcuts(ctx);
        self.poll_folder_picker();
        self.poll_local_scan();
        self.poll_db_refresh();
        self.poll_accounts_refresh();
        self.poll_folder_stats();
        self.poll_worker_events();
        let loaded_thumb = self.poll_thumbnails(ctx);

        if self.last_refresh.elapsed() >= Duration::from_secs(5) {
            self.refresh_db_data();
        }

        // Fast, responsive scrolling boost on mouse wheel while preserving trackpad smoothness
        self.rebuild_gallery_cache_if_needed();

        let pending_thumbs =
            self.thumb_requested.len() > self.thumb_textures.len() + self.thumb_failed.len();
        let pending_full =
            self.full_requested.len() > self.full_textures.len() + self.full_failed.len();
        let focused = ctx.input(|i| i.focused);
        let has_bg_activity = self.watching
            || self.picking_folder
            || self.scanning_local
            || self.refreshing_db
            || self.refreshing_accounts
            || self.active_upload.is_some()
            || self.queue_progress.remaining_count > 0;

        // Never request repaints while unfocused/hidden: on Wayland compositors like Hyprland,
        // hidden workspaces stop receiving wl_surface.frame callbacks, so eglSwapBuffers() blocks
        // the event loop and triggers "Not Responding". worker.rs runs independently on its own
        // thread, and eframe automatically repaints as soon as the window regains focus/visibility.
        if focused {
            if loaded_thumb {
                ctx.request_repaint_after(Duration::from_millis(16));
            } else if pending_thumbs || pending_full {
                ctx.request_repaint_after(Duration::from_millis(100));
            } else if has_bg_activity {
                ctx.request_repaint_after(Duration::from_millis(200));
            }
        }

        // Top bar (64px, #131314)
        egui::TopBottomPanel::top("gphotos_topbar")
            .exact_height(64.0)
            .frame(egui::Frame::new().fill(BG_CHROME).inner_margin(egui::Margin::symmetric(20, 0)))
            .show(ctx, |ui| {
                ui.horizontal_centered(|ui| {
                    let brand = ui.horizontal(|ui| {
                        ui.spacing_mut().item_spacing.x = 5.0;
                        ui.label(
                            RichText::new("Google")
                                .size(21.0)
                                .strong()
                                .color(Color32::WHITE),
                        );
                        ui.label(RichText::new("Photos").size(20.5).color(TEXT_SECONDARY));
                    });
                    if brand
                        .response
                        .interact(Sense::click())
                        .on_hover_cursor(egui::CursorIcon::PointingHand)
                        .clicked()
                    {
                        if self.view != View::Photos {
                            self.view = View::Photos;
                            self.gallery_dirty = true;
                        }
                    }

                    ui.add_space(40.0);

                    // Wide pill Search bar
                    let search_w = (ui.available_width() - 290.0).clamp(180.0, 560.0);
                    egui::Frame::new()
                        .fill(BG_SEARCH)
                        .corner_radius(CornerRadius::same(24))
                        .inner_margin(egui::Margin::symmetric(16, 10))
                        .show(ui, |ui| {
                            ui.horizontal(|ui| {
                                let icon_r = ui.allocate_space(Vec2::splat(18.0)).1;
                                icons::draw_search_icon(
                                    ui.painter(),
                                    icon_r.center(),
                                    7.0,
                                    TEXT_SECONDARY,
                                );
                                ui.add_space(8.0);
                                let te = ui.add(
                                    egui::TextEdit::singleline(&mut self.search_query)
                                        .frame(false)
                                        .hint_text(
                                            RichText::new("Search your photos").color(TEXT_MUTED),
                                        )
                                        .font(FontId::proportional(15.0))
                                        .desired_width((search_w - 64.0).max(80.0)),
                                );
                                if self.focus_search_next {
                                    te.request_focus();
                                    self.focus_search_next = false;
                                }
                                if !self.search_query.is_empty() {
                                    let (cr, cresp) =
                                        ui.allocate_exact_size(Vec2::splat(22.0), Sense::click());
                                    if cresp.hovered() {
                                        ui.painter().circle_filled(
                                            cr.center(),
                                            11.0,
                                            BG_CONTROL_HOVER,
                                        );
                                    }
                                    icons::draw_close_x(
                                        ui.painter(),
                                        cr.center(),
                                        4.6,
                                        TEXT_PRIMARY,
                                    );
                                    if cresp
                                        .on_hover_cursor(egui::CursorIcon::PointingHand)
                                        .on_hover_text("Clear search (Esc)")
                                        .clicked()
                                    {
                                        self.search_query.clear();
                                    }
                                }
                            });
                        });

                    // Right icon cluster
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        let active_acc = self.accounts.iter().find(|a| a.active).cloned();
                        let initial = active_acc
                            .as_ref()
                            .and_then(|a| a.email.chars().next())
                            .map(|c| c.to_ascii_uppercase().to_string())
                            .unwrap_or_else(|| "G".to_string());
                        let popup_id = ui.make_persistent_id("gp_avatar_menu");
                        let (ar, aresp) =
                            ui.allocate_exact_size(Vec2::splat(36.0), Sense::click());
                        icons::draw_avatar_circle(
                            ui.painter(),
                            ar.center(),
                            16.0,
                            &initial,
                            active_acc.is_some(),
                        );
                        ui.painter().circle_stroke(
                            ar.center(),
                            16.0,
                            Stroke::new(
                                1.5_f32,
                                if self.watching {
                                    ACCENT_GREEN
                                } else {
                                    ACCENT_BLUE
                                },
                            ),
                        );
                        let aresp = aresp
                            .on_hover_cursor(egui::CursorIcon::PointingHand)
                            .on_hover_text("Account & backup menu");
                        if aresp.clicked() {
                            ui.memory_mut(|m| m.toggle_popup(popup_id));
                        }
                        egui::popup_below_widget(
                            ui,
                            popup_id,
                            &aresp,
                            egui::PopupCloseBehavior::CloseOnClickOutside,
                            |ui| {
                                ui.set_min_width(240.0);
                                ui.label(
                                    RichText::new(
                                        active_acc
                                            .as_ref()
                                            .map(|a| a.email.as_str())
                                            .unwrap_or("Not signed in"),
                                    )
                                    .strong()
                                    .size(13.5)
                                    .color(TEXT_PRIMARY),
                                );
                                ui.label(
                                    RichText::new("Original Quality  |  Selected Folders Only")
                                        .size(11.5)
                                        .color(ACCENT_GREEN),
                                );
                                ui.separator();
                                if ui.button("Open photos.google.com").clicked() {
                                    open_external("https://photos.google.com/");
                                    ui.memory_mut(|m| m.close_popup());
                                }
                                if ui.button("Manage Google Accounts").clicked() {
                                    self.view = View::Accounts;
                                    self.refresh_accounts();
                                    ui.memory_mut(|m| m.close_popup());
                                }
                                if ui.button("Manage Selected Folders").clicked() {
                                    self.view = View::ManageFolders;
                                    ui.memory_mut(|m| m.close_popup());
                                }
                                if ui.button("Scan & Sync Selected Now").clicked() {
                                    self.worker.send(WorkerCommand::ScanNow {
                                        settings: self.settings.clone(),
                                        force: false,
                                    });
                                    ui.memory_mut(|m| m.close_popup());
                                }
                            },
                        );

                        ui.add_space(8.0);
                        // Cloud upload icon = Start/Stop syncing selected folders
                        let sync_resp = top_icon_btn(ui, self.watching, |p, c, col| {
                            icons::draw_cloud_upload_icon(p, c, col);
                            if self.watching {
                                p.circle_filled(c + Vec2::new(9.0, -8.0), 3.8, ACCENT_GREEN);
                            }
                        });
                        let sync_tip = if self.watching {
                            "Syncing selected folders in Original Quality (B or click to stop)"
                        } else if self.settings.enabled_folders().is_empty() {
                            "Add a folder with + before starting backup"
                        } else {
                            "Start backing up selected folders in Original Quality (B)"
                        };
                        if sync_resp.on_hover_text(sync_tip).clicked() {
                            self.toggle_backup_watch();
                        }

                        ui.add_space(6.0);
                        let gear_resp =
                            top_icon_btn(ui, self.view == View::Settings, |p, c, col| {
                                icons::draw_gear_icon(p, c, 7.8, col)
                            });
                        if gear_resp.on_hover_text("Settings (Ctrl+,)").clicked() {
                            self.switch_view(View::Settings);
                        }

                        ui.add_space(6.0);
                        let help_resp = top_icon_btn(ui, self.show_help_modal, |p, c, col| {
                            icons::draw_help_circle(p, c, 8.2, col)
                        })
                        .on_hover_text("Keyboard shortcuts & Original Quality (?)");
                        if help_resp.clicked() {
                            self.show_help_modal = !self.show_help_modal;
                        }

                        ui.add_space(6.0);
                        let plus_resp = top_icon_btn(ui, self.picking_folder, |p, c, col| {
                            icons::draw_plus_icon(p, c, 7.2, col)
                        });
                        if plus_resp
                            .on_hover_text("Add folder to back up (Original Quality)")
                            .clicked()
                        {
                            self.open_folder_picker_async();
                        }
                    });
                });
            });

        // Left sidebar (244px, #131314)
        egui::SidePanel::left("gphotos_sidebar")
            .resizable(false)
            .exact_width(244.0)
            .frame(
                egui::Frame::new()
                    .fill(BG_CHROME)
                    .inner_margin(egui::Margin {
                        left: 12,
                        right: 12,
                        top: 8,
                        bottom: 12,
                    }),
            )
            .show(ctx, |ui| {
                self.sidebar_pill(ui, View::Photos, "Photos", None, SidebarIcon::Photos);
                self.sidebar_pill(
                    ui,
                    View::Updates,
                    "Updates",
                    (self.stats.pending_retries > 0)
                        .then_some(self.stats.pending_retries as usize),
                    SidebarIcon::Updates,
                );

                ui.add_space(18.0);
                ui.horizontal(|ui| {
                    ui.add_space(14.0);
                    ui.label(
                        RichText::new("Collections")
                            .size(12.5)
                            .strong()
                            .color(TEXT_SECONDARY),
                    );
                });
                ui.add_space(8.0);

                self.sidebar_pill(
                    ui,
                    View::ManageFolders,
                    "Folders",
                    Some(self.settings.enabled_folders().len()),
                    SidebarIcon::Albums,
                );
                self.sidebar_pill(
                    ui,
                    View::Screenshots,
                    "Screenshots",
                    None,
                    SidebarIcon::Device,
                );
                self.sidebar_pill(ui, View::Videos, "Videos", None, SidebarIcon::Video);
                self.sidebar_pill(
                    ui,
                    View::RawAndGifs,
                    "RAW & GIFs",
                    None,
                    SidebarIcon::Film,
                );
                self.sidebar_pill(
                    ui,
                    View::RecentlyAdded,
                    "Recently added",
                    None,
                    SidebarIcon::Recent,
                );

                let folders = self.settings.selected_folders.clone();
                if !folders.is_empty() {
                    ui.add_space(8.0);
                    for folder in folders.iter().take(6) {
                        let name = truncate_label(&folder_short_name(&folder.path), 19);
                        self.sidebar_pill(
                            ui,
                            View::Folder(folder.path.clone()),
                            &name,
                            None,
                            SidebarIcon::Folder {
                                enabled: folder.enabled,
                            },
                        );
                    }
                }

                ui.with_layout(egui::Layout::bottom_up(egui::Align::LEFT), |ui| {
                    ui.add_space(2.0);
                    ui.horizontal(|ui| {
                        ui.add_space(10.0);
                        ui.label(
                            RichText::new("Original Quality  |  Selected Folders")
                                .size(11.0)
                                .color(TEXT_MUTED),
                        );
                    });
                    ui.add_space(10.0);

                    ui.horizontal(|ui| {
                        ui.add_space(8.0);
                        if ui
                            .add(
                                egui::Button::new(
                                    RichText::new("Open photos.google.com")
                                        .size(13.0)
                                        .color(ACCENT_BLUE),
                                )
                                .fill(Color32::TRANSPARENT)
                                .stroke(Stroke::new(1.0_f32, BORDER_OUTLINE))
                                .corner_radius(CornerRadius::same(20))
                                .min_size(Vec2::new(196.0, 36.0)),
                            )
                            .on_hover_cursor(egui::CursorIcon::PointingHand)
                            .clicked()
                        {
                            open_external("https://photos.google.com/");
                        }
                    });
                    ui.add_space(10.0);

                    ui.horizontal(|ui| {
                        ui.add_space(10.0);
                        ui.label(
                            RichText::new(format!(
                                "{} backed up  |  {} items",
                                format_bytes(self.stats.total_bytes),
                                self.stats.total_uploads
                            ))
                            .size(12.5)
                            .color(TEXT_SECONDARY),
                        );
                    });
                    ui.add_space(4.0);

                    ui.horizontal(|ui| {
                        ui.add_space(10.0);
                        let bar_w = 192.0;
                        let bar = ui.allocate_space(Vec2::new(bar_w, 4.0)).1;
                        ui.painter().rect_filled(
                            bar,
                            CornerRadius::same(2),
                            Color32::from_rgb(56, 58, 62),
                        );
                        let ratio = if self.stats.total_uploads == 0 {
                            0.0
                        } else {
                            ((self.stats.total_bytes as f32) / (15.0 * 1024.0 * 1024.0 * 1024.0))
                                .clamp(0.06, 1.0)
                        };
                        let fill = Rect::from_min_size(bar.min, Vec2::new(bar_w * ratio, 4.0));
                        ui.painter()
                            .rect_filled(fill, CornerRadius::same(2), ACCENT_BLUE);
                    });
                    ui.add_space(6.0);

                    ui.horizontal(|ui| {
                        ui.add_space(10.0);
                        let ir = ui.allocate_space(Vec2::splat(18.0)).1;
                        icons::draw_cloud_icon(ui.painter(), ir.center(), TEXT_SECONDARY);
                        ui.add_space(6.0);
                        ui.label(RichText::new("Storage").size(13.5).color(TEXT_PRIMARY));
                    });
                    ui.add_space(8.0);
                    let r = ui.available_rect_before_wrap();
                    ui.painter().line_segment(
                        [pos2(r.left() + 8.0, r.top()), pos2(r.right() - 8.0, r.top())],
                        Stroke::new(1.0_f32, BORDER_SUBTLE),
                    );
                });
            });

        // Main rounded gallery surface (#1B1C1D)
        egui::CentralPanel::default()
            .frame(egui::Frame::new().fill(BG_CHROME).inner_margin(egui::Margin {
                left: 0,
                right: 12,
                top: 4,
                bottom: 10,
            }))
            .show(ctx, |ui| {
                egui::Frame::new()
                    .fill(BG_SURFACE)
                    .corner_radius(CornerRadius::same(16))
                    .inner_margin(egui::Margin {
                        left: 22,
                        right: 20,
                        top: 16,
                        bottom: 14,
                    })
                    .show(ui, |ui| {
                        ui.set_min_size(ui.available_size());

                        if self.active_upload.is_some()
                            || self.queue_progress.remaining_count > 0
                            || (self.queue_progress.total_bytes > 0
                                && self.queue_progress.uploaded_bytes < self.queue_progress.total_bytes)
                        {
                            let qp = &self.queue_progress;
                            let total_bytes = qp.total_bytes.max(
                                self.active_upload
                                    .as_ref()
                                    .map(|a| a.total_bytes)
                                    .unwrap_or(0),
                            );
                            let done_bytes = (qp.uploaded_bytes + qp.current_file_uploaded_bytes)
                                .min(total_bytes);
                            let rem_bytes = total_bytes.saturating_sub(done_bytes);
                            let overall_ratio = if total_bytes > 0 {
                                (done_bytes as f32 / total_bytes as f32).clamp(0.0, 1.0)
                            } else {
                                self.active_upload
                                    .as_ref()
                                    .map(|a| a.progress.clamp(0.0, 1.0))
                                    .unwrap_or(0.0)
                            };
                            let speed_bps = if qp.elapsed_secs >= 1.0 && done_bytes > 0 {
                                (done_bytes as f64 / qp.elapsed_secs as f64) as u64
                            } else {
                                0
                            };
                            let eta_text = if speed_bps > 0 && rem_bytes > 0 {
                                let eta_secs = rem_bytes / speed_bps;
                                let m = eta_secs / 60;
                                let s = eta_secs % 60;
                                if m >= 60 {
                                    format!("~{}h {}m left", m / 60, m % 60)
                                } else if m > 0 {
                                    format!("~{}m {:02}s left", m, s)
                                } else {
                                    format!("~{}s left", s)
                                }
                            } else {
                                String::new()
                            };
                            let photos_left = qp.total_photos.saturating_sub(qp.uploaded_photos);
                            let videos_left = qp.total_videos.saturating_sub(qp.uploaded_videos);

                            egui::Frame::new()
                                .fill(BG_NAV_ACTIVE)
                                .corner_radius(CornerRadius::same(12))
                                .inner_margin(egui::Margin::symmetric(16, 12))
                                .show(ui, |ui| {
                                    ui.horizontal(|ui| {
                                        ui.label(
                                            RichText::new("Original Quality Backup Progress")
                                                .size(13.5)
                                                .strong()
                                                .color(TEXT_NAV_ACTIVE),
                                        );
                                        ui.with_layout(
                                            egui::Layout::right_to_left(egui::Align::Center),
                                            |ui| {
                                                if ui
                                                    .add(
                                                        egui::Button::new(
                                                            RichText::new("Stop")
                                                                .size(11.5)
                                                                .strong()
                                                                .color(ACCENT_RED),
                                                        )
                                                        .fill(ACCENT_RED_BG)
                                                        .corner_radius(CornerRadius::same(12))
                                                        .min_size(Vec2::new(52.0, 22.0)),
                                                    )
                                                    .on_hover_cursor(egui::CursorIcon::PointingHand)
                                                    .clicked()
                                                {
                                                    self.worker.request_stop_current();
                                                    self.worker.send(WorkerCommand::StopWatch);
                                                }
                                                if self.active_upload.is_some() {
                                                    ui.add_space(6.0);
                                                    if ui
                                                        .add(
                                                            egui::Button::new(
                                                                RichText::new("Skip")
                                                                    .size(11.5)
                                                                    .strong()
                                                                    .color(ACCENT_AMBER),
                                                            )
                                                            .fill(ACCENT_AMBER_BG)
                                                            .corner_radius(CornerRadius::same(12))
                                                            .min_size(Vec2::new(50.0, 22.0)),
                                                        )
                                                        .on_hover_text("Skip current file and move to next")
                                                        .on_hover_cursor(egui::CursorIcon::PointingHand)
                                                        .clicked()
                                                    {
                                                        self.worker.request_skip_current();
                                                        self.worker.send(WorkerCommand::SkipCurrent);
                                                    }
                                                }
                                                ui.add_space(10.0);
                                                ui.label(
                                                    RichText::new(format!(
                                                        "{:.1}%",
                                                        overall_ratio * 100.0
                                                    ))
                                                    .size(13.5)
                                                    .strong()
                                                    .color(Color32::WHITE),
                                                );
                                            },
                                        );
                                    });
                                    ui.add_space(6.0);

                                    // Overall batch progress bar
                                    let overall_bar =
                                        ui.allocate_space(Vec2::new(ui.available_width(), 8.0)).1;
                                    ui.painter().rect_filled(
                                        overall_bar,
                                        CornerRadius::same(4),
                                        Color32::from_rgb(0, 40, 68),
                                    );
                                    let overall_fill = Rect::from_min_size(
                                        overall_bar.min,
                                        Vec2::new(overall_bar.width() * overall_ratio, 8.0),
                                    );
                                    ui.painter().rect_filled(
                                        overall_fill,
                                        CornerRadius::same(4),
                                        ACCENT_BLUE,
                                    );
                                    ui.add_space(7.0);

                                    // Uploaded / Remaining data + speed + ETA row
                                    ui.horizontal_wrapped(|ui| {
                                        ui.label(
                                            RichText::new(format!(
                                                "Uploaded: {} / {}",
                                                format_bytes(done_bytes),
                                                format_bytes(total_bytes)
                                            ))
                                            .size(12.5)
                                            .strong()
                                            .color(TEXT_PRIMARY),
                                        );
                                        ui.label(
                                            RichText::new(format!(
                                                "•  Remaining: {}",
                                                format_bytes(rem_bytes)
                                            ))
                                            .size(12.5)
                                            .color(ACCENT_AMBER),
                                        );
                                        if speed_bps > 0 {
                                            ui.label(
                                                RichText::new(format!(
                                                    "•  {}/s",
                                                    format_bytes(speed_bps)
                                                ))
                                                .size(12.0)
                                                .color(TEXT_NAV_ACTIVE),
                                            );
                                        }
                                        if !eta_text.is_empty() {
                                            ui.label(
                                                RichText::new(format!("•  {eta_text}"))
                                                    .size(12.0)
                                                    .color(TEXT_SECONDARY),
                                            );
                                        }
                                    });
                                    ui.add_space(5.0);

                                    // Photo & Video counts row
                                    ui.horizontal_wrapped(|ui| {
                                        status_badge(
                                            ui,
                                            &format!(
                                                "Photos: {}/{} ({} left)",
                                                qp.uploaded_photos, qp.total_photos, photos_left
                                            ),
                                            Color32::from_rgb(0, 52, 86),
                                            TEXT_NAV_ACTIVE,
                                        );
                                        status_badge(
                                            ui,
                                            &format!(
                                                "Videos: {}/{} ({} left)",
                                                qp.uploaded_videos, qp.total_videos, videos_left
                                            ),
                                            Color32::from_rgb(0, 52, 86),
                                            ACCENT_GREEN,
                                        );
                                        if qp.failed_count > 0 {
                                            status_badge(
                                                ui,
                                                &format!("Failed: {}", qp.failed_count),
                                                ACCENT_RED_BG,
                                                ACCENT_RED,
                                            );
                                        }
                                        if qp.skipped_count > 0 {
                                            status_badge(
                                                ui,
                                                &format!("Skipped: {}", qp.skipped_count),
                                                BG_CONTROL,
                                                TEXT_SECONDARY,
                                            );
                                        }
                                    });

                                    // Current file sub-progress bar
                                    if let Some(info) = &self.active_upload {
                                        ui.add_space(7.0);
                                        ui.horizontal(|ui| {
                                            ui.label(
                                                RichText::new(format!("Now: {}", info.file_name))
                                                    .size(12.0)
                                                    .color(TEXT_NAV_ACTIVE),
                                            );
                                            ui.with_layout(
                                                egui::Layout::right_to_left(egui::Align::Center),
                                                |ui| {
                                                    ui.label(
                                                        RichText::new(format!(
                                                            "{} / {}  •  {:.0}s  •  {:.0}%",
                                                            format_bytes(info.uploaded_bytes),
                                                            format_bytes(info.total_bytes),
                                                            info.elapsed_secs,
                                                            info.progress * 100.0
                                                        ))
                                                        .size(11.5)
                                                        .color(TEXT_SECONDARY),
                                                    );
                                                },
                                            );
                                        });
                                        ui.add_space(3.0);
                                        let bar = ui
                                            .allocate_space(Vec2::new(ui.available_width(), 4.0))
                                            .1;
                                        ui.painter().rect_filled(
                                            bar,
                                            CornerRadius::same(2),
                                            Color32::from_rgb(0, 40, 68),
                                        );
                                        let fill = Rect::from_min_size(
                                            bar.min,
                                            Vec2::new(
                                                bar.width() * info.progress.clamp(0.0, 1.0),
                                                4.0,
                                            ),
                                        );
                                        ui.painter().rect_filled(
                                            fill,
                                            CornerRadius::same(2),
                                            ACCENT_GREEN,
                                        );
                                    }
                                });
                            ui.add_space(12.0);
                        }

                        // Fast, zero-lag scrolling: immediate wheel boost + keyboard PgUp/PgDn/Home/End
                        let wheel_boost = if self.lightbox_path.is_none() && !self.show_help_modal {
                            ctx.input(|i| {
                                let hovered = i
                                    .pointer
                                    .hover_pos()
                                    .is_some_and(|p| ui.max_rect().contains(p));
                                if !hovered {
                                    return 0.0;
                                }
                                let raw_y = i.raw_scroll_delta.y;
                                if raw_y.abs() > 0.0 {
                                    raw_y * 2.8
                                } else {
                                    0.0
                                }
                            })
                        } else {
                            0.0
                        };
                        let key_delta = std::mem::take(&mut self.pending_scroll_delta);
                        let total_extra_dy = wheel_boost + key_delta;

                        let mut scroll_area = egui::ScrollArea::vertical()
                            .id_salt("gp_main_scroll")
                            .auto_shrink([false, false])
                            .drag_to_scroll(true)
                            .scroll_bar_visibility(
                                egui::scroll_area::ScrollBarVisibility::AlwaysVisible,
                            );

                        if self.scroll_to_top {
                            scroll_area = scroll_area.vertical_scroll_offset(0.0);
                            self.scroll_to_top = false;
                        }

                        let go_bottom = self.scroll_to_bottom;
                        self.scroll_to_bottom = false;

                        scroll_area.show(ui, |ui| {
                            if total_extra_dy.abs() > 0.01 {
                                ui.scroll_with_delta(Vec2::new(0.0, total_extra_dy));
                            }
                            if self.is_gallery_view() {
                                self.render_justified_gallery(ui);
                            } else {
                                match self.view {
                                    View::ManageFolders => self.render_manage_folders(ui),
                                    View::Updates => self.render_updates(ui),
                                    View::Accounts => self.render_accounts(ui),
                                    View::Settings => self.render_settings(ui),
                                    _ => {}
                                }
                            }
                            if go_bottom {
                                let tail = ui.allocate_space(Vec2::new(1.0, 1.0)).1;
                                ui.scroll_to_rect(tail, Some(egui::Align::BOTTOM));
                            }
                            ui.add_space(28.0);
                        });
                    });
            });

        // Toast pill
        if let Some(toast) = &self.toast {
            if toast.created_at.elapsed() < Duration::from_secs(4) {
                let (bg, fg) = if toast.is_error {
                    (ACCENT_RED_BG, ACCENT_RED)
                } else {
                    (BG_NAV_ACTIVE, TEXT_NAV_ACTIVE)
                };
                egui::Area::new(egui::Id::new("gp_toast"))
                    .order(egui::Order::Foreground)
                    .anchor(Align2::CENTER_BOTTOM, Vec2::new(90.0, -24.0))
                    .show(ctx, |ui| {
                        egui::Frame::new()
                            .fill(bg)
                            .stroke(Stroke::new(1.0_f32, fg))
                            .corner_radius(CornerRadius::same(20))
                            .inner_margin(egui::Margin::symmetric(18, 9))
                            .show(ui, |ui| {
                                ui.label(
                                    RichText::new(&toast.message)
                                        .size(13.0)
                                        .strong()
                                        .color(TEXT_PRIMARY),
                                );
                            });
                    });
            } else {
                self.toast = None;
            }
        }

        self.render_help_modal(ctx);
        self.render_lightbox(ctx);
    }

    fn on_exit(&mut self, _gl: Option<&eframe::glow::Context>) {
        self.worker.request_stop_current();
        self.worker.send(WorkerCommand::Shutdown);
    }
}

#[derive(Clone, Copy)]
enum SidebarIcon {
    Photos,
    Updates,
    Albums,
    Device,
    Video,
    Film,
    Recent,
    Folder { enabled: bool },
}

impl GoogleUnlimitedApp {
    fn sidebar_pill(
        &mut self,
        ui: &mut egui::Ui,
        target: View,
        label: &str,
        badge: Option<usize>,
        icon: SidebarIcon,
    ) {
        let active = self.view == target;
        let width = ui.available_width();
        let (rect, resp) = ui.allocate_exact_size(Vec2::new(width, 38.0), Sense::click());
        let radius = CornerRadius::same(19);

        if active {
            ui.painter().rect_filled(rect, radius, BG_NAV_ACTIVE);
        } else if resp.hovered() {
            ui.painter().rect_filled(rect, radius, BG_NAV_HOVER);
        }

        let icon_color = if active {
            TEXT_NAV_ACTIVE
        } else {
            TEXT_SECONDARY
        };
        let text_color = if active {
            TEXT_NAV_ACTIVE
        } else {
            TEXT_PRIMARY
        };

        let icon_rect = Rect::from_center_size(
            pos2(rect.left() + 22.0, rect.center().y),
            Vec2::splat(16.0),
        );
        match icon {
            SidebarIcon::Photos => icons::draw_media_stack(ui.painter(), icon_rect, icon_color),
            SidebarIcon::Updates => {
                icons::draw_bell_icon(ui.painter(), icon_rect.center(), 7.0, icon_color)
            }
            SidebarIcon::Albums => icons::draw_folder_icon(ui.painter(), icon_rect, icon_color),
            SidebarIcon::Device => icons::draw_device_icon(ui.painter(), icon_rect, icon_color),
            SidebarIcon::Video => {
                icons::draw_play_circle(ui.painter(), icon_rect.center(), 6.8, icon_color)
            }
            SidebarIcon::Film => icons::draw_film_icon(ui.painter(), icon_rect, icon_color),
            SidebarIcon::Recent => {
                icons::draw_clock_icon(ui.painter(), icon_rect.center(), 6.8, icon_color)
            }
            SidebarIcon::Folder { enabled } => {
                icons::draw_folder_icon(ui.painter(), icon_rect, icon_color);
                ui.painter().circle_filled(
                    pos2(rect.right() - 14.0, rect.center().y),
                    3.2,
                    if enabled { ACCENT_GREEN } else { TEXT_MUTED },
                );
            }
        }

        ui.painter().text(
            pos2(rect.left() + 44.0, rect.center().y + 0.5),
            Align2::LEFT_CENTER,
            label,
            FontId::proportional(14.0),
            text_color,
        );

        if let Some(n) = badge {
            if n > 0 {
                ui.painter().text(
                    pos2(rect.right() - 14.0, rect.center().y + 0.5),
                    Align2::RIGHT_CENTER,
                    n.to_string(),
                    FontId::proportional(12.0),
                    if active {
                        TEXT_NAV_ACTIVE
                    } else {
                        TEXT_MUTED
                    },
                );
            }
        }

        if resp
            .on_hover_cursor(egui::CursorIcon::PointingHand)
            .clicked()
        {
            self.switch_view(target);
        }
    }

    fn render_justified_gallery(&mut self, ui: &mut egui::Ui) {
        self.rebuild_gallery_cache_if_needed();
        let total_items = self.cached_gallery.len();
        let uploaded_count = self.cached_gallery.iter().filter(|i| i.uploaded).count();

        // Always-visible header bar with Image Size adjustment slider
        let heading = match &self.view {
            View::Photos => "Photos".to_string(),
            View::Screenshots => "Screenshots".to_string(),
            View::Videos => "Videos".to_string(),
            View::RawAndGifs => "RAW & GIFs".to_string(),
            View::RecentlyAdded => "Recently added".to_string(),
            View::Folder(p) => folder_short_name(p),
            _ => "Photos".to_string(),
        };
        ui.horizontal(|ui| {
            ui.label(
                RichText::new(heading)
                    .size(20.0)
                    .strong()
                    .color(TEXT_PRIMARY),
            );
            ui.add_space(10.0);
            ui.label(
                RichText::new(format!("{total_items} items  ({uploaded_count} backed up)"))
                    .size(13.0)
                    .color(TEXT_MUTED),
            );

            // Right-aligned Image Size slider bar
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                egui::Frame::new()
                    .fill(BG_CARD)
                    .stroke(Stroke::new(1.0_f32, BORDER_SUBTLE))
                    .corner_radius(CornerRadius::same(18))
                    .inner_margin(egui::Margin::symmetric(12, 6))
                    .show(ui, |ui| {
                        ui.horizontal(|ui| {
                            let sm_r = ui.allocate_space(Vec2::splat(16.0)).1;
                            icons::draw_small_photo_icon(
                                ui.painter(),
                                sm_r.center(),
                                TEXT_SECONDARY,
                            );
                            ui.add_space(6.0);
                            ui.scope(|ui| {
                                let v = ui.visuals_mut();
                                v.selection.bg_fill = ACCENT_BLUE;
                                v.widgets.inactive.bg_fill = BG_CONTROL_HOVER;
                                v.widgets.hovered.bg_fill = ACCENT_BLUE;
                                v.widgets.active.bg_fill = ACCENT_BLUE;
                                ui.spacing_mut().slider_width = 120.0;
                                ui.add(
                                    egui::Slider::new(&mut self.row_height, 110.0..=320.0)
                                        .show_value(false)
                                        .trailing_fill(true),
                                )
                                .on_hover_text("Adjust image size");
                            });
                            ui.add_space(6.0);
                            let lg_r = ui.allocate_space(Vec2::splat(18.0)).1;
                            icons::draw_large_photo_icon(
                                ui.painter(),
                                lg_r.center(),
                                TEXT_SECONDARY,
                            );
                        });
                    });
            });
        });
        ui.add_space(10.0);

        // Status filter pills + quick Select Unbacked button
        ui.horizontal_wrapped(|ui| {
            let mut filter_changed = false;
            for (f, lbl) in [
                (GalleryStatusFilter::All, "All"),
                (GalleryStatusFilter::NotBackedUp, "Not backed up"),
                (GalleryStatusFilter::BackedUp, "Backed up"),
                (GalleryStatusFilter::Skipped, "Skipped"),
            ] {
                if ui
                    .selectable_value(
                        &mut self.gallery_status_filter,
                        f,
                        RichText::new(lbl).size(12.5),
                    )
                    .changed()
                {
                    filter_changed = true;
                }
            }
            if filter_changed {
                self.gallery_dirty = true;
                self.selected_paths.clear();
            }
            ui.add_space(10.0);
            if solid_button(ui, "Select unbacked", BG_CONTROL, TEXT_PRIMARY).clicked() {
                for item in &self.cached_gallery {
                    if !item.uploaded && !item.skipped {
                        self.selected_paths.insert(item.path.clone());
                    }
                }
                if self.selected_paths.is_empty() {
                    self.show_toast("All visible items are already backed up or skipped", false);
                }
            }
            if !self.selected_paths.is_empty() && solid_button(ui, "Select all", BG_CONTROL, TEXT_PRIMARY).clicked() {
                for item in &self.cached_gallery {
                    self.selected_paths.insert(item.path.clone());
                }
            }
        });

        // Multi-select action bar (Upload selected | Skip selected | Unskip | Clear)
        if !self.selected_paths.is_empty() {
            ui.add_space(8.0);
            let sel_bytes: u64 = self
                .cached_gallery
                .iter()
                .filter(|i| self.selected_paths.contains(&i.path))
                .map(|i| i.file_size)
                .sum();
            let sel_has_skipped = self
                .cached_gallery
                .iter()
                .any(|i| self.selected_paths.contains(&i.path) && i.skipped);
            let sel_count = self.selected_paths.len();

            card_frame(ui, BG_NAV_ACTIVE, |ui| {
                ui.horizontal_wrapped(|ui| {
                    ui.label(
                        RichText::new(format!(
                            "{sel_count} selected  •  {}",
                            format_bytes(sel_bytes)
                        ))
                        .size(13.0)
                        .strong()
                        .color(Color32::WHITE),
                    );
                    ui.add_space(6.0);
                    ui.add(
                        egui::TextEdit::singleline(&mut self.selection_album_input)
                            .hint_text("Album (optional)")
                            .font(FontId::proportional(12.5))
                            .desired_width(140.0),
                    );
                    if solid_button(ui, "Upload selected", ACCENT_BLUE_SOLID, Color32::WHITE)
                        .clicked()
                    {
                        let paths: Vec<String> = self.selected_paths.drain().collect();
                        let album = self.selection_album_input.trim().to_string();
                        self.upload_selected_paths(paths, album);
                    }
                    if solid_button(ui, "Skip selected", ACCENT_AMBER_BG, ACCENT_AMBER).clicked() {
                        let paths: Vec<String> = self.selected_paths.drain().collect();
                        self.mark_paths_skipped(paths);
                    }
                    if sel_has_skipped
                        && solid_button(ui, "Unskip", ACCENT_GREEN_BG, ACCENT_GREEN).clicked()
                    {
                        let paths: Vec<String> = self.selected_paths.drain().collect();
                        self.unmark_paths_skipped(paths);
                    }
                    if solid_button(ui, "Clear", BG_CONTROL, TEXT_PRIMARY).clicked() {
                        self.selected_paths.clear();
                    }
                });
            });
        }

        ui.add_space(12.0);

        if total_items == 0 {
            ui.add_space(48.0);
            ui.vertical_centered(|ui| {
                ui.label(
                    RichText::new(if self.all_uploads.is_empty() && self.local_files.is_empty() {
                        "No backed-up photos yet"
                    } else {
                        "No photos match this view"
                    })
                    .size(20.0)
                    .strong()
                    .color(TEXT_PRIMARY),
                );
                ui.add_space(8.0);
                ui.label(
                    RichText::new(
                        "Click + in the top bar to select folders. All images upload in Original Quality.",
                    )
                    .size(14.0)
                    .color(TEXT_SECONDARY),
                );
                ui.add_space(16.0);
                if solid_button(ui, "Manage Selected Folders", ACCENT_BLUE_SOLID, Color32::WHITE)
                    .clicked()
                {
                    self.view = View::ManageFolders;
                }
            });
            return;
        }

        let gap = 8.0;
        let max_w = ui.available_width().max(260.0);
        let target_h = self.row_height.clamp(110.0, 320.0);
        let clip_rect = ui.clip_rect();
        // Pre-fetch thumbnails 260px above/below the visible viewport for instant pop-in while scrolling
        let prefetch_rect = clip_rect.expand2(Vec2::new(0.0, 260.0));

        // Clone only the lightweight Arc-free Vec handle via index to avoid holding &self across &mut self
        let group_count = self.cached_groups.len();
        let mut flat_idx = 0usize;
        let mut max_cols_seen = 1usize;
        let scroll_to_sel = self.scroll_selected_into_view;
        self.scroll_selected_into_view = false;

        for g_idx in 0..group_count {
            let heading = self.cached_groups[g_idx].1.clone();
            let group_items = std::mem::take(&mut self.cached_groups[g_idx].2);

            ui.label(
                RichText::new(&heading)
                    .size(14.5)
                    .strong()
                    .color(TEXT_PRIMARY),
            );
            ui.add_space(8.0);

            let mut idx = 0usize;
            while idx < group_items.len() {
                let mut row: Vec<(usize, &GalleryItem, f32)> = Vec::new();
                let mut width_sum = 0.0_f32;
                let start_idx = idx;

                while idx < group_items.len() {
                    let item = &group_items[idx];
                    let aspect = self
                        .image_dims
                        .get(&item.path)
                        .map(|&(w, h)| {
                            if h > 0 && w > 0 {
                                (w as f32 / h as f32).clamp(0.65, 2.2)
                            } else {
                                1.0
                            }
                        })
                        .unwrap_or(1.0);
                    let item_w = aspect * target_h;
                    let gaps = if row.is_empty() { 0.0 } else { gap };
                    if !row.is_empty() && width_sum + gaps + item_w > max_w {
                        break;
                    }
                    width_sum += gaps + item_w;
                    row.push((flat_idx, item, aspect));
                    flat_idx += 1;
                    idx += 1;
                }

                if row.len() > max_cols_seen {
                    max_cols_seen = row.len();
                }

                let is_last_row = idx >= group_items.len();
                let row_h = if !is_last_row && row.len() > 1 {
                    let aspect_sum: f32 = row.iter().map(|(_, _, a)| *a).sum();
                    if aspect_sum > 0.0 {
                        let usable = (max_w - gap * (row.len() as f32 - 1.0)).max(120.0);
                        (usable / aspect_sum).clamp(target_h * 0.72, target_h * 1.45)
                    } else {
                        target_h
                    }
                } else {
                    target_h
                };

                let row_contains_selected = scroll_to_sel
                    && self
                        .selected_idx
                        .is_some_and(|sel| row.iter().any(|(fi, _, _)| *fi == sel));

                // Skip full painting for completely off-screen rows while still reserving exact layout space
                let row_top = ui.cursor().top();
                let row_rect = Rect::from_min_size(
                    pos2(ui.cursor().left(), row_top),
                    Vec2::new(max_w, row_h),
                );
                if row_contains_selected {
                    ui.scroll_to_rect(row_rect, Some(egui::Align::Center));
                }
                if row_rect.intersects(prefetch_rect) || row_contains_selected {
                    ui.horizontal(|ui| {
                        ui.spacing_mut().item_spacing.x = gap;
                        for (fi, item, aspect) in row {
                            let w = (aspect * row_h).clamp(64.0, max_w);
                            let is_sel = self.selected_idx == Some(fi);
                            self.render_mosaic_tile(
                                ui,
                                fi,
                                is_sel,
                                item,
                                Vec2::new(w, row_h),
                                clip_rect,
                            );
                        }
                    });
                } else {
                    ui.allocate_space(Vec2::new(max_w, row_h));
                }
                ui.add_space(gap);

                if idx == start_idx {
                    break;
                }
            }
            ui.add_space(20.0);

            // Put the Vec back in place with zero reallocation
            self.cached_groups[g_idx].2 = group_items;
        }
        self.last_approx_cols = max_cols_seen;
    }

    fn render_mosaic_tile(
        &mut self,
        ui: &mut egui::Ui,
        flat_idx: usize,
        is_selected: bool,
        item: &GalleryItem,
        size: Vec2,
        clip_rect: Rect,
    ) {
        let (rect, resp) = ui.allocate_exact_size(size, Sense::click());

        let local_exists = Path::new(&item.path).is_file();
        let can_decode = local_exists && can_preview_extension(&item.path);

        // Request thumbnail decode when inside the prefetch zone
        if can_decode
            && !self.thumb_textures.contains_key(&item.path)
            && !self.thumb_failed.contains(&item.path)
            && !self.thumb_requested.contains(&item.path)
        {
            self.thumb_requested.insert(item.path.clone());
            self.thumb_loader.request(item.path.clone(), THUMB_MAX_DIM);
        }

        // Skip painting completely if outside the actual visible clip rect
        if !rect.intersects(clip_rect) {
            return;
        }

        let radius = CornerRadius::same(RADIUS_TILE);

        // Rounded solid tile card
        ui.painter().rect_filled(rect, radius, BG_SEARCH);

        if let Some(tex) = self.thumb_textures.get(&item.path) {
            let uv = center_crop_uv(tex.size_vec2(), size);
            egui::Image::new(tex)
                .uv(uv)
                .corner_radius(radius)
                .paint_at(ui, rect);
        } else {
            let tag = if !local_exists {
                "Cloud only"
            } else if is_video_extension(&item.path) {
                "Video"
            } else if is_raw_extension(&item.path) {
                "RAW"
            } else if can_decode && !self.thumb_failed.contains(&item.path) {
                "Loading..."
            } else {
                ""
            };
            if !tag.is_empty() {
                ui.painter().text(
                    rect.center(),
                    Align2::CENTER_CENTER,
                    tag,
                    FontId::proportional(12.5),
                    TEXT_MUTED,
                );
            }
        }

        // Top-right play circle (+ real duration) overlay on videos, matching Google Photos
        if is_video_extension(&item.path) {
            if let Some(dur) = self.video_durations.get(&item.path) {
                let pill_w = (dur.len() as f32) * 7.0 + 30.0;
                let pill = Rect::from_min_size(
                    pos2(rect.right() - pill_w - 8.0, rect.top() + 8.0),
                    Vec2::new(pill_w, 22.0),
                );
                ui.painter()
                    .rect_filled(pill, CornerRadius::same(11), BG_BADGE);
                ui.painter().text(
                    pos2(pill.left() + 8.0, pill.center().y + 0.5),
                    Align2::LEFT_CENTER,
                    dur,
                    FontId::proportional(11.0),
                    Color32::WHITE,
                );
                icons::draw_play_circle(
                    ui.painter(),
                    pos2(pill.right() - 12.0, pill.center().y),
                    7.5,
                    Color32::WHITE,
                );
            } else {
                let pc = pos2(rect.right() - 18.0, rect.top() + 18.0);
                ui.painter().circle_filled(pc, 11.0, BG_BADGE);
                icons::draw_play_circle(ui.painter(), pc, 8.5, Color32::WHITE);
            }
        } else if is_raw_extension(&item.path) || is_gif_extension(&item.path) {
            let lbl = if is_raw_extension(&item.path) {
                "RAW"
            } else {
                "GIF"
            };
            let b = Rect::from_min_size(
                pos2(rect.right() - 42.0, rect.top() + 8.0),
                Vec2::new(34.0, 20.0),
            );
            ui.painter().rect_filled(b, CornerRadius::same(8), BG_BADGE);
            ui.painter().text(
                b.center(),
                Align2::CENTER_CENTER,
                lbl,
                FontId::proportional(10.0),
                if lbl == "RAW" {
                    ACCENT_AMBER
                } else {
                    Color32::WHITE
                },
            );
        }

        // Persistent green tick badge on uploaded items, amber SKIP pill on skipped items
        let is_checked = self.selected_paths.contains(&item.path);
        let check_center = pos2(rect.left() + 18.0, rect.top() + 18.0);
        let check_rect = Rect::from_center_size(check_center, Vec2::splat(24.0));
        let show_checkbox = is_checked || !self.selected_paths.is_empty() || resp.hovered();
        let mut checkbox_clicked = false;
        if show_checkbox {
            let cresp = ui.interact(
                check_rect,
                egui::Id::new(("tile_chk", &item.path)),
                Sense::click(),
            );
            if is_checked {
                icons::draw_check_dot(ui.painter(), check_center, ACCENT_BLUE_SOLID, Color32::WHITE);
            } else {
                ui.painter().circle_filled(check_center, 9.5, Color32::from_rgba_unmultiplied(19, 19, 20, 185));
                ui.painter().circle_stroke(check_center, 9.5, Stroke::new(1.5_f32, Color32::WHITE));
            }
            if cresp.on_hover_cursor(egui::CursorIcon::PointingHand).clicked() {
                checkbox_clicked = true;
            }
        } else if item.uploaded {
            icons::draw_check_dot(
                ui.painter(),
                check_center,
                ACCENT_GREEN_BG,
                ACCENT_GREEN,
            );
        }

        if item.skipped {
            let skip_pill = Rect::from_min_size(
                pos2(rect.left() + 8.0, rect.bottom() - 28.0),
                Vec2::new(56.0, 20.0),
            );
            ui.painter()
                .rect_filled(skip_pill, CornerRadius::same(8), ACCENT_AMBER_BG);
            ui.painter().text(
                skip_pill.center(),
                Align2::CENTER_CENTER,
                "SKIPPED",
                FontId::proportional(9.5),
                ACCENT_AMBER,
            );
        }

        // Subtle rounded border + crisp hover/keyboard-selection ring
        if is_checked {
            ui.painter().rect_stroke(
                rect,
                radius,
                Stroke::new(3.0_f32, ACCENT_BLUE_SOLID),
                StrokeKind::Inside,
            );
        } else if resp.hovered() || is_selected {
            ui.painter().rect_stroke(
                rect,
                radius,
                Stroke::new(2.5_f32, ACCENT_BLUE),
                StrokeKind::Inside,
            );
            let pill = Rect::from_min_size(
                pos2(rect.right() - 74.0, rect.bottom() - 28.0),
                Vec2::new(66.0, 20.0),
            );
            ui.painter()
                .rect_filled(pill, CornerRadius::same(8), BG_BADGE);
            ui.painter().text(
                pill.center(),
                Align2::CENTER_CENTER,
                format_bytes(item.file_size),
                FontId::proportional(10.5),
                Color32::WHITE,
            );
        } else {
            ui.painter().rect_stroke(
                rect,
                radius,
                Stroke::new(1.0_f32, BORDER_SUBTLE),
                StrokeKind::Inside,
            );
        }

        let status_label = if item.uploaded {
            "Backed up (Original Quality)"
        } else if item.skipped {
            "Skipped from auto-backup"
        } else {
            "Not backed up yet"
        };
        let multi_mod = ui.input(|i| i.modifiers.ctrl || i.modifiers.command || i.modifiers.shift);
        if checkbox_clicked {
            if is_checked {
                self.selected_paths.remove(&item.path);
            } else {
                self.selected_paths.insert(item.path.clone());
            }
        } else if resp
            .on_hover_cursor(egui::CursorIcon::PointingHand)
            .on_hover_text(format!(
                "{}\n{}  |  {}\n{}\nClick to open  |  Checkbox or Ctrl/Shift+Click to select",
                item.file_name,
                format_bytes(item.file_size),
                status_label,
                item.date_time
            ))
            .clicked()
        {
            if multi_mod || !self.selected_paths.is_empty() {
                if is_checked {
                    self.selected_paths.remove(&item.path);
                } else {
                    self.selected_paths.insert(item.path.clone());
                }
            } else {
                self.selected_idx = Some(flat_idx);
                self.lightbox_path = Some(item.path.clone());
            }
        }
    }

    fn render_help_modal(&mut self, ctx: &egui::Context) {
        if !self.show_help_modal {
            return;
        }
        let screen = ctx.screen_rect();
        egui::Area::new(egui::Id::new("gp_help_modal"))
            .order(egui::Order::Foreground)
            .fixed_pos(screen.min)
            .show(ctx, |ui| {
                let (bg_rect, bg_resp) = ui.allocate_exact_size(screen.size(), Sense::click());
                ui.painter().rect_filled(
                    bg_rect,
                    CornerRadius::ZERO,
                    Color32::from_rgba_unmultiplied(0, 0, 0, 175),
                );
                if bg_resp.clicked() {
                    self.show_help_modal = false;
                }

                let modal_size = Vec2::new(500.0_f32.min(screen.width() - 40.0), 420.0_f32.min(screen.height() - 40.0));
                let modal_rect = Rect::from_center_size(screen.center(), modal_size);
                ui.painter()
                    .rect_filled(modal_rect, CornerRadius::same(16), BG_SURFACE);
                ui.painter().rect_stroke(
                    modal_rect,
                    CornerRadius::same(16),
                    Stroke::new(1.0_f32, BORDER_OUTLINE),
                    StrokeKind::Inside,
                );
                ui.allocate_new_ui(
                    egui::UiBuilder::new().max_rect(modal_rect.shrink(22.0)),
                    |ui| {
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new("Keyboard Shortcuts & Backup Info")
                                    .size(18.0)
                                    .strong()
                                    .color(TEXT_PRIMARY),
                            );
                            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                                if icon_circle_btn(
                                    ui,
                                    30.0,
                                    BG_CONTROL,
                                    BG_CONTROL_HOVER,
                                    BORDER_SUBTLE,
                                    |p, c| icons::draw_close_x(p, c, 4.8, TEXT_PRIMARY),
                                )
                                .on_hover_text("Close (Esc)")
                                .clicked()
                                {
                                    self.show_help_modal = false;
                                }
                            });
                        });
                        ui.add_space(10.0);
                        status_badge(
                            ui,
                            "Original Quality Guaranteed  |  Selected Folders Only",
                            ACCENT_GREEN_BG,
                            ACCENT_GREEN,
                        );
                        ui.add_space(14.0);

                        egui::Grid::new("shortcuts_modal_grid")
                            .num_columns(2)
                            .spacing([24.0, 7.0])
                            .show(ui, |ui| {
                                for (keys, desc) in [
                                    ("1 - 7", "Switch Photos / Updates / Folders / Collections"),
                                    ("Arrows / H J K L", "Navigate gallery tiles or scroll fast"),
                                    ("Enter / Space", "Open selected photo in Lightbox"),
                                    ("PgUp / PgDn", "Fast page scroll up / down"),
                                    ("Home / End", "Jump to top / bottom"),
                                    ("+ / -", "Zoom image size up / down"),
                                    ("Ctrl+F or /", "Focus search bar"),
                                    ("Ctrl+A", "Add folder to back up"),
                                    ("B", "Start / stop Original Quality backup"),
                                    ("R", "Refresh DB & re-scan selected folders"),
                                    ("Ctrl+,", "Open Settings"),
                                    ("Lightbox: P / Space", "Play video (mpv / vlc / default player)"),
                                    ("Lightbox: O / G / C", "Open local / Google Photos / Copy key"),
                                    ("Esc / Q", "Close Lightbox, modal, or clear search"),
                                ] {
                                    ui.label(
                                        RichText::new(keys)
                                            .monospace()
                                            .size(12.5)
                                            .strong()
                                            .color(ACCENT_BLUE),
                                    );
                                    ui.label(RichText::new(desc).size(12.5).color(TEXT_SECONDARY));
                                    ui.end_row();
                                }
                            });
                    },
                );
            });
    }

    fn render_lightbox(&mut self, ctx: &egui::Context) {
        let Some(current_path) = self.lightbox_path.clone() else {
            return;
        };

        self.rebuild_gallery_cache_if_needed();
        let current_idx = self.cached_gallery.iter().position(|u| u.path == current_path);
        let Some(item) = current_idx
            .and_then(|i| self.cached_gallery.get(i))
            .cloned()
        else {
            self.lightbox_path = None;
            return;
        };
        let list_len = self.cached_gallery.len();
        let prev_path = current_idx
            .and_then(|i| i.checked_sub(1))
            .and_then(|i| self.cached_gallery.get(i))
            .map(|x| x.path.clone());
        let next_path = current_idx
            .and_then(|i| self.cached_gallery.get(i + 1))
            .map(|x| x.path.clone());

        if ctx.input(|i| i.key_pressed(Key::Escape) || i.key_pressed(Key::Q)) {
            self.lightbox_path = None;
            return;
        }
        if ctx.input(|i| i.key_pressed(Key::ArrowLeft) || i.key_pressed(Key::H)) {
            if let Some(p) = prev_path.clone() {
                self.selected_idx = current_idx.and_then(|x| x.checked_sub(1));
                self.lightbox_path = Some(p);
                return;
            }
        }
        if ctx.input(|i| i.key_pressed(Key::ArrowRight) || i.key_pressed(Key::L)) {
            if let Some(p) = next_path.clone() {
                self.selected_idx = current_idx.map(|x| x + 1);
                self.lightbox_path = Some(p);
                return;
            }
        }
        let is_video = is_video_extension(&item.path);
        if ctx.input(|i| {
            i.key_pressed(Key::O)
                || (is_video
                    && (i.key_pressed(Key::P)
                        || i.key_pressed(Key::Enter)
                        || i.key_pressed(Key::Space)))
        }) && Path::new(&item.path).is_file()
        {
            if is_video {
                if let Err(err) = play_video(&item.path, &item.file_name) {
                    self.show_toast(err, true);
                } else {
                    self.show_toast(format!("Playing {}", item.file_name), false);
                }
            } else {
                open_external(&item.path);
            }
        }
        if ctx.input(|i| i.key_pressed(Key::G)) && item.uploaded {
            let url = if !item.media_key.is_empty() {
                format!("https://photos.google.com/photo/{}", item.media_key)
            } else {
                "https://photos.google.com/".to_string()
            };
            open_external(&url);
        }
        if ctx.input(|i| i.key_pressed(Key::C)) && !item.media_key.is_empty() {
            ctx.copy_text(item.media_key.clone());
            self.show_toast("Copied media key", false);
        }
        if ctx.input(|i| i.key_pressed(Key::B)) && !item.uploaded {
            self.worker.send(WorkerCommand::ScanNow {
                settings: self.settings.clone(),
                force: false,
            });
            self.show_toast("Started Original Quality backup", false);
        }

        let local_exists = Path::new(&item.path).is_file();
        if local_exists
            && can_preview_extension(&item.path)
            && !self.full_textures.contains_key(&item.path)
            && !self.full_failed.contains(&item.path)
            && !self.full_requested.contains(&item.path)
        {
            self.full_requested.insert(item.path.clone());
            self.thumb_loader.request(item.path.clone(), FULL_MAX_DIM);
        }

        let screen = ctx.screen_rect();
        if screen.width() < 200.0 || screen.height() < 200.0 {
            return;
        }

        egui::Area::new(egui::Id::new("gp_lightbox"))
            .order(egui::Order::Foreground)
            .fixed_pos(screen.min)
            .show(ctx, |ui| {
                let (rect, _) = ui.allocate_exact_size(screen.size(), Sense::click());
                ui.painter()
                    .rect_filled(rect, CornerRadius::ZERO, Color32::from_rgb(10, 10, 12));

                let info_w = if rect.width() > 720.0 { 320.0 } else { 0.0 };
                let top_h = 60.0;
                let right_edge = (rect.right() - info_w).max(rect.left() + 120.0);

                // Top bar with crisp vector Back / Prev / Next icons
                let top_rect =
                    Rect::from_min_max(rect.min, pos2(right_edge, rect.top() + top_h));
                ui.allocate_new_ui(egui::UiBuilder::new().max_rect(top_rect), |ui| {
                    ui.horizontal_centered(|ui| {
                        ui.add_space(16.0);
                        // Back button with crisp vector arrow icon
                        let back_resp = icon_text_pill(
                            ui,
                            "Back",
                            |p, c, col| icons::draw_arrow_left(p, c, 6.2, col),
                        );
                        if back_resp.on_hover_text("Back to Photos (Esc)").clicked() {
                            self.lightbox_path = None;
                        }
                        ui.add_space(14.0);
                        ui.label(
                            RichText::new(truncate_label(&item.file_name, 40))
                                .size(15.0)
                                .strong()
                                .color(Color32::WHITE),
                        );

                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            ui.add_space(16.0);
                            if let Some(idx) = current_idx {
                                let has_next = next_path.is_some();
                                let has_prev = prev_path.is_some();
                                if circular_nav_btn(ui, has_next, |p, c, col| {
                                    icons::draw_chevron_right(p, c, 5.5, col)
                                })
                                .on_hover_text("Next photo (Right Arrow)")
                                .clicked()
                                {
                                    if let Some(p) = next_path.clone() {
                                        self.lightbox_path = Some(p);
                                    }
                                }
                                ui.add_space(6.0);
                                if circular_nav_btn(ui, has_prev, |p, c, col| {
                                    icons::draw_chevron_left(p, c, 5.5, col)
                                })
                                .on_hover_text("Previous photo (Left Arrow)")
                                .clicked()
                                {
                                    if let Some(p) = prev_path.clone() {
                                        self.lightbox_path = Some(p);
                                    }
                                }
                                ui.add_space(10.0);
                                ui.label(
                                    RichText::new(format!("{} / {}", idx + 1, list_len))
                                        .size(13.0)
                                        .color(TEXT_SECONDARY),
                                );
                            }
                        });
                    });
                });

                // Rounded preview canvas (with safe non-inverted bounds)
                let c_left = rect.left() + 68.0;
                let c_top = rect.top() + top_h + 12.0;
                let c_right = (right_edge - 68.0).max(c_left + 80.0);
                let c_bottom = (rect.bottom() - 20.0).max(c_top + 80.0);
                let canvas = Rect::from_min_max(pos2(c_left, c_top), pos2(c_right, c_bottom));

                let tex_opt = self
                    .full_textures
                    .get(&item.path)
                    .or_else(|| self.thumb_textures.get(&item.path));

                if let Some(tex) = tex_opt {
                    let tsize = tex.size_vec2();
                    if tsize.x > 0.0 && tsize.y > 0.0 {
                        let scale = (canvas.width() / tsize.x)
                            .min(canvas.height() / tsize.y)
                            .min(2.0);
                        let draw_rect = Rect::from_center_size(canvas.center(), tsize * scale);
                        egui::Image::new(tex)
                            .corner_radius(CornerRadius::same(RADIUS_LIGHTBOX_IMG))
                            .paint_at(ui, draw_rect);
                        ui.painter().rect_stroke(
                            draw_rect,
                            CornerRadius::same(RADIUS_LIGHTBOX_IMG),
                            Stroke::new(1.0_f32, BORDER_SUBTLE),
                            StrokeKind::Inside,
                        );

                        // Prominent clickable Play button overlay on videos
                        if is_video && local_exists {
                            let play_resp = ui.interact(
                                draw_rect,
                                egui::Id::new("lb_video_play_overlay"),
                                Sense::click(),
                            );
                            let radius = if play_resp.hovered() { 38.0 } else { 34.0 };
                            let fill = if play_resp.hovered() {
                                ACCENT_BLUE_SOLID
                            } else {
                                BG_BADGE
                            };
                            ui.painter().circle_filled(draw_rect.center(), radius, fill);
                            ui.painter().circle_stroke(
                                draw_rect.center(),
                                radius,
                                Stroke::new(2.0_f32, Color32::WHITE),
                            );
                            icons::draw_play_circle(
                                ui.painter(),
                                draw_rect.center(),
                                20.0,
                                Color32::WHITE,
                            );
                            if play_resp
                                .on_hover_cursor(egui::CursorIcon::PointingHand)
                                .on_hover_text("Play video (Space / Enter / P)")
                                .clicked()
                            {
                                if let Err(err) = play_video(&item.path, &item.file_name) {
                                    self.show_toast(err, true);
                                } else {
                                    self.show_toast(format!("Playing {}", item.file_name), false);
                                }
                            }
                        }
                    }
                } else {
                    if is_video && local_exists {
                        let play_center = canvas.center() - Vec2::new(0.0, 18.0);
                        let play_rect = Rect::from_center_size(play_center, Vec2::splat(72.0));
                        let play_resp = ui.interact(
                            play_rect,
                            egui::Id::new("lb_video_play_fallback"),
                            Sense::click(),
                        );
                        ui.painter().circle_filled(
                            play_center,
                            34.0,
                            if play_resp.hovered() {
                                ACCENT_BLUE_SOLID
                            } else {
                                BG_CARD
                            },
                        );
                        ui.painter().circle_stroke(
                            play_center,
                            34.0,
                            Stroke::new(2.0_f32, Color32::WHITE),
                        );
                        icons::draw_play_circle(ui.painter(), play_center, 18.0, Color32::WHITE);
                        ui.painter().text(
                            canvas.center() + Vec2::new(0.0, 36.0),
                            Align2::CENTER_CENTER,
                            "Click or press P / Space to play video",
                            FontId::proportional(14.0),
                            TEXT_SECONDARY,
                        );
                        if play_resp
                            .on_hover_cursor(egui::CursorIcon::PointingHand)
                            .clicked()
                        {
                            if let Err(err) = play_video(&item.path, &item.file_name) {
                                self.show_toast(err, true);
                            } else {
                                self.show_toast(format!("Playing {}", item.file_name), false);
                            }
                        }
                    } else {
                        ui.painter().text(
                            canvas.center(),
                            Align2::CENTER_CENTER,
                            if !local_exists {
                                "Local file not on disk.\nOpen in Google Photos to view online."
                            } else {
                                "Preview unavailable for this format."
                            },
                            FontId::proportional(15.0),
                            TEXT_SECONDARY,
                        );
                    }
                }

                // Floating Left/Right circular chevron buttons beside the image
                if let Some(p) = prev_path {
                    let prev_center = pos2(rect.left() + 34.0, canvas.center().y);
                    let prev_rect = Rect::from_center_size(prev_center, Vec2::splat(44.0));
                    let presp = ui.interact(
                        prev_rect,
                        egui::Id::new("lb_prev_side"),
                        Sense::click(),
                    );
                    ui.painter().circle_filled(
                        prev_center,
                        22.0,
                        if presp.hovered() {
                            BG_CONTROL_HOVER
                        } else {
                            BG_CARD
                        },
                    );
                    ui.painter()
                        .circle_stroke(prev_center, 22.0, Stroke::new(1.0_f32, BORDER_SUBTLE));
                    icons::draw_chevron_left(ui.painter(), prev_center, 7.0, Color32::WHITE);
                    if presp
                        .on_hover_cursor(egui::CursorIcon::PointingHand)
                        .on_hover_text("Previous (Left Arrow)")
                        .clicked()
                    {
                        self.lightbox_path = Some(p);
                    }
                }
                if let Some(p) = next_path {
                    let next_center = pos2(right_edge - 34.0, canvas.center().y);
                    let next_rect = Rect::from_center_size(next_center, Vec2::splat(44.0));
                    let nresp = ui.interact(
                        next_rect,
                        egui::Id::new("lb_next_side"),
                        Sense::click(),
                    );
                    ui.painter().circle_filled(
                        next_center,
                        22.0,
                        if nresp.hovered() {
                            BG_CONTROL_HOVER
                        } else {
                            BG_CARD
                        },
                    );
                    ui.painter()
                        .circle_stroke(next_center, 22.0, Stroke::new(1.0_f32, BORDER_SUBTLE));
                    icons::draw_chevron_right(ui.painter(), next_center, 7.0, Color32::WHITE);
                    if nresp
                        .on_hover_cursor(egui::CursorIcon::PointingHand)
                        .on_hover_text("Next (Right Arrow)")
                        .clicked()
                    {
                        self.lightbox_path = Some(p);
                    }
                }

                // Right Info sheet
                if info_w > 0.0 {
                    let info_rect =
                        Rect::from_min_max(pos2(right_edge, rect.top()), rect.max);
                    ui.painter()
                        .rect_filled(info_rect, CornerRadius::ZERO, BG_SURFACE);
                    ui.painter().line_segment(
                        [info_rect.left_top(), info_rect.left_bottom()],
                        Stroke::new(1.0_f32, BORDER_SUBTLE),
                    );
                    ui.allocate_new_ui(
                        egui::UiBuilder::new().max_rect(info_rect.shrink(20.0)),
                        |ui| {
                            ui.label(
                                RichText::new("Info")
                                    .size(20.0)
                                    .strong()
                                    .color(TEXT_PRIMARY),
                            );
                            ui.add_space(10.0);
                            if item.uploaded {
                                status_badge(
                                    ui,
                                    "Original Quality  |  Backed Up",
                                    ACCENT_GREEN_BG,
                                    ACCENT_GREEN,
                                );
                            } else {
                                status_badge(
                                    ui,
                                    "Not Backed Up Yet",
                                    ACCENT_AMBER_BG,
                                    ACCENT_AMBER,
                                );
                            }
                            ui.add_space(16.0);

                            info_row(ui, "File name", &item.file_name);
                            info_row(
                                ui,
                                if item.uploaded { "Backed up" } else { "Modified" },
                                &item.date_time,
                            );
                            info_row(ui, "File size", &format_bytes(item.file_size));
                            if is_video {
                                if let Some(dur) = self.video_durations.get(&item.path) {
                                    info_row(ui, "Duration", dur);
                                }
                            }
                            if let Some((w, h)) = self.image_dims.get(&item.path) {
                                info_row(ui, "Dimensions", &format!("{w} x {h}"));
                            }
                            info_row(ui, "Local path", &item.path);
                            if !item.media_key.is_empty() {
                                info_row(ui, "Media key", &item.media_key);
                            }
                            if !item.content_hash.is_empty() {
                                let short: String = item.content_hash.chars().take(16).collect();
                                info_row(ui, "SHA-256", &format!("{short}..."));
                            }

                            ui.add_space(14.0);
                            if is_video && local_exists {
                                if ui
                                    .add(
                                        egui::Button::new(
                                            RichText::new("Play video (P)")
                                                .size(13.5)
                                                .strong()
                                                .color(Color32::WHITE),
                                        )
                                        .fill(Color32::from_rgb(24, 128, 56))
                                        .corner_radius(CornerRadius::same(20))
                                        .min_size(Vec2::new(ui.available_width(), 38.0)),
                                    )
                                    .on_hover_cursor(egui::CursorIcon::PointingHand)
                                    .clicked()
                                {
                                    if let Err(err) = play_video(&item.path, &item.file_name) {
                                        self.show_toast(err, true);
                                    } else {
                                        self.show_toast(format!("Playing {}", item.file_name), false);
                                    }
                                }
                                ui.add_space(8.0);
                            }
                            if item.uploaded {
                                if ui
                                    .add(
                                        egui::Button::new(
                                            RichText::new("Open in Google Photos")
                                                .size(13.5)
                                                .strong()
                                                .color(Color32::WHITE),
                                        )
                                        .fill(ACCENT_BLUE_SOLID)
                                        .corner_radius(CornerRadius::same(20))
                                        .min_size(Vec2::new(ui.available_width(), 38.0)),
                                    )
                                    .on_hover_cursor(egui::CursorIcon::PointingHand)
                                    .clicked()
                                {
                                    let url = if !item.media_key.is_empty() {
                                        format!("https://photos.google.com/photo/{}", item.media_key)
                                    } else {
                                        "https://photos.google.com/".to_string()
                                    };
                                    open_external(&url);
                                }
                            } else if ui
                                .add(
                                    egui::Button::new(
                                        RichText::new("Upload this file")
                                            .size(13.5)
                                            .strong()
                                            .color(Color32::WHITE),
                                    )
                                    .fill(ACCENT_BLUE_SOLID)
                                    .corner_radius(CornerRadius::same(20))
                                    .min_size(Vec2::new(ui.available_width(), 38.0)),
                                )
                                .on_hover_cursor(egui::CursorIcon::PointingHand)
                                .clicked()
                            {
                                self.upload_selected_paths(vec![item.path.clone()], String::new());
                            }
                            if !item.uploaded {
                                ui.add_space(8.0);
                                let is_skipped = self.skipped_paths.contains(&item.path);
                                if ui
                                    .add(
                                        egui::Button::new(
                                            RichText::new(if is_skipped {
                                                "Unskip (include in backup)"
                                            } else {
                                                "Skip from auto-backup"
                                            })
                                            .size(13.0)
                                            .strong()
                                            .color(if is_skipped { ACCENT_GREEN } else { ACCENT_AMBER }),
                                        )
                                        .fill(if is_skipped { ACCENT_GREEN_BG } else { ACCENT_AMBER_BG })
                                        .corner_radius(CornerRadius::same(20))
                                        .min_size(Vec2::new(ui.available_width(), 36.0)),
                                    )
                                    .on_hover_cursor(egui::CursorIcon::PointingHand)
                                    .clicked()
                                {
                                    if is_skipped {
                                        self.unmark_paths_skipped(vec![item.path.clone()]);
                                    } else {
                                        self.mark_paths_skipped(vec![item.path.clone()]);
                                    }
                                }
                            }
                            ui.add_space(8.0);
                            if ui
                                .add_enabled(
                                    local_exists,
                                    egui::Button::new(RichText::new("Open local file").size(13.5))
                                        .fill(BG_CONTROL)
                                        .corner_radius(CornerRadius::same(20))
                                        .min_size(Vec2::new(ui.available_width(), 36.0)),
                                )
                                .clicked()
                            {
                                open_external(&item.path);
                            }
                            if !item.media_key.is_empty() {
                                ui.add_space(8.0);
                                if ui
                                    .add(
                                        egui::Button::new(
                                            RichText::new("Copy media key").size(13.0),
                                        )
                                        .fill(BG_CONTROL)
                                        .corner_radius(CornerRadius::same(20))
                                        .min_size(Vec2::new(ui.available_width(), 34.0)),
                                    )
                                    .clicked()
                                {
                                    ctx.copy_text(item.media_key.clone());
                                    self.show_toast("Copied media key", false);
                                }
                            }
                        },
                    );
                }
            });
    }

    fn section_header(&mut self, ui: &mut egui::Ui, title: &str, subtitle: &str) {
        ui.horizontal(|ui| {
            ui.label(
                RichText::new(title)
                    .size(24.0)
                    .strong()
                    .color(TEXT_PRIMARY),
            );
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                if icon_text_pill(ui, "Photos", |p, c, col| {
                    icons::draw_arrow_left(p, c, 5.8, col)
                })
                .clicked()
                {
                    if self.view != View::Photos {
                        self.view = View::Photos;
                        self.gallery_dirty = true;
                    }
                }
            });
        });
        ui.label(RichText::new(subtitle).size(13.5).color(TEXT_SECONDARY));
        ui.add_space(16.0);
    }

    fn render_manage_folders(&mut self, ui: &mut egui::Ui) {
        self.section_header(
            ui,
            "Selected Folders",
            "Only checked folders below are watched and backed up in Original Quality (no compression, no quota flags).",
        );

        card_frame(ui, BG_CARD, |ui| {
            ui.horizontal(|ui| {
                // Icon-only Add Folder button (opens native folder picker)
                if icon_circle_btn(
                    ui,
                    36.0,
                    ACCENT_BLUE_SOLID,
                    Color32::from_rgb(26, 115, 232),
                    BORDER_SUBTLE,
                    |p, c| icons::draw_plus_icon(p, c, 7.2, Color32::WHITE),
                )
                .on_hover_text(if self.picking_folder {
                    "Opening folder picker..."
                } else {
                    "Add folder"
                })
                .clicked()
                {
                    self.open_folder_picker_async();
                }
                ui.add_space(10.0);
                ui.add(
                    egui::TextEdit::singleline(&mut self.manual_folder_input)
                        .hint_text("Or paste folder path (~, $HOME, ...)")
                        .font(FontId::proportional(13.5))
                        .desired_width(300.0),
                );
                // Icon-only Add Path button
                if icon_circle_btn(
                    ui,
                    34.0,
                    BG_CONTROL,
                    BG_CONTROL_HOVER,
                    BORDER_SUBTLE,
                    |p, c| icons::draw_plus_icon(p, c, 6.2, TEXT_PRIMARY),
                )
                .on_hover_text("Add pasted folder path")
                .clicked()
                {
                    let raw = self.manual_folder_input.trim().to_string();
                    if !raw.is_empty() {
                        let expanded = expand_watch_path(&raw);
                        self.manual_folder_input.clear();
                        self.add_folder_path(expanded);
                    }
                }
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if solid_button(ui, "Calculate sizes", BG_CONTROL, TEXT_PRIMARY).clicked() {
                        let paths: Vec<PathBuf> = self
                            .settings
                            .selected_folders
                            .iter()
                            .map(|f| f.path.clone())
                            .collect();
                        for p in paths {
                            self.refresh_folder_stats(&p);
                        }
                        self.trigger_local_scan();
                    }
                });
            });
        });

        ui.add_space(12.0);
        if self.settings.selected_folders.is_empty() {
            card_frame(ui, BG_CARD, |ui| {
                ui.label(
                    RichText::new("No folders selected yet. Click Add folder... above.")
                        .size(14.0)
                        .color(TEXT_SECONDARY),
                );
            });
            return;
        }

        let mut remove_idx: Option<usize> = None;
        let mut changed = false;

        for (idx, folder) in self.settings.selected_folders.iter_mut().enumerate() {
            let exists = folder.path.is_dir();
            let stats = self.folder_stats_cache.get(&folder.path).copied();
            card_frame(ui, BG_CARD, |ui| {
                ui.horizontal(|ui| {
                    if ui
                        .checkbox(&mut folder.enabled, "")
                        .on_hover_text("Enable or pause backup for this folder")
                        .changed()
                    {
                        changed = true;
                    }
                    ui.vertical(|ui| {
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new(folder.path.to_string_lossy())
                                    .size(14.5)
                                    .strong()
                                    .color(if exists { TEXT_PRIMARY } else { ACCENT_RED }),
                            );
                            if !exists {
                                status_badge(ui, "Missing", ACCENT_RED_BG, ACCENT_RED);
                            } else if let Some((count, bytes)) = stats {
                                ui.label(
                                    RichText::new(format!(
                                        "{count} items  |  {}",
                                        format_bytes(bytes)
                                    ))
                                    .size(13.0)
                                    .color(TEXT_SECONDARY),
                                );
                            }
                        });
                        ui.horizontal(|ui| {
                            ui.label(
                                RichText::new("Album (optional or AUTO):")
                                    .size(12.5)
                                    .color(TEXT_MUTED),
                            );
                            if ui
                                .add(
                                    egui::TextEdit::singleline(&mut folder.album)
                                        .hint_text("none")
                                        .font(FontId::proportional(13.0))
                                        .desired_width(180.0),
                                )
                                .changed()
                            {
                                changed = true;
                            }
                        });
                    });
                    ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                        // Icon-only Delete Folder button
                        if icon_circle_btn(
                            ui,
                            34.0,
                            ACCENT_RED_BG,
                            Color32::from_rgb(96, 36, 36),
                            ACCENT_RED,
                            |p, c| icons::draw_trash_icon(p, c, 7.2, ACCENT_RED),
                        )
                        .on_hover_text("Remove folder")
                        .clicked()
                        {
                            remove_idx = Some(idx);
                        }
                    });
                });
            });
            ui.add_space(8.0);
        }

        if let Some(idx) = remove_idx {
            let removed = self.settings.selected_folders[idx].path.clone();
            self.settings.remove_folder(idx);
            self.folder_stats_cache.remove(&removed);
            changed = true;
        }
        if changed {
            self.save_settings();
        }
    }

    fn render_updates(&mut self, ui: &mut egui::Ui) {
        self.section_header(
            ui,
            "Updates",
            "Backup status, pending retries, and activity logs from gphotos.db.",
        );

        let enabled_count = self.settings.enabled_folders().len();
        ui.columns(4, |cols| {
            stat_card(
                &mut cols[0],
                "Backed up",
                &self.stats.total_uploads.to_string(),
                ACCENT_BLUE,
            );
            stat_card(
                &mut cols[1],
                "Total size",
                &format_bytes(self.stats.total_bytes),
                ACCENT_GREEN,
            );
            stat_card(
                &mut cols[2],
                "Selected folders",
                &enabled_count.to_string(),
                TEXT_PRIMARY,
            );
            stat_card(
                &mut cols[3],
                "Pending retries",
                &self.stats.pending_retries.to_string(),
                if self.stats.pending_retries > 0 {
                    ACCENT_RED
                } else {
                    TEXT_SECONDARY
                },
            );
        });

        ui.add_space(14.0);
        ui.horizontal(|ui| {
            let has_folders = enabled_count > 0;
            if ui
                .add_enabled(
                    has_folders,
                    egui::Button::new(
                        RichText::new("Scan & sync selected")
                            .size(13.0)
                            .strong()
                            .color(Color32::WHITE),
                    )
                    .fill(ACCENT_BLUE_SOLID)
                    .corner_radius(CornerRadius::same(18))
                    .min_size(Vec2::new(0.0, 34.0)),
                )
                .clicked()
            {
                self.worker.send(WorkerCommand::ScanNow {
                    settings: self.settings.clone(),
                    force: false,
                });
            }
            if ui
                .add_enabled(
                    has_folders,
                    egui::Button::new(RichText::new("Force re-scan").size(13.0))
                        .fill(BG_CONTROL)
                        .corner_radius(CornerRadius::same(18))
                        .min_size(Vec2::new(0.0, 34.0)),
                )
                .clicked()
            {
                self.worker.send(WorkerCommand::ScanNow {
                    settings: self.settings.clone(),
                    force: true,
                });
            }
            if solid_button(ui, "Retry pending", BG_CONTROL, TEXT_PRIMARY).clicked() {
                self.worker
                    .send(WorkerCommand::RetryFailed(self.settings.clone()));
            }
            // Icon-only Clear Retries button
            if icon_circle_btn(
                ui,
                34.0,
                ACCENT_RED_BG,
                Color32::from_rgb(96, 36, 36),
                ACCENT_RED,
                |p, c| icons::draw_trash_icon(p, c, 7.0, ACCENT_RED),
            )
            .on_hover_text("Clear retry queue")
            .clicked()
            {
                if let Some(db) = self.ensure_db() {
                    let _ = db.clear_retry_queue();
                }
                self.refresh_db_data();
            }
            if solid_button(ui, "Refresh", BG_CONTROL, TEXT_PRIMARY).clicked() {
                self.refresh_db_data();
                self.trigger_local_scan();
            }
        });

        ui.add_space(10.0);
        ui.label(
            RichText::new(format!(
                "{}  |  Session: {} uploaded, {} skipped, {} failed",
                self.status_text, self.session_uploaded, self.session_skipped, self.session_failed
            ))
            .size(13.0)
            .color(TEXT_SECONDARY),
        );

        if !self.retries.is_empty() {
            ui.add_space(14.0);
            card_frame(ui, BG_CARD, |ui| {
                ui.label(
                    RichText::new("Pending retries")
                        .size(14.5)
                        .strong()
                        .color(ACCENT_AMBER),
                );
                ui.add_space(6.0);
                for r in &self.retries {
                    let last = r.last_attempt.as_deref().unwrap_or("-");
                    ui.label(
                        RichText::new(format!(
                            "{}  |  attempt {}/3  |  last: {}",
                            r.path, r.attempts, last
                        ))
                        .size(12.5)
                        .color(TEXT_SECONDARY),
                    );
                }
            });
        }

        ui.add_space(16.0);
        ui.horizontal(|ui| {
            ui.label(
                RichText::new("Activity log")
                    .size(15.5)
                    .strong()
                    .color(TEXT_PRIMARY),
            );
            ui.add_space(10.0);
            let mut changed = false;
            for (f, lbl) in [
                (LogFilter::All, "All"),
                (LogFilter::Ok, "OK"),
                (LogFilter::Info, "Info"),
                (LogFilter::Warn, "Warn"),
                (LogFilter::Error, "Error"),
            ] {
                if ui
                    .selectable_value(&mut self.log_filter, f, RichText::new(lbl).size(13.0))
                    .changed()
                {
                    changed = true;
                }
            }
            if changed {
                self.refresh_db_data();
            }
            ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                // Icon-only Clear Logs button
                if icon_circle_btn(
                    ui,
                    34.0,
                    ACCENT_RED_BG,
                    Color32::from_rgb(96, 36, 36),
                    ACCENT_RED,
                    |p, c| icons::draw_trash_icon(p, c, 7.0, ACCENT_RED),
                )
                .on_hover_text("Clear activity logs")
                .clicked()
                {
                    if let Some(db) = self.ensure_db() {
                        let _ = db.clear_logs();
                    }
                    self.refresh_db_data();
                }
            });
        });
        ui.add_space(8.0);

        card_frame(ui, BG_CHROME, |ui| {
            if self.logs.is_empty() {
                ui.label(
                    RichText::new("No activity logs yet.")
                        .size(13.5)
                        .color(TEXT_MUTED),
                );
            } else {
                for entry in &self.logs {
                    let lc = match entry.level.as_str() {
                        "OK" => ACCENT_GREEN,
                        "WARN" => ACCENT_AMBER,
                        "ERROR" => ACCENT_RED,
                        _ => TEXT_SECONDARY,
                    };
                    ui.horizontal(|ui| {
                        ui.label(
                            RichText::new(format!("[{}]", entry.timestamp))
                                .monospace()
                                .size(12.0)
                                .color(TEXT_MUTED),
                        );
                        ui.label(
                            RichText::new(format!("[{}]", entry.level))
                                .monospace()
                                .size(12.0)
                                .strong()
                                .color(lc),
                        );
                        ui.label(
                            RichText::new(&entry.message)
                                .size(13.0)
                                .color(TEXT_PRIMARY),
                        );
                    });
                }
            }
        });
    }

    fn render_accounts(&mut self, ui: &mut egui::Ui) {
        self.section_header(
            ui,
            "Accounts",
            "Connect Google Photos via Embedded Setup oauth_token (saved locally in gotohp.config, chmod 600).",
        );

        card_frame(ui, BG_CARD, |ui| {
            ui.label(
                RichText::new(
                    "Open https://accounts.google.com/embedded/setup/v2/android -> Sign in -> F12 -> Cookies -> copy oauth_token.",
                )
                .size(13.0)
                .color(TEXT_SECONDARY),
            );
            ui.add_space(10.0);
            ui.horizontal(|ui| {
                ui.add(
                    egui::TextEdit::singleline(&mut self.oauth_token_input)
                        .password(true)
                        .hint_text("Paste oauth_token cookie...")
                        .font(FontId::proportional(13.5))
                        .desired_width(380.0),
                );
                // Icon-only Connect Account button
                if icon_circle_btn(
                    ui,
                    36.0,
                    ACCENT_BLUE_SOLID,
                    Color32::from_rgb(26, 115, 232),
                    BORDER_SUBTLE,
                    |p, c| icons::draw_plus_icon(p, c, 7.2, Color32::WHITE),
                )
                .on_hover_text("Connect account")
                .clicked()
                {
                    let tok = std::mem::take(&mut self.oauth_token_input);
                    match add_account(&self.paths, &tok) {
                        Ok(msg) => {
                            self.account_status = Some((true, msg));
                            self.refresh_accounts();
                        }
                        Err(e) => {
                            self.account_status = Some((false, e.to_string()));
                        }
                    }
                }
            });
            if let Some((ok, msg)) = &self.account_status {
                ui.add_space(6.0);
                ui.label(
                    RichText::new(msg)
                        .size(13.0)
                        .color(if *ok { ACCENT_GREEN } else { ACCENT_RED }),
                );
            }
        });

        ui.add_space(12.0);
        let list = self.accounts.clone();
        if list.is_empty() {
            ui.label(
                RichText::new("No accounts connected yet.")
                    .size(14.0)
                    .color(TEXT_MUTED),
            );
        } else {
            for acc in list {
                card_frame(ui, BG_CARD, |ui| {
                    ui.horizontal(|ui| {
                        ui.label(
                            RichText::new(&acc.email)
                                .size(15.0)
                                .strong()
                                .color(TEXT_PRIMARY),
                        );
                        if acc.active {
                            status_badge(ui, "Active", ACCENT_GREEN_BG, ACCENT_GREEN);
                        }
                        ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                            // Icon-only Remove Account button
                            if icon_circle_btn(
                                ui,
                                34.0,
                                ACCENT_RED_BG,
                                Color32::from_rgb(96, 36, 36),
                                ACCENT_RED,
                                |p, c| icons::draw_trash_icon(p, c, 7.2, ACCENT_RED),
                            )
                            .on_hover_text("Remove account")
                            .clicked()
                            {
                                match remove_account(&self.paths, &acc.email) {
                                    Ok(()) => {
                                        self.show_toast(format!("Removed {}", acc.email), false);
                                        self.refresh_accounts();
                                    }
                                    Err(e) => self.show_toast(e.to_string(), true),
                                }
                            }
                            if !acc.active
                                && solid_button(ui, "Set active", BG_CONTROL, ACCENT_BLUE)
                                    .clicked()
                            {
                                match set_active_account(&self.paths, &acc.email) {
                                    Ok(()) => {
                                        self.settings.active_account = acc.email.clone();
                                        self.save_settings();
                                        self.refresh_accounts();
                                        self.show_toast(format!("Active: {}", acc.email), false);
                                    }
                                    Err(e) => self.show_toast(e.to_string(), true),
                                }
                            }
                        });
                    });
                });
                ui.add_space(8.0);
            }
        }
    }

    fn render_settings(&mut self, ui: &mut egui::Ui) {
        self.section_header(
            ui,
            "Settings",
            "Quality is permanently locked to Original Quality. --saver and --use-quota are never passed.",
        );

        let mut changed = false;
        card_frame(ui, ACCENT_GREEN_BG, |ui| {
            ui.label(
                RichText::new("Backup quality: Original quality (locked)")
                    .size(14.5)
                    .strong()
                    .color(ACCENT_GREEN),
            );
            ui.label(
                RichText::new(
                    "Every photo, RAW image, and video from your selected folders uploads uncompressed without counting against storage quota.",
                )
                .size(13.0)
                .color(TEXT_PRIMARY),
            );
        });

        ui.add_space(12.0);
        card_frame(ui, BG_CARD, |ui| {
            egui::Grid::new("gp_settings_grid")
                .num_columns(2)
                .spacing([28.0, 12.0])
                .show(ui, |ui| {
                    ui.label(RichText::new("Minimum file size (KB)").size(14.0));
                    let mut min_kb = self.settings.min_file_size_bytes / 1024;
                    if ui
                        .add(egui::DragValue::new(&mut min_kb).range(0..=102_400))
                        .changed()
                    {
                        self.settings.min_file_size_bytes = min_kb * 1024;
                        changed = true;
                    }
                    ui.end_row();

                    ui.label(RichText::new("Safety sweep interval (min, 0 = off)").size(14.0));
                    if ui
                        .add(
                            egui::DragValue::new(&mut self.settings.sweep_interval_mins)
                                .range(0..=240),
                        )
                        .changed()
                    {
                        changed = true;
                    }
                    ui.end_row();

                    ui.label(RichText::new("Upload threads").size(14.0));
                    if ui
                        .add(egui::DragValue::new(&mut self.settings.upload_threads).range(1..=16))
                        .changed()
                    {
                        changed = true;
                    }
                    ui.end_row();

                    ui.label(RichText::new("Default album (or AUTO)").size(14.0));
                    if ui
                        .add(
                            egui::TextEdit::singleline(&mut self.settings.default_album)
                                .font(FontId::proportional(13.5))
                                .desired_width(240.0),
                        )
                        .changed()
                    {
                        changed = true;
                    }
                    ui.end_row();

                    ui.label(RichText::new("Exclude directory pattern").size(14.0));
                    if ui
                        .add(
                            egui::TextEdit::singleline(&mut self.settings.exclude_pattern)
                                .hint_text("e.g. @eaDir")
                                .font(FontId::proportional(13.5))
                                .desired_width(240.0),
                        )
                        .changed()
                    {
                        changed = true;
                    }
                    ui.end_row();

                    ui.label(RichText::new("Proxy URL (optional)").size(14.0));
                    if ui
                        .add(
                            egui::TextEdit::singleline(&mut self.settings.proxy_url)
                                .hint_text("http://host:port")
                                .font(FontId::proportional(13.5))
                                .desired_width(240.0),
                        )
                        .changed()
                    {
                        changed = true;
                    }
                    ui.end_row();
                });

            ui.add_space(14.0);
            changed |= ui
                .checkbox(
                    &mut self.settings.date_from_filename,
                    RichText::new("Set media date from filename (--date-from-filename)").size(14.0),
                )
                .changed();
            changed |= ui
                .checkbox(
                    &mut self.settings.pair_live_photos,
                    RichText::new("Pair Apple Live Photos (--pair-live-photos)").size(14.0),
                )
                .changed();
            changed |= ui
                .checkbox(
                    &mut self.settings.auto_start_watch,
                    RichText::new("Auto-start watching selected folders on launch").size(14.0),
                )
                .changed();
            changed |= ui
                .checkbox(
                    &mut self.settings.delete_after_upload,
                    RichText::new("Delete local file after verified upload").size(14.0),
                )
                .changed();
        });

        ui.add_space(12.0);
        card_frame(ui, BG_CARD, |ui| {
            ui.label(
                RichText::new("Keyboard shortcuts")
                    .size(14.0)
                    .strong()
                    .color(TEXT_PRIMARY),
            );
            ui.add_space(4.0);
            ui.label(
                RichText::new(
                    "1-7 Views  |  Arrows / HJKL Navigate  |  Enter Open  |  PgUp/PgDn/Home/End Fast scroll  |  +/- Zoom  |  B Backup  |  R Refresh  |  Ctrl+F or / Search  |  ? Help",
                )
                .size(12.5)
                .color(TEXT_SECONDARY),
            );
        });

        ui.add_space(12.0);
        card_frame(ui, BG_CARD, |ui| {
            ui.label(
                RichText::new(format!(
                    "Upload engine  |  gotohp-cli  ({} formats supported)",
                    SUPPORTED_EXTENSIONS.len()
                ))
                .size(14.0)
                .strong()
                .color(TEXT_PRIMARY),
            );
            ui.add_space(4.0);
            ui.label(
                RichText::new(format!("Database: {}", self.paths.db_path.display()))
                    .size(13.0)
                    .color(TEXT_SECONDARY),
            );
            ui.label(
                RichText::new(
                    "Note: gotohp-cli v0.11.0 does not expose remote cloud library listing; this app displays all media backed up via GoogleUnlimited.",
                )
                .size(12.5)
                .color(TEXT_MUTED),
            );
            ui.add_space(10.0);
            if solid_button(ui, "Verify binary SHA-256", BG_CONTROL, ACCENT_BLUE).clicked() {
                match &self.gotohp_bin_path {
                    Some(bin) => match verify_binary_integrity(bin) {
                        Ok(msg) => self.integrity_status = Some((true, msg)),
                        Err(e) => self.integrity_status = Some((false, e.to_string())),
                    },
                    None => self.integrity_status = Some((false, "Binary not found".to_string())),
                }
            }
            if let Some((ok, msg)) = &self.integrity_status {
                ui.add_space(4.0);
                ui.label(
                    RichText::new(msg)
                        .size(13.0)
                        .color(if *ok { ACCENT_GREEN } else { ACCENT_RED }),
                );
            }
        });

        if changed {
            self.save_settings();
        }
    }
}

/// Converts Unix epoch seconds (UTC) into `YYYY-MM-DD HH:MM:SS` using Howard Hinnant's civil algorithm.
fn format_unix_timestamp(secs: u64) -> String {
    let days = (secs / 86_400) as i64;
    let time_of_day = secs % 86_400;
    let hour = time_of_day / 3600;
    let minute = (time_of_day % 3600) / 60;
    let second = time_of_day % 60;

    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = if m <= 2 { y + 1 } else { y };
    format!("{year:04}-{m:02}-{d:02} {hour:02}:{minute:02}:{second:02}")
}

fn icon_circle_btn(
    ui: &mut egui::Ui,
    diameter: f32,
    fill: Color32,
    hover_fill: Color32,
    border: Color32,
    draw_icon: impl FnOnce(&egui::Painter, egui::Pos2),
) -> egui::Response {
    let (rect, resp) = ui.allocate_exact_size(Vec2::splat(diameter), Sense::click());
    let bg = if resp.hovered() { hover_fill } else { fill };
    ui.painter().circle_filled(rect.center(), diameter * 0.5, bg);
    ui.painter().circle_stroke(
        rect.center(),
        diameter * 0.5,
        Stroke::new(
            1.0_f32,
            if resp.hovered() {
                ACCENT_BLUE
            } else {
                border
            },
        ),
    );
    draw_icon(ui.painter(), rect.center());
    resp.on_hover_cursor(egui::CursorIcon::PointingHand)
}

fn folder_short_name(path: &Path) -> String {
    path.file_name()
        .map(|n| n.to_string_lossy().to_string())
        .unwrap_or_else(|| path.to_string_lossy().to_string())
}

fn display_name(u: &UploadRecord) -> String {
    if !u.file_name.is_empty() {
        u.file_name.clone()
    } else {
        Path::new(&u.path)
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| u.path.clone())
    }
}

fn truncate_label(s: &str, max_chars: usize) -> String {
    if s.chars().count() <= max_chars {
        s.to_string()
    } else {
        let prefix: String = s.chars().take(max_chars.saturating_sub(1)).collect();
        format!("{prefix}...")
    }
}

/// Formats `YYYY-MM-DD` as `Wed 23 Dec`.
fn format_gphotos_date(ymd: &str) -> String {
    let parts: Vec<&str> = ymd.split('-').collect();
    if parts.len() != 3 {
        return ymd.to_string();
    }
    let (Ok(y), Ok(m), Ok(d)) = (
        parts[0].parse::<i32>(),
        parts[1].parse::<u32>(),
        parts[2].parse::<u32>(),
    ) else {
        return ymd.to_string();
    };
    let month = match m {
        1 => "Jan",
        2 => "Feb",
        3 => "Mar",
        4 => "Apr",
        5 => "May",
        6 => "Jun",
        7 => "Jul",
        8 => "Aug",
        9 => "Sep",
        10 => "Oct",
        11 => "Nov",
        12 => "Dec",
        _ => return ymd.to_string(),
    };
    let t = [0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4];
    let yy = if m < 3 { y - 1 } else { y };
    let dow = (yy + yy / 4 - yy / 100 + yy / 400 + t[(m - 1) as usize] + d as i32) % 7;
    let weekday = match dow.rem_euclid(7) {
        0 => "Sun",
        1 => "Mon",
        2 => "Tue",
        3 => "Wed",
        4 => "Thu",
        5 => "Fri",
        _ => "Sat",
    };
    format!("{weekday} {d} {month}")
}

fn center_crop_uv(tex_size: Vec2, target_size: Vec2) -> Rect {
    if tex_size.x <= 0.0 || tex_size.y <= 0.0 || target_size.x <= 0.0 || target_size.y <= 0.0 {
        return Rect::from_min_max(pos2(0.0, 0.0), pos2(1.0, 1.0));
    }
    let tex_aspect = tex_size.x / tex_size.y;
    let target_aspect = target_size.x / target_size.y;
    if tex_aspect > target_aspect {
        let keep = target_aspect / tex_aspect;
        let pad = (1.0 - keep) * 0.5;
        Rect::from_min_max(pos2(pad, 0.0), pos2(1.0 - pad, 1.0))
    } else {
        let keep = tex_aspect / target_aspect;
        let pad = (1.0 - keep) * 0.5;
        Rect::from_min_max(pos2(0.0, pad), pos2(1.0, 1.0 - pad))
    }
}

fn play_video(path: &str, title: &str) -> Result<(), String> {
    use std::process::Stdio;
    #[cfg(target_os = "linux")]
    {
        if Command::new("mpv")
            .args(["--force-window=immediate", "--quiet", &format!("--title={title}")])
            .arg(path)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .is_ok()
        {
            return Ok(());
        }
        if Command::new("vlc")
            .arg(path)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .is_ok()
        {
            return Ok(());
        }
        Command::new("xdg-open")
            .arg(path)
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .map(|_| ())
            .map_err(|e| format!("Could not launch video player: {e}"))
    }
    #[cfg(target_os = "macos")]
    {
        let _ = title;
        Command::new("open")
            .arg(path)
            .spawn()
            .map(|_| ())
            .map_err(|e| format!("Could not open video: {e}"))
    }
    #[cfg(target_os = "windows")]
    {
        let _ = title;
        Command::new("cmd")
            .args(["/C", "start", "", path])
            .spawn()
            .map(|_| ())
            .map_err(|e| format!("Could not open video: {e}"))
    }
}

fn open_external(target: &str) {
    #[cfg(target_os = "linux")]
    let _ = Command::new("xdg-open").arg(target).spawn();
    #[cfg(target_os = "macos")]
    let _ = Command::new("open").arg(target).spawn();
    #[cfg(target_os = "windows")]
    let _ = Command::new("cmd").args(["/C", "start", "", target]).spawn();
}

fn apply_google_photos_theme(ctx: &egui::Context) {
    let mut visuals = egui::Visuals::dark();
    visuals.window_fill = BG_SURFACE;
    visuals.panel_fill = BG_CHROME;
    visuals.faint_bg_color = BG_CARD;
    visuals.extreme_bg_color = BG_SEARCH;
    visuals.window_corner_radius = CornerRadius::same(12);
    visuals.menu_corner_radius = CornerRadius::same(12);
    visuals.window_stroke = Stroke::new(1.0_f32, BORDER_SUBTLE);
    visuals.widgets.noninteractive.bg_fill = BG_CARD;
    visuals.widgets.noninteractive.fg_stroke = Stroke::new(1.0_f32, TEXT_PRIMARY);
    visuals.widgets.inactive.bg_fill = BG_CONTROL;
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.1_f32, TEXT_PRIMARY);
    visuals.widgets.inactive.corner_radius = CornerRadius::same(8);
    visuals.widgets.hovered.bg_fill = BG_CONTROL_HOVER;
    visuals.widgets.hovered.bg_stroke = Stroke::new(1.2_f32, ACCENT_BLUE);
    visuals.widgets.hovered.corner_radius = CornerRadius::same(8);
    visuals.widgets.active.bg_fill = ACCENT_BLUE_SOLID;
    visuals.widgets.active.corner_radius = CornerRadius::same(8);
    visuals.selection.bg_fill = BG_NAV_ACTIVE;
    visuals.hyperlink_color = ACCENT_BLUE;
        ctx.set_visuals(visuals);
    ctx.style_mut(|s| {
        s.spacing.scroll.floating = false;
        s.spacing.scroll.bar_width = 10.0;
        s.spacing.scroll.handle_min_length = 42.0;
        s.spacing.scroll.bar_inner_margin = 2.0;
        s.spacing.scroll.bar_outer_margin = 2.0;
    });
}

fn card_frame(ui: &mut egui::Ui, fill: Color32, add_contents: impl FnOnce(&mut egui::Ui)) {
    egui::Frame::new()
        .fill(fill)
        .stroke(Stroke::new(1.0_f32, BORDER_SUBTLE))
        .corner_radius(CornerRadius::same(12))
        .inner_margin(egui::Margin::same(14))
        .show(ui, add_contents);
}

fn solid_button(ui: &mut egui::Ui, label: &str, fill: Color32, fg: Color32) -> egui::Response {
    ui.add(
        egui::Button::new(RichText::new(label).size(13.0).strong().color(fg))
            .fill(fill)
            .stroke(Stroke::new(1.0_f32, BORDER_SUBTLE))
            .corner_radius(CornerRadius::same(18))
            .min_size(Vec2::new(0.0, 34.0)),
    )
    .on_hover_cursor(egui::CursorIcon::PointingHand)
}

fn icon_text_pill(
    ui: &mut egui::Ui,
    label: &str,
    draw_icon: impl FnOnce(&egui::Painter, egui::Pos2, Color32),
) -> egui::Response {
    let text_w = (label.chars().count() as f32) * 8.0;
    let size = Vec2::new(38.0 + text_w, 34.0);
    let (rect, resp) = ui.allocate_exact_size(size, Sense::click());
    let fill = if resp.hovered() {
        BG_CONTROL_HOVER
    } else {
        BG_CONTROL
    };
    ui.painter()
        .rect_filled(rect, CornerRadius::same(17), fill);
    ui.painter().rect_stroke(
        rect,
        CornerRadius::same(17),
        Stroke::new(
            1.0_f32,
            if resp.hovered() {
                ACCENT_BLUE
            } else {
                BORDER_SUBTLE
            },
        ),
        StrokeKind::Inside,
    );
    draw_icon(
        ui.painter(),
        pos2(rect.left() + 18.0, rect.center().y),
        Color32::WHITE,
    );
    ui.painter().text(
        pos2(rect.left() + 31.0, rect.center().y + 0.5),
        Align2::LEFT_CENTER,
        label,
        FontId::proportional(13.0),
        Color32::WHITE,
    );
    resp.on_hover_cursor(egui::CursorIcon::PointingHand)
}

fn circular_nav_btn(
    ui: &mut egui::Ui,
    enabled: bool,
    draw_icon: impl FnOnce(&egui::Painter, egui::Pos2, Color32),
) -> egui::Response {
    let (rect, resp) = ui.allocate_exact_size(Vec2::splat(34.0), Sense::click());
    let fill = if !enabled {
        Color32::from_rgb(28, 29, 32)
    } else if resp.hovered() {
        BG_CONTROL_HOVER
    } else {
        BG_CONTROL
    };
    ui.painter().circle_filled(rect.center(), 17.0, fill);
    ui.painter().circle_stroke(
        rect.center(),
        17.0,
        Stroke::new(
            1.0_f32,
            if enabled && resp.hovered() {
                ACCENT_BLUE
            } else {
                BORDER_SUBTLE
            },
        ),
    );
    let col = if enabled {
        Color32::WHITE
    } else {
        Color32::from_rgb(90, 92, 98)
    };
    draw_icon(ui.painter(), rect.center(), col);
    if enabled {
        resp.on_hover_cursor(egui::CursorIcon::PointingHand)
    } else {
        resp
    }
}

fn top_icon_btn(
    ui: &mut egui::Ui,
    active: bool,
    draw: impl FnOnce(&egui::Painter, egui::Pos2, Color32),
) -> egui::Response {
    let (rect, resp) = ui.allocate_exact_size(Vec2::splat(36.0), Sense::click());
    if active {
        ui.painter()
            .circle_filled(rect.center(), 18.0, BG_NAV_ACTIVE);
    } else if resp.hovered() {
        ui.painter().circle_filled(rect.center(), 18.0, BG_SEARCH);
    }
    let col = if active {
        TEXT_NAV_ACTIVE
    } else if resp.hovered() {
        Color32::WHITE
    } else {
        TEXT_SECONDARY
    };
    draw(ui.painter(), rect.center(), col);
    resp.on_hover_cursor(egui::CursorIcon::PointingHand)
}

fn stat_card(ui: &mut egui::Ui, label: &str, value: &str, accent: Color32) {
    card_frame(ui, BG_CARD, |ui| {
        ui.set_min_width(ui.available_width());
        ui.label(RichText::new(label).size(12.5).color(TEXT_MUTED));
        ui.add_space(4.0);
        ui.label(RichText::new(value).size(24.0).strong().color(accent));
    });
}

fn status_badge(ui: &mut egui::Ui, text: &str, bg: Color32, fg: Color32) {
    egui::Frame::new()
        .fill(bg)
        .corner_radius(CornerRadius::same(10))
        .inner_margin(egui::Margin::symmetric(9, 3))
        .show(ui, |ui| {
            ui.label(RichText::new(text).size(11.0).strong().color(fg));
        });
}

fn info_row(ui: &mut egui::Ui, label: &str, value: &str) {
    ui.label(RichText::new(label).size(11.5).color(TEXT_MUTED));
    ui.label(RichText::new(value).size(13.5).color(TEXT_PRIMARY));
    ui.add_space(10.0);
}
