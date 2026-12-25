# GoogleUnlimited Documentation

Complete installation, usage, configuration, building, and troubleshooting guide for:
1. [Getting Your `oauth_token`](#1-getting-your-oauth_token)
2. [Desktop GUI (Linux, Windows, macOS)](#2-desktop-gui)
3. [Terminal CLI & Google Cloud Shell](#3-terminal-cli--google-cloud-shell)
4. [Android App](#4-android-app)
5. [iOS App (`.ipa` Sideloading)](#5-ios-app-ipa-sideloading)
6. [Features & Shared Behavior](#6-features--shared-behavior)
7. [Database Schema (`gphotos.db`) & Security](#7-database-schema-gphotosdb--security)
8. [Building from Source & GitHub Actions](#8-building-from-source--github-actions)
9. [Troubleshooting](#9-troubleshooting)

---

## 1. Getting Your `oauth_token`

### On Android & iOS (Automatic — Recommended)
Both mobile apps include a built-in Google Embedded Setup screen (`accounts.google.com/embedded/setup/v2/android`):
1. Open the app and tap **Open in-app Google sign-in**.
2. Sign in with your Google account and tap **I agree**.
3. The app automatically intercepts the `oauth_token` cookie, closes the browser view, clears cookies, and stores the token encrypted in **Android Keystore** or **iOS Keychain**.

A **Manual token** sheet is also included on both apps if you already have an `oauth_token` cookie.

### On Desktop GUI & Terminal CLI
1. Open an Incognito/Private browser window and open DevTools (`F12`) → **Application** (Chrome/Edge) or **Storage** (Firefox) → **Cookies**.
2. Visit `https://accounts.google.com/embedded/setup/v2/android`.
3. Sign in and tap **I agree** *(it is normal if the page spins afterward)*.
4. Copy the value of the `oauth_token` cookie under `accounts.google.com`.
5. Paste it into:
   - **Desktop GUI**: Settings/Accounts → **Add Account**, OR
   - **Terminal CLI**: `--token "YOUR_OAUTH_TOKEN"` (or paste when prompted in interactive mode).

> **Keep your token private.** Never commit `gotohp.config`, `gphotos.db`, or `gu_settings.json` to any repository.

---

## 2. Desktop GUI

> **Important about raw binaries vs `.zip` bundles**:  
> The desktop GUI invokes `gotohp-cli` to perform uploads. Raw single-file executables (`google-unlimited-gui-linux-x86_64`, `google-unlimited-gui-windows-x64.exe`) **cannot upload on their own** without `gotohp-cli` beside them.  
> Always prefer the **`.zip`**, **`.tar.gz`**, **`.AppImage`**, **`.deb`**, **`.rpm`**, **`.exe` setup**, **`.msi`**, **`.dmg`**, or **`.pkg`** packages — all of these include `gotohp-cli` automatically.

### Linux Desktop
- **Portable `.zip` (recommended for quick use)**:
  ```bash
  unzip GoogleUnlimited-Linux-x86_64.zip
  cd GoogleUnlimited-Linux-x86_64
  chmod +x google-unlimited-gui gotohp-cli_amd64
  ./google-unlimited-gui
  ```
- **`.AppImage`**:
  ```bash
  chmod +x GoogleUnlimited-0.1.0-x86_64.AppImage
  ./GoogleUnlimited-0.1.0-x86_64.AppImage
  ```
- **Debian / Ubuntu (`.deb`)**:
  ```bash
  sudo apt install ./google-unlimited_0.1.0_amd64.deb
  ```
- **Fedora / RHEL / openSUSE (`.rpm`)**:
  ```bash
  sudo dnf install ./google-unlimited-0.1.0.x86_64.rpm
  ```
- **ARM64 Linux**: use `GoogleUnlimited-Linux-aarch64.zip`, `.tar.gz`, `.deb`, or `.rpm`.

#### Hyprland / Wayland Note
Hidden-workspace freezes (`eglSwapBuffers` deadlock) are fixed in the app (`vsync: false` and zero UI repaints while unfocused; background watching and uploading continue normally). If you ever want to force XWayland manually:
```bash
WINIT_UNIX_BACKEND=x11 ./google-unlimited-gui
```

### Windows Desktop
- **Installer**: run `GoogleUnlimited-Setup-x64.exe` (NSIS) or `GoogleUnlimited-Setup-x64.msi` (WiX).
- **Portable `.zip`**: extract `GoogleUnlimited-Windows-x64.zip` (contains both `google-unlimited-gui.exe` and `gotohp-cli-x64.exe`) and launch `google-unlimited-gui.exe`.
- If SmartScreen warns for an unsigned open-source build, click **More info → Run anyway**.

### macOS Desktop
- Extract `GoogleUnlimited-macOS-universal.zip` (or open `.dmg` / install `.pkg`) and drag `Google Photos.app` to `/Applications`.
- `Google Photos.app` already bundles `gotohp-cli-macos-universal` inside `Contents/MacOS/`.
- Because the app is ad-hoc signed rather than Apple-notarized, clear quarantine on first launch if Gatekeeper blocks it:
  ```bash
  xattr -cr "/Applications/Google Photos.app"
  ```

### Desktop Usage
1. Click **+** in the top bar (or open **Selected Folders**) to add only the folders you want backed up.
2. Add your Google account via **Accounts**.
3. Toggle watching ON/OFF or click **Scan & Backup**.
4. **Progress Card**: shows live uploaded bytes, remaining bytes, speed, ETA, photo/video counts, **Skip** (skips only the current file), and **Stop**.
5. **Select & Upload / Skip**:
   - Filter pills: `All`, `Not backed up`, `Backed up`, `Skipped`.
   - Use **Select unbacked**, **Select all**, or `Ctrl`/`Shift`-click thumbnails.
   - Multi-select bar: **Upload selected** (with optional album name), **Skip selected**, **Unskip**, **Clear**.
   - Click any photo/video to open the Lightbox to inspect details, **Upload this file**, or **Skip from auto-backup / Unskip**.

---

## 3. Terminal CLI & Google Cloud Shell

`google-unlimited-cli` is a headless, zero-GUI Rust binary built specifically for **Google Cloud Shell**, VPS/NAS boxes, and terminal automation.

The Linux x86_64 bundle (`GoogleUnlimited-CLI-Linux-x86_64.zip`) compiles `google-unlimited-cli` statically with **musl** and bundles the static `gotohp-cli_amd64` engine so it runs with **zero external library dependencies** on Debian, Ubuntu, Arch, Alpine, and Google Cloud Shell.

### Step-by-Step: Google Cloud Shell
1. Download `GoogleUnlimited-CLI-Linux-x86_64.zip` from GitHub Releases or Actions artifacts.
2. In Google Cloud Shell, click **⋮ → Upload** and upload the `.zip` file.
3. Extract and run:
   ```bash
   unzip GoogleUnlimited-CLI-Linux-x86_64.zip
   cd GoogleUnlimited-CLI-Linux-x86_64
   chmod +x google-unlimited-cli gotohp-cli_amd64

   # First run (registers and saves token into ./gotohp.config with chmod 600)
   ./google-unlimited-cli --token "YOUR_OAUTH_TOKEN" --folder "/path/to/your/photos"

   # Next runs (automatically reuses ./gotohp.config)
   ./google-unlimited-cli --folder "/path/to/your/photos"
   ```
4. For interactive prompts (token, folder, optional album), simply run:
   ```bash
   ./google-unlimited-cli
   ```

### All CLI Options

| Flag | Description |
| :--- | :--- |
| `-t, --token <OAUTH>` | Google `oauth_token` cookie (saved to `./gotohp.config`) |
| `-f, --folder <DIR>` | Folder (or single file) to scan and back up |
| `-a, --album <NAME>` | Target Google Photos album name (or `AUTO`) |
| `--account <EMAIL>` | Account email when multiple accounts are stored |
| `--threads <N>` | Upload threads `1–16` (default: `4`) |
| `--min-size-kb <KB>` | Ignore files smaller than `<KB>` (default: `10`) |
| `--exclude <PATTERN>` | Exclude subdirectories containing `<PATTERN>` |
| `--watch <MINS>` | Keep running and re-scan every `<MINS>` minutes |
| `--force` | Re-upload even if already present in `gphotos.db` |
| `--dry-run` | Scan and report upload/already-backed-up/skipped counts without uploading |
| `--date-from-filename` | Pass `--date-from-filename` to `gotohp-cli` |
| `--pair-live-photos` | Pass `--pair-live-photos` to `gotohp-cli` |
| `--delete-after-upload` | Delete local files after verified upload *(off by default)* |
| `--proxy <URL>` | Optional HTTP/SOCKS proxy URL |
| `--skip <PATH>` | Mark a path as skipped in `skipped_items` |
| `--unskip <PATH>` | Remove a path from `skipped_items` |
| `--list-skipped` | Print all skipped paths |
| `--stats` | Print `gphotos.db` backup counts, bytes, retries, skipped count, and logs |
| `--accounts` | List accounts stored in `gotohp.config` |
| `--db <PATH>` | Custom SQLite DB path (default: `./gphotos.db`) |
| `--config <PATH>` | Custom `gotohp.config` path (default: `./gotohp.config`) |
| `--gotohp <PATH>` | Explicit path to `gotohp-cli` binary |
| `-h, --help` | Show usage help |

> `--saver` and `--use-quota` are rejected immediately at startup.

### Common CLI Examples
```bash
# Dry run before uploading
./google-unlimited-cli --folder "./photos" --dry-run

# Upload to an album with 6 threads
./google-unlimited-cli --folder "./photos" --album "Trip 2026" --threads 6

# Continuous background watch every 15 minutes
./google-unlimited-cli --folder "./photos" --watch 15

# Skip a file permanently from auto-backup, then check stats
./google-unlimited-cli --skip "./photos/test.jpg"
./google-unlimited-cli --unskip "./photos/test.jpg"
./google-unlimited-cli --list-skipped
./google-unlimited-cli --stats
```

---

## 4. Android App

### Installation
1. Download **`GoogleUnlimited-Android-universal.apk`** from GitHub Releases/Actions (includes all 4 ABIs: `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`, Android 7.0+ / API 24+).
2. Enable **Install unknown apps** for your browser or file manager if prompted, then install the APK.
   - Note: if no custom keystore secrets are configured in CI, the release APK is signed with a debug key so it installs cleanly without "App not installed" errors.
3. On first launch:
   - Complete **in-app Google sign-in** (saved instantly to Android Keystore; `libgotohp.so` sync runs in the background).
   - Grant **Photos and Videos** (and Notifications) permissions.
   - Choose **Back up all photos & videos** (default ON) or switch to specific folders.

### Usage
- **Navigation**: Google Photos-style bottom tabs — **Photos**, **Collections**, and **Updates**.
- **Auto-backup**: uses WorkManager periodic sweeps, a self-re-arming `MediaStore` `ContentUri` trigger for new photos/videos, and `BootCompletedReceiver` to resume after reboot.
- **Manual / Selective Upload** (works even when Auto-backup is OFF):
  - Tap the **Auto-backup ON/OFF** pill to toggle background backup.
  - Tap **Pick & upload** to use Android's native `PickMultipleVisualMedia` picker.
  - Long-press any tile to enter multi-select mode → floating bar offers **Upload (N)**, **Album**, **Skip**, **Unskip**, and **Share**.
- **Skip / Unskip / Skip Current**:
  - Filter by `All`, `Not backed up`, `Backed up`, `Skipped`, `Photos`, or `Videos`, and sort by `Newest`, `Oldest`, or `Largest`.
  - Skipped tiles show an amber `SKIPPED` badge and are ignored during auto-backup.
  - In the Lightbox, tap **Upload**, **Skip / Unskip**, **Share**, or **Info**.
  - On the active upload banner (Photos & Updates tabs), tap the **Skip next** icon to skip only the current file without stopping auto-backup, or **×** to stop.

### Recommended Android Settings
- Set Battery usage for Google Photos (GoogleUnlimited) to **Unrestricted** so OEM task killers do not delay background backups.

---

## 5. iOS App (`.ipa` Sideloading)

`GoogleUnlimited-iOS-unsigned.ipa` is an **unsigned** native SwiftUI app (iOS 16.0+, `arm64`) that embeds `gotohp` in-process via `GotohpBridge.xcframework` (Go `c-archive`, no jailbreak required).

### Installation (Choose Any Sideload Tool)
- **AltStore / SideStore**: open `GoogleUnlimited-iOS-unsigned.ipa` inside AltStore/SideStore and sign with your Apple ID.
- **Sideloadly**: connect your iPhone, drag `GoogleUnlimited-iOS-unsigned.ipa` into Sideloadly, enter your Apple ID, and click Start.
- **TrollStore** *(on supported iOS versions)*: share the `.ipa` to TrollStore for permanent installation.

> With a free Apple ID (AltStore/SideStore/Sideloadly), iOS requires refreshing the app signature every 7 days.

### Usage
- Identical navigation and dark theme to Android (**Photos**, **Collections**, **Updates**).
- **In-app Google sign-in** via `WKWebView` (stores token in **iOS Keychain**, clears WebView cookies immediately).
- **Auto-backup** via `PHPhotoLibraryChangeObserver` (while running) and `BGAppRefreshTask` / `BGProcessingTask` (periodic background sweeps).
- **Manual / Selective Upload**: toggle auto-backup OFF/ON, tap **Pick & upload** (`PhotosPicker`), or long-press tiles for **Upload**, **Album**, **Skip**, **Unskip**, and **Share**.
- **Lightbox & Banner**: swipeable full-screen viewer with zoom, **Upload**, **Skip / Unskip**, **Info** sheet, plus **Skip** and **Stop** controls on the active upload banner.

---

## 6. Features & Shared Behavior

- **Original Quality Lock**: Every engine (Desktop Rust, CLI Rust, Android Kotlin, iOS Swift) omits and actively refuses `--saver` and `--use-quota`.
- **SHA-256 Deduplication**: Checks path first, then `file_name` + `file_size`, and computes SHA-256 before uploading to prevent duplicates even across renamed or copied files.
- **Retry Queue**: Failed uploads retry up to 3 attempts; skipped items are removed from `retry_queue` and never retried.
- **Skip / Unskip**: Marking a file skipped keeps it excluded from auto-backup on that database. Explicitly uploading a skipped file succeeds and removes it from `skipped_items`.
- **41 Supported Media Formats**:
  - Images (14): `jpg`, `jpeg`, `png`, `heic`, `heif`, `webp`, `gif`, `bmp`, `tiff`, `tif`, `svg`, `ico`, `jfif`, `avif`
  - Camera RAW (11): `dng`, `raw`, `cr2`, `cr3`, `nef`, `arw`, `orf`, `rw2`, `pef`, `srw`, `raf`
  - Videos (16): `mp4`, `mov`, `mkv`, `avi`, `m4v`, `3gp`, `3g2`, `wmv`, `webm`, `mpg`, `mpeg`, `mts`, `m2ts`, `ts`, `flv`, `vob`

---

## 7. Database Schema (`gphotos.db`) & Security

All four platforms share the exact same SQLite WAL schema:

```sql
CREATE TABLE IF NOT EXISTS uploads (
    path         TEXT PRIMARY KEY,
    media_key    TEXT,
    uploaded_at  TEXT NOT NULL DEFAULT (datetime('now','localtime')),
    file_name    TEXT,
    file_size    INTEGER,
    content_hash TEXT
);

CREATE TABLE IF NOT EXISTS retry_queue (
    path         TEXT PRIMARY KEY,
    attempts     INTEGER NOT NULL DEFAULT 0,
    last_attempt TEXT
);

CREATE TABLE IF NOT EXISTS logs (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    timestamp TEXT NOT NULL DEFAULT (datetime('now','localtime')),
    level     TEXT NOT NULL,
    message   TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS skipped_items (
    path       TEXT PRIMARY KEY,
    skipped_at TEXT NOT NULL DEFAULT (datetime('now','localtime'))
);
```

- On **Linux/macOS**, `gphotos.db` and `gotohp.config` are restricted with `chmod 600`.
- On **Android**, OAuth tokens are encrypted via `EncryptedSharedPreferences` (AES-256-GCM / Android Keystore).
- On **iOS**, OAuth tokens are stored in the **iOS Keychain** (`kSecAttrAccessibleAfterFirstUnlock`).

---

## 8. Building from Source & GitHub Actions

### Local Builds

**Desktop GUI (Rust)**:
```bash
cargo test
cargo build --release
```

**Terminal CLI (Rust, zero GUI deps)**:
```bash
cd google-unlimited-cli
cargo test
cargo build --release
# Optional static Linux binary for Google Cloud Shell:
rustup target add x86_64-unknown-linux-musl
CC_x86_64_unknown_linux_musl=musl-gcc cargo build --release --target x86_64-unknown-linux-musl
```

**Android (requires JDK 17, Gradle 8.10+, Android SDK, Go 1.24+)**:
```bash
cd android
./scripts/build_gotohp_android.sh
gradle testDebugUnitTest assembleDebug assembleRelease bundleRelease
```

**iOS (requires macOS, Xcode 15+, XcodeGen, Go 1.24+)**:
```bash
cd ios
./scripts/build_gotohp_ios.sh
xcodegen generate
xcodebuild -project GoogleUnlimited.xcodeproj -scheme GoogleUnlimited -configuration Release -sdk iphoneos CODE_SIGNING_ALLOWED=NO build
```

### GitHub Actions Workflow
[.github/workflows/release-all-platforms.yml](.github/workflows/release-all-platforms.yml) builds all platforms automatically on push/PR to `main`/`master` and publishes a full GitHub Release with `SHA256SUMS.txt` on `v*` tags or manual `workflow_dispatch`:
- `build-linux-x64` (`ubuntu-latest`)
- `build-linux-arm64` (`ubuntu-24.04-arm`, optional)
- `build-windows` (`windows-latest`)
- `build-macos` (`macos-15-intel`)
- `build-android` (`ubuntu-latest`)
- `build-ios` (`macos-15-intel`)
- `build-cli-linux-x64` (`ubuntu-latest`, static musl)
- `build-cli-linux-arm64` (`ubuntu-24.04-arm`, optional)
- `build-cli-windows` (`windows-latest`)
- `build-cli-macos` (`macos-15-intel`)

Optional repository secrets for custom Android release signing: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. If omitted, the universal APK falls back to debug signing so it remains immediately installable.

---

## 9. Troubleshooting

| Issue | Fix |
| :--- | :--- |
| **`gotohp-cli binary not found`** | Download the `.zip` bundle (not the bare executable) so `gotohp-cli` sits right beside `google-unlimited-gui` / `google-unlimited-cli`, or pass `--gotohp /path/to/gotohp-cli`. |
| **`GLIBC_2.xx not found` on Cloud Shell / older Linux** | Use `GoogleUnlimited-CLI-Linux-x86_64.zip` from GitHub Releases (compiled statically with **musl**), or run `cargo build --release` directly on that machine. |
| **Android `App not installed`** | Uninstall any older conflicting build with a different signature, then install `GoogleUnlimited-Android-universal.apk`. |
| **Android upload/login fails with DNS or `$HOME` errors** | Update to the latest universal APK built from `main` (includes `android_dns_fix.go` + sandbox env setup in `GotohpEngine.kt`). |
| **macOS Gatekeeper blocks `Google Photos.app`** | Run `xattr -cr "/Applications/Google Photos.app"`. |
| **Desktop window stops responding on Hyprland when switching workspaces** | Update to latest build (unfocused repaint loop disabled & `vsync: false`), or run with `WINIT_UNIX_BACKEND=x11 ./google-unlimited-gui`. |
| **Auth token expired / login rejected** | Re-capture a fresh `oauth_token` cookie (in-app login on Android/iOS, or `--token` on CLI / Add Account on Desktop). |
| **Skipped file didn't upload during auto-backup** | Expected! Use **Unskip** (Desktop/Android/iOS) or `--unskip <path>` (CLI), or upload it explicitly. |
