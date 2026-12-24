use crate::config::{AppPaths, AppSettings, SelectedFolder};
use crate::db::Database;
use crate::gotohp::{upload_file_highest_quality, UploadOptions};
use crate::media::{
    compute_sha256, format_bytes, is_eligible_media, scan_folder, wait_for_file_ready, Readiness,
};
use crossbeam_channel::{unbounded, Receiver, Sender};
use notify::{Event, EventKind, RecommendedWatcher, RecursiveMode, Watcher};
use std::collections::VecDeque;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread::{self, JoinHandle};
use std::time::{Duration, Instant};

#[derive(Debug, Clone)]
pub enum WorkerCommand {
    StartWatch(AppSettings),
    StopWatch,
    ScanNow {
        settings: AppSettings,
        force: bool,
    },
    RetryFailed(AppSettings),
    UpdateSettings(AppSettings),
    Shutdown,
}

#[derive(Debug, Clone)]
pub struct ActiveUploadInfo {
    pub file_name: String,
    #[allow(dead_code)]
    pub path: String,
    pub total_bytes: u64,
    pub uploaded_bytes: u64,
    pub progress: f32,
    pub elapsed_secs: f32,
    #[allow(dead_code)]
    pub folder_album: String,
}

#[derive(Debug, Clone)]
pub enum WorkerEvent {
    WatchingChanged(bool),
    StatusText(String),
    ActiveUpload(Option<ActiveUploadInfo>),
    QueueCount(usize),
    SessionCounts { uploaded: u64, failed: u64, skipped: u64 },
    DataUpdated,
    Toast { is_error: bool, message: String },
}

pub struct WorkerHandle {
    pub tx: Sender<WorkerCommand>,
    pub rx: Receiver<WorkerEvent>,
    stop_flag: Arc<AtomicBool>,
    _join: Option<JoinHandle<()>>,
}

impl WorkerHandle {
    pub fn spawn(paths: AppPaths) -> Self {
        let (cmd_tx, cmd_rx) = unbounded::<WorkerCommand>();
        let (evt_tx, evt_rx) = unbounded::<WorkerEvent>();
        let stop_flag = Arc::new(AtomicBool::new(false));
        let stop_clone = Arc::clone(&stop_flag);

        let join = thread::spawn(move || {
            worker_loop(paths, cmd_rx, evt_tx, stop_clone);
        });

        Self {
            tx: cmd_tx,
            rx: evt_rx,
            stop_flag,
            _join: Some(join),
        }
    }

    pub fn request_stop_current(&self) {
        self.stop_flag.store(true, Ordering::Relaxed);
    }

    pub fn send(&self, cmd: WorkerCommand) {
        let _ = self.tx.send(cmd);
    }
}

struct QueuedItem {
    path: PathBuf,
    album: String,
    force: bool,
}

fn worker_loop(
    paths: AppPaths,
    cmd_rx: Receiver<WorkerCommand>,
    evt_tx: Sender<WorkerEvent>,
    stop_flag: Arc<AtomicBool>,
) {
    let mut watching = false;
    let mut current_settings = paths.load_settings();
    let mut _watcher: Option<RecommendedWatcher> = None;
    let (fs_tx, fs_rx) = unbounded::<notify::Result<Event>>();
    let mut queue: VecDeque<QueuedItem> = VecDeque::new();
    let mut last_sweep = Instant::now();
    let mut last_retry = Instant::now();
    let mut session_uploaded = 0u64;
    let mut session_failed = 0u64;
    let mut session_skipped = 0u64;

    loop {
        // Drain incoming commands
        while let Ok(cmd) = cmd_rx.try_recv() {
            match cmd {
                WorkerCommand::StartWatch(settings) => {
                    current_settings = settings;
                    let enabled = current_settings.enabled_folders();
                    if enabled.is_empty() {
                        let _ = evt_tx.send(WorkerEvent::Toast {
                            is_error: true,
                            message: "Select and enable at least one folder first.".to_string(),
                        });
                        let _ = evt_tx.send(WorkerEvent::StatusText(
                            "Idle — no folders selected".to_string(),
                        ));
                        let _ = evt_tx.send(WorkerEvent::WatchingChanged(false));
                        continue;
                    }

                    stop_flag.store(false, Ordering::Relaxed);
                    _watcher = build_watcher(&enabled, fs_tx.clone(), &evt_tx);
                    watching = _watcher.is_some();
                    let _ = evt_tx.send(WorkerEvent::WatchingChanged(watching));

                    if watching {
                        log_db(
                            &paths,
                            "INFO",
                            &format!(
                                "Started watching {} selected folder(s) (Original/Highest quality).",
                                enabled.len()
                            ),
                        );
                        enqueue_folders(&enabled, &current_settings, false, &mut queue, &evt_tx);
                        last_sweep = Instant::now();
                        last_retry = Instant::now();
                        let _ = evt_tx.send(WorkerEvent::DataUpdated);
                    }
                }
                WorkerCommand::StopWatch => {
                    stop_flag.store(true, Ordering::Relaxed);
                    watching = false;
                    _watcher = None;
                    queue.clear();
                    let _ = evt_tx.send(WorkerEvent::WatchingChanged(false));
                    let _ = evt_tx.send(WorkerEvent::QueueCount(0));
                    let _ = evt_tx.send(WorkerEvent::ActiveUpload(None));
                    let _ = evt_tx.send(WorkerEvent::StatusText("Stopped".to_string()));
                    log_db(&paths, "INFO", "Watcher stopped by user.");
                    let _ = evt_tx.send(WorkerEvent::DataUpdated);
                }
                WorkerCommand::ScanNow { settings, force } => {
                    current_settings = settings;
                    let enabled = current_settings.enabled_folders();
                    if enabled.is_empty() {
                        let _ = evt_tx.send(WorkerEvent::Toast {
                            is_error: true,
                            message: "Select and enable at least one folder first.".to_string(),
                        });
                        continue;
                    }
                    stop_flag.store(false, Ordering::Relaxed);
                    enqueue_folders(&enabled, &current_settings, force, &mut queue, &evt_tx);
                    let _ = evt_tx.send(WorkerEvent::StatusText(format!(
                        "Queued {} file(s) from selected folder(s)",
                        queue.len()
                    )));
                }
                WorkerCommand::RetryFailed(settings) => {
                    current_settings = settings;
                    stop_flag.store(false, Ordering::Relaxed);
                    enqueue_retries(&paths, &current_settings, &mut queue, &evt_tx);
                }
                WorkerCommand::UpdateSettings(settings) => {
                    current_settings = settings;
                    if watching {
                        let enabled = current_settings.enabled_folders();
                        if enabled.is_empty() {
                            watching = false;
                            _watcher = None;
                            let _ = evt_tx.send(WorkerEvent::WatchingChanged(false));
                            let _ = evt_tx.send(WorkerEvent::StatusText(
                                "Idle — no folders selected".to_string(),
                            ));
                        } else {
                            _watcher = build_watcher(&enabled, fs_tx.clone(), &evt_tx);
                        }
                    }
                }
                WorkerCommand::Shutdown => {
                    stop_flag.store(true, Ordering::Relaxed);
                    return;
                }
            }
        }

        // Drain filesystem events from watched selected folders ONLY
        while let Ok(res) = fs_rx.try_recv() {
            if !watching {
                continue;
            }
            if let Ok(event) = res {
                if matches!(
                    event.kind,
                    EventKind::Create(_) | EventKind::Modify(_)
                ) {
                    let enabled = current_settings.enabled_folders();
                    for p in event.paths {
                        if let Some(folder) = find_owning_folder(&p, &enabled) {
                            if is_eligible_media(&p, current_settings.min_file_size_bytes).is_some()
                            {
                                let album = resolve_album(folder, &current_settings);
                                push_unique(&mut queue, QueuedItem { path: p, album, force: false });
                                let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
                            }
                        }
                    }
                }
            }
        }

        // Periodic safety sweep (ONLY selected enabled folders)
        if watching && current_settings.sweep_interval_mins > 0 {
            let interval = Duration::from_secs(current_settings.sweep_interval_mins * 60);
            if last_sweep.elapsed() >= interval {
                let enabled = current_settings.enabled_folders();
                enqueue_folders(&enabled, &current_settings, false, &mut queue, &evt_tx);
                last_sweep = Instant::now();
            }
        }

        // Periodic retry queue flush every 30s
        if watching && last_retry.elapsed() >= Duration::from_secs(30) {
            enqueue_retries(&paths, &current_settings, &mut queue, &evt_tx);
            last_retry = Instant::now();
        }

        // Process next queued item
        if let Some(item) = queue.pop_front() {
            let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
            if stop_flag.load(Ordering::Relaxed) {
                continue;
            }

            let Some(file_size) =
                is_eligible_media(&item.path, current_settings.min_file_size_bytes)
            else {
                continue;
            };

            let file_name = item
                .path
                .file_name()
                .map(|n| n.to_string_lossy().to_string())
                .unwrap_or_default();
            let path_str = item.path.to_string_lossy().to_string();

            // Dedup check against gphotos.db
            let content_hash = compute_sha256(&item.path).unwrap_or_default();
            if !item.force {
                if let Ok(db) = Database::open(&paths.db_path) {
                    if db
                        .is_uploaded(
                            &path_str,
                            &file_name,
                            file_size,
                            (!content_hash.is_empty()).then_some(content_hash.as_str()),
                        )
                        .unwrap_or(false)
                    {
                        session_skipped += 1;
                        let _ = evt_tx.send(WorkerEvent::SessionCounts {
                            uploaded: session_uploaded,
                            failed: session_failed,
                            skipped: session_skipped,
                        });
                        continue;
                    }
                }
            }

            let _ = evt_tx.send(WorkerEvent::StatusText(format!(
                "Checking readiness: {file_name}"
            )));

            match wait_for_file_ready(&item.path, 30, &stop_flag) {
                Readiness::Missing => {
                    if let Ok(db) = Database::open(&paths.db_path) {
                        let _ = db.remove_retry(&path_str);
                    }
                    continue;
                }
                Readiness::StillLockedOrGrowing => {
                    if let Ok(db) = Database::open(&paths.db_path) {
                        let prev = db.get_retry_attempts(&path_str).unwrap_or(0);
                        let _ = db.save_retry(&path_str, prev);
                        let _ = db.write_log(
                            "WARN",
                            &format!("File still downloading/locked ({file_name}) — queued for retry."),
                        );
                    }
                    let _ = evt_tx.send(WorkerEvent::DataUpdated);
                    continue;
                }
                Readiness::Ready => {}
            }

            let _ = evt_tx.send(WorkerEvent::StatusText(format!(
                "Uploading (Original Quality): {file_name}"
            )));

            let opts = UploadOptions {
                album: (!item.album.is_empty()).then_some(item.album.clone()),
                account: (!current_settings.active_account.trim().is_empty())
                    .then_some(current_settings.active_account.trim().to_string()),
                proxy: (!current_settings.proxy_url.trim().is_empty())
                    .then_some(current_settings.proxy_url.trim().to_string()),
                threads: current_settings.upload_threads,
                force: item.force,
                date_from_filename: current_settings.date_from_filename,
                pair_live_photos: current_settings.pair_live_photos,
                exclude_pattern: (!current_settings.exclude_pattern.trim().is_empty())
                    .then_some(current_settings.exclude_pattern.trim().to_string()),
            };

            let outcome = upload_file_highest_quality(
                &paths,
                &item.path,
                file_size,
                &opts,
                &stop_flag,
                |progress, uploaded_bytes, elapsed| {
                    let _ = evt_tx.send(WorkerEvent::ActiveUpload(Some(ActiveUploadInfo {
                        file_name: file_name.clone(),
                        path: path_str.clone(),
                        total_bytes: file_size,
                        uploaded_bytes,
                        progress,
                        elapsed_secs: elapsed.as_secs_f32(),
                        folder_album: item.album.clone(),
                    })));
                },
            );

            let _ = evt_tx.send(WorkerEvent::ActiveUpload(None));

            if outcome.success {
                session_uploaded += 1;
                let secs = outcome.duration.as_secs_f64().max(1.0);
                let speed = format_bytes((file_size as f64 / secs) as u64);
                if let Ok(db) = Database::open(&paths.db_path) {
                    let _ = db.save_upload(
                        &path_str,
                        &outcome.media_key,
                        &file_name,
                        file_size,
                        &content_hash,
                    );
                    let _ = db.write_log(
                        "OK",
                        &format!(
                            "SUCCESS | {file_name} ({} in {:.1}s, {speed}/s, Original Quality)",
                            format_bytes(file_size),
                            secs
                        ),
                    );
                }

                if current_settings.delete_after_upload {
                    if std::fs::remove_file(&item.path).is_ok() {
                        log_db(
                            &paths,
                            "INFO",
                            &format!("DELETED | {file_name} (after verified upload)"),
                        );
                    } else {
                        log_db(
                            &paths,
                            "WARN",
                            &format!("Could not delete local file after upload: {file_name}"),
                        );
                    }
                }
            } else {
                session_failed += 1;
                if let Ok(db) = Database::open(&paths.db_path) {
                    let attempts = db.get_retry_attempts(&path_str).unwrap_or(0) + 1;
                    if outcome.timed_out {
                        let _ = db.write_log(
                            "ERROR",
                            &format!("TIMEOUT | {file_name}: {}", outcome.error),
                        );
                    }
                    if attempts >= 3 {
                        let _ = db.remove_retry(&path_str);
                        let _ = db.write_log(
                            "ERROR",
                            &format!("GAVE UP after {attempts} attempts: {file_name} ({})", outcome.error),
                        );
                    } else {
                        let _ = db.save_retry(&path_str, attempts);
                        let _ = db.write_log(
                            "WARN",
                            &format!(
                                "FAILED upload ({}) — attempt {attempts}/3, queued for retry: {file_name}",
                                outcome.error
                            ),
                        );
                    }
                }
            }

            let _ = evt_tx.send(WorkerEvent::SessionCounts {
                uploaded: session_uploaded,
                failed: session_failed,
                skipped: session_skipped,
            });
            let _ = evt_tx.send(WorkerEvent::DataUpdated);
            let _ = evt_tx.send(WorkerEvent::StatusText(if watching {
                "Watching selected folder(s)...".to_string()
            } else {
                "Idle".to_string()
            }));
        } else {
            thread::sleep(Duration::from_millis(120));
        }
    }
}

fn build_watcher(
    enabled_folders: &[SelectedFolder],
    fs_tx: Sender<notify::Result<Event>>,
    evt_tx: &Sender<WorkerEvent>,
) -> Option<RecommendedWatcher> {
    let mut watcher = match notify::recommended_watcher(move |res| {
        let _ = fs_tx.send(res);
    }) {
        Ok(w) => w,
        Err(e) => {
            let _ = evt_tx.send(WorkerEvent::Toast {
                is_error: true,
                message: format!("Failed to start filesystem watcher: {e}"),
            });
            return None;
        }
    };

    let mut watched_any = false;
    for folder in enabled_folders {
        if !folder.path.is_dir() {
            let _ = evt_tx.send(WorkerEvent::Toast {
                is_error: true,
                message: format!("Folder missing: {}", folder.path.display()),
            });
            continue;
        }
        match watcher.watch(&folder.path, RecursiveMode::Recursive) {
            Ok(()) => watched_any = true,
            Err(e) => {
                let _ = evt_tx.send(WorkerEvent::Toast {
                    is_error: true,
                    message: format!("Cannot watch {}: {e}", folder.path.display()),
                });
            }
        }
    }

    if watched_any {
        let _ = evt_tx.send(WorkerEvent::StatusText(format!(
            "Watching {} selected folder(s)...",
            enabled_folders.len()
        )));
        Some(watcher)
    } else {
        None
    }
}

fn enqueue_folders(
    folders: &[SelectedFolder],
    settings: &AppSettings,
    force: bool,
    queue: &mut VecDeque<QueuedItem>,
    evt_tx: &Sender<WorkerEvent>,
) {
    let mut added = 0usize;
    for folder in folders {
        if !folder.path.is_dir() {
            continue;
        }
        let album = resolve_album(folder, settings);
        let files = scan_folder(
            &folder.path,
            settings.min_file_size_bytes,
            &settings.exclude_pattern,
        );
        for path in files {
            if push_unique(
                queue,
                QueuedItem {
                    path,
                    album: album.clone(),
                    force,
                },
            ) {
                added += 1;
            }
        }
    }
    let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
    if added > 0 {
        let _ = evt_tx.send(WorkerEvent::StatusText(format!(
            "Queued {added} file(s) from selected folder(s)"
        )));
    }
}

fn enqueue_retries(
    paths: &AppPaths,
    settings: &AppSettings,
    queue: &mut VecDeque<QueuedItem>,
    evt_tx: &Sender<WorkerEvent>,
) {
    let enabled = settings.enabled_folders();
    let Ok(db) = Database::open(&paths.db_path) else {
        return;
    };
    let Ok(retries) = db.list_pending_retries() else {
        return;
    };
    for r in retries {
        if r.attempts >= 3 {
            continue;
        }
        let p = PathBuf::from(&r.path);
        if !p.is_file() {
            let _ = db.remove_retry(&r.path);
            continue;
        }
        // Only retry files that belong to an enabled selected folder
        if let Some(folder) = find_owning_folder(&p, &enabled) {
            let album = resolve_album(folder, settings);
            push_unique(
                queue,
                QueuedItem {
                    path: p,
                    album,
                    force: false,
                },
            );
        }
    }
    let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
}

fn find_owning_folder<'a>(path: &Path, folders: &'a [SelectedFolder]) -> Option<&'a SelectedFolder> {
    folders.iter().find(|f| path.starts_with(&f.path))
}

fn resolve_album(folder: &SelectedFolder, settings: &AppSettings) -> String {
    if !folder.album.trim().is_empty() {
        folder.album.trim().to_string()
    } else {
        settings.default_album.trim().to_string()
    }
}

fn push_unique(queue: &mut VecDeque<QueuedItem>, item: QueuedItem) -> bool {
    if queue.iter().any(|q| q.path == item.path) {
        false
    } else {
        queue.push_back(item);
        true
    }
}

fn log_db(paths: &AppPaths, level: &str, msg: &str) {
    if let Ok(db) = Database::open(&paths.db_path) {
        let _ = db.write_log(level, msg);
    }
}
