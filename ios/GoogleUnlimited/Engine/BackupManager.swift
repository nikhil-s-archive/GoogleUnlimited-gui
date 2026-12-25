import BackgroundTasks
import Foundation
import Network
import Photos
import PhotosUI
import SwiftUI
import UIKit

private final class CancelFlags: @unchecked Sendable {
    private let lock = NSLock()
    private var _stop = false
    private var _skip = false

    var stopRequested: Bool {
        get { lock.lock(); defer { lock.unlock() }; return _stop }
        set { lock.lock(); defer { lock.unlock() }; _stop = newValue }
    }

    var skipRequested: Bool {
        get { lock.lock(); defer { lock.unlock() }; return _skip }
        set { lock.lock(); defer { lock.unlock() }; _skip = newValue }
    }

    var anyRequested: Bool {
        lock.lock(); defer { lock.unlock() }; return _stop || _skip
    }
}

@MainActor
final class BackupManager: NSObject, ObservableObject, PHPhotoLibraryChangeObserver {
    static let refreshTaskId = "com.googleunlimited.app.backup.refresh"
    static let processingTaskId = "com.googleunlimited.app.backup.processing"

    @Published var settings: AppSettings
    @Published var accounts: [AccountInfo] = []
    @Published var stats: DbStats = DbStats()
    @Published var uploads: [UploadRecord] = []
    @Published var skippedPaths: Set<String> = []
    @Published var localFiles: [LocalMediaItem] = []
    @Published var retries: [RetryRecord] = []
    @Published var logs: [LogRecord] = []
    @Published var logFilter: LogFilter = .all
    @Published var searchQuery: String = ""
    @Published var activeFilter: CollectionFilter = .all
    @Published var statusFilter: MediaStatusFilter = .all
    @Published var sortOrder: MediaSortOrder = .newest
    @Published var selectedPaths: Set<String> = []
    @Published var gridColumns: Int = 3
    @Published var galleryItems: [GalleryItem] = []
    @Published var galleryGroups: [GalleryGroup] = []
    @Published var albumStats: [String: AlbumStats] = [:]
    @Published var deviceAlbums: [DeviceAlbum] = []
    @Published var isScanningLocal: Bool = false
    @Published var isBackupRunning: Bool = false
    @Published var backupStatusText: String = "Ready"
    @Published var activeUpload: ActiveUploadInfo? = nil
    @Published var queueCount: Int = 0
    @Published var sessionCounts: SessionCounts = SessionCounts()
    @Published var engineAvailable: Bool
    @Published var engineSummary: String
    @Published var accountMessage: (Bool, String)? = nil
    @Published var toastMessage: ToastMessage? = nil
    @Published var hasMediaPermission: Bool = false

    private let db = GPhotosDatabase.shared
    private let settingsRepo = SettingsRepository.shared
    private let credStore = CredentialStore.shared
    private let scanner = PhotoLibraryScanner.shared
    private let engine = GotohpEngine.shared

    private let cancelFlags = CancelFlags()
    private var currentTask: Task<Void, Never>? = nil
    private var pathMonitor: NWPathMonitor? = nil
    private var isOnWiFi: Bool = true

    var activeAccount: AccountInfo? {
        accounts.first(where: { $0.active }) ?? accounts.first
    }

    var isSelectionMode: Bool {
        !selectedPaths.isEmpty
    }

    override init() {
        self.settings = SettingsRepository.shared.load()
        self.engineAvailable = GotohpEngine.shared.isAvailable
        self.engineSummary = GotohpEngine.shared.engineSummary
        super.init()

        UIDevice.current.isBatteryMonitoringEnabled = true
        startNetworkMonitor()
        hasMediaPermission = scanner.hasAccess()
        if hasMediaPermission {
            PHPhotoLibrary.shared().register(self)
        }
        refreshAll()
    }

    deinit {
        pathMonitor?.cancel()
        PHPhotoLibrary.shared().unregisterChangeObserver(self)
    }

    private func startNetworkMonitor() {
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] path in
            let wifi = path.usesInterfaceType(.wifi) || path.usesInterfaceType(.wiredEthernet)
            Task { @MainActor in
                self?.isOnWiFi = wifi
            }
        }
        monitor.start(queue: DispatchQueue(label: "com.googleunlimited.app.network"))
        self.pathMonitor = monitor
    }

    nonisolated func photoLibraryDidChange(_ changeInstance: PHChange) {
        Task { @MainActor in
            self.scanLocalMedia()
            if self.settings.autoStartWatch && self.settings.setupCompleted && !self.isBackupRunning {
                self.startBackupNow(force: false, fromAutoTrigger: true)
            }
        }
    }

    func requestMediaPermission() async {
        let granted = await scanner.requestAccess()
        hasMediaPermission = granted
        if granted {
            PHPhotoLibrary.shared().register(self)
            scanLocalMedia()
            discoverAlbums()
            scheduleBackgroundTasks()
        }
    }

    func refreshAll() {
        refreshDbData()
        refreshAccounts()
        scanLocalMedia()
        if hasMediaPermission {
            discoverAlbums()
        }
    }

    func refreshDbData() {
        let filter = logFilter.dbParam
        Task.detached(priority: .utility) { [db] in
            let stats = db.stats()
            let uploads = db.allUploads()
            let skipped = db.allSkipped()
            let retries = db.listPendingRetries()
            let logs = db.recentLogs(limit: 200, levelFilter: filter)
            await MainActor.run {
                self.stats = stats
                self.uploads = uploads
                self.skippedPaths = skipped
                self.retries = retries
                self.logs = logs
                self.rebuildGallery()
            }
        }
    }

    func refreshAccounts() {
        Task {
            let list = await engine.listAccounts()
            self.accounts = list
            self.engineAvailable = engine.isAvailable
            self.engineSummary = engine.engineSummary
        }
    }

    func scanLocalMedia() {
        guard hasAccessOrNotice(), !isScanningLocal else { return }
        let currentSettings = settings
        let browseAll = currentSettings.backupAllMedia || currentSettings.selectedAlbums.isEmpty
        isScanningLocal = true

        Task.detached(priority: .utility) { [scanner] in
            let items: [LocalMediaItem]
            if browseAll {
                items = scanner.scanAllDeviceMedia(
                    minFileSizeBytes: currentSettings.minFileSizeBytes,
                    excludePattern: currentSettings.excludePattern
                )
            } else {
                items = scanner.scanSelectedAlbums(
                    currentSettings.selectedAlbums,
                    minFileSizeBytes: currentSettings.minFileSizeBytes,
                    excludePattern: currentSettings.excludePattern
                )
            }
            var statsMap: [String: AlbumStats] = [:]
            for item in items where !item.albumId.isEmpty {
                var st = statsMap[item.albumId] ?? AlbumStats()
                st.count += 1
                st.totalBytes += item.fileSize
                statsMap[item.albumId] = st
            }
            await MainActor.run {
                self.isScanningLocal = false
                self.localFiles = items
                self.albumStats = statsMap
                self.rebuildGallery()
            }
        }
    }

    private func hasAccessOrNotice() -> Bool {
        let access = scanner.hasAccess()
        if access != hasMediaPermission {
            hasMediaPermission = access
        }
        return access
    }

    func discoverAlbums() {
        Task.detached(priority: .utility) { [scanner] in
            let albums = scanner.discoverAlbums()
            await MainActor.run {
                self.deviceAlbums = albums
            }
        }
    }

    private func rebuildGallery() {
        let items = GalleryBuilder.buildItems(
            uploads: uploads,
            localFiles: localFiles,
            filter: activeFilter,
            query: searchQuery,
            statusFilter: statusFilter,
            sortOrder: sortOrder,
            skippedPaths: skippedPaths
        )
        galleryItems = items
        galleryGroups = GalleryBuilder.groupByDate(items: items, sortOrder: sortOrder)
    }

    func itemsForFilter(_ filter: CollectionFilter, query: String = "") -> [GalleryItem] {
        GalleryBuilder.buildItems(
            uploads: uploads,
            localFiles: localFiles,
            filter: filter,
            query: query,
            statusFilter: statusFilter,
            sortOrder: sortOrder,
            skippedPaths: skippedPaths
        )
    }

    func groupsForFilter(_ filter: CollectionFilter, query: String = "") -> [GalleryGroup] {
        GalleryBuilder.groupByDate(items: itemsForFilter(filter, query: query), sortOrder: sortOrder)
    }

    func setSearchQuery(_ q: String) {
        searchQuery = q
        rebuildGallery()
    }

    func setActiveFilter(_ filter: CollectionFilter) {
        activeFilter = filter
        rebuildGallery()
    }

    func setStatusFilter(_ filter: MediaStatusFilter) {
        statusFilter = filter
        rebuildGallery()
    }

    func setSortOrder(_ order: MediaSortOrder) {
        sortOrder = order
        rebuildGallery()
    }

    func setLogFilter(_ filter: LogFilter) {
        logFilter = filter
        refreshDbData()
    }

    func setGridColumns(_ cols: Int) {
        gridColumns = min(6, max(2, cols))
    }

    // MARK: - Selection & Skip

    func toggleItemSelection(_ path: String) {
        if selectedPaths.contains(path) {
            selectedPaths.remove(path)
        } else {
            selectedPaths.insert(path)
        }
    }

    func toggleGroupSelection(_ items: [GalleryItem]) {
        let paths = Set(items.map(\.path))
        if !paths.isEmpty && paths.isSubset(of: selectedPaths) {
            selectedPaths.subtract(paths)
        } else {
            selectedPaths.formUnion(paths)
        }
    }

    func selectAllItems(_ items: [GalleryItem]) {
        selectedPaths = Set(items.map(\.path))
    }

    func selectNotBackedUp(_ items: [GalleryItem]) {
        let unbacked = Set(items.filter { !$0.uploaded && !$0.skipped }.map(\.path))
        if unbacked.isEmpty {
            showToast("All items here are already backed up or skipped!")
            return
        }
        selectedPaths = unbacked
    }

    func clearSelection() {
        selectedPaths.removeAll()
    }

    func skipSelectedItems() {
        let paths = Array(selectedPaths)
        guard !paths.isEmpty else { return }
        selectedPaths.removeAll()
        for p in paths {
            db.markSkipped(path: p)
        }
        refreshDbData()
        showToast("Skipped \(paths.count) item(s) from auto-backup")
    }

    func unskipSelectedItems() {
        let paths = Array(selectedPaths)
        guard !paths.isEmpty else { return }
        selectedPaths.removeAll()
        for p in paths {
            db.unmarkSkipped(path: p)
        }
        refreshDbData()
        showToast("Restored \(paths.count) item(s) to auto-backup")
    }

    func toggleSkipItem(_ path: String) {
        let currentlySkipped = skippedPaths.contains(path)
        if currentlySkipped {
            db.unmarkSkipped(path: path)
            showToast("Included in auto-backup")
        } else {
            db.markSkipped(path: path)
            showToast("Skipped from auto-backup")
        }
        refreshDbData()
    }

    func skipCurrentUpload() {
        cancelFlags.skipRequested = true
        showToast("Skipping current upload...")
    }

    // MARK: - Settings & Albums

    func updateSettings(_ newSettings: AppSettings) {
        settingsRepo.save(newSettings)
        settings = newSettings
        scheduleBackgroundTasks()
        scanLocalMedia()
    }

    func setAutoBackupEnabled(_ enabled: Bool) {
        var copy = settings
        copy.autoStartWatch = enabled
        updateSettings(copy)
        showToast(enabled ? "Auto-backup turned ON" : "Auto-backup turned OFF (manual upload mode)")
    }

    func toggleAlbum(_ album: DeviceAlbum) {
        if settings.selectedAlbums.contains(where: { $0.localIdentifier == album.localIdentifier }) {
            removeAlbum(album.localIdentifier)
        } else {
            let entry = SelectedAlbum(localIdentifier: album.localIdentifier, displayName: album.displayName, enabled: true)
            if let updated = settingsRepo.addAlbum(settings, album: entry) {
                settings = updated
                showToast("Added \(album.displayName)")
                scanLocalMedia()
            }
        }
    }

    func toggleAlbumEnabled(_ id: String) {
        var copy = settings
        copy.selectedAlbums = copy.selectedAlbums.map { alb in
            var c = alb
            if c.localIdentifier == id { c.enabled.toggle() }
            return c
        }
        updateSettings(copy)
    }

    func updateAlbumTargetName(_ id: String, albumName: String) {
        var copy = settings
        copy.selectedAlbums = copy.selectedAlbums.map { alb in
            var c = alb
            if c.localIdentifier == id { c.album = albumName }
            return c
        }
        updateSettings(copy)
    }

    func removeAlbum(_ id: String) {
        settings = settingsRepo.removeAlbum(settings, localIdentifier: id)
        showToast("Removed album")
        scanLocalMedia()
    }

    func completeSetup() {
        var copy = settings
        copy.setupCompleted = true
        updateSettings(copy)
        if copy.autoStartWatch && copy.hasBackupSource() {
            startBackupNow(force: false)
        }
    }

    // MARK: - Accounts

    func connectWithOAuthToken(_ token: String, emailHint: String = "", onSuccess: @escaping () -> Void = {}) {
        let clean = token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else {
            accountMessage = (false, "OAuth token cannot be empty")
            showToast("OAuth token cannot be empty", isError: true)
            return
        }

        // Fast path: save locally into iOS Keychain immediately (<10ms)
        let tempEmail = emailHint.trimmingCharacters(in: .whitespacesAndNewlines)
        let localAcc = engine.saveAccountLocally(oauthToken: clean, fallbackEmail: tempEmail)
        accounts = credStore.listAccounts()
        var copy = settings
        copy.activeAccount = localAcc.email
        settingsRepo.save(copy)
        settings = copy
        accountMessage = (true, "Signed in! Syncing account in background...")
        showToast("Signed in!")
        onSuccess()

        Task {
            let result = await engine.registerTokenWithEngine(oauthToken: clean, fallbackEmail: tempEmail)
            let refreshed = credStore.listAccounts()
            self.accounts = refreshed
            if let finalActive = refreshed.first(where: { $0.active })?.email, !finalActive.isEmpty, finalActive != self.settings.activeAccount {
                var s = self.settings
                s.activeAccount = finalActive
                self.settingsRepo.save(s)
                self.settings = s
            }
            switch result {
            case .success(let msg):
                self.accountMessage = (true, msg)
            case .failure(let err):
                self.accountMessage = (false, err.localizedDescription)
            }
        }
    }

    func setActiveAccount(_ email: String) {
        Task {
            let res = await engine.setActiveAccount(email)
            switch res {
            case .success:
                var copy = settings
                copy.activeAccount = email
                settingsRepo.save(copy)
                settings = copy
                refreshAccounts()
                showToast("Active: \(email)")
            case .failure(let err):
                showToast(err.localizedDescription, isError: true)
            }
        }
    }

    func removeAccount(_ email: String) {
        Task {
            await engine.removeAccount(email)
            refreshAccounts()
            showToast("Removed \(email)")
        }
    }

    // MARK: - Uploads

    func toggleBackup() {
        if isBackupRunning {
            stopBackup()
        } else {
            startBackupNow(force: false)
        }
    }

    func stopBackup() {
        cancelFlags.stopRequested = true
        currentTask?.cancel()
        currentTask = nil
        isBackupRunning = false
        activeUpload = nil
        queueCount = 0
        backupStatusText = "Stopped"
        showToast("Backup stopped")
    }

    func startBackupNow(force: Bool = false, retriesOnly: Bool = false, fromAutoTrigger: Bool = false) {
        guard !isBackupRunning else { return }
        if !settings.hasBackupSource() {
            if !fromAutoTrigger {
                showToast("Enable All Media or select at least one album first", isError: true)
            }
            return
        }
        if fromAutoTrigger && settings.wifiOnly && !isOnWiFi {
            return
        }
        if fromAutoTrigger && settings.chargingOnly {
            let state = UIDevice.current.batteryState
            if state != .charging && state != .full { return }
        }

        let currentSettings = settings
        let retrySet: Set<String> = retriesOnly
            ? Set(db.listPendingRetries().filter { $0.attempts < 3 }.map(\.path))
            : []

        currentTask = Task {
            let scanned = currentSettings.backupAllMedia
                ? scanner.scanAllDeviceMedia(minFileSizeBytes: currentSettings.minFileSizeBytes, excludePattern: currentSettings.excludePattern)
                : scanner.scanSelectedAlbums(currentSettings.selectedAlbums, minFileSizeBytes: currentSettings.minFileSizeBytes, excludePattern: currentSettings.excludePattern)
            let queue = retriesOnly ? scanned.filter { retrySet.contains($0.path) } : scanned
            await runUploadBatch(
                items: queue,
                selectedOnly: false,
                albumOverride: nil,
                force: force,
                label: fromAutoTrigger ? "auto-detected new media" : (currentSettings.backupAllMedia ? "all photos & videos" : "selected albums")
            )
        }
        if !fromAutoTrigger {
            showToast(retriesOnly ? "Retrying pending uploads (Original Quality)" : (force ? "Force re-scan queued (Original Quality)" : "Backup started (Original Quality)"))
        }
    }

    func uploadSelectedItems(sourceItems: [GalleryItem], albumOverride: String? = nil, force: Bool = false) {
        let toUpload = sourceItems.filter { selectedPaths.contains($0.path) }
        guard !toUpload.isEmpty else {
            showToast("Select at least one photo or video", isError: true)
            return
        }
        selectedPaths.removeAll()
        let items = toUpload.map { item in
            LocalMediaItem(
                path: item.path,
                fileName: item.fileName,
                fileSize: item.fileSize,
                modifiedAt: item.dateTime,
                albumId: item.albumId,
                albumName: item.albumName,
                isVideo: item.isVideo,
                durationSecs: item.durationSecs,
                pixelWidth: 0,
                pixelHeight: 0,
                isScreenshot: item.isScreenshot
            )
        }
        startSelectedBatch(items, albumOverride: albumOverride, force: force)
    }

    func uploadSingleItem(_ item: GalleryItem, albumOverride: String? = nil, force: Bool = false) {
        let local = LocalMediaItem(
            path: item.path,
            fileName: item.fileName,
            fileSize: item.fileSize,
            modifiedAt: item.dateTime,
            albumId: item.albumId,
            albumName: item.albumName,
            isVideo: item.isVideo,
            durationSecs: item.durationSecs,
            pixelWidth: 0,
            pixelHeight: 0,
            isScreenshot: item.isScreenshot
        )
        startSelectedBatch([local], albumOverride: albumOverride, force: force)
    }

    func uploadPickedItems(_ pickerItems: [PhotosPickerItem], albumOverride: String? = nil) {
        guard !pickerItems.isEmpty else { return }
        showToast("Preparing \(pickerItems.count) picked item(s)...")
        Task {
            var resolved: [LocalMediaItem] = []
            let stagingDir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
                .appendingPathComponent("gu_picked", isDirectory: true)
            try? FileManager.default.createDirectory(at: stagingDir, withIntermediateDirectories: true)

            for pItem in pickerItems {
                if let assetId = pItem.itemIdentifier, let asset = scanner.fetchAsset(identifier: assetId) {
                    let res = PHAssetResource.assetResources(for: asset)
                    let primary = res.first(where: { $0.type == .photo || $0.type == .video || $0.type == .fullSizePhoto || $0.type == .fullSizeVideo }) ?? res.first
                    let ext = asset.mediaType == .video ? "mov" : "heic"
                    let name = primary?.originalFilename ?? "IMG_\(assetId.prefix(8)).\(ext)"
                    let size = (primary?.value(forKey: "fileSize") as? NSNumber)?.int64Value ?? 0
                    resolved.append(LocalMediaItem(
                        path: assetId,
                        fileName: name,
                        fileSize: size,
                        modifiedAt: MediaConstants.formatDbTimestamp(asset.creationDate ?? Date()),
                        albumId: "",
                        albumName: "Picked",
                        isVideo: asset.mediaType == .video,
                        durationSecs: asset.duration,
                        pixelWidth: asset.pixelWidth,
                        pixelHeight: asset.pixelHeight,
                        isScreenshot: asset.mediaSubtypes.contains(.photoScreenshot)
                    ))
                    continue
                }

                // Fallback for limited library / non-identifier picker items: write Data to temp file.
                if let data = try? await pItem.loadTransferable(type: Data.self) {
                    let isVideo = pItem.supportedContentTypes.contains(where: { $0.conforms(to: .movie) || $0.conforms(to: .video) })
                    let ext = pItem.supportedContentTypes.first?.preferredFilenameExtension ?? (isVideo ? "mov" : "jpg")
                    let fileName = "picked_\(UUID().uuidString.prefix(8)).\(ext)"
                    let url = stagingDir.appendingPathComponent(fileName)
                    if (try? data.write(to: url)) != nil {
                        resolved.append(LocalMediaItem(
                            path: url.path,
                            fileName: fileName,
                            fileSize: Int64(data.count),
                            modifiedAt: MediaConstants.formatDbTimestamp(),
                            albumId: "",
                            albumName: "Picked",
                            isVideo: isVideo,
                            durationSecs: 0,
                            pixelWidth: 0,
                            pixelHeight: 0,
                            isScreenshot: false
                        ))
                    }
                }
            }

            if resolved.isEmpty {
                showToast("Could not read picked media", isError: true)
            } else {
                startSelectedBatch(resolved, albumOverride: albumOverride, force: false)
            }
        }
    }

    private func startSelectedBatch(_ items: [LocalMediaItem], albumOverride: String?, force: Bool) {
        if isBackupRunning {
            showToast("Wait for the current backup to finish or tap Stop first", isError: true)
            return
        }
        currentTask = Task {
            await runUploadBatch(
                items: items,
                selectedOnly: true,
                albumOverride: albumOverride,
                force: force,
                label: "selected items"
            )
        }
        let albumSuffix = albumOverride?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
            ? " to \"\(albumOverride!)\""
            : ""
        showToast("Uploading \(items.count) selected item(s)\(albumSuffix) (Original Quality)")
    }

    private func runUploadBatch(
        items: [LocalMediaItem],
        selectedOnly: Bool,
        albumOverride: String?,
        force: Bool,
        label: String
    ) async {
        guard engine.isAvailable else {
            let msg = "GotohpBridge.xcframework is not bundled yet. Run ios/scripts/build_gotohp_ios.sh."
            db.writeLog(level: "WARN", message: msg)
            backupStatusText = "Engine bridge missing"
            refreshDbData()
            return
        }

        await engine.syncStoredTokensIfNeeded()

        cancelFlags.stopRequested = false
        cancelFlags.skipRequested = false
        isBackupRunning = true
        queueCount = items.count
        backupStatusText = "Preparing \(label)..."

        var uploaded: Int64 = 0
        var failed: Int64 = 0
        var skipped: Int64 = 0
        db.writeLog(level: "INFO", message: "Backup started\(selectedOnly ? " [manual selection]" : ""): \(items.count) candidate(s) from \(label) (Original Quality).")

        for (index, item) in items.enumerated() {
            if Task.isCancelled || cancelFlags.stopRequested {
                db.writeLog(level: "INFO", message: "Backup stopped by user.")
                break
            }

            queueCount = max(0, items.count - index - 1)

            if !selectedOnly && !force && db.isSkipped(path: item.path) {
                skipped += 1
                sessionCounts = SessionCounts(uploaded: uploaded, failed: failed, skipped: skipped)
                continue
            }

            // Fast pre-hash dedup check before exporting asset data.
            if !force && db.isUploaded(path: item.path, fileName: item.fileName, fileSize: item.fileSize, contentHash: nil) {
                skipped += 1
                sessionCounts = SessionCounts(uploaded: uploaded, failed: failed, skipped: skipped)
                continue
            }

            backupStatusText = "Preparing: \(item.fileName)"
            guard let staged = await scanner.materializeToTempFile(item: item) else {
                failed += 1
                let attempts = db.getRetryAttempts(path: item.path) + 1
                if attempts >= 3 { db.removeRetry(path: item.path) } else { db.saveRetry(path: item.path, attempts: attempts) }
                db.writeLog(level: "WARN", message: "Unreadable asset (attempt \(attempts)/3): \(item.fileName)")
                sessionCounts = SessionCounts(uploaded: uploaded, failed: failed, skipped: skipped)
                continue
            }

            let isTempCopy = staged.url.path.contains("/Caches/")
            defer {
                if isTempCopy { try? FileManager.default.removeItem(at: staged.url) }
            }

            if !force && db.isUploaded(path: item.path, fileName: item.fileName, fileSize: staged.fileSize, contentHash: staged.sha256) {
                skipped += 1
                sessionCounts = SessionCounts(uploaded: uploaded, failed: failed, skipped: skipped)
                continue
            }

            let ownerAlbum = settings.selectedAlbums.first(where: { $0.localIdentifier == item.albumId })?.album ?? ""
            let chosenAlbum = (albumOverride?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ? albumOverride! : (ownerAlbum.isEmpty ? settings.defaultAlbum : ownerAlbum))
                .trimmingCharacters(in: .whitespacesAndNewlines)

            let opts = UploadOptions(
                album: chosenAlbum.isEmpty ? nil : chosenAlbum,
                account: settings.activeAccount.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? credStore.getActiveAccount()?.email : settings.activeAccount,
                proxy: settings.proxyUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : settings.proxyUrl,
                threads: settings.uploadThreads,
                force: force,
                dateFromFilename: settings.dateFromFilename,
                pairLivePhotos: settings.pairLivePhotos,
                excludePattern: settings.excludePattern.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : settings.excludePattern
            )

            cancelFlags.skipRequested = false
            backupStatusText = "Backing up: \(item.fileName)"
            let flags = self.cancelFlags
            let outcome = await engine.uploadFileHighestQuality(
                fileURL: staged.url,
                fileSize: staged.fileSize,
                opts: opts,
                isCancelled: {
                    flags.anyRequested
                },
                onProgress: { [weak self] ratio, uploadedBytes, elapsed in
                    Task { @MainActor in
                        guard let self, self.isBackupRunning else { return }
                        self.activeUpload = ActiveUploadInfo(
                            fileName: item.fileName,
                            path: item.path,
                            totalBytes: staged.fileSize,
                            uploadedBytes: uploadedBytes,
                            progress: ratio,
                            elapsedSecs: elapsed,
                            albumName: chosenAlbum
                        )
                    }
                }
            )
            activeUpload = nil

            let wasSkippedByUser = cancelFlags.skipRequested
            cancelFlags.skipRequested = false
            if cancelFlags.stopRequested || Task.isCancelled {
                db.writeLog(level: "INFO", message: "Backup stopped by user.")
                break
            }
            if wasSkippedByUser {
                skipped += 1
                db.writeLog(level: "INFO", message: "SKIPPED by user: \(item.fileName)")
                sessionCounts = SessionCounts(uploaded: uploaded, failed: failed, skipped: skipped)
                continue
            }

            if outcome.success {
                uploaded += 1
                let secs = max(1.0, Double(outcome.durationMs) / 1000.0)
                let speed = MediaConstants.formatBytes(Int64(Double(staged.fileSize) / secs))
                db.saveUpload(
                    path: item.path,
                    mediaKey: outcome.mediaKey,
                    fileName: item.fileName,
                    fileSize: staged.fileSize,
                    contentHash: staged.sha256
                )
                if selectedOnly {
                    db.unmarkSkipped(path: item.path)
                }
                db.writeLog(level: "OK", message: String(format: "SUCCESS | %@ (%@ in %.1fs, %@/s, Original Quality)", item.fileName, MediaConstants.formatBytes(staged.fileSize), secs, speed))
                if settings.deleteAfterUpload {
                    let ok = await scanner.deleteAsset(identifier: item.path)
                    db.writeLog(level: ok ? "INFO" : "WARN", message: ok ? "DELETED | \(item.fileName)" : "Could not delete local item: \(item.fileName)")
                }
            } else {
                failed += 1
                let attempts = db.getRetryAttempts(path: item.path) + 1
                if attempts >= 3 {
                    db.removeRetry(path: item.path)
                    db.writeLog(level: "ERROR", message: "GAVE UP after \(attempts) attempts: \(item.fileName) (\(outcome.error))")
                } else {
                    db.saveRetry(path: item.path, attempts: attempts)
                    db.writeLog(level: "WARN", message: "FAILED upload (\(outcome.error)) — attempt \(attempts)/3: \(item.fileName)")
                }
            }

            sessionCounts = SessionCounts(uploaded: uploaded, failed: failed, skipped: skipped)
        }

        isBackupRunning = false
        activeUpload = nil
        queueCount = 0
        currentTask = nil
        backupStatusText = "Done (\(uploaded) backed up, \(skipped) skipped, \(failed) failed)"
        refreshDbData()
        scheduleBackgroundTasks()
    }

    func clearRetryQueue() {
        db.clearRetryQueue()
        refreshDbData()
        showToast("Cleared retry queue")
    }

    func clearLogs() {
        db.clearLogs()
        refreshDbData()
        showToast("Cleared activity logs")
    }

    func showToast(_ text: String, isError: Bool = false) {
        toastMessage = ToastMessage(isError: isError, text: text)
    }

    // MARK: - Background Tasks

    func scheduleBackgroundTasks() {
        guard settings.autoStartWatch && settings.hasBackupSource() else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.refreshTaskId)
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.processingTaskId)
            return
        }

        let mins = max(15, settings.sweepIntervalMins)
        let refresh = BGAppRefreshTaskRequest(identifier: Self.refreshTaskId)
        refresh.earliestBeginDate = Date(timeIntervalSinceNow: TimeInterval(mins * 60))
        try? BGTaskScheduler.shared.submit(refresh)

        let processing = BGProcessingTaskRequest(identifier: Self.processingTaskId)
        processing.requiresNetworkConnectivity = true
        processing.requiresExternalPower = settings.chargingOnly
        processing.earliestBeginDate = Date(timeIntervalSinceNow: TimeInterval(mins * 60))
        try? BGTaskScheduler.shared.submit(processing)
    }
}
