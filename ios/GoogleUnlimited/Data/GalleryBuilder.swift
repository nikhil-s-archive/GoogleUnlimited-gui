import Foundation

enum GalleryBuilder {
    static func buildItems(
        uploads: [UploadRecord],
        localFiles: [LocalMediaItem],
        filter: CollectionFilter,
        query: String,
        statusFilter: MediaStatusFilter = .all,
        sortOrder: MediaSortOrder = .newest,
        skippedPaths: Set<String> = []
    ) -> [GalleryItem] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        var uploadedPaths: Set<String> = []
        uploadedPaths.reserveCapacity(uploads.count * 2)
        var uploadedNameSize: Set<String> = []
        var localByPath: [String: LocalMediaItem] = [:]
        for l in localFiles { localByPath[l.path] = l }

        var combined: [GalleryItem] = []
        combined.reserveCapacity(uploads.count + localFiles.count)

        for u in uploads {
            uploadedPaths.insert(u.path)
            let name = u.fileName.isEmpty ? (u.path as NSString).lastPathComponent : u.fileName
            if !name.isEmpty && u.fileSize > 0 {
                uploadedNameSize.insert("\(name)|\(u.fileSize)")
            }
            let local = localByPath[u.path]
            combined.append(GalleryItem(
                path: u.path,
                fileName: name,
                fileSize: u.fileSize,
                dateTime: u.uploadedAt,
                uploaded: true,
                skipped: skippedPaths.contains(u.path),
                mediaKey: u.mediaKey,
                contentHash: u.contentHash,
                albumId: local?.albumId ?? "",
                albumName: local?.albumName ?? "",
                isVideo: local?.isVideo ?? MediaConstants.isVideo(name),
                durationSecs: local?.durationSecs ?? 0,
                isScreenshot: local?.isScreenshot ?? MediaConstants.isScreenshot(name)
            ))
        }

        for l in localFiles {
            if uploadedPaths.contains(l.path) { continue }
            if !l.fileName.isEmpty && l.fileSize > 0 && uploadedNameSize.contains("\(l.fileName)|\(l.fileSize)") {
                continue
            }
            combined.append(GalleryItem(
                path: l.path,
                fileName: l.fileName,
                fileSize: l.fileSize,
                dateTime: l.modifiedAt,
                uploaded: false,
                skipped: skippedPaths.contains(l.path),
                mediaKey: "",
                contentHash: "",
                albumId: l.albumId,
                albumName: l.albumName,
                isVideo: l.isVideo,
                durationSecs: l.durationSecs,
                isScreenshot: l.isScreenshot
            ))
        }

        let filtered = combined.filter { item in
            let inView: Bool
            switch filter {
            case .all, .recentlyAdded:
                inView = true
            case .screenshots:
                inView = item.isScreenshot || MediaConstants.isScreenshot(item.fileName)
            case .videos:
                inView = item.isVideo || MediaConstants.isVideo(item.fileName)
            case .rawAndGifs:
                inView = MediaConstants.isRaw(item.fileName) || MediaConstants.isGif(item.fileName)
            case .album(let id, _):
                inView = item.albumId == id
            }
            if !inView { return false }

            let matchesStatus: Bool
            switch statusFilter {
            case .all:
                matchesStatus = true
            case .notBackedUp:
                matchesStatus = !item.uploaded && !item.skipped
            case .backedUp:
                matchesStatus = item.uploaded
            case .skipped:
                matchesStatus = item.skipped
            case .photosOnly:
                matchesStatus = !item.isVideo && !MediaConstants.isVideo(item.fileName)
            case .videosOnly:
                matchesStatus = item.isVideo || MediaConstants.isVideo(item.fileName)
            }
            if !matchesStatus { return false }

            if q.isEmpty { return true }
            return item.fileName.lowercased().contains(q)
                || item.path.lowercased().contains(q)
                || item.dateTime.lowercased().contains(q)
                || item.mediaKey.lowercased().contains(q)
                || item.albumName.lowercased().contains(q)
        }

        let sorted: [GalleryItem]
        switch sortOrder {
        case .newest:
            sorted = filtered.sorted { $0.dateTime > $1.dateTime }
        case .oldest:
            sorted = filtered.sorted { $0.dateTime < $1.dateTime }
        case .largest:
            sorted = filtered.sorted { $0.fileSize > $1.fileSize }
        }

        if case .recentlyAdded = filter {
            return Array(sorted.prefix(80))
        }
        return sorted
    }

    static func groupByDate(items: [GalleryItem], sortOrder: MediaSortOrder = .newest) -> [GalleryGroup] {
        if sortOrder == .largest {
            guard !items.isEmpty else { return [] }
            return [GalleryGroup(dateKey: "largest", heading: "Largest files first", items: items)]
        }
        var dict: [String: [GalleryItem]] = [:]
        for item in items {
            let key = item.dateTime.split(separator: " ").first.map(String.init) ?? "Unknown"
            dict[key, default: []].append(item)
        }
        let sortedKeys = sortOrder == .oldest ? dict.keys.sorted(by: <) : dict.keys.sorted(by: >)
        return sortedKeys.map { key in
            GalleryGroup(
                dateKey: key,
                heading: MediaConstants.formatGooglePhotosDate(key),
                items: dict[key] ?? []
            )
        }
    }
}
