import SwiftUI

struct GooglePhotosTopBar: View {
    @Binding var searchActive: Bool
    let searchQuery: String
    let isBackupRunning: Bool
    let activeAccount: AccountInfo?
    let onSearchQueryChange: (String) -> UnitAction
    let onAddAlbumClick: () -> Void
    let onBackupClick: () -> Void
    let onAvatarClick: () -> Void

    typealias UnitAction = (String) -> Void

    var body: some View {
        VStack(spacing: 0) {
            if searchActive {
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(GPTheme.textSecondary)
                        .font(.system(size: 16))
                    TextField(
                        "",
                        text: Binding(
                            get: { searchQuery },
                            set: { onSearchQueryChange($0) }
                        ),
                        prompt: Text("Search your photos").foregroundColor(GPTheme.textMuted)
                    )
                    .foregroundColor(GPTheme.textPrimary)
                    .font(.system(size: 15))
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)

                    Button {
                        if !searchQuery.isEmpty {
                            onSearchQueryChange("")
                        } else {
                            searchActive = false
                        }
                    } label: {
                        Image(systemName: "xmark")
                            .foregroundColor(GPTheme.textSecondary)
                            .font(.system(size: 14, weight: .semibold))
                    }
                }
                .padding(.horizontal, 14)
                .frame(height: 44)
                .background(GPTheme.bgSearch)
                .clipShape(Capsule())
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            } else {
                HStack(spacing: 12) {
                    HStack(spacing: 5) {
                        Text("Google")
                            .font(.system(size: 21, weight: .semibold))
                            .foregroundColor(.white)
                        Text("Photos")
                            .font(.system(size: 20, weight: .regular))
                            .foregroundColor(GPTheme.textSecondary)
                    }
                    Spacer()
                    Button { searchActive = true } label: {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 19))
                            .foregroundColor(GPTheme.textSecondary)
                    }
                    Button(action: onAddAlbumClick) {
                        Image(systemName: "plus")
                            .font(.system(size: 20))
                            .foregroundColor(GPTheme.textSecondary)
                    }
                    Button(action: onBackupClick) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: isBackupRunning ? "icloud.and.arrow.up.fill" : "icloud.and.arrow.up")
                                .font(.system(size: 19))
                                .foregroundColor(isBackupRunning ? GPTheme.accentGreen : GPTheme.textSecondary)
                            if isBackupRunning {
                                Circle()
                                    .fill(GPTheme.accentGreen)
                                    .frame(width: 7, height: 7)
                                    .offset(x: 2, y: -2)
                            }
                        }
                    }
                    AvatarCircle(
                        email: activeAccount?.email,
                        isBackingUp: isBackupRunning,
                        size: 32,
                        onClick: onAvatarClick
                    )
                }
                .frame(height: 54)
                .padding(.horizontal, 16)
            }
        }
        .background(GPTheme.bgChrome)
    }
}

struct AvatarCircle: View {
    let email: String?
    let isBackingUp: Bool
    var size: CGFloat = 34
    var onClick: () -> Void = {}

    var body: some View {
        let initial = email?.first.map { String($0).uppercased() } ?? "G"
        Button(action: onClick) {
            Text(initial)
                .font(.system(size: size * 0.44, weight: .semibold))
                .foregroundColor(GPTheme.textNavActive)
                .frame(width: size, height: size)
                .background(email != nil ? GPTheme.bgNavActive : GPTheme.bgControl)
                .clipShape(Circle())
                .overlay(
                    Circle().stroke(isBackingUp ? GPTheme.accentGreen : GPTheme.accentBlue, lineWidth: 1.5)
                )
        }
        .buttonStyle(.plain)
    }
}

struct StatusBadge: View {
    let text: String
    let background: Color
    let foreground: Color

    var body: some View {
        Text(text)
            .font(.system(size: 11.5, weight: .medium))
            .foregroundColor(foreground)
            .lineLimit(1)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(background)
            .clipShape(Capsule())
    }
}

struct ActiveUploadBanner: View {
    let info: ActiveUploadInfo
    var onSkip: (() -> Void)? = nil
    var onCancel: (() -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 8) {
                Text("Backing up \(info.fileName)")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(GPTheme.textNavActive)
                    .lineLimit(1)
                Spacer()
                Text("\(Int(info.progress * 100))%")
                    .font(.system(size: 12, weight: .medium))
                    .foregroundColor(GPTheme.textPrimary)
                if let onSkip {
                    Button(action: onSkip) {
                        Image(systemName: "forward.end.fill")
                            .font(.system(size: 13))
                            .foregroundColor(GPTheme.textNavActive)
                    }
                    .accessibilityLabel("Skip current upload")
                }
                if let onCancel {
                    Button(action: onCancel) {
                        Image(systemName: "xmark")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(GPTheme.textNavActive)
                    }
                    .accessibilityLabel("Stop backup")
                }
            }
            Text("\(MediaConstants.formatBytes(info.uploadedBytes)) / \(MediaConstants.formatBytes(info.totalBytes))  •  Original Quality  •  \(Int(info.elapsedSecs))s")
                .font(.system(size: 11.5))
                .foregroundColor(GPTheme.textNavActive.opacity(0.85))
                .lineLimit(1)
            ProgressView(value: Double(min(1, max(0, info.progress))))
                .tint(GPTheme.accentBlue)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(GPTheme.bgNavActive)
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

struct StatCard: View {
    let label: String
    let value: String
    var valueColor: Color = GPTheme.textPrimary

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(value)
                .font(.system(size: 20, weight: .semibold))
                .foregroundColor(valueColor)
            Text(label)
                .font(.system(size: 12))
                .foregroundColor(GPTheme.textSecondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(GPTheme.bgCard)
        .clipShape(RoundedRectangle(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))
    }
}

struct BackupIndicatorDot: View {
    let uploaded: Bool

    var body: some View {
        Image(systemName: uploaded ? "checkmark.icloud.fill" : "icloud.slash")
            .font(.system(size: 10))
            .foregroundColor(uploaded ? GPTheme.accentGreen : GPTheme.textSecondary)
            .frame(width: 20, height: 20)
            .background(Color(hex: 0x131314, opacity: 0.72))
            .clipShape(Circle())
    }
}

struct AccountMenuSheet: View {
    let activeAccount: AccountInfo?
    let stats: DbStats
    let enabledAlbumCount: Int
    let isBackupRunning: Bool
    let onDismiss: () -> Void
    let onSignIn: () -> Void
    let onManageAccounts: () -> Void
    let onManageAlbums: () -> Void
    let onOpenSettings: () -> Void
    let onBackupNow: () -> Void
    let onPickAndUpload: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            // Account card
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    AvatarCircle(email: activeAccount?.email, isBackingUp: isBackupRunning, size: 44)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(activeAccount?.email ?? "Not signed in")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(GPTheme.textPrimary)
                            .lineLimit(1)
                        StatusBadge(
                            text: "Original Quality • Unlocked",
                            background: GPTheme.accentGreenBg,
                            foreground: GPTheme.accentGreen
                        )
                    }
                    Spacer()
                }
                HStack {
                    Text("\(MediaConstants.formatBytes(stats.totalBytes)) backed up")
                        .font(.system(size: 12.5))
                        .foregroundColor(GPTheme.textSecondary)
                    Spacer()
                    Text("\(stats.totalUploads) items")
                        .font(.system(size: 12.5))
                        .foregroundColor(GPTheme.textMuted)
                }
                if activeAccount == nil {
                    Button {
                        onDismiss()
                        onSignIn()
                    } label: {
                        Text("Sign in with Google")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 11)
                            .background(GPTheme.accentBlueSolid)
                            .clipShape(Capsule())
                    }
                }
            }
            .padding(16)
            .background(GPTheme.bgCard)
            .clipShape(RoundedRectangle(cornerRadius: 20))

            SheetActionRow(icon: "photo.badge.plus", title: "Pick & upload photos/videos", subtitle: "Upload only selected items in Original Quality") {
                onDismiss()
                onPickAndUpload()
            }
            SheetActionRow(icon: "icloud.and.arrow.up", title: isBackupRunning ? "Stop backup" : "Back up now", subtitle: "\(enabledAlbumCount) album(s) enabled • Original Quality") {
                onDismiss()
                onBackupNow()
            }
            SheetActionRow(icon: "folder", title: "Selected albums", subtitle: "Choose which albums to back up") {
                onDismiss()
                onManageAlbums()
            }
            SheetActionRow(icon: "person.crop.circle.badge.checkmark", title: "Google accounts", subtitle: "Add, switch, or remove accounts") {
                onDismiss()
                onManageAccounts()
            }
            SheetActionRow(icon: "gearshape", title: "Photos settings", subtitle: "Backup rules, Wi-Fi, threads, engine") {
                onDismiss()
                onOpenSettings()
            }

            Divider().background(GPTheme.borderSubtle)

            Button {
                onDismiss()
                if let url = URL(string: "https://photos.google.com/") {
                    UIApplication.shared.open(url)
                }
            } label: {
                Label("Open photos.google.com", systemImage: "arrow.up.right.square")
                    .font(.system(size: 13.5))
                    .foregroundColor(GPTheme.accentBlue)
            }
            .padding(.bottom, 6)
        }
        .padding(20)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(GPTheme.bgSurface.ignoresSafeArea())
    }
}

private struct SheetActionRow: View {
    let icon: String
    let title: String
    let subtitle: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: icon)
                    .font(.system(size: 19))
                    .foregroundColor(GPTheme.textSecondary)
                    .frame(width: 26)
                VStack(alignment: .leading, spacing: 1) {
                    Text(title)
                        .font(.system(size: 14.5, weight: .medium))
                        .foregroundColor(GPTheme.textPrimary)
                    Text(subtitle)
                        .font(.system(size: 12))
                        .foregroundColor(GPTheme.textMuted)
                }
                Spacer()
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
