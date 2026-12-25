import PhotosUI
import SwiftUI
import UIKit

struct PhotosView: View {
    var title: String = "Photos"
    let groups: [GalleryGroup]
    let allItems: [GalleryItem]
    let gridColumns: Int
    let activeUpload: ActiveUploadInfo?
    let autoBackupEnabled: Bool
    let statusFilter: MediaStatusFilter
    let sortOrder: MediaSortOrder
    let selectedPaths: Set<String>
    let isScanning: Bool
    let onGridColumnsChange: (Int) -> Void
    let onStatusFilterChange: (MediaStatusFilter) -> Void
    let onSortOrderChange: (MediaSortOrder) -> Void
    let onToggleAutoBackup: (Bool) -> Void
    let onItemClick: (Int) -> Void
    let onToggleSelectItem: (String) -> Void
    let onToggleSelectGroup: ([GalleryItem]) -> Void
    let onSelectAll: ([GalleryItem]) -> Void
    let onSelectNotBackedUp: ([GalleryItem]) -> Void
    let onClearSelection: () -> Void
    let onUploadSelected: (String?) -> Void
    let onSkipSelected: () -> Void
    let onUnskipSelected: () -> Void
    let onPickedItems: ([PhotosPickerItem]) -> Void
    let onSkipCurrentUpload: () -> Void
    let onCancelActiveUpload: () -> Void
    let onShowMessage: (String) -> Void

    @State private var pickerSelection: [PhotosPickerItem] = []
    @State private var showAlbumPrompt = false
    @State private var albumDraft = ""
    @State private var shareSheetURLs: [URL] = []
    @State private var showShareSheet = false

    private var isSelectionMode: Bool { !selectedPaths.isEmpty }
    private var backedUpCount: Int { allItems.filter(\.uploaded).count }
    private var selectedItems: [GalleryItem] { allItems.filter { selectedPaths.contains($0.path) } }
    private var selectedTotalBytes: Int64 { selectedItems.reduce(0) { $0 + $1.fileSize } }
    private var selectionHasSkipped: Bool { selectedItems.contains(where: \.skipped) }
    private var selectionAllSkipped: Bool { !selectedItems.isEmpty && selectedItems.allSatisfy(\.skipped) }

    var body: some View {
        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                if isSelectionMode {
                    selectionTopBar
                } else {
                    normalHeader
                }

                if let activeUpload {
                    ActiveUploadBanner(
                        info: activeUpload,
                        onSkip: onSkipCurrentUpload,
                        onCancel: onCancelActiveUpload
                    )
                    .padding(.horizontal, 12)
                    .padding(.vertical, 4)
                }

                if allItems.isEmpty {
                    emptyState
                } else {
                    gridContent
                }
            }

            if isSelectionMode {
                floatingSelectionBar
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .background(GPTheme.bgSurface)
        .onChange(of: pickerSelection) { newItems in
            guard !newItems.isEmpty else { return }
            onPickedItems(newItems)
            pickerSelection = []
        }
        .alert("Upload \(selectedPaths.count) item(s) to album", isPresented: $showAlbumPrompt) {
            TextField("Album name (optional)", text: $albumDraft)
            Button("Cancel", role: .cancel) {}
            Button("Upload") {
                let trimmed = albumDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                onUploadSelected(trimmed.isEmpty ? nil : trimmed)
            }
        } message: {
            Text("Leave empty to upload without an album.")
        }
        .sheet(isPresented: $showShareSheet) {
            ShareActivityView(items: shareSheetURLs)
        }
    }

    private var selectionTopBar: some View {
        HStack(spacing: 10) {
            Button(action: onClearSelection) {
                Image(systemName: "xmark")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(GPTheme.textNavActive)
            }
            VStack(alignment: .leading, spacing: 1) {
                Text("\(selectedPaths.count) selected")
                    .font(.system(size: 15.5, weight: .semibold))
                    .foregroundColor(.white)
                Text(MediaConstants.formatBytes(selectedTotalBytes))
                    .font(.system(size: 11.5))
                    .foregroundColor(GPTheme.textNavActive)
            }
            Spacer()
            Button("Unbacked") {
                onSelectNotBackedUp(allItems)
            }
            .font(.system(size: 12.5, weight: .medium))
            .foregroundColor(GPTheme.accentAmber)

            Button { onSelectAll(allItems) } label: {
                Image(systemName: "checkmark.square")
                    .font(.system(size: 17))
                    .foregroundColor(GPTheme.textNavActive)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(GPTheme.bgNavActive)
    }

    private var normalHeader: some View {
        VStack(spacing: 8) {
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(GPTheme.textPrimary)
                        .lineLimit(1)
                    Text(isScanning ? "Scanning photo library..." : "\(allItems.count) items • \(backedUpCount) backed up • Long-press to select")
                        .font(.system(size: 11.5))
                        .foregroundColor(GPTheme.textMuted)
                        .lineLimit(1)
                }
                Spacer(minLength: 8)
                HStack(spacing: 4) {
                    Text("\(gridColumns)×")
                        .font(.system(size: 11))
                        .foregroundColor(GPTheme.textSecondary)
                    Slider(
                        value: Binding(
                            get: { Double(gridColumns) },
                            set: { onGridColumnsChange(Int($0.rounded())) }
                        ),
                        in: 2...6,
                        step: 1
                    )
                    .tint(GPTheme.accentBlue)
                    .frame(width: 68)
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .background(GPTheme.bgCard)
                .clipShape(Capsule())
                .overlay(Capsule().stroke(GPTheme.borderSubtle, lineWidth: 1))
            }

            // Auto-backup mode pill + Native PhotosPicker "Pick & upload"
            HStack(spacing: 8) {
                Button { onToggleAutoBackup(!autoBackupEnabled) } label: {
                    HStack(spacing: 6) {
                        Image(systemName: autoBackupEnabled ? "checkmark.icloud.fill" : "icloud.slash")
                            .font(.system(size: 13))
                        Text(autoBackupEnabled ? "Auto-backup ON" : "Auto-backup OFF • Manual")
                            .font(.system(size: 12, weight: .medium))
                            .lineLimit(1)
                    }
                    .foregroundColor(autoBackupEnabled ? GPTheme.accentGreen : GPTheme.textSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(autoBackupEnabled ? GPTheme.accentGreenBg : GPTheme.bgCard)
                    .clipShape(Capsule())
                    .overlay(Capsule().stroke(autoBackupEnabled ? GPTheme.accentGreen.opacity(0.45) : GPTheme.borderSubtle, lineWidth: 1))
                }
                .buttonStyle(.plain)

                PhotosPicker(
                    selection: $pickerSelection,
                    maxSelectionCount: 200,
                    matching: .any(of: [.images, .videos])
                ) {
                    HStack(spacing: 5) {
                        Image(systemName: "photo.badge.plus")
                            .font(.system(size: 13))
                        Text("Pick & upload")
                            .font(.system(size: 12, weight: .semibold))
                    }
                    .foregroundColor(GPTheme.textNavActive)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(GPTheme.bgNavActive)
                    .clipShape(Capsule())
                }
            }

            // Status filter chips + Sort menu
            HStack(spacing: 6) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(MediaStatusFilter.allCases) { filter in
                            let active = filter == statusFilter
                            Button { onStatusFilterChange(filter) } label: {
                                Text(filter.label)
                                    .font(.system(size: 11.5, weight: active ? .semibold : .regular))
                                    .foregroundColor(active ? GPTheme.textNavActive : GPTheme.textSecondary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(active ? GPTheme.bgNavActive : GPTheme.bgCard)
                                    .clipShape(Capsule())
                                    .overlay(Capsule().stroke(active ? GPTheme.accentBlue.opacity(0.6) : GPTheme.borderSubtle, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                Menu {
                    ForEach(MediaSortOrder.allCases) { order in
                        Button {
                            onSortOrderChange(order)
                        } label: {
                            HStack {
                                Text(order.label)
                                if order == sortOrder { Image(systemName: "checkmark") }
                            }
                        }
                    }
                } label: {
                    Image(systemName: "arrow.up.arrow.down")
                        .font(.system(size: 15))
                        .foregroundColor(GPTheme.textSecondary)
                        .frame(width: 32, height: 32)
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    private var emptyState: some View {
        VStack(spacing: 14) {
            Spacer()
            Circle()
                .fill(GPTheme.bgNavActive)
                .frame(width: 72, height: 72)
                .overlay(
                    Image(systemName: "photo.on.rectangle")
                        .font(.system(size: 30))
                        .foregroundColor(GPTheme.textNavActive)
                )
            Text(emptyHeading)
                .font(.system(size: 18, weight: .semibold))
                .foregroundColor(GPTheme.textPrimary)
            Text("Tap \"Pick & upload\" to choose specific photos or videos from your iPhone in Original Quality.")
                .font(.system(size: 13.5))
                .foregroundColor(GPTheme.textSecondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 28)

            PhotosPicker(
                selection: $pickerSelection,
                maxSelectionCount: 200,
                matching: .any(of: [.images, .videos])
            ) {
                Label("Pick photos & videos", systemImage: "photo.badge.plus")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(.white)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 12)
                    .background(GPTheme.accentBlueSolid)
                    .clipShape(Capsule())
            }

            if statusFilter != .all {
                Button("Show all items") {
                    onStatusFilterChange(.all)
                }
                .font(.system(size: 13.5))
                .foregroundColor(GPTheme.accentBlue)
                .padding(.top, 4)
            }
            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var emptyHeading: String {
        switch statusFilter {
        case .notBackedUp: return "Everything is backed up!"
        case .skipped: return "No skipped items"
        default: return "No media found"
        }
    }

    private var gridContent: some View {
        let indexByPath = Dictionary(uniqueKeysWithValues: allItems.enumerated().map { ($1.path, $0) })
        let cols = Array(repeating: GridItem(.flexible(), spacing: 3), count: max(2, gridColumns))

        return ScrollView {
            LazyVStack(alignment: .leading, spacing: 2) {
                ForEach(groups) { group in
                    let groupAllSelected = !group.items.isEmpty && group.items.allSatisfy { selectedPaths.contains($0.path) }
                    HStack {
                        HStack(spacing: 8) {
                            if isSelectionMode {
                                Image(systemName: groupAllSelected ? "checkmark.circle.fill" : "circle")
                                    .foregroundColor(groupAllSelected ? GPTheme.accentBlue : GPTheme.textMuted)
                            }
                            Text(group.heading)
                                .font(.system(size: 14.5, weight: .medium))
                                .foregroundColor(GPTheme.textPrimary)
                        }
                        Spacer()
                        Text("\(group.items.count)")
                            .font(.system(size: 12))
                            .foregroundColor(GPTheme.textMuted)
                    }
                    .padding(.horizontal, 12)
                    .padding(.top, 14)
                    .padding(.bottom, 6)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        if isSelectionMode { onToggleSelectGroup(group.items) }
                    }

                    LazyVGrid(columns: cols, spacing: 3) {
                        ForEach(group.items) { item in
                            let selected = selectedPaths.contains(item.path)
                            let globalIdx = indexByPath[item.path] ?? 0
                            MediaGridTile(
                                item: item,
                                isSelectionMode: isSelectionMode,
                                isSelected: selected
                            )
                            .onTapGesture {
                                if isSelectionMode {
                                    onToggleSelectItem(item.path)
                                } else {
                                    onItemClick(globalIdx)
                                }
                            }
                            .onLongPressGesture {
                                let gen = UIImpactFeedbackGenerator(style: .medium)
                                gen.impactOccurred()
                                onToggleSelectItem(item.path)
                            }
                        }
                    }
                    .padding(.horizontal, 2)
                }
            }
            .padding(.bottom, isSelectionMode ? 96 : 24)
        }
    }

    private var floatingSelectionBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) {
                SelectionActionPill(icon: "icloud.and.arrow.up.fill", label: "Upload (\(selectedPaths.count))", tint: .white, highlight: true) {
                    onUploadSelected(nil)
                }
                SelectionActionPill(icon: "folder.badge.plus", label: "Album", tint: GPTheme.textPrimary, highlight: false) {
                    albumDraft = ""
                    showAlbumPrompt = true
                }
                if !selectionAllSkipped {
                    SelectionActionPill(icon: "nosign", label: "Skip", tint: GPTheme.accentAmber, highlight: false) {
                        onSkipSelected()
                    }
                }
                if selectionHasSkipped {
                    SelectionActionPill(icon: "arrow.uturn.backward.circle", label: "Unskip", tint: GPTheme.accentGreen, highlight: false) {
                        onUnskipSelected()
                    }
                }
                SelectionActionPill(icon: "square.and.arrow.up", label: "Share", tint: GPTheme.textPrimary, highlight: false) {
                    prepareShare()
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
        }
        .background(GPTheme.bgChrome)
        .clipShape(Capsule())
        .overlay(Capsule().stroke(GPTheme.borderSubtle, lineWidth: 1))
        .shadow(color: .black.opacity(0.45), radius: 10, y: 4)
        .padding(.horizontal, 14)
        .padding(.bottom, 12)
    }

    private func prepareShare() {
        let targets = selectedItems
        guard !targets.isEmpty else { return }
        Task {
            var urls: [URL] = []
            for item in targets.prefix(20) {
                let local = LocalMediaItem(
                    path: item.path, fileName: item.fileName, fileSize: item.fileSize,
                    modifiedAt: item.dateTime, albumId: item.albumId, albumName: item.albumName,
                    isVideo: item.isVideo, durationSecs: item.durationSecs,
                    pixelWidth: 0, pixelHeight: 0, isScreenshot: item.isScreenshot
                )
                if let res = await PhotoLibraryScanner.shared.materializeToTempFile(item: local) {
                    urls.append(res.url)
                }
            }
            if urls.isEmpty {
                onShowMessage("Could not prepare selected items to share")
            } else {
                shareSheetURLs = urls
                showShareSheet = true
            }
        }
    }
}

private struct SelectionActionPill: View {
    let icon: String
    let label: String
    let tint: Color
    let highlight: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 13.5, weight: .semibold))
                Text(label)
                    .font(.system(size: 12.5, weight: .semibold))
                    .lineLimit(1)
            }
            .foregroundColor(tint)
            .padding(.horizontal, highlight ? 14 : 11)
            .padding(.vertical, 9)
            .background(highlight ? GPTheme.accentBlueSolid : Color.clear)
            .clipShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

private struct MediaGridTile: View {
    let item: GalleryItem
    let isSelectionMode: Bool
    let isSelected: Bool

    @State private var thumbnail: UIImage? = nil

    var body: some View {
        ZStack {
            Rectangle()
                .fill(isSelected ? GPTheme.bgNavActive : GPTheme.bgCard)
            if let thumbnail {
                Image(uiImage: thumbnail)
                    .resizable()
                    .scaledToFill()
                    .scaleEffect(isSelected ? 0.86 : 1.0)
                    .clipShape(RoundedRectangle(cornerRadius: isSelected ? 10 : 4))
                    .overlay(
                        RoundedRectangle(cornerRadius: isSelected ? 10 : 4)
                            .stroke(isSelected ? GPTheme.accentBlue : Color.clear, lineWidth: 2)
                    )
            } else {
                Image(systemName: item.isVideo ? "video.fill" : "photo")
                    .foregroundColor(GPTheme.textMuted)
            }

            // Top-left selection check or RAW/GIF badge
            VStack {
                HStack {
                    if isSelectionMode {
                        Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                            .font(.system(size: 19))
                            .foregroundColor(isSelected ? GPTheme.accentBlue : .white)
                            .background(Circle().fill(Color.black.opacity(0.45)))
                            .padding(5)
                    } else if MediaConstants.isRaw(item.fileName) {
                        badge(MediaConstants.extensionOf(item.fileName).uppercased())
                    } else if MediaConstants.isGif(item.fileName) {
                        badge("GIF")
                    }
                    Spacer()
                    if item.isVideo {
                        HStack(spacing: 2) {
                            let dur = MediaConstants.formatDuration(item.durationSecs)
                            if !dur.isEmpty {
                                Text(dur)
                                    .font(.system(size: 9.5, weight: .medium))
                                    .foregroundColor(.white)
                            }
                            Image(systemName: "play.fill")
                                .font(.system(size: 8.5))
                                .foregroundColor(.white)
                        }
                        .padding(.horizontal, 5)
                        .padding(.vertical, 2)
                        .background(Color(hex: 0x131314, opacity: 0.75))
                        .clipShape(Capsule())
                        .padding(5)
                    }
                }
                Spacer()
                HStack {
                    if item.skipped {
                        Text("SKIPPED")
                            .font(.system(size: 8.5, weight: .bold))
                            .foregroundColor(GPTheme.accentAmber)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 2)
                            .background(GPTheme.accentAmberBg)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                            .padding(5)
                    }
                    Spacer()
                    BackupIndicatorDot(uploaded: item.uploaded)
                        .padding(5)
                }
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: isSelected ? 12 : 4))
        .task(id: item.path) {
            if thumbnail == nil {
                PhotoLibraryScanner.shared.loadThumbnail(identifier: item.path, targetSize: CGSize(width: 280, height: 280)) { img in
                    if let img {
                        self.thumbnail = img
                    }
                }
            }
        }
    }

    private func badge(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 9, weight: .semibold))
            .foregroundColor(GPTheme.textPrimary)
            .padding(.horizontal, 5)
            .padding(.vertical, 2)
            .background(Color(hex: 0x131314, opacity: 0.75))
            .clipShape(RoundedRectangle(cornerRadius: 6))
            .padding(5)
    }
}

struct ShareActivityView: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
