mod db;
mod gotohp;
mod media;

use anyhow::{bail, Result};
use db::Database;
use gotohp::UploadOptions;
use media::{compute_sha256, format_bytes, format_duration, is_video_file, scan_folder};
use std::io::{self, BufRead, Write};
use std::path::{Path, PathBuf};
use std::thread;
use std::time::{Duration, Instant};

struct CliArgs {
    token: Option<String>,
    folder: Option<PathBuf>,
    album: Option<String>,
    account: Option<String>,
    proxy: Option<String>,
    threads: u32,
    min_size_kb: u64,
    exclude: String,
    force: bool,
    dry_run: bool,
    date_from_filename: bool,
    pair_live_photos: bool,
    delete_after_upload: bool,
    watch_mins: Option<u64>,
    db_path: PathBuf,
    config_path: PathBuf,
    gotohp_path: Option<PathBuf>,
    skip_paths: Vec<String>,
    unskip_paths: Vec<String>,
    list_skipped: bool,
    show_stats: bool,
    show_accounts: bool,
    show_help: bool,
}

impl Default for CliArgs {
    fn default() -> Self {
        Self {
            token: None,
            folder: None,
            album: None,
            account: None,
            proxy: None,
            threads: 4,
            min_size_kb: 10,
            exclude: String::new(),
            force: false,
            dry_run: false,
            date_from_filename: false,
            pair_live_photos: false,
            delete_after_upload: false,
            watch_mins: None,
            db_path: PathBuf::from("gphotos.db"),
            config_path: PathBuf::from("gotohp.config"),
            gotohp_path: None,
            skip_paths: Vec::new(),
            unskip_paths: Vec::new(),
            list_skipped: false,
            show_stats: false,
            show_accounts: false,
            show_help: false,
        }
    }
}

fn parse_args(raw: &[String]) -> Result<CliArgs> {
    let mut args = CliArgs::default();
    let mut i = 0usize;
    while i < raw.len() {
        let cur = raw[i].as_str();
        let next = |idx: usize, flag: &str| -> Result<String> {
            raw.get(idx + 1)
                .cloned()
                .ok_or_else(|| anyhow::anyhow!("Missing value for {flag}"))
        };
        match cur {
            "-h" | "--help" => {
                args.show_help = true;
                return Ok(args);
            }
            "-t" | "--token" => {
                args.token = Some(next(i, cur)?);
                i += 2;
            }
            "-f" | "--folder" => {
                args.folder = Some(PathBuf::from(next(i, cur)?));
                i += 2;
            }
            "-a" | "--album" => {
                args.album = Some(next(i, cur)?);
                i += 2;
            }
            "--account" => {
                args.account = Some(next(i, cur)?);
                i += 2;
            }
            "--proxy" => {
                args.proxy = Some(next(i, cur)?);
                i += 2;
            }
            "--threads" => {
                let v = next(i, cur)?;
                args.threads = v.parse::<u32>()?.max(1).min(16);
                i += 2;
            }
            "--min-size-kb" => {
                let v = next(i, cur)?;
                args.min_size_kb = v.parse::<u64>()?;
                i += 2;
            }
            "--exclude" => {
                args.exclude = next(i, cur)?;
                i += 2;
            }
            "--watch" => {
                let v = next(i, cur)?;
                args.watch_mins = Some(v.parse::<u64>()?.max(1));
                i += 2;
            }
            "--db" => {
                args.db_path = PathBuf::from(next(i, cur)?);
                i += 2;
            }
            "--config" => {
                args.config_path = PathBuf::from(next(i, cur)?);
                i += 2;
            }
            "--gotohp" => {
                args.gotohp_path = Some(PathBuf::from(next(i, cur)?));
                i += 2;
            }
            "--skip" => {
                args.skip_paths.push(next(i, cur)?);
                i += 2;
            }
            "--unskip" => {
                args.unskip_paths.push(next(i, cur)?);
                i += 2;
            }
            "--list-skipped" => {
                args.list_skipped = true;
                i += 1;
            }
            "--stats" => {
                args.show_stats = true;
                i += 1;
            }
            "--accounts" => {
                args.show_accounts = true;
                i += 1;
            }
            "--force" => {
                args.force = true;
                i += 1;
            }
            "--dry-run" => {
                args.dry_run = true;
                i += 1;
            }
            "--date-from-filename" => {
                args.date_from_filename = true;
                i += 1;
            }
            "--pair-live-photos" => {
                args.pair_live_photos = true;
                i += 1;
            }
            "--delete-after-upload" => {
                args.delete_after_upload = true;
                i += 1;
            }
            "--saver" | "--use-quota" => {
                bail!("{cur} is permanently disabled: this tool only uploads in Original Quality.");
            }
            other if !other.starts_with('-') && args.folder.is_none() => {
                args.folder = Some(PathBuf::from(other));
                i += 1;
            }
            other => bail!("Unknown option: {other}\nRun with --help for usage."),
        }
    }
    Ok(args)
}

fn print_help() {
    println!(
        r#"GoogleUnlimited CLI — terminal-only Original Quality backup for Google Photos

USAGE:
  google-unlimited-cli                                    # Interactive mode (prompts for token & folder)
  google-unlimited-cli --token <OAUTH> --folder <DIR>     # Direct one-liner backup
  google-unlimited-cli --folder <DIR>                     # Reuse saved gotohp.config

OPTIONS:
  -t, --token <OAUTH>        Google oauth_token cookie (saved to gotohp.config)
  -f, --folder <DIR>         Folder (or single file) to back up
  -a, --album <NAME>         Upload into a Google Photos album (or AUTO)
      --account <EMAIL>      Account email if multiple stored
      --threads <N>          Upload threads 1-16 (default: 4)
      --min-size-kb <KB>     Skip files smaller than KB (default: 10)
      --exclude <PATTERN>    Skip subdirectories containing substring
      --watch <MINS>         Keep running and re-scan every N minutes
      --force                Re-upload files even if already in gphotos.db
      --dry-run              Scan & show summary without uploading
      --date-from-filename   Pass --date-from-filename to gotohp-cli
      --pair-live-photos     Pass --pair-live-photos to gotohp-cli
      --delete-after-upload  Delete local files after verified upload (off by default)
      --proxy <URL>          Optional proxy URL
      --skip <PATH>          Mark a path as skipped from auto-backup
      --unskip <PATH>        Remove a path from skipped_items
      --list-skipped         List all skipped paths in gphotos.db
      --stats                Show gphotos.db statistics
      --accounts             Show accounts stored in gotohp.config
      --db <PATH>            SQLite database path (default: ./gphotos.db)
      --config <PATH>        gotohp config path (default: ./gotohp.config)
      --gotohp <PATH>        Explicit path to gotohp-cli binary
  -h, --help                 Show this help message

SAFETY:
  Original Quality is permanently locked (--saver and --use-quota are blocked).
"#
    );
}

fn prompt_line(label: &str) -> Result<String> {
    print!("{label}");
    io::stdout().flush()?;
    let mut line = String::new();
    io::stdin().lock().read_line(&mut line)?;
    Ok(line.trim().to_string())
}

fn run_pass(
    db: &Database,
    bin: &Path,
    config_path: &Path,
    folder: &Path,
    args: &CliArgs,
) -> Result<(u64, u64, u64)> {
    let min_bytes = args.min_size_kb * 1024;
    let files = scan_folder(folder, min_bytes, &args.exclude);
    let total_files = files.len();

    if total_files == 0 {
        println!("No eligible media files found in {}", folder.display());
        return Ok((0, 0, 0));
    }

    let mut photo_count = 0u64;
    let mut video_count = 0u64;
    let mut total_bytes = 0u64;
    for (p, sz) in &files {
        total_bytes = total_bytes.saturating_add(*sz);
        if is_video_file(p) {
            video_count += 1;
        } else {
            photo_count += 1;
        }
    }

    println!(
        "Found {total_files} file(s) ({photo_count} photos, {video_count} videos) • {}",
        format_bytes(total_bytes)
    );

    if args.dry_run {
        let mut would_upload = 0u64;
        let mut already_done = 0u64;
        let mut skipped = 0u64;
        for (p, sz) in &files {
            let p_str = p.to_string_lossy();
            let name = p
                .file_name()
                .map(|n| n.to_string_lossy().to_string())
                .unwrap_or_default();
            if !args.force && db.is_skipped(&p_str)? {
                skipped += 1;
            } else if !args.force && db.is_uploaded(&p_str, &name, *sz, None)? {
                already_done += 1;
            } else {
                would_upload += 1;
            }
        }
        println!(
            "Dry run: {would_upload} to upload, {already_done} already backed up, {skipped} skipped."
        );
        return Ok((0, already_done + skipped, 0));
    }

    let opts = UploadOptions {
        album: args.album.clone(),
        account: args.account.clone(),
        proxy: args.proxy.clone(),
        threads: args.threads,
        force: args.force,
        date_from_filename: args.date_from_filename,
        pair_live_photos: args.pair_live_photos,
        exclude_pattern: (!args.exclude.trim().is_empty()).then(|| args.exclude.clone()),
    };

    let cfg_opt = config_path.is_file().then_some(config_path);
    let mut uploaded = 0u64;
    let mut skipped = 0u64;
    let mut failed = 0u64;
    let mut done_bytes = 0u64;
    let run_start = Instant::now();

    let _ = db.write_log(
        "INFO",
        &format!(
            "CLI backup started: {total_files} candidate(s) from {} (Original Quality).",
            folder.display()
        ),
    );

    for (idx, (path, size)) in files.iter().enumerate() {
        let p_str = path.to_string_lossy().to_string();
        let name = path
            .file_name()
            .map(|n| n.to_string_lossy().to_string())
            .unwrap_or_else(|| p_str.clone());

        if !args.force && db.is_skipped(&p_str)? {
            skipped += 1;
            done_bytes = done_bytes.saturating_add(*size);
            continue;
        }

        // Fast pre-hash dedup check
        if !args.force && db.is_uploaded(&p_str, &name, *size, None)? {
            skipped += 1;
            done_bytes = done_bytes.saturating_add(*size);
            continue;
        }

        let hash = match compute_sha256(path) {
            Ok(h) => h,
            Err(e) => {
                failed += 1;
                eprintln!("[{}/{}] READ ERROR | {name}: {e}", idx + 1, total_files);
                let _ = db.write_log("WARN", &format!("Unreadable file {name}: {e}"));
                continue;
            }
        };

        if !args.force && db.is_uploaded(&p_str, &name, *size, Some(&hash))? {
            skipped += 1;
            done_bytes = done_bytes.saturating_add(*size);
            continue;
        }

        let short_name: String = if name.chars().count() > 36 {
            let s: String = name.chars().take(33).collect();
            format!("{s}...")
        } else {
            name.clone()
        };

        let outcome = gotohp::upload_file_highest_quality(
            bin,
            cfg_opt,
            path,
            *size,
            &opts,
            |ratio, cur_bytes, elapsed| {
                let overall = done_bytes.saturating_add(cur_bytes);
                let pct = if total_bytes > 0 {
                    (overall as f64 / total_bytes as f64) * 100.0
                } else {
                    (ratio * 100.0) as f64
                };
                print!(
                    "\r\x1b[2K[{}/{}] {:.1}% ({} / {}) | {:<36} {:.0}% ({:.0}s)",
                    idx + 1,
                    total_files,
                    pct.min(100.0),
                    format_bytes(overall),
                    format_bytes(total_bytes),
                    short_name,
                    ratio * 100.0,
                    elapsed.as_secs_f64()
                );
                let _ = io::stdout().flush();
            },
        );

        print!("\r\x1b[2K");
        if outcome.success {
            uploaded += 1;
            done_bytes = done_bytes.saturating_add(*size);
            let secs = outcome.duration.as_secs_f64().max(0.5);
            let speed = format_bytes((*size as f64 / secs) as u64);
            db.save_upload(&p_str, &outcome.media_key, &name, *size, &hash)?;
            let _ = db.unmark_skipped(&p_str);
            let msg = format!(
                "OK | {name} ({} in {:.1}s, {speed}/s)",
                format_bytes(*size),
                secs
            );
            println!("[{}/{}] {msg}", idx + 1, total_files);
            let _ = db.write_log("OK", &msg);

            if args.delete_after_upload {
                if let Err(e) = std::fs::remove_file(path) {
                    eprintln!("  WARN: could not delete {name}: {e}");
                } else {
                    println!("  DELETED local copy: {name}");
                }
            }
        } else {
            failed += 1;
            let attempts = db.get_retry_attempts(&p_str)? + 1;
            if attempts >= 3 {
                let _ = db.remove_retry(&p_str);
                let msg = format!("ERROR | GAVE UP ({attempts}/3): {name} — {}", outcome.error);
                eprintln!("[{}/{}] {msg}", idx + 1, total_files);
                let _ = db.write_log("ERROR", &msg);
            } else {
                let _ = db.save_retry(&p_str, attempts);
                let msg = format!(
                    "WARN | FAILED ({attempts}/3): {name} — {}",
                    outcome.error
                );
                eprintln!("[{}/{}] {msg}", idx + 1, total_files);
                let _ = db.write_log("WARN", &msg);
            }
        }
    }

    println!(
        "\nDone in {}: {uploaded} uploaded, {skipped} skipped, {failed} failed (Original Quality).",
        format_duration(run_start.elapsed().as_secs())
    );
    Ok((uploaded, skipped, failed))
}

fn main() -> Result<()> {
    let raw: Vec<String> = std::env::args().skip(1).collect();
    let mut args = parse_args(&raw)?;

    if args.show_help {
        print_help();
        return Ok(());
    }

    let db = Database::open(&args.db_path)?;

    // Quick utility commands (no token/folder needed)
    if !args.skip_paths.is_empty() {
        for p in &args.skip_paths {
            db.mark_skipped(p)?;
            println!("Skipped: {p}");
        }
        return Ok(());
    }
    if !args.unskip_paths.is_empty() {
        for p in &args.unskip_paths {
            db.unmark_skipped(p)?;
            println!("Unskipped: {p}");
        }
        return Ok(());
    }
    if args.list_skipped {
        let mut items: Vec<String> = db.all_skipped()?.into_iter().collect();
        items.sort();
        if items.is_empty() {
            println!("No skipped items.");
        } else {
            for p in items {
                println!("{p}");
            }
        }
        return Ok(());
    }
    if args.show_stats {
        let st = db.stats()?;
        println!(
            "Database: {}\n  Uploaded : {} file(s) ({})\n  Retries  : {}\n  Skipped  : {}\n  Logs     : {}",
            args.db_path.display(),
            st.total_uploads,
            format_bytes(st.total_bytes),
            st.pending_retries,
            st.skipped_items,
            st.log_count
        );
        return Ok(());
    }

    let bin = gotohp::find_gotohp_bin(args.gotohp_path.as_deref()).ok_or_else(|| {
        anyhow::anyhow!(
            "gotohp-cli binary not found. Place gotohp-cli_amd64 next to google-unlimited-cli or pass --gotohp <path>."
        )
    })?;

    if args.show_accounts {
        println!("{}", gotohp::list_accounts(&bin, &args.config_path)?);
        return Ok(());
    }

    // Interactive prompt if launched without --folder
    let interactive = args.folder.is_none();
    if interactive {
        println!("=== GoogleUnlimited CLI (Original Quality Locked) ===");
        println!("Engine: {}", bin.display());
        if !args.config_path.is_file() && args.token.is_none() {
            let tok = prompt_line("Paste Google oauth_token cookie: ")?;
            if !tok.is_empty() {
                args.token = Some(tok);
            }
        } else if args.config_path.is_file() && args.token.is_none() {
            println!("Found saved config: {} (leave token blank to reuse)", args.config_path.display());
            let tok = prompt_line("New oauth_token (optional): ")?;
            if !tok.is_empty() {
                args.token = Some(tok);
            }
        }

        let dir = prompt_line("Folder path to back up: ")?;
        if dir.is_empty() {
            bail!("Folder path cannot be empty.");
        }
        args.folder = Some(PathBuf::from(dir));

        if args.album.is_none() {
            let alb = prompt_line("Google Photos album name (optional, press Enter to skip): ")?;
            if !alb.is_empty() {
                args.album = Some(alb);
            }
        }
    }

    // Register token if provided
    if let Some(tok) = args.token.as_deref() {
        println!("Registering auth token...");
        let msg = gotohp::add_account(&bin, &args.config_path, tok)?;
        println!("{msg}");
    } else if !args.config_path.is_file() && !args.dry_run {
        bail!(
            "No auth token provided and {} does not exist.\nPass --token \"<oauth_token>\" on your first run.",
            args.config_path.display()
        );
    }

    let folder = args.folder.clone().expect("folder ensured above");
    if !folder.exists() {
        bail!("Path does not exist: {}", folder.display());
    }

    loop {
        let (_up, _skip, _fail) = run_pass(&db, &bin, &args.config_path, &folder, &args)?;
        match args.watch_mins {
            Some(mins) => {
                println!("Watching — next scan in {mins} min(s) (Ctrl+C to stop)...");
                thread::sleep(Duration::from_secs(mins * 60));
            }
            None => break,
        }
    }

    Ok(())
}
