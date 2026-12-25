import SwiftUI

struct ManageAlbumsView: View {
    let selectedAlbums: [SelectedAlbum]
    let albumStats: [String: AlbumStats]
    let deviceAlbums: [DeviceAlbum]
    let hasMediaPermission: Bool
    let onBack: () -> Void
    let onRequestPermission: () -> Void
    let onToggleAlbum: (DeviceAlbum) -> Void
    let onToggleEnabled: (String) -> Void
    let onUpdateTargetAlbum: (String, String) -> Void
    let onRemoveAlbum: (String) -> Void

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Button(action: onBack) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                }
                Text("Selected albums")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundColor(GPTheme.textPrimary)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background(GPTheme.bgChrome)

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if !hasMediaPermission {
                        Button(action: onRequestPermission) {
                            Text("Grant Photos access to discover albums")
                                .font(.system(size: 14, weight: .medium))
                                .foregroundColor(GPTheme.accentBlue)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .overlay(Capsule().stroke(GPTheme.accentBlue, lineWidth: 1))
                        }
                    }

                    if !selectedAlbums.isEmpty {
                        Text("Selected for album-scoped backup")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(GPTheme.textSecondary)

                        ForEach(selectedAlbums) { album in
                            let st = albumStats[album.localIdentifier]
                            VStack(alignment: .leading, spacing: 8) {
                                HStack {
                                    Toggle(isOn: Binding(
                                        get: { album.enabled },
                                        set: { _ in onToggleEnabled(album.localIdentifier) }
                                    )) {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(album.displayName)
                                                .font(.system(size: 14.5, weight: .semibold))
                                                .foregroundColor(GPTheme.textPrimary)
                                            Text(st != nil ? "\(st!.count) items • \(MediaConstants.formatBytes(st!.totalBytes))" : "Album")
                                                .font(.system(size: 12))
                                                .foregroundColor(GPTheme.textSecondary)
                                        }
                                    }
                                    .tint(GPTheme.accentGreen)
                                    Button {
                                        onRemoveAlbum(album.localIdentifier)
                                    } label: {
                                        Image(systemName: "trash")
                                            .foregroundColor(GPTheme.accentRed)
                                    }
                                }
                                TextField(
                                    "Target Google Photos album (optional)",
                                    text: Binding(
                                        get: { album.album },
                                        set: { onUpdateTargetAlbum(album.localIdentifier, $0) }
                                    )
                                )
                                .font(.system(size: 13))
                                .foregroundColor(GPTheme.textPrimary)
                                .padding(10)
                                .background(GPTheme.bgSurface)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                            .padding(14)
                            .background(GPTheme.bgCard)
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                            .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))
                        }
                    }

                    Text("Device albums")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(GPTheme.textSecondary)
                        .padding(.top, 4)

                    let selectedIds = Set(selectedAlbums.map(\.localIdentifier))
                    ForEach(deviceAlbums) { album in
                        let selected = selectedIds.contains(album.localIdentifier)
                        Button { onToggleAlbum(album) } label: {
                            HStack {
                                Image(systemName: selected ? "checkmark.circle.fill" : "plus.circle")
                                    .foregroundColor(selected ? GPTheme.accentGreen : GPTheme.accentBlue)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(album.displayName)
                                        .font(.system(size: 14.5, weight: .medium))
                                        .foregroundColor(GPTheme.textPrimary)
                                    Text("\(album.count) items")
                                        .font(.system(size: 12))
                                        .foregroundColor(GPTheme.textMuted)
                                }
                                Spacer()
                            }
                            .padding(12)
                            .background(GPTheme.bgCard)
                            .clipShape(RoundedRectangle(cornerRadius: 14))
                            .overlay(RoundedRectangle(cornerRadius: 14).stroke(GPTheme.borderSubtle, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(16)
            }
        }
        .background(GPTheme.bgSurface.ignoresSafeArea())
    }
}
