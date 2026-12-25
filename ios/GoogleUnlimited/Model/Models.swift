import Foundation

struct SelectedAlbum: Codable, Identifiable, Hashable {
    var id: String { localIdentifier }
    let localIdentifier: String
    let displayName: String
    var enabled: Bool = true
    var album: String = ""
}

struct AppSettings: Codable, Equatable {
    var selectedAlbums: [SelectedAlbum] = []
    var minFileSizeBytes: Int64 = 10 * 1024
    var sweepIntervalMins: Int = 15
    var defaultAlbum: String = ""
    var dateFromFilename: Bool = false
    var deleteAfterUpload: Bool = false
    var proxyUrl: String = ""
    var uploadThreads: Int = 3
    var pairLivePhotos: Bool = false
    var excludePattern: String = ""
    var activeAccount: String = ""
    var autoStartWatch: Bool = true
    var backupAllMedia: Bool = true
    var wifiOnly: Bool = true
    var chargingOnly: Bool = false
    var setupCompleted: Bool = false

    func enabledAlbums() -> [SelectedAlbum] {
        selectedAlbums.filter { $0.enabled }
    }

    func hasBackupSource() -> Bool {
        backupAllMedia || !enabledAlbums().isEmpty
    }
}

struct AccountInfo: Codable, Identifiable, Hashable {
    var id: String { email }
    let email: String
    var active: Bool = false
    var source: String = "in-app"
    var addedAt: TimeInterval = Date().timeIntervalSince1970
}

struct UploadRecord: Identifiable, Hashable {
    var id: String { path }
    let path: String
    let mediaKey: String
    let uploadedAt: String
    let fileName: String
    let fileSize: Int64
    let contentHash: String
}

struct RetryRecord: Identifiable, Hashable {
    var id: String { path }
    let path: String
    let attempts: Int
    let lastAttempt: String?
}

struct LogRecord: Identifiable, Hashable {
    let id: Int64
    let timestamp: String
    let level: String
    let message: String
}

struct DbStats: Equatable {
    var totalUploads: Int64 = 0
    var totalBytes: Int64 = 0
    var pendingRetries: Int64 = 0
    var logCount: Int64 = 0
}

struct LocalMediaItem: Identifiable, Hashable {
    var id: String { path }
    let path: String              // PHAsset.localIdentifier or file path
    let fileName: String
    let fileSize: Int64
    let modifiedAt: String
    let albumId: String
    let albumName: String
    let isVideo: Bool
    let durationSecs: Double
    let pixelWidth: Int
    let pixelHeight: Int
    let isScreenshot: Bool
}

enum MediaStatusFilter: String, CaseIterable, Identifiable {
    case all = "All"
    case notBackedUp = "Not backed up"
    case backedUp = "Backed up"
    case skipped = "Skipped"
    case photosOnly = "Photos"
    case videosOnly = "Videos"

    var id: String { rawValue }
    var label: String { rawValue }
}

enum MediaSortOrder: String, CaseIterable, Identifiable {
    case newest = "Newest"
    case oldest = "Oldest"
    case largest = "Largest"

    var id: String { rawValue }
    var label: String { rawValue }
}

enum CollectionFilter: Hashable {
    case all
    case screenshots
    case videos
    case rawAndGifs
    case recentlyAdded
    case album(id: String, title: String)
}

struct GalleryItem: Identifiable, Hashable {
    var id: String { path }
    let path: String
    let fileName: String
    let fileSize: Int64
    let dateTime: String
    let uploaded: Bool
    var skipped: Bool
    let mediaKey: String
    let contentHash: String
    let albumId: String
    let albumName: String
    let isVideo: Bool
    let durationSecs: Double
    let isScreenshot: Bool
}

struct GalleryGroup: Identifiable, Hashable {
    var id: String { dateKey }
    let dateKey: String
    let heading: String
    let items: [GalleryItem]
}

struct ActiveUploadInfo: Equatable {
    let fileName: String
    let path: String
    let totalBytes: Int64
    let uploadedBytes: Int64
    let progress: Float
    let elapsedSecs: Float
    let albumName: String
}

struct UploadOptions {
    var album: String? = nil
    var account: String? = nil
    var proxy: String? = nil
    var threads: Int = 3
    var force: Bool = false
    var dateFromFilename: Bool = false
    var pairLivePhotos: Bool = false
    var excludePattern: String? = nil
}

struct UploadOutcome {
    let success: Bool
    let mediaKey: String
    let error: String
    let durationMs: Int64
    let timedOut: Bool
}

enum LogFilter: String, CaseIterable, Identifiable {
    case all = "All"
    case ok = "OK"
    case info = "Info"
    case warn = "Warn"
    case error = "Error"

    var id: String { rawValue }
    var label: String { rawValue }
    var dbParam: String? {
        switch self {
        case .all: return nil
        case .ok: return "OK"
        case .info: return "INFO"
        case .warn: return "WARN"
        case .error: return "ERROR"
        }
    }
}

struct SessionCounts: Equatable {
    var uploaded: Int64 = 0
    var failed: Int64 = 0
    var skipped: Int64 = 0
}

struct AlbumStats: Equatable {
    var count: Int = 0
    var totalBytes: Int64 = 0
}

struct DeviceAlbum: Identifiable, Hashable {
    var id: String { localIdentifier }
    let localIdentifier: String
    let displayName: String
    let count: Int
}

struct ToastMessage: Identifiable, Equatable {
    let id = UUID()
    let isError: Bool
    let text: String
}
