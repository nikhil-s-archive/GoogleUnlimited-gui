package com.googleunlimited.app.data

import com.googleunlimited.app.model.GalleryGroup
import com.googleunlimited.app.model.GalleryItem
import com.googleunlimited.app.model.LocalMediaItem
import com.googleunlimited.app.model.MediaSortOrder
import com.googleunlimited.app.model.MediaStatusFilter
import com.googleunlimited.app.model.UploadRecord

sealed interface CollectionFilter {
    data object All : CollectionFilter
    data object Screenshots : CollectionFilter
    data object Videos : CollectionFilter
    data object RawAndGifs : CollectionFilter
    data object RecentlyAdded : CollectionFilter
    data class Folder(val folderPath: String, val title: String) : CollectionFilter
}

object GalleryBuilder {

    fun buildItems(
        uploads: List<UploadRecord>,
        localFiles: List<LocalMediaItem>,
        filter: CollectionFilter,
        query: String,
        statusFilter: MediaStatusFilter = MediaStatusFilter.ALL,
        sortOrder: MediaSortOrder = MediaSortOrder.NEWEST,
        skippedPaths: Set<String> = emptySet()
    ): List<GalleryItem> {
        val q = query.trim().lowercase()
        val uploadedPaths = HashSet<String>(uploads.size * 2)
        val uploadedNameSize = HashSet<Pair<String, Long>>(uploads.size * 2)
        val localByPath = HashMap<String, LocalMediaItem>(localFiles.size * 2)
        for (l in localFiles) localByPath[l.path] = l

        val combined = ArrayList<GalleryItem>(uploads.size + localFiles.size)

        for (u in uploads) {
            uploadedPaths.add(u.path)
            val name = u.fileName.ifBlank { MediaConstants.shortFolderName(u.path) }
            if (name.isNotBlank() && u.fileSize > 0L) {
                uploadedNameSize.add(name to u.fileSize)
            }
            val localMatch = localByPath[u.path]
            combined += GalleryItem(
                path = u.path,
                contentUri = localMatch?.contentUri ?: u.path,
                fileName = name,
                fileSize = u.fileSize,
                dateTime = u.uploadedAt,
                uploaded = true,
                skipped = u.path in skippedPaths,
                mediaKey = u.mediaKey,
                contentHash = u.contentHash,
                folderPath = localMatch?.folderPath.orEmpty(),
                folderName = localMatch?.folderName.orEmpty(),
                mimeType = localMatch?.mimeType.orEmpty(),
                durationMs = localMatch?.durationMs ?: 0L
            )
        }

        for (l in localFiles) {
            if (l.path in uploadedPaths) continue
            if (l.fileName.isNotBlank() && l.fileSize > 0L && (l.fileName to l.fileSize) in uploadedNameSize) {
                continue
            }
            combined += GalleryItem(
                path = l.path,
                contentUri = l.contentUri,
                fileName = l.fileName,
                fileSize = l.fileSize,
                dateTime = l.modifiedAt,
                uploaded = false,
                skipped = l.path in skippedPaths,
                mediaKey = "",
                contentHash = "",
                folderPath = l.folderPath,
                folderName = l.folderName,
                mimeType = l.mimeType,
                durationMs = l.durationMs
            )
        }

        val filtered = combined.filter { item ->
            val inView = when (filter) {
                CollectionFilter.All, CollectionFilter.RecentlyAdded -> true
                CollectionFilter.Screenshots -> MediaConstants.isScreenshot(item.path) || MediaConstants.isScreenshot(item.fileName)
                CollectionFilter.Videos -> MediaConstants.isVideo(item.fileName) || item.mimeType.startsWith("video/")
                CollectionFilter.RawAndGifs -> MediaConstants.isRaw(item.fileName) || MediaConstants.isGif(item.fileName)
                is CollectionFilter.Folder -> {
                    item.folderPath == filter.folderPath || item.path.startsWith(filter.folderPath)
                }
            }
            if (!inView) return@filter false
            val matchesStatus = when (statusFilter) {
                MediaStatusFilter.ALL -> true
                MediaStatusFilter.NOT_BACKED_UP -> !item.uploaded && !item.skipped
                MediaStatusFilter.BACKED_UP -> item.uploaded
                MediaStatusFilter.SKIPPED -> item.skipped
                MediaStatusFilter.PHOTOS_ONLY -> !MediaConstants.isVideo(item.fileName) && !item.mimeType.startsWith("video/")
                MediaStatusFilter.VIDEOS_ONLY -> MediaConstants.isVideo(item.fileName) || item.mimeType.startsWith("video/")
            }
            if (!matchesStatus) return@filter false
            if (q.isEmpty()) return@filter true
            item.fileName.lowercase().contains(q) ||
                item.path.lowercase().contains(q) ||
                item.dateTime.lowercase().contains(q) ||
                item.mediaKey.lowercase().contains(q) ||
                item.folderName.lowercase().contains(q)
        }

        val sorted = when (sortOrder) {
            MediaSortOrder.NEWEST -> filtered.sortedByDescending { it.dateTime }
            MediaSortOrder.OLDEST -> filtered.sortedBy { it.dateTime }
            MediaSortOrder.LARGEST -> filtered.sortedByDescending { it.fileSize }
        }

        return if (filter == CollectionFilter.RecentlyAdded) sorted.take(80) else sorted
    }

    fun groupByDate(
        items: List<GalleryItem>,
        sortOrder: MediaSortOrder = MediaSortOrder.NEWEST
    ): List<GalleryGroup> {
        if (sortOrder == MediaSortOrder.LARGEST) {
            if (items.isEmpty()) return emptyList()
            return listOf(GalleryGroup(dateKey = "largest", heading = "Largest files first", items = items))
        }
        val comparator: Comparator<String> = if (sortOrder == MediaSortOrder.OLDEST) {
            compareBy { it }
        } else {
            compareByDescending { it }
        }
        val grouped = sortedMapOf<String, MutableList<GalleryItem>>(comparator)
        for (item in items) {
            val dateKey = item.dateTime.split(' ').firstOrNull().orEmpty().ifBlank { "Unknown" }
            grouped.getOrPut(dateKey) { mutableListOf() }.add(item)
        }
        return grouped.entries.map { (dateKey, list) ->
            GalleryGroup(
                dateKey = dateKey,
                heading = MediaConstants.formatGooglePhotosDate(dateKey),
                items = list
            )
        }
    }
}
