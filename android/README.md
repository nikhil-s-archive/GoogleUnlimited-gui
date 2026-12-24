# GoogleUnlimited for Android

Native **Kotlin + Jetpack Compose (Material 3 Dark Mode)** companion app for GoogleUnlimited with **in-app Google login** and **Google Photos Android navigation**.

## Features

- **In-App Google Login for Setup**:
  - Built-in onboarding wizard (`Welcome → Sign in → Choose folders`).
  - Opens `https://accounts.google.com/embedded/setup/v2/android` in a hardened `WebView` and **automatically extracts the `oauth_token` cookie** right after you sign in and tap *I agree* (no browser DevTools or copy-paste required).
  - Clears WebView cookies/cache/history immediately after capture and stores credentials in **Android Keystore (`EncryptedSharedPreferences`, AES-256-GCM)**.
  - Includes a manual token paste bottom sheet fallback.
- **Google Photos Android Navigation**:
  - **Photos** tab: Date-grouped timeline grid (`Today`, `Yesterday`, etc.) with 2–6 column density slider, video duration pills, backup status cloud badges, and a full-screen swipeable pinch-to-zoom lightbox with Share, Play Video, Open in Google Photos, and Details sheet.
  - **Collections** tab: Quick cards for **Folders**, **Screenshots**, **Videos**, **RAW & GIFs**, and **Recently added**, plus an **On this device** horizontal strip of your explicitly selected folders.
  - **Updates** tab: Live active backup progress banner, stats cards, `Scan & sync`, `Force re-scan`, `Retry pending`, pending retry queue, and filterable activity logs (`All`, `OK`, `Info`, `Warn`, `Error`).
  - **Top bar**: Brand header, expandable pill search bar, `+` add folder, cloud sync toggle (green indicator dot when active), and account avatar bottom sheet.
- **Privacy & Original Quality Guarantees**:
  - **Auto-backup all photos & videos in background** (enabled by default on Android): watches MediaStore Images & Videos with a self-re-arming WorkManager `ContentUri` trigger (backs up new captures shortly after they're saved, even when the app is closed), runs periodic safety sweeps, skips Android 10+ `IS_PENDING` half-written files, and re-arms automatically on device boot / app update via `BootCompletedReceiver`.
  - Can be switched anytime to **Selected folders only** (MediaStore bucket picker or Storage Access Framework).
  - Locked to **Original Quality** (`--saver` and `--use-quota` are permanently blocked both by construction and at runtime).
  - Uses the **exact 41 supported media extensions** and the **exact `gphotos.db` SQLite schema** (`uploads`, `retry_queue`, `logs`) as the desktop Rust app and shell scripts.
  - Background backup powered by **WorkManager** with foreground progress notifications, Wi-Fi-only / charging-only constraints, SHA-256 deduplication, and a 3-attempt retry queue.

## Bundling the `gotohp-cli` Upload Engine

The app invokes the pure-Go `gotohp-cli` binary packaged as `libgotohp.so` inside `app/src/main/jniLibs/<abi>/` (extracted executable via `useLegacyPackaging = true`):

```bash
chmod +x android/scripts/build_gotohp_android.sh
./android/scripts/build_gotohp_android.sh
```

You can also pass an existing local checkout of `xob0t/gotohp`:

```bash
./android/scripts/build_gotohp_android.sh /path/to/gotohp
```

## Building the APK

### Option 1: GitHub Actions (No local Android SDK required)
Push changes or a `v*` tag to GitHub (or run **Build & Publish All Platforms** manually from the Actions tab) to compile:
- `GoogleUnlimited-Android-universal.apk` (single signed universal APK for Android 7.0+ — `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`; uses `ANDROID_KEYSTORE_*` secrets when set, otherwise falls back to debug keystore so it is always directly installable)
- `GoogleUnlimited-Android-debug.apk`
- `GoogleUnlimited-Android-release.aab` (Google Play App Bundle)

### Option 2: Local Android Studio / Gradle
1. Open `/home/nikhil/GoogleUnlimited/android` in Android Studio (JDK 17, Android SDK 35).
2. Or run from the `android/` directory with Gradle 8.10+:
   ```bash
   gradle testDebugUnitTest assembleDebug
   ```
   Output APK: `android/app/build/outputs/apk/debug/app-debug.apk`.
