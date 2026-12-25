use crate::config::{AppPaths, AppSettings, SelectedFolder};
use crate::db::Database;
use crate::gotohp::{upload_file_highest_quality, UploadOptions};
use crate::media::{
    compute_sha256, format_bytes, is_eligible_media, scan_folder, wait_for_file_ready, Readiness,
};
use crate::thumbs::is_video_extension;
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
    SkipCurrent,
    ScanNow {
        settings: AppSettings,
        force: bool,
    },
    UploadSelected {
        settings: AppSettings,
        paths: Vec<PathBuf>,
        album: String,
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

#[derive(Debug, Clone, Default)]
pub struct QueueProgress {
    pub total_bytes: u64,
    pub uploaded_bytes: u64,
    pub current_file_uploaded_bytes: u64,
    pub total_photos: usize,
    pub uploaded_photos: usize,
    pub total_videos: usize,
    pub uploaded_videos: usize,
    pub failed_count: usize,
    pub skipped_count: usize,
    pub remaining_count: usize,
    pub elapsed_secs: f32,
}

#[derive(Debug, Clone)]
pub enum WorkerEvent {
    WatchingChanged(bool),
    StatusText(String),
    ActiveUpload(Option<ActiveUploadInfo>),
    QueueCount(usize),
    QueueProgress(QueueProgress),
    SessionCounts { uploaded: u64, failed: u64, skipped: u64 },
    DataUpdated,
    Toast { is_error: bool, message: String },
}

pub struct WorkerHandle {
    pub tx: Sender<WorkerCommand>,
    pub rx: Receiver<WorkerEvent>,
    stop_flag: Arc<AtomicBool>,
    skip_flag: Arc<AtomicBool>,
    current_stop_flag: Arc<AtomicBool>,
    _join: Option<JoinHandle<()>>,
}

impl WorkerHandle {
    pub fn spawn(paths: AppPaths) -> Self {
        let (cmd_tx, cmd_rx) = unbounded::<WorkerCommand>();
        let (evt_tx, evt_rx) = unbounded::<WorkerEvent>();
        let stop_flag = Arc::new(AtomicBool::new(false));
        let skip_flag = Arc::new(AtomicBool::new(false));
        let current_stop_flag = Arc::new(AtomicBool::new(false));
        let stop_clone = Arc::clone(&stop_flag);
        let skip_clone = Arc::clone(&skip_flag);
        let cur_clone = Arc::clone(&current_stop_flag);

        let join = thread::spawn(move || {
            worker_loop(paths, cmd_rx, evt_tx, stop_clone, skip_clone, cur_clone);
        });

        Self {
            tx: cmd_tx,
            rx: evt_rx,
            stop_flag,
            skip_flag,
            current_stop_flag,
            _join: Some(join),
        }
    }

    pub fn request_stop_current(&self) {
        self.stop_flag.store(true, Ordering::Relaxed);
        self.current_stop_flag.store(true, Ordering::Relaxed);
    }

    pub fn request_skip_current(&self) {
        self.skip_flag.store(true, Ordering::Relaxed);
        self.current_stop_flag.store(true, Ordering::Relaxed);
    }

    pub fn send(&self, cmd: WorkerCommand) {
        let _ = self.tx.send(cmd);
    }
}

struct QueuedItem {
    path: PathBuf,
    album: String,
    force: bool,
    explicit: bool,
    size: u64,
    is_video: bool,
}

fn emit_progress(
    evt_tx: &Sender<WorkerEvent>,
    progress: &mut QueueProgress,
    queue_len: usize,
    batch_started: Option<Instant>,
) {
    progress.remaining_count = queue_len;
    progress.elapsed_secs = batch_started
        .map(|s| s.elapsed().as_secs_f32())
        .unwrap_or(0.0);
    let _ = evt_tx.send(WorkerEvent::QueueProgress(progress.clone()));
}

fn worker_loop(
    paths: AppPaths,
    cmd_rx: Receiver<WorkerCommand>,
    evt_tx: Sender<WorkerEvent>,
    stop_flag: Arc<AtomicBool>,
    skip_flag: Arc<AtomicBool>,
    current_stop_flag: Arc<AtomicBool>,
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
    let mut progress = QueueProgress::default();
    let mut batch_started: Option<Instant> = None;
    // Reuse one persistent SQLite connection inside the worker thread to avoid
    // repeated WAL/schema/chmod overhead on every single file.
    let mut db_conn = Database::open(&paths.db_path).ok();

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
                        log_db_opt(
                            &mut db_conn,
                            &paths,
                            "INFO",
                            &format!(
                                "Started watching {} selected folder(s) (Original/Highest quality).",
                                enabled.len()
                            ),
                        );
                        enqueue_folders(
                            &enabled,
                            &current_settings,
                            false,
                            &mut queue,
                            &mut progress,
                            &mut batch_started,
                            &evt_tx,
                        );
                        last_sweep = Instant::now();
                        last_retry = Instant::now();
                        let _ = evt_tx.send(WorkerEvent::DataUpdated);
                    }
                }
                WorkerCommand::StopWatch => {
                    stop_flag.store(true, Ordering::Relaxed);
                    skip_flag.store(false, Ordering::Relaxed);
                    current_stop_flag.store(true, Ordering::Relaxed);
                    watching = false;
                    _watcher = None;
                    queue.clear();
                    progress = QueueProgress::default();
                    batch_started = None;
                    let _ = evt_tx.send(WorkerEvent::WatchingChanged(false));
                    let _ = evt_tx.send(WorkerEvent::QueueCount(0));
                    let _ = evt_tx.send(WorkerEvent::QueueProgress(progress.clone()));
                    let _ = evt_tx.send(WorkerEvent::ActiveUpload(None));
                    let _ = evt_tx.send(WorkerEvent::StatusText("Stopped".to_string()));
                    log_db_opt(&mut db_conn, &paths, "INFO", "Watcher stopped by user.");
                    let _ = evt_tx.send(WorkerEvent::DataUpdated);
                }
                WorkerCommand::SkipCurrent => {
                    skip_flag.store(true, Ordering::Relaxed);
                    current_stop_flag.store(true, Ordering::Relaxed);
                }
                WorkerCommand::UploadSelected {
                    settings,
                    paths: selected_paths,
                    album,
                    force,
                } => {
                    current_settings = settings;
                    stop_flag.store(false, Ordering::Relaxed);
                    skip_flag.store(false, Ordering::Relaxed);
                    current_stop_flag.store(false, Ordering::Relaxed);
                    let was_empty = queue.is_empty() && batch_started.is_none();
                    let mut added = 0usize;
                    let album_clean = album.trim().to_string();
                    for p in selected_paths {
                        let Some(size) =
                            is_eligible_media(&p, current_settings.min_file_size_bytes)
                        else {
                            continue;
                        };
                        let is_video = is_video_extension(&p.to_string_lossy());
                        let use_album = if !album_clean.is_empty() {
                            album_clean.clone()
                        } else {
                            current_settings.default_album.trim().to_string()
                        };
                        if push_unique(
                            &mut queue,
                            QueuedItem {
                                path: p,
                                album: use_album,
                                force,
                                explicit: true,
                                size,
                                is_video,
                            },
                        ) {
                            if was_empty && added == 0 {
                                progress = QueueProgress::default();
                                batch_started = Some(Instant::now());
                            }
                            progress.total_bytes = progress.total_bytes.saturating_add(size);
                            if is_video {
                                progress.total_videos += 1;
                            } else {
                                progress.total_photos += 1;
                            }
                            added += 1;
                        }
                    }
                    let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
                    emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
                    if added > 0 {
                        let _ = evt_tx.send(WorkerEvent::StatusText(format!(
                            "Queued {added} selected item(s) for upload"
                        )));
                        let _ = evt_tx.send(WorkerEvent::Toast {
                            is_error: false,
                            message: format!("Uploading {added} selected item(s) (Original Quality)"),
                        });
                    }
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
                    enqueue_folders(
                        &enabled,
                        &current_settings,
                        force,
                        &mut queue,
                        &mut progress,
                        &mut batch_started,
                        &evt_tx,
                    );
                    let _ = evt_tx.send(WorkerEvent::StatusText(format!(
                        "Queued {} file(s) from selected folder(s)",
                        queue.len()
                    )));
                }
                WorkerCommand::RetryFailed(settings) => {
                    current_settings = settings;
                    stop_flag.store(false, Ordering::Relaxed);
                    enqueue_retries(
                        &mut db_conn,
                        &paths,
                        &current_settings,
                        &mut queue,
                        &mut progress,
                        &mut batch_started,
                        &evt_tx,
                    );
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
                            if let Some(size) = is_eligible_media(&p, current_settings.min_file_size_bytes) {
                                let album = resolve_album(folder, &current_settings);
                                let is_video = is_video_extension(&p.to_string_lossy());
                                if push_unique(
                                    &mut queue,
                                    QueuedItem {
                                        path: p,
                                        album,
                                        force: false,
                                        explicit: false,
                                        size,
                                        is_video,
                                    },
                                ) {
                                    if batch_started.is_none() {
                                        progress = QueueProgress::default();
                                        batch_started = Some(Instant::now());
                                    }
                                    progress.total_bytes = progress.total_bytes.saturating_add(size);
                                    if is_video {
                                        progress.total_videos += 1;
                                    } else {
                                        progress.total_photos += 1;
                                    }
                                    let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
                                    emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
                                }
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
                enqueue_folders(
                    &enabled,
                    &current_settings,
                    false,
                    &mut queue,
                    &mut progress,
                    &mut batch_started,
                    &evt_tx,
                );
                last_sweep = Instant::now();
            }
        }

        // Periodic retry queue flush every 30s
        if watching && last_retry.elapsed() >= Duration::from_secs(30) {
            enqueue_retries(
                &mut db_conn,
                &paths,
                &current_settings,
                &mut queue,
                &mut progress,
                &mut batch_started,
                &evt_tx,
            );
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
                subtract_item_from_totals(&mut progress, &item);
                emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
                continue;
            };

            let file_name = item
                .path
                .file_name()
                .map(|n| n.to_string_lossy().to_string())
                .unwrap_or_default();
            let path_str = item.path.to_string_lossy().to_string();

            if db_conn.is_none() {
                db_conn = Database::open(&paths.db_path).ok();
            }

            // Respect user-skipped items during automatic/watch/sweep uploads
            // (explicit "Upload selected" bypasses skip and clears it on success).
            if !item.explicit {
                if let Some(db) = db_conn.as_ref() {
                    if db.is_skipped(&path_str).unwrap_or(false) {
                        session_skipped += 1;
                        progress.skipped_count += 1;
                        subtract_item_from_totals(&mut progress, &item);
                        let _ = evt_tx.send(WorkerEvent::SessionCounts {
                            uploaded: session_uploaded,
                            failed: session_failed,
                            skipped: session_skipped,
                        });
                        emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
                        continue;
                    }
                }
            }

            // Fast dedup check FIRST (path / file_name+size) before computing expensive SHA-256!
            if !item.force {
                if let Some(db) = db_conn.as_ref() {
                    if db
                        .is_uploaded(&path_str, &file_name, file_size, None)
                        .unwrap_or(false)
                    {
                        session_skipped += 1;
                        progress.skipped_count += 1;
                        subtract_item_from_totals(&mut progress, &item);
                        let _ = evt_tx.send(WorkerEvent::SessionCounts {
                            uploaded: session_uploaded,
                            failed: session_failed,
                            skipped: session_skipped,
                        });
                        emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
                        continue;
                    }
                }
            }

            // Full content-hash dedup check
            let content_hash = compute_sha256(&item.path).unwrap_or_default();
            if !item.force && !content_hash.is_empty() {
                if let Some(db) = db_conn.as_ref() {
                    if db
                        .is_uploaded(&path_str, &file_name, file_size, Some(content_hash.as_str()))
                        .unwrap_or(false)
                    {
                        session_skipped += 1;
                        progress.skipped_count += 1;
                        subtract_item_from_totals(&mut progress, &item);
                        let _ = evt_tx.send(WorkerEvent::SessionCounts {
                            uploaded: session_uploaded,
                            failed: session_failed,
                            skipped: session_skipped,
                        });
                        emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
                        continue;
                    }
                }
            }

            let _ = evt_tx.send(WorkerEvent::StatusText(format!(
                "Checking readiness: {file_name}"
            )));

            match wait_for_file_ready(&item.path, 30, &stop_flag) {
                Readiness::Missing => {
                    if let Some(db) = db_conn.as_ref() {
                        let _ = db.remove_retry(&path_str);
                    }
                    subtract_item_from_totals(&mut progress, &item);
                    emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
                    continue;
                }
                Readiness::StillLockedOrGrowing => {
                    if let Some(db) = db_conn.as_ref() {
                        let prev = db.get_retry_attempts(&path_str).unwrap_or(0);
                        let _ = db.save_retry(&path_str, prev);
                        let _ = db.write_log(
                            "WARN",
                            &format!("File still downloading/locked ({file_name}) — queued for retry."),
                        );
                    }
                    progress.failed_count += 1;
                    subtract_item_from_totals(&mut progress, &item);
                    emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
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

            skip_flag.store(false, Ordering::Relaxed);
            current_stop_flag.store(false, Ordering::Relaxed);
            progress.current_file_uploaded_bytes = 0;
            emit_progress(&evt_tx, &mut progress, queue.len() + 1, batch_started);

            let outcome = upload_file_highest_quality(
                &paths,
                &item.path,
                file_size,
                &opts,
                &current_stop_flag,
                |ratio, uploaded_bytes, elapsed| {
                    progress.current_file_uploaded_bytes = uploaded_bytes.min(file_size);
                    emit_progress(&evt_tx, &mut progress, queue.len() + 1, batch_started);
                    let _ = evt_tx.send(WorkerEvent::ActiveUpload(Some(ActiveUploadInfo {
                        file_name: file_name.clone(),
                        path: path_str.clone(),
                        total_bytes: file_size,
                        uploaded_bytes,
                        progress: ratio,
                        elapsed_secs: elapsed.as_secs_f32(),
                        folder_album: item.album.clone(),
                    })));
                },
            );

            let was_skipped_by_user = skip_flag.swap(false, Ordering::Relaxed);
            current_stop_flag.store(false, Ordering::Relaxed);
            progress.current_file_uploaded_bytes = 0;
            let _ = evt_tx.send(WorkerEvent::ActiveUpload(None));

            if was_skipped_by_user {
                session_skipped += 1;
                progress.skipped_count += 1;
                subtract_item_from_totals(&mut progress, &item);
                log_db_opt(
                    &mut db_conn,
                    &paths,
                    "INFO",
                    &format!("SKIPPED by user: {file_name}"),
                );
                let _ = evt_tx.send(WorkerEvent::Toast {
                    is_error: false,
                    message: format!("Skipped {file_name}"),
                });
            } else if outcome.success {
                session_uploaded += 1;
                progress.uploaded_bytes = progress.uploaded_bytes.saturating_add(item.size.max(file_size));
                if item.is_video {
                    progress.uploaded_videos += 1;
                } else {
                    progress.uploaded_photos += 1;
                }
                let secs = outcome.duration.as_secs_f64().max(1.0);
                let speed = format_bytes((file_size as f64 / secs) as u64);
                if let Some(db) = db_conn.as_ref() {
                    let _ = db.unmark_skipped(&path_str);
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
                        log_db_opt(
                            &mut db_conn,
                            &paths,
                            "INFO",
                            &format!("DELETED | {file_name} (after verified upload)"),
                        );
                    } else {
                        log_db_opt(
                            &mut db_conn,
                            &paths,
                            "WARN",
                            &format!("Could not delete local file after upload: {file_name}"),
                        );
                    }
                }
            } else {
                session_failed += 1;
                progress.failed_count += 1;
                if let Some(db) = db_conn.as_ref() {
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

            if queue.is_empty() {
                batch_started = None;
            }
            let _ = evt_tx.send(WorkerEvent::SessionCounts {
                uploaded: session_uploaded,
                failed: session_failed,
                skipped: session_skipped,
            });
            emit_progress(&evt_tx, &mut progress, queue.len(), batch_started);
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

fn subtract_item_from_totals(progress: &mut QueueProgress, item: &QueuedItem) {
    progress.total_bytes = progress.total_bytes.saturating_sub(item.size);
    if item.is_video {
        progress.total_videos = progress.total_videos.saturating_sub(1);
    } else {
        progress.total_photos = progress.total_photos.saturating_sub(1);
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
    progress: &mut QueueProgress,
    batch_started: &mut Option<Instant>,
    evt_tx: &Sender<WorkerEvent>,
) {
    let was_empty = queue.is_empty() && batch_started.is_none();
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
            let size = std::fs::metadata(&path).map(|m| m.len()).unwrap_or(0);
            let is_video = is_video_extension(&path.to_string_lossy());
            if push_unique(
                queue,
                QueuedItem {
                    path,
                    album: album.clone(),
                    force,
                    explicit: false,
                    size,
                    is_video,
                },
            ) {
                if was_empty && added == 0 {
                    *progress = QueueProgress::default();
                    *batch_started = Some(Instant::now());
                }
                progress.total_bytes = progress.total_bytes.saturating_add(size);
                if is_video {
                    progress.total_videos += 1;
                } else {
                    progress.total_photos += 1;
                }
                added += 1;
            }
        }
    }
    let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
    emit_progress(evt_tx, progress, queue.len(), *batch_started);
    if added > 0 {
        let _ = evt_tx.send(WorkerEvent::StatusText(format!(
            "Queued {added} file(s) from selected folder(s)"
        )));
    }
}

fn enqueue_retries(
    db_conn: &mut Option<Database>,
    paths: &AppPaths,
    settings: &AppSettings,
    queue: &mut VecDeque<QueuedItem>,
    progress: &mut QueueProgress,
    batch_started: &mut Option<Instant>,
    evt_tx: &Sender<WorkerEvent>,
) {
    let enabled = settings.enabled_folders();
    if db_conn.is_none() {
        *db_conn = Database::open(&paths.db_path).ok();
    }
    let Some(db) = db_conn.as_ref() else {
        return;
    };
    let Ok(retries) = db.list_pending_retries() else {
        return;
    };
    let was_empty = queue.is_empty() && batch_started.is_none();
    let mut added = 0usize;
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
            let size = std::fs::metadata(&p).map(|m| m.len()).unwrap_or(0);
            let is_video = is_video_extension(&p.to_string_lossy());
            if push_unique(
                queue,
                QueuedItem {
                    path: p,
                    album,
                    force: false,
                    explicit: false,
                    size,
                    is_video,
                },
            ) {
                if was_empty && added == 0 {
                    *progress = QueueProgress::default();
                    *batch_started = Some(Instant::now());
                }
                progress.total_bytes = progress.total_bytes.saturating_add(size);
                if is_video {
                    progress.total_videos += 1;
                } else {
                    progress.total_photos += 1;
                }
                added += 1;
            }
        }
    }
    let _ = evt_tx.send(WorkerEvent::QueueCount(queue.len()));
    emit_progress(evt_tx, progress, queue.len(), *batch_started);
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

fn log_db_opt(db_conn: &mut Option<Database>, paths: &AppPaths, level: &str, msg: &str) {
    if db_conn.is_none() {
        *db_conn = Database::open(&paths.db_path).ok();
    }
    if let Some(db) = db_conn.as_ref() {
        let _ = db.write_log(level, msg);
    }
}
