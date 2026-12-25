import CryptoKit
import Foundation
import Photos
import UIKit

/// Scans iOS Photo Library (`PHAsset`) with zero-copy thumbnails, album discovery,
/// SHA-256 hashing via CryptoKit, and temporary file materialization for `GotohpEngine`.
final class PhotoLibraryScanner {
    static let shared = PhotoLibraryScanner()
    private let imageManager = PHCachingImageManager()

    func authorizationStatus() -> PHAuthorizationStatus {
        PHPhotoLibrary.authorizationStatus(for: .readWrite)
    }

    func hasAccess() -> Bool {
        let status = authorizationStatus()
        return status == .authorized || status == .limited
    }

    func requestAccess() async -> Bool {
        let status = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        return status == .authorized || status == .limited
    }

    func discoverAlbums() -> [DeviceAlbum] {
        guard hasAccess() else { return [] }
        var result: [DeviceAlbum] = []
        var seen: Set<String> = []

        let smartSubtypes: [PHAssetCollectionSubtype] = [
            .smartAlbumUserLibrary,
            .smartAlbumScreenshots,
            .smartAlbumVideos,
            .smartAlbumSelfPortraits,
            .smartAlbumFavorites,
            .smartAlbumRAW
        ]
        for subtype in smartSubtypes {
            let collections = PHAssetCollection.fetchAssetCollections(with: .smartAlbum, subtype: subtype, options: nil)
            collections.enumerateObjects { col, _, _ in
                guard !seen.contains(col.localIdentifier) else { return }
                let assets = PHAsset.fetchAssets(in: col, options: nil)
                if assets.count > 0 {
                    seen.insert(col.localIdentifier)
                    result.append(DeviceAlbum(
                        localIdentifier: col.localIdentifier,
                        displayName: col.localizedTitle ?? "Album",
                        count: assets.count
                    ))
                }
            }
        }

        let userAlbums = PHAssetCollection.fetchAssetCollections(with: .album, subtype: .any, options: nil)
        userAlbums.enumerateObjects { col, _, _ in
            guard !seen.contains(col.localIdentifier) else { return }
            let assets = PHAsset.fetchAssets(in: col, options: nil)
            if assets.count > 0 {
                seen.insert(col.localIdentifier)
                result.append(DeviceAlbum(
                    localIdentifier: col.localIdentifier,
                    displayName: col.localizedTitle ?? "Album",
                    count: assets.count
                ))
            }
        }
        return result.sorted { $0.count > $1.count }
    }

    func scanAllDeviceMedia(minFileSizeBytes: Int64, excludePattern: String) -> [LocalMediaItem] {
        guard hasAccess() else { return [] }
        let opts = PHFetchOptions()
        opts.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        opts.predicate = NSPredicate(
            format: "mediaType == %d OR mediaType == %d",
            PHAssetMediaType.image.rawValue,
            PHAssetMediaType.video.rawValue
        )
        let assets = PHAsset.fetchAssets(with: opts)
        return collectAssets(assets, albumId: "", albumName: "Photos", minFileSizeBytes: minFileSizeBytes, excludePattern: excludePattern)
    }

    func scanSelectedAlbums(_ albums: [SelectedAlbum], minFileSizeBytes: Int64, excludePattern: String) -> [LocalMediaItem] {
        guard hasAccess() else { return [] }
        let ids = albums.filter(\.enabled).map(\.localIdentifier)
        guard !ids.isEmpty else { return [] }

        var byId: [String: LocalMediaItem] = [:]
        let collections = PHAssetCollection.fetchAssetCollections(withLocalIdentifiers: ids, options: nil)
        collections.enumerateObjects { col, _, _ in
            let title = col.localizedTitle ?? "Album"
            let fetchOpts = PHFetchOptions()
            fetchOpts.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
            let assets = PHAsset.fetchAssets(in: col, options: fetchOpts)
            let items = self.collectAssets(
                assets,
                albumId: col.localIdentifier,
                albumName: title,
                minFileSizeBytes: minFileSizeBytes,
                excludePattern: excludePattern
            )
            for item in items where byId[item.path] == nil {
                byId[item.path] = item
            }
        }
        return Array(byId.values).sorted { $0.modifiedAt > $1.modifiedAt }
    }

    private func collectAssets(
        _ assets: PHFetchResult<PHAsset>,
        albumId: String,
        albumName: String,
        minFileSizeBytes: Int64,
        excludePattern: String
    ) -> [LocalMediaItem] {
        let excl = excludePattern.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        var out: [LocalMediaItem] = []
        out.reserveCapacity(assets.count)

        assets.enumerateObjects { asset, _, _ in
            let resources = PHAssetResource.assetResources(for: asset)
            let primary = resources.first(where: { $0.type == .photo || $0.type == .video || $0.type == .fullSizePhoto || $0.type == .fullSizeVideo })
                ?? resources.first
            let fallbackExt = asset.mediaType == .video ? "mov" : "heic"
            let fileName = primary?.originalFilename ?? "IMG_\(asset.localIdentifier.prefix(8)).\(fallbackExt)"

            if !excl.isEmpty && (fileName.lowercased().contains(excl) || albumName.lowercased().contains(excl)) {
                return
            }
            if !MediaConstants.isSupportedMediaName(fileName) {
                return
            }

            let size = (primary?.value(forKey: "fileSize") as? NSNumber)?.int64Value ?? 0
            if minFileSizeBytes > 0 && size > 0 && size < minFileSizeBytes {
                return
            }

            let date = asset.modificationDate ?? asset.creationDate ?? Date()
            let isShot = asset.mediaSubtypes.contains(.photoScreenshot) || MediaConstants.isScreenshot(fileName)

            out.append(LocalMediaItem(
                path: asset.localIdentifier,
                fileName: fileName,
                fileSize: size,
                modifiedAt: MediaConstants.formatDbTimestamp(date),
                albumId: albumId,
                albumName: albumName,
                isVideo: asset.mediaType == .video,
                durationSecs: asset.duration,
                pixelWidth: asset.pixelWidth,
                pixelHeight: asset.pixelHeight,
                isScreenshot: isShot
            ))
        }
        return out
    }

    func fetchAsset(identifier: String) -> PHAsset? {
        PHAsset.fetchAssets(withLocalIdentifiers: [identifier], options: nil).firstObject
    }

    func loadThumbnail(identifier: String, targetSize: CGSize, completion: @escaping (UIImage?) -> Void) {
        guard let asset = fetchAsset(identifier: identifier) else {
            completion(nil)
            return
        }
        let opts = PHImageRequestOptions()
        opts.deliveryMode = .opportunistic
        opts.isNetworkAccessAllowed = true
        opts.resizeMode = .fast
        imageManager.requestImage(for: asset, targetSize: targetSize, contentMode: .aspectFill, options: opts) { img, _ in
            completion(img)
        }
    }

    func loadFullImage(identifier: String, completion: @escaping (UIImage?) -> Void) {
        guard let asset = fetchAsset(identifier: identifier) else {
            completion(nil)
            return
        }
        let opts = PHImageRequestOptions()
        opts.deliveryMode = .highQualityFormat
        opts.isNetworkAccessAllowed = true
        imageManager.requestImage(for: asset, targetSize: PHImageManagerMaximumSize, contentMode: .aspectFit, options: opts) { img, _ in
            completion(img)
        }
    }

    /// Exports a `PHAsset` into a temp file inside `Caches/gu_staging` and computes its SHA-256 hash.
    func materializeToTempFile(item: LocalMediaItem) async -> (url: URL, fileSize: Int64, sha256: String)? {
        // Direct file path (e.g., picked from PhotosPicker temp transfer)
        if item.path.hasPrefix("/") && FileManager.default.fileExists(atPath: item.path) {
            let url = URL(fileURLWithPath: item.path)
            let attrs = try? FileManager.default.attributesOfItem(atPath: url.path)
            let size = (attrs?[.size] as? NSNumber)?.int64Value ?? item.fileSize
            let hash = computeSHA256(fileURL: url) ?? ""
            return (url, size, hash)
        }

        guard let asset = fetchAsset(identifier: item.path) else { return nil }
        let resources = PHAssetResource.assetResources(for: asset)
        guard let resource = resources.first(where: { $0.type == .photo || $0.type == .video || $0.type == .fullSizePhoto || $0.type == .fullSizeVideo })
            ?? resources.first else {
            return nil
        }

        let stagingDir = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("gu_staging", isDirectory: true)
        try? FileManager.default.createDirectory(at: stagingDir, withIntermediateDirectories: true)

        let safeName = item.fileName.replacingOccurrences(of: "/", with: "_")
        let dest = stagingDir.appendingPathComponent("\(UUID().uuidString.prefix(8))_\(safeName)")
        try? FileManager.default.removeItem(at: dest)

        let opts = PHAssetResourceRequestOptions()
        opts.isNetworkAccessAllowed = true

        let ok: Bool = await withCheckedContinuation { cont in
            PHAssetResourceManager.default().writeData(for: resource, toFile: dest, options: opts) { error in
                cont.resume(returning: error == nil)
            }
        }
        guard ok else {
            try? FileManager.default.removeItem(at: dest)
            return nil
        }

        let attrs = try? FileManager.default.attributesOfItem(atPath: dest.path)
        let size = (attrs?[.size] as? NSNumber)?.int64Value ?? item.fileSize
        let hash = computeSHA256(fileURL: dest) ?? ""
        return (dest, size, hash)
    }

    func computeSHA256(fileURL: URL) -> String? {
        guard let stream = InputStream(url: fileURL) else { return nil }
        stream.open()
        defer { stream.close() }

        var hasher = SHA256()
        let bufSize = 64 * 1024
        var buffer = [UInt8](repeating: 0, count: bufSize)
        while stream.hasBytesAvailable {
            let read = stream.read(&buffer, maxLength: bufSize)
            if read < 0 { return nil }
            if read == 0 { break }
            hasher.update(bufferPointer: UnsafeRawBufferPointer(start: buffer, count: read))
        }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    func deleteAsset(identifier: String) async -> Bool {
        if identifier.hasPrefix("/") {
            return (try? FileManager.default.removeItem(atPath: identifier)) != nil
        }
        guard let asset = fetchAsset(identifier: identifier) else { return false }
        return await withCheckedContinuation { cont in
            PHPhotoLibrary.shared().performChanges({
                PHAssetChangeRequest.deleteAssets([asset] as NSArray)
            }) { success, _ in
                cont.resume(returning: success)
            }
        }
    }
}
