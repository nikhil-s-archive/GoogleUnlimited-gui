# GoogleUnlimited

Cross-platform Google Photos backup suite — **Desktop GUI (Linux, Windows, macOS)**, **Terminal CLI (Google Cloud Shell & servers)**, **Android App**, and **iOS App** — built with a **locked Original Quality** guarantee.

> **Original Quality Safety Lock**: Every app and engine in this repository permanently blocks `--saver` and `--use-quota`. Uploads are never compressed and never intentionally switched into Storage Saver mode.

📖 **Full installation, usage, Cloud Shell, sideloading, and troubleshooting guide:** see **[DOCS.md](DOCS.md)**.

---

## Platforms & Highlights

| Platform | Stack | Key Features |
| :--- | :--- | :--- |
| **Desktop GUI** (`src/`) | Rust + `eframe`/`egui` | Selected-folder watching, live progress bar (uploaded/remaining bytes, speed, ETA, photo/video counts), non-blocking worker, Hyprland/Wayland hidden-workspace freeze fix, multi-select upload, skip/unskip/skip-current, lightbox viewer |
| **Terminal CLI** (`google-unlimited-cli/`) | Rust (zero GUI deps, static musl on Linux x86_64) | Interactive or one-liner `--token` + `--folder`, ready for **Google Cloud Shell**, `--watch`, `--dry-run`, `--skip`/`--unskip`/`--stats`, live single-line progress |
| **Android** (`android/`) | Kotlin + Jetpack Compose (Material 3 Dark) | In-app Google login (`WebView` + Keystore), Google Photos bottom tabs (`Photos`, `Collections`, `Updates`), background auto-backup (`MediaStore` trigger + boot receiver), `PickMultipleVisualMedia`, multi-select upload/album/skip/unskip/share, universal APK (4 ABIs), built-in DNS fix |
| **iOS** (`ios/`) | SwiftUI + embedded `GotohpBridge.xcframework` | In-app Google login (`WKWebView` + iOS Keychain), Google Photos tabs, `PHPhotoLibraryChangeObserver` + `BGTaskScheduler`, native `PhotosPicker`, multi-select upload/album/skip/unskip/share, in-process Go bridge (no jailbreak), unsigned `.ipa` |

---

## Prebuilt Downloads (GitHub Actions)

Every push builds artifacts in **Actions**, and version tags (`v*`) or manual release dispatches publish a **GitHub Release** with `SHA256SUMS.txt`.

> Self-contained **`.zip` bundles** are provided for every Desktop and CLI target so apps that rely on `gotohp-cli` ship together with their dependencies and docs.

| Target | Packages |
| :--- | :--- |
| **Linux x86_64 (GUI)** | `GoogleUnlimited-Linux-x86_64.zip` *(with `gotohp-cli`)*, `.tar.gz`, `.AppImage`, `.deb`, `.rpm`, raw binary |
| **Linux arm64 (GUI)** | `GoogleUnlimited-Linux-aarch64.zip` *(with `gotohp-cli`)*, `.tar.gz`, `.deb`, `.rpm`, raw binary |
| **Windows x64 (GUI)** | `GoogleUnlimited-Windows-x64.zip` *(with `gotohp-cli-x64.exe`)*, NSIS `.exe` installer, WiX `.msi`, raw `.exe` |
| **macOS Universal (GUI)** | `GoogleUnlimited-macOS-universal.zip` *(with `Google Photos.app` bundling `gotohp-cli`)*, `.dmg`, `.pkg` |
| **Android** | `GoogleUnlimited-Android-universal.apk` *(all 4 ABIs: `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`)*, debug APK, `.aab` |
| **iOS** | `GoogleUnlimited-iOS-unsigned.ipa` *(sideload via AltStore, SideStore, Sideloadly, or TrollStore)* |
| **CLI Linux x86_64** | `GoogleUnlimited-CLI-Linux-x86_64.zip` & `.tar.gz` *(static **musl** binary + `gotohp-cli_amd64` — works on Google Cloud Shell)* |
| **CLI Linux arm64** | `GoogleUnlimited-CLI-Linux-aarch64.zip` *(with `gotohp-cli_arm64`)* |
| **CLI Windows x64** | `GoogleUnlimited-CLI-Windows-x64.zip` *(with `gotohp-cli-x64.exe`)* |
| **CLI macOS Universal** | `GoogleUnlimited-CLI-macOS-universal.zip` *(with `gotohp-cli-macos-universal`)* |

---

## Quick Start

### Terminal CLI / Google Cloud Shell
```bash
unzip GoogleUnlimited-CLI-Linux-x86_64.zip
cd GoogleUnlimited-CLI-Linux-x86_64
chmod +x google-unlimited-cli gotohp-cli_amd64

# First run (saves token to ./gotohp.config with chmod 600)
./google-unlimited-cli --token "YOUR_OAUTH_TOKEN" --folder "/path/to/photos"

# Subsequent runs
./google-unlimited-cli --folder "/path/to/photos"
```

### Desktop GUI
- **Linux**: run the `.AppImage`, install `.deb`/`.rpm`, or extract `GoogleUnlimited-Linux-x86_64.zip` and run `./google-unlimited-gui`.
- **Windows**: run `GoogleUnlimited-Setup-x64.exe` / `.msi`, or extract `GoogleUnlimited-Windows-x64.zip` and launch `google-unlimited-gui.exe`.
- **macOS**: open `.dmg` / `.pkg` or extract `GoogleUnlimited-macOS-universal.zip` and run `Google Photos.app` (see [DOCS.md](DOCS.md#macos-desktop) if Gatekeeper prompts).

### Android & iOS
- **Android**: install `GoogleUnlimited-Android-universal.apk`, sign in via the built-in Google login screen, allow Photos & Videos access, and choose auto-backup or manual **Pick & upload**.
- **iOS**: sideload `GoogleUnlimited-iOS-unsigned.ipa` using AltStore, SideStore, Sideloadly, or TrollStore, sign in in-app, and grant Photos access.

---

## Shared Core & Format Support

- **41 supported formats** across all apps:
  - **Images (14)**: `jpg`, `jpeg`, `png`, `heic`, `heif`, `webp`, `gif`, `bmp`, `tiff`, `tif`, `svg`, `ico`, `jfif`, `avif`
  - **RAW (11)**: `dng`, `raw`, `cr2`, `cr3`, `nef`, `arw`, `orf`, `rw2`, `pef`, `srw`, `raf`
  - **Videos (16)**: `mp4`, `mov`, `mkv`, `avi`, `m4v`, `3gp`, `3g2`, `wmv`, `webm`, `mpg`, `mpeg`, `mts`, `m2ts`, `ts`, `flv`, `vob`
- **Shared SQLite database (`gphotos.db`)**: `uploads`, `retry_queue`, `logs`, and `skipped_items` tables with SHA-256 deduplication across every platform.
- **Select & Upload + Skip**: upload individual/selected files even when auto-backup is off, mark files as skipped from auto-backup (persisted in `skipped_items`), unskip anytime, or skip only the currently uploading file without stopping the queue.

---

## Repository Structure

```text
.
├── src/                        # Desktop GUI (Rust + eframe/egui)
├── google-unlimited-cli/       # Terminal-only CLI (Rust, zero GUI deps)
├── android/                    # Native Android app (Kotlin + Jetpack Compose)
├── ios/                        # Native iOS app (SwiftUI + GotohpBridge.xcframework)
├── .github/workflows/          # Multi-platform CI & Release workflows
├── .github/packaging/          # Linux (.desktop/nfpm), Windows (NSIS/WiX), macOS (Info.plist)
├── DOCS.md                     # Complete installation, usage & troubleshooting guide
└── README.md                   # This overview
```

Legacy shell/PowerShell scripts (`google-unlimited.sh`, `WatchAndUpload.ps1`, `GoogleUnlimited.bat`) remain in the repository root for reference.

---

## License & Disclaimer

Built around [xob0t/gotohp](https://github.com/xob0t/gotohp) (unofficial Google Photos API client). This project is not affiliated with Google. Your OAuth credentials and backup database stay strictly on your own device.
