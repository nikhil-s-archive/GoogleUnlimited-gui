import SwiftUI
import UIKit

struct LightboxView: View {
    let items: [GalleryItem]
    let initialIndex: Int
    let skippedPaths: Set<String>
    let onBack: () -> Void
    let onUploadItem: (GalleryItem, String?) -> Void
    let onToggleSkipItem: (String) -> Void
    let onShowMessage: (String) -> Void

    @State private var currentIndex: Int
    @State private var showInfo = false
    @State private var shareURLs: [URL] = []
    @State private var showShare = false

    init(
        items: [GalleryItem],
        initialIndex: Int,
        skippedPaths: Set<String>,
        onBack: @escaping () -> Void,
        onUploadItem: @escaping (GalleryItem, String?) -> Void,
        onToggleSkipItem: @escaping (String) -> Void,
        onShowMessage: @escaping (String) -> Void
    ) {
        self.items = items
        self.initialIndex = initialIndex
        self.skippedPaths = skippedPaths
        self.onBack = onBack
        self.onUploadItem = onUploadItem
        self.onToggleSkipItem = onToggleSkipItem
        self.onShowMessage = onShowMessage
        self._currentIndex = State(initialValue: max(0, min(initialIndex, max(0, items.count - 1))))
    }

    var body: some View {
        if items.isEmpty {
            Color.black.onAppear(perform: onBack)
        } else {
            let currentItem = items[currentIndex]
            let isSkipped = skippedPaths.contains(currentItem.path) || currentItem.skipped

            ZStack {
                Color.black.ignoresSafeArea()

                TabView(selection: $currentIndex) {
                    ForEach(Array(items.enumerated()), id: \.element.path) { idx, item in
                        LightboxPage(item: item)
                            .tag(idx)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))

                VStack {
                    // Top bar
                    HStack(spacing: 12) {
                        Button(action: onBack) {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 19, weight: .semibold))
                                .foregroundColor(.white)
                        }
                        VStack(alignment: .leading, spacing: 1) {
                            Text(currentItem.fileName)
                                .font(.system(size: 14.5, weight: .medium))
                                .foregroundColor(.white)
                                .lineLimit(1)
                            Text("\(currentIndex + 1) / \(items.count)")
                                .font(.system(size: 11.5))
                                .foregroundColor(GPTheme.textSecondary)
                        }
                        Spacer()
                        Button { showInfo = true } label: {
                            Image(systemName: "info.circle")
                                .font(.system(size: 19))
                                .foregroundColor(.white)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Color.black.opacity(0.55))

                    Spacer()

                    // Bottom bar
                    HStack {
                        lightboxAction("square.and.arrow.up", "Share") {
                            shareItem(currentItem)
                        }
                        Spacer()
                        if currentItem.uploaded {
                            lightboxAction("arrow.up.right.square", "Photos") {
                                let urlStr = currentItem.mediaKey.isEmpty
                                    ? "https://photos.google.com/"
                                    : "https://photos.google.com/photo/\(currentItem.mediaKey)"
                                if let url = URL(string: urlStr) {
                                    UIApplication.shared.open(url)
                                }
                            }
                        } else {
                            lightboxAction("icloud.and.arrow.up", "Upload") {
                                onUploadItem(currentItem, nil)
                            }
                        }
                        Spacer()
                        lightboxAction(isSkipped ? "arrow.uturn.backward.circle" : "nosign", isSkipped ? "Unskip" : "Skip") {
                            onToggleSkipItem(currentItem.path)
                        }
                        Spacer()
                        lightboxAction("info.circle", "Info") {
                            showInfo = true
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.vertical, 14)
                    .background(Color.black.opacity(0.65))
                }
            }
            .sheet(isPresented: $showInfo) {
                infoSheet(item: currentItem, isSkipped: isSkipped)
                    .presentationDetents([.medium, .large])
                    .presentationDragIndicator(.visible)
            }
            .sheet(isPresented: $showShare) {
                ShareActivityView(items: shareURLs)
            }
        }
    }

    private func lightboxAction(_ icon: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.system(size: 19))
                    .foregroundColor(.white)
                Text(label)
                    .font(.system(size: 11.5))
                    .foregroundColor(.white)
            }
        }
        .buttonStyle(.plain)
    }

    private func infoSheet(item: GalleryItem, isSkipped: Bool) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text("Details")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundColor(GPTheme.textPrimary)

                if item.uploaded {
                    StatusBadge(text: "Original Quality • Backed Up", background: GPTheme.accentGreenBg, foreground: GPTheme.accentGreen)
                } else if isSkipped {
                    StatusBadge(text: "Skipped from Auto-Backup", background: GPTheme.accentAmberBg, foreground: GPTheme.accentAmber)
                } else {
                    StatusBadge(text: "Not Backed Up Yet", background: GPTheme.accentAmberBg, foreground: GPTheme.accentAmber)
                }

                infoRow("File name", item.fileName)
                infoRow(item.uploaded ? "Backed up" : "Modified", item.dateTime)
                infoRow("Size", MediaConstants.formatBytes(item.fileSize))
                if item.isVideo && item.durationSecs > 0 {
                    infoRow("Duration", MediaConstants.formatDuration(item.durationSecs))
                }
                infoRow("Location", item.path)
                if !item.mediaKey.isEmpty {
                    infoRow("Media key", item.mediaKey)
                    Button {
                        UIPasteboard.general.string = item.mediaKey
                        onShowMessage("Copied media key")
                    } label: {
                        Text("Copy media key")
                            .foregroundColor(GPTheme.accentBlue)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .overlay(Capsule().stroke(GPTheme.borderOutline, lineWidth: 1))
                    }
                }
                if !item.contentHash.isEmpty {
                    infoRow("SHA-256", "\(item.contentHash.prefix(20))...")
                }

                if !item.uploaded {
                    Button {
                        showInfo = false
                        onUploadItem(item, nil)
                    } label: {
                        Text("Upload this item now (Original Quality)")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                            .background(GPTheme.accentBlueSolid)
                            .clipShape(Capsule())
                    }
                }

                Button {
                    onToggleSkipItem(item.path)
                } label: {
                    Text(isSkipped ? "Unskip (include in auto-backup)" : "Skip from auto-backup")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(isSkipped ? GPTheme.accentGreen : GPTheme.accentAmber)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .overlay(Capsule().stroke(isSkipped ? GPTheme.accentGreen : GPTheme.accentAmber, lineWidth: 1))
                }
            }
            .padding(20)
        }
        .background(GPTheme.bgSurface.ignoresSafeArea())
    }

    private func infoRow(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.system(size: 11.5))
                .foregroundColor(GPTheme.textMuted)
            Text(value)
                .font(.system(size: 13.5))
                .foregroundColor(GPTheme.textPrimary)
        }
    }

    private func shareItem(_ item: GalleryItem) {
        Task {
            let local = LocalMediaItem(
                path: item.path, fileName: item.fileName, fileSize: item.fileSize,
                modifiedAt: item.dateTime, albumId: item.albumId, albumName: item.albumName,
                isVideo: item.isVideo, durationSecs: item.durationSecs,
                pixelWidth: 0, pixelHeight: 0, isScreenshot: item.isScreenshot
            )
            if let res = await PhotoLibraryScanner.shared.materializeToTempFile(item: local) {
                shareURLs = [res.url]
                showShare = true
            } else {
                onShowMessage("Could not share this file")
            }
        }
    }
}

private struct LightboxPage: View {
    let item: GalleryItem
    @State private var image: UIImage? = nil
    @State private var scale: CGFloat = 1.0

    var body: some View {
        ZStack {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .scaleEffect(scale)
                    .gesture(
                        MagnificationGesture()
                            .onChanged { scale = min(4.0, max(1.0, $0)) }
                            .onEnded { if $0 < 1.05 { withAnimation { scale = 1.0 } } }
                    )
            } else {
                ProgressView().tint(GPTheme.accentBlue)
            }
            if item.isVideo {
                Image(systemName: "play.circle.fill")
                    .font(.system(size: 56))
                    .foregroundColor(.white.opacity(0.85))
            }
        }
        .task(id: item.path) {
            PhotoLibraryScanner.shared.loadFullImage(identifier: item.path) { img in
                if let img { self.image = img }
            }
        }
    }
}
