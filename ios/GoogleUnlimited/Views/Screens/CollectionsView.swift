import SwiftUI

struct CollectionsView: View {
    let selectedAlbums: [SelectedAlbum]
    let albumStats: [String: AlbumStats]
    let screenshotsCount: Int
    let videosCount: Int
    let rawAndGifsCount: Int
    let recentCount: Int
    let onOpenCollection: (CollectionFilter, String) -> Void
    let onManageAlbums: () -> Void
    let onManageAccounts: () -> Void
    let onOpenSettings: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 3) {
                    Text("Collections")
                        .font(.system(size: 22, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                    Text("Browse media across your library and albums")
                        .font(.system(size: 13))
                        .foregroundColor(GPTheme.textMuted)
                }

                // 2-column quick collections
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                    CollectionChipCard(icon: "folder.fill", title: "Albums", subtitle: "\(selectedAlbums.filter(\.enabled).count) enabled", action: onManageAlbums)
                    CollectionChipCard(icon: "camera.viewfinder", title: "Screenshots", subtitle: "\(screenshotsCount) items") {
                        onOpenCollection(.screenshots, "Screenshots")
                    }
                    CollectionChipCard(icon: "play.circle.fill", title: "Videos", subtitle: "\(videosCount) items") {
                        onOpenCollection(.videos, "Videos")
                    }
                    CollectionChipCard(icon: "film.fill", title: "RAW & GIFs", subtitle: "\(rawAndGifsCount) items") {
                        onOpenCollection(.rawAndGifs, "RAW & GIFs")
                    }
                    CollectionChipCard(icon: "clock.fill", title: "Recently added", subtitle: "\(recentCount) items") {
                        onOpenCollection(.recentlyAdded, "Recently added")
                    }
                }

                HStack {
                    Text("On this device")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                    Spacer()
                    Button("Manage", action: onManageAlbums)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(GPTheme.accentBlue)
                }
                .padding(.top, 4)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(selectedAlbums) { album in
                            let st = albumStats[album.localIdentifier]
                            Button {
                                onOpenCollection(.album(id: album.localIdentifier, title: album.displayName), album.displayName)
                            } label: {
                                VStack(alignment: .leading, spacing: 0) {
                                    HStack {
                                        Image(systemName: "folder.fill")
                                            .font(.system(size: 20))
                                            .foregroundColor(GPTheme.accentBlue)
                                        Spacer()
                                        Circle()
                                            .fill(album.enabled ? GPTheme.accentGreen : GPTheme.textMuted)
                                            .frame(width: 8, height: 8)
                                    }
                                    Spacer()
                                    Text(album.displayName)
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(GPTheme.textPrimary)
                                        .lineLimit(1)
                                    Text(st != nil ? "\(st!.count) • \(MediaConstants.formatBytes(st!.totalBytes))" : (album.enabled ? "Selected" : "Paused"))
                                        .font(.system(size: 11.5))
                                        .foregroundColor(GPTheme.textSecondary)
                                        .lineLimit(1)
                                }
                                .padding(14)
                                .frame(width: 150, height: 112)
                                .background(GPTheme.bgCard)
                                .clipShape(RoundedRectangle(cornerRadius: 16))
                                .overlay(RoundedRectangle(cornerRadius: 16).stroke(GPTheme.borderSubtle, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }

                        Button(action: onManageAlbums) {
                            VStack(spacing: 8) {
                                Circle()
                                    .fill(GPTheme.bgNavActive)
                                    .frame(width: 38, height: 38)
                                    .overlay(Image(systemName: "plus").foregroundColor(GPTheme.textNavActive))
                                Text("Add album")
                                    .font(.system(size: 13, weight: .medium))
                                    .foregroundColor(GPTheme.accentBlue)
                            }
                            .frame(width: 136, height: 112)
                            .background(GPTheme.bgCard)
                            .clipShape(RoundedRectangle(cornerRadius: 16))
                            .overlay(RoundedRectangle(cornerRadius: 16).stroke(GPTheme.borderSubtle, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }

                Text("Setup & controls")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(GPTheme.textPrimary)
                    .padding(.top, 6)

                VStack(spacing: 8) {
                    CollectionChipCard(icon: "person.crop.circle.badge.checkmark", title: "Google accounts", subtitle: "In-app login, switch or remove", action: onManageAccounts)
                    CollectionChipCard(icon: "gearshape.fill", title: "Backup settings", subtitle: "Original Quality locked • Wi-Fi, threads, engine", action: onOpenSettings)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .padding(.bottom, 24)
        }
        .background(GPTheme.bgSurface)
    }
}

private struct CollectionChipCard: View {
    let icon: String
    let title: String
    let subtitle: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 19))
                    .foregroundColor(GPTheme.textNavActive)
                    .frame(width: 24)
                VStack(alignment: .leading, spacing: 1) {
                    Text(title)
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(GPTheme.textPrimary)
                        .lineLimit(1)
                    Text(subtitle)
                        .font(.system(size: 11.5))
                        .foregroundColor(GPTheme.textMuted)
                        .lineLimit(1)
                }
                Spacer()
            }
            .padding(14)
            .background(GPTheme.bgCard)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(GPTheme.borderSubtle, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}
