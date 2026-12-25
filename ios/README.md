# GoogleUnlimited for iOS (`.ipa`)

Native SwiftUI iOS client matching the Android app:
- **In-app Google Embedded Setup login** (`WKWebView` auto-captures `oauth_token` cookie, stored in iOS Keychain)
- **Google Photos navigation** (`Photos`, `Collections`, `Updates` bottom tabs)
- **Original Quality locked** — never passes `--saver` or `--use-quota`
- **41 supported formats** & shared `gphotos.db` schema (`uploads`, `retry_queue`, `logs`, `skipped_items`)
- **Auto-backup & manual select**: toggle auto-backup ON/OFF, use native `PhotosPicker` (**Pick & upload**), long-press multi-select (**Upload**, **Album**, **Skip**, **Unskip**, **Share**), and **Skip** button on the active upload banner
- **Embedded `gotohp` engine**: cross-compiled in-process via `go build -buildmode=c-archive` into `GotohpBridge.xcframework` (no jailbreak, no child `exec()`)

## Installing `GoogleUnlimited-iOS-unsigned.ipa`

GitHub Actions builds an unsigned `.ipa` artifact (`GoogleUnlimited-iOS-unsigned.ipa`). Sideload it with any standard tool:
- **AltStore / SideStore**: open the `.ipa` inside AltStore/SideStore and sign with your Apple ID.
- **Sideloadly**: drag `GoogleUnlimited-iOS-unsigned.ipa` into Sideloadly, enter your Apple ID, and install.
- **TrollStore** (if supported by your iOS version): open directly to install permanently.

## Building locally (macOS + Xcode 15+)

```bash
cd ios
./scripts/build_gotohp_ios.sh
brew install xcodegen
xcodegen generate
xcodebuild -project GoogleUnlimited.xcodeproj -scheme GoogleUnlimited -configuration Release -sdk iphoneos CODE_SIGNING_ALLOWED=NO build
```
