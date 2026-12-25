import SwiftUI

struct SettingsView: View {
    let settings: AppSettings
    let engineSummary: String
    let onBack: () -> Void
    let onUpdateSettings: (AppSettings) -> Void

    @State private var minKbText: String
    @State private var sweepMinsText: String
    @State private var threadsText: String
    @State private var defaultAlbum: String
    @State private var excludePattern: String
    @State private var proxyUrl: String

    init(settings: AppSettings, engineSummary: String, onBack: @escaping () -> Void, onUpdateSettings: @escaping (AppSettings) -> Void) {
        self.settings = settings
        self.engineSummary = engineSummary
        self.onBack = onBack
        self.onUpdateSettings = onUpdateSettings
        self._minKbText = State(initialValue: String(settings.minFileSizeBytes / 1024))
        self._sweepMinsText = State(initialValue: String(settings.sweepIntervalMins))
        self._threadsText = State(initialValue: String(settings.uploadThreads))
        self._defaultAlbum = State(initialValue: settings.defaultAlbum)
        self._excludePattern = State(initialValue: settings.excludePattern)
        self._proxyUrl = State(initialValue: settings.proxyUrl)
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Button(action: onBack) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                }
                Text("Settings")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundColor(GPTheme.textPrimary)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(GPTheme.bgChrome)

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Backup quality: Original quality (locked)")
                            .font(.system(size: 14.5, weight: .semibold))
                            .foregroundColor(GPTheme.accentGreen)
                        Text("Storage-saver and quota-consuming flags are permanently blocked. Photos, RAW images, and videos upload uncompressed.")
                            .font(.system(size: 12.5))
                            .foregroundColor(GPTheme.textPrimary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .background(GPTheme.accentGreenBg)
                    .clipShape(RoundedRectangle(cornerRadius: 14))

                    VStack(alignment: .leading, spacing: 12) {
                        Text("Backup behavior")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(GPTheme.textPrimary)

                        toggleRow("Auto-backup all photos & videos", "Automatically back up every photo & video (off = selected albums only)", settings.backupAllMedia) {
                            var s = settings; s.backupAllMedia = $0; onUpdateSettings(s)
                        }
                        toggleRow("Back up on Wi-Fi only", "Avoid using cellular data", settings.wifiOnly) {
                            var s = settings; s.wifiOnly = $0; onUpdateSettings(s)
                        }
                        toggleRow("Back up while charging only", "Wait until iPhone is plugged in", settings.chargingOnly) {
                            var s = settings; s.chargingOnly = $0; onUpdateSettings(s)
                        }
                        toggleRow("Auto-start background backup", "Schedule periodic iOS background refresh tasks", settings.autoStartWatch) {
                            var s = settings; s.autoStartWatch = $0; onUpdateSettings(s)
                        }
                        toggleRow("Set date from filename", "Pass --date-from-filename", settings.dateFromFilename) {
                            var s = settings; s.dateFromFilename = $0; onUpdateSettings(s)
                        }
                        toggleRow("Pair Live Photos", "Pass --pair-live-photos", settings.pairLivePhotos) {
                            var s = settings; s.pairLivePhotos = $0; onUpdateSettings(s)
                        }
                        toggleRow("Delete local item after verified upload", "Disabled by default for safety", settings.deleteAfterUpload) {
                            var s = settings; s.deleteAfterUpload = $0; onUpdateSettings(s)
                        }
                    }
                    .padding(16)
                    .background(GPTheme.bgCard)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))

                    VStack(alignment: .leading, spacing: 10) {
                        Text("Parameters")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(GPTheme.textPrimary)

                        field("Minimum file size (KB)", text: $minKbText, keyboard: .numberPad) { val in
                            if let kb = Int64(val) {
                                var s = settings; s.minFileSizeBytes = max(0, kb) * 1024; onUpdateSettings(s)
                            }
                        }
                        field("Background sweep interval (min, min 15)", text: $sweepMinsText, keyboard: .numberPad) { val in
                            if let m = Int(val) {
                                var s = settings; s.sweepIntervalMins = min(240, max(15, m)); onUpdateSettings(s)
                            }
                        }
                        field("Upload threads (1–16)", text: $threadsText, keyboard: .numberPad) { val in
                            if let t = Int(val) {
                                var s = settings; s.uploadThreads = min(16, max(1, t)); onUpdateSettings(s)
                            }
                        }
                        field("Default album (optional or AUTO)", text: $defaultAlbum) { val in
                            var s = settings; s.defaultAlbum = val; onUpdateSettings(s)
                        }
                        field("Exclude pattern", text: $excludePattern) { val in
                            var s = settings; s.excludePattern = val; onUpdateSettings(s)
                        }
                        field("Proxy URL (optional)", text: $proxyUrl) { val in
                            var s = settings; s.proxyUrl = val; onUpdateSettings(s)
                        }
                    }
                    .padding(16)
                    .background(GPTheme.bgCard)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))

                    VStack(alignment: .leading, spacing: 4) {
                        Text("Upload engine • \(MediaConstants.supportedExtensions.count) formats supported")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(GPTheme.textPrimary)
                        Text(engineSummary)
                            .font(.system(size: 12.5))
                            .foregroundColor(GPTheme.textSecondary)
                        Text("Database schema: gphotos.db (uploads, retry_queue, logs, skipped_items) — compatible with desktop & Android GoogleUnlimited.")
                            .font(.system(size: 12))
                            .foregroundColor(GPTheme.textMuted)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(16)
                    .background(GPTheme.bgCard)
                    .clipShape(RoundedRectangle(cornerRadius: 14))
                }
                .padding(16)
            }
        }
        .background(GPTheme.bgSurface.ignoresSafeArea())
    }

    private func toggleRow(_ title: String, _ subtitle: String, _ value: Bool, onChange: @escaping (Bool) -> Void) -> some View {
        Toggle(isOn: Binding(get: { value }, set: onChange)) {
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.system(size: 14)).foregroundColor(GPTheme.textPrimary)
                Text(subtitle).font(.system(size: 11.5)).foregroundColor(GPTheme.textMuted)
            }
        }
        .tint(GPTheme.accentGreen)
    }

    private func field(_ label: String, text: Binding<String>, keyboard: UIKeyboardType = .default, onChange: @escaping (String) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.system(size: 11.5))
                .foregroundColor(GPTheme.textSecondary)
            TextField("", text: text)
                .keyboardType(keyboard)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .foregroundColor(GPTheme.textPrimary)
                .padding(10)
                .background(GPTheme.bgSurface)
                .clipShape(RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(GPTheme.borderSubtle, lineWidth: 1))
                .onChange(of: text.wrappedValue, perform: onChange)
        }
    }
}
