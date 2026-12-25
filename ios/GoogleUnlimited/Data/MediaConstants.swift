import Foundation

/// Exact 41 supported media extensions matching GoogleUnlimited desktop & Android.
enum MediaConstants {
    static let supportedExtensions: Set<String> = [
        // Standard photos & images (14)
        "jpg", "jpeg", "png", "heic", "heif", "webp", "gif", "bmp", "tiff", "tif", "svg", "ico",
        "jfif", "avif",
        // Camera RAW formats (11)
        "dng", "raw", "cr2", "cr3", "nef", "arw", "orf", "rw2", "pef", "srw", "raf",
        // Videos (16)
        "mp4", "mov", "mkv", "avi", "m4v", "3gp", "3g2", "wmv", "webm", "mpg", "mpeg", "mts", "m2ts",
        "ts", "flv", "vob"
    ]

    static let excludedExtensions: Set<String> = [
        "db", "db-wal", "db-shm", "config", "tmp", "crdownload", "part", "bak", "log"
    ]

    static let videoExtensions: Set<String> = [
        "mp4", "mov", "mkv", "avi", "m4v", "3gp", "3g2", "wmv", "webm", "mpg", "mpeg", "mts", "m2ts",
        "ts", "flv", "vob"
    ]

    static let rawExtensions: Set<String> = [
        "dng", "raw", "cr2", "cr3", "nef", "arw", "orf", "rw2", "pef", "srw", "raf"
    ]

    static func extensionOf(_ pathOrName: String) -> String {
        let base = pathOrName
            .split(separator: "?").first.map(String.init) ?? pathOrName
        let lastComponent = (base as NSString).lastPathComponent
        let ext = (lastComponent as NSString).pathExtension.lowercased()
        return ext
    }

    static func isSupportedMediaName(_ fileName: String) -> Bool {
        let lower = fileName.lowercased()
        if excludedExtensions.contains(where: { lower.hasSuffix(".\($0)") }) {
            return false
        }
        let ext = extensionOf(lower)
        return !ext.isEmpty && supportedExtensions.contains(ext)
    }

    static func isVideo(_ name: String) -> Bool {
        videoExtensions.contains(extensionOf(name))
    }

    static func isRaw(_ name: String) -> Bool {
        rawExtensions.contains(extensionOf(name))
    }

    static func isGif(_ name: String) -> Bool {
        extensionOf(name) == "gif"
    }

    static func isScreenshot(_ name: String) -> Bool {
        let lower = name.lowercased()
        return lower.contains("screenshot") || lower.contains("screen_shot") || lower.contains("screen shot")
    }

    static func formatBytes(_ bytes: Int64) -> String {
        if bytes <= 0 { return "0 B" }
        let kb = 1024.0
        let mb = kb * 1024.0
        let gb = mb * 1024.0
        let b = Double(bytes)
        if b >= gb { return String(format: "%.2f GB", b / gb) }
        if b >= mb { return String(format: "%.2f MB", b / mb) }
        if b >= kb { return String(format: "%.1f KB", b / kb) }
        return "\(bytes) B"
    }

    static func formatDuration(_ seconds: Double) -> String {
        if seconds <= 0 { return "" }
        let total = Int(seconds)
        let h = total / 3600
        let m = (total % 3600) / 60
        let s = total % 60
        if h > 0 {
            return String(format: "%d:%02d:%02d", h, m, s)
        }
        return String(format: "%d:%02d", m, s)
    }

    private static let dbFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f
    }()

    private static let dateOnlyFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    private static let sameYearFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "EEE, MMM d"
        return f
    }()

    private static let otherYearFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "EEE, MMM d, yyyy"
        return f
    }()

    static func formatDbTimestamp(_ date: Date = Date()) -> String {
        dbFormatter.string(from: date)
    }

    static func formatGooglePhotosDate(_ dateKey: String) -> String {
        if dateKey.isEmpty || dateKey == "Unknown" { return "Unknown date" }
        guard let parsed = dateOnlyFormatter.date(from: dateKey) else { return dateKey }
        let cal = Calendar.current
        if cal.isDateInToday(parsed) { return "Today" }
        if cal.isDateInYesterday(parsed) { return "Yesterday" }
        if cal.component(.year, from: parsed) == cal.component(.year, from: Date()) {
            return sameYearFormatter.string(from: parsed)
        }
        return otherYearFormatter.string(from: parsed)
    }
}
