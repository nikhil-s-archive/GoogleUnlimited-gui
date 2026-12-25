import SwiftUI

struct SetupOnboardingView: View {
    let activeAccount: AccountInfo?
    let backupAllMedia: Bool
    let wifiOnly: Bool
    let selectedAlbums: [SelectedAlbum]
    let deviceAlbums: [DeviceAlbum]
    let hasMediaPermission: Bool
    let onRequestPermission: () -> Void
    let onOpenLogin: () -> Void
    let onToggleBackupAllMedia: (Bool) -> Void
    let onToggleWifiOnly: (Bool) -> Void
    let onToggleAlbum: (DeviceAlbum) -> Void
    let onFinish: () -> Void

    @State private var step: Int = 0

    var body: some View {
        VStack(spacing: 0) {
            // Step dots
            HStack(spacing: 8) {
                ForEach(0..<3, id: \.self) { idx in
                    Capsule()
                        .fill(idx <= step ? GPTheme.accentBlue : GPTheme.borderSubtle)
                        .frame(width: idx == step ? 28 : 10, height: 5)
                }
            }
            .padding(.top, 20)
            .padding(.bottom, 16)

            if step == 0 {
                welcomeStep
            } else if step == 1 {
                loginStep
            } else {
                backupStep
            }
        }
        .padding(.horizontal, 22)
        .padding(.bottom, 20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(GPTheme.bgChrome.ignoresSafeArea())
    }

    private var welcomeStep: some View {
        VStack(spacing: 18) {
            Spacer()
            Circle()
                .fill(GPTheme.bgNavActive)
                .frame(width: 84, height: 84)
                .overlay(
                    Image(systemName: "photo.on.rectangle.angled")
                        .font(.system(size: 36))
                        .foregroundColor(GPTheme.textNavActive)
                )
            Text("Welcome to Google Photos")
                .font(.system(size: 26, weight: .semibold))
                .foregroundColor(GPTheme.textPrimary)
                .multilineTextAlignment(.center)
            Text("Back up your photos and videos in highest Original Quality with SHA-256 deduplication and Google Photos navigation.")
                .font(.system(size: 14.5))
                .foregroundColor(GPTheme.textSecondary)
                .multilineTextAlignment(.center)
            StatusBadge(
                text: "Original Quality Locked • No Quota Flags",
                background: GPTheme.accentGreenBg,
                foreground: GPTheme.accentGreen
            )
            Spacer()
            Button { step = 1 } label: {
                Text("Get started")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 50)
                    .background(GPTheme.accentBlueSolid)
                    .clipShape(Capsule())
            }
            Button("Skip setup for now", action: onFinish)
                .font(.system(size: 13.5))
                .foregroundColor(GPTheme.textMuted)
                .padding(.top, 4)
        }
    }

    private var loginStep: some View {
        VStack(spacing: 18) {
            Spacer()
            Circle()
                .fill(activeAccount != nil ? GPTheme.accentGreenBg : GPTheme.bgNavActive)
                .frame(width: 76, height: 76)
                .overlay(
                    Image(systemName: activeAccount != nil ? "checkmark" : "arrow.right.to.line")
                        .font(.system(size: 30, weight: .semibold))
                        .foregroundColor(activeAccount != nil ? GPTheme.accentGreen : GPTheme.textNavActive)
                )
            Text(activeAccount != nil ? "Google account connected" : "Sign in with Google")
                .font(.system(size: 23, weight: .semibold))
                .foregroundColor(GPTheme.textPrimary)
            Text(activeAccount != nil
                 ? "Signed in as \(activeAccount!.email). Your token is stored encrypted in iOS Keychain."
                 : "Use the built-in secure Google login screen. Your oauth_token is captured automatically — no browser DevTools needed.")
                .font(.system(size: 14))
                .foregroundColor(GPTheme.textSecondary)
                .multilineTextAlignment(.center)
            Button(action: onOpenLogin) {
                Label(activeAccount != nil ? "Add another account" : "Open in-app Google sign-in", systemImage: "arrow.right.to.line")
                    .font(.system(size: 14.5, weight: .semibold))
                    .foregroundColor(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 50)
                    .background(GPTheme.accentBlueSolid)
                    .clipShape(Capsule())
            }
            Spacer()
            HStack {
                Button("Back") { step = 0 }
                    .foregroundColor(GPTheme.textSecondary)
                Spacer()
                Button {
                    if !hasMediaPermission { onRequestPermission() }
                    step = 2
                } label: {
                    Text(activeAccount != nil ? "Next: Choose albums" : "Skip for now")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(GPTheme.textNavActive)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 10)
                        .background(GPTheme.bgNavActive)
                        .clipShape(Capsule())
                }
            }
        }
    }

    private var backupStep: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Automatic background backup")
                .font(.system(size: 22, weight: .semibold))
                .foregroundColor(GPTheme.textPrimary)
            Text("Back up every photo and video automatically in Original Quality with background refresh and real-time library watching.")
                .font(.system(size: 13.5))
                .foregroundColor(GPTheme.textSecondary)

            if !hasMediaPermission {
                Button(action: onRequestPermission) {
                    Text("Allow photo & video access")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(GPTheme.accentBlue)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .overlay(Capsule().stroke(GPTheme.accentBlue, lineWidth: 1))
                }
            }

            Toggle(isOn: Binding(get: { backupAllMedia }, set: { onToggleBackupAllMedia($0) })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Back up all photos & videos")
                        .font(.system(size: 14.5, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                    Text("Auto-detects new Camera, Screenshots & Videos")
                        .font(.system(size: 12))
                        .foregroundColor(GPTheme.textSecondary)
                }
            }
            .tint(GPTheme.accentGreen)
            .padding(14)
            .background(backupAllMedia ? GPTheme.bgNavActive : GPTheme.bgCard)
            .clipShape(RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(backupAllMedia ? GPTheme.accentBlue : GPTheme.borderSubtle, lineWidth: 1))

            Toggle(isOn: Binding(get: { wifiOnly }, set: { onToggleWifiOnly($0) })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Wi-Fi only")
                        .font(.system(size: 14))
                        .foregroundColor(GPTheme.textPrimary)
                    Text("Avoid using cellular data for background uploads")
                        .font(.system(size: 11.5))
                        .foregroundColor(GPTheme.textMuted)
                }
            }
            .tint(GPTheme.accentGreen)
            .padding(14)
            .background(GPTheme.bgCard)
            .clipShape(RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))

            if !backupAllMedia {
                let selectedIds = Set(selectedAlbums.map(\.localIdentifier))
                ScrollView {
                    LazyVStack(spacing: 8) {
                        ForEach(deviceAlbums) { album in
                            let selected = selectedIds.contains(album.localIdentifier)
                            Button { onToggleAlbum(album) } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                        .foregroundColor(selected ? GPTheme.accentBlue : GPTheme.textMuted)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(album.displayName)
                                            .font(.system(size: 14.5, weight: .medium))
                                            .foregroundColor(GPTheme.textPrimary)
                                        Text("\(album.count) items")
                                            .font(.system(size: 12))
                                            .foregroundColor(GPTheme.textSecondary)
                                    }
                                    Spacer()
                                }
                                .padding(12)
                                .background(selected ? GPTheme.bgNavActive : GPTheme.bgCard)
                                .clipShape(RoundedRectangle(cornerRadius: 14))
                                .overlay(RoundedRectangle(cornerRadius: 14).stroke(selected ? GPTheme.accentBlue : GPTheme.borderSubtle, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            } else {
                Spacer()
            }

            HStack {
                Button("Back") { step = 1 }
                    .foregroundColor(GPTheme.textSecondary)
                Spacer()
                Button(action: onFinish) {
                    Label(backupAllMedia ? "Enable auto-backup" : (selectedAlbums.isEmpty ? "Finish" : "Start (\(selectedAlbums.count))"), systemImage: "checkmark.icloud.fill")
                        .font(.system(size: 14.5, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 12)
                        .background(GPTheme.accentBlueSolid)
                        .clipShape(Capsule())
                }
            }
        }
    }
}
