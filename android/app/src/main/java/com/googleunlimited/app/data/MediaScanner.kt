package com.googleunlimited.app.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.googleunlimited.app.model.FolderStats
import com.googleunlimited.app.model.LocalMediaItem
import com.googleunlimited.app.model.SelectedFolder
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

data class DeviceBucket(
    val path: String,
    val displayName: String,
    val count: Int,
    val totalBytes: Long
)

/**
 * Scans device media via MediaStore (all photos & videos when `backupAllMedia` is enabled,
 * or ONLY user-selected folders / SAF tree URIs when in folder-scoped mode).
 * Skips pending (still-writing) media items on Android 10+.
 */
class MediaScanner(private val context: Context) {

    /**
     * Scans ALL supported photos & videos across MediaStore (Camera, Screenshots,
     * Downloads, WhatsApp, Movies, etc.), respecting minimum size and exclude pattern.
     */
    fun scanAllDeviceMedia(
        minFileSizeBytes: Long,
        excludePattern: String
    ): List<LocalMediaItem> {
        val exclude = excludePattern.trim()
        val seen = HashSet<String>()
        val result = mutableListOf<LocalMediaItem>()

        queryMediaStore(
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            normalizedFolder = null,
            folderDisplayNameOverride = null,
            minFileSizeBytes = minFileSizeBytes,
            exclude = exclude,
            isVideo = false,
            seen = seen,
            out = result
        )
        queryMediaStore(
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            normalizedFolder = null,
            folderDisplayNameOverride = null,
            minFileSizeBytes = minFileSizeBytes,
            exclude = exclude,
            isVideo = true,
            seen = seen,
            out = result
        )

        return result.sortedByDescending { it.modifiedAt }
    }

    fun discoverDeviceBuckets(minFileSizeBytes: Long): List<DeviceBucket> {
        val buckets = linkedMapOf<String, Pair<Int, Long>>()
        scanMediaStoreBuckets(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, minFileSizeBytes, buckets)
        scanMediaStoreBuckets(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, minFileSizeBytes, buckets)
        return buckets.entries
            .map { (path, stats) ->
                DeviceBucket(
                    path = path,
                    displayName = MediaConstants.shortFolderName(path),
                    count = stats.first,
                    totalBytes = stats.second
                )
            }
            .sortedByDescending { it.count }
    }

    private fun scanMediaStoreBuckets(
        collection: Uri,
        minFileSizeBytes: Long,
        out: MutableMap<String, Pair<Int, Long>>
    ) {
        val relCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.MediaColumns.RELATIVE_PATH
        } else {
            MediaStore.MediaColumns.DATA
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            relCol
        )
        runCatching {
            context.contentResolver.query(collection, projection, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val pathIdx = c.getColumnIndexOrThrow(relCol)
                while (c.moveToNext()) {
                    val name = c.getString(nameIdx) ?: continue
                    if (!MediaConstants.isSupportedMediaName(name)) continue
                    val size = c.getLong(sizeIdx)
                    if (size < minFileSizeBytes) continue
                    val rawPath = c.getString(pathIdx) ?: continue
                    val folder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        rawPath.trimEnd('/')
                    } else {
                        File(rawPath).parent ?: continue
                    }
                    if (folder.isBlank()) continue
                    val prev = out[folder] ?: (0 to 0L)
                    out[folder] = (prev.first + 1) to (prev.second + size)
                }
            }
        }
    }

    fun scanSelectedFolders(
        folders: List<SelectedFolder>,
        minFileSizeBytes: Long,
        excludePattern: String
    ): List<LocalMediaItem> {
        val exclude = excludePattern.trim()
        val seen = HashSet<String>()
        val result = mutableListOf<LocalMediaItem>()

        for (folder in folders) {
            if (folder.isSafUri) {
                val uri = runCatching { Uri.parse(folder.path) }.getOrNull() ?: continue
                scanSafTree(uri, folder, minFileSizeBytes, exclude, seen, result)
            } else {
                scanMediaStoreFolder(folder, minFileSizeBytes, exclude, seen, result)
            }
        }

        return result.sortedByDescending { it.modifiedAt }
    }

    fun folderStats(
        folder: SelectedFolder,
        minFileSizeBytes: Long,
        excludePattern: String
    ): FolderStats {
        val items = scanSelectedFolders(listOf(folder), minFileSizeBytes, excludePattern)
        return FolderStats(
            count = items.size,
            totalBytes = items.fold(0L) { acc, item -> acc + item.fileSize }
        )
    }

    private fun scanMediaStoreFolder(
        folder: SelectedFolder,
        minFileSizeBytes: Long,
        exclude: String,
        seen: MutableSet<String>,
        out: MutableList<LocalMediaItem>
    ) {
        val normalized = folder.path.trimEnd('/')
        queryMediaStore(
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            normalizedFolder = normalized,
            folderDisplayNameOverride = folder.displayName,
            minFileSizeBytes = minFileSizeBytes,
            exclude = exclude,
            isVideo = false,
            seen = seen,
            out = out
        )
        queryMediaStore(
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            normalizedFolder = normalized,
            folderDisplayNameOverride = folder.displayName,
            minFileSizeBytes = minFileSizeBytes,
            exclude = exclude,
            isVideo = true,
            seen = seen,
            out = out
        )
    }

    private fun queryMediaStore(
        collection: Uri,
        normalizedFolder: String?,
        folderDisplayNameOverride: String?,
        minFileSizeBytes: Long,
        exclude: String,
        isVideo: Boolean,
        seen: MutableSet<String>,
        out: MutableList<LocalMediaItem>
    ) {
        val relCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.MediaColumns.RELATIVE_PATH
        } else {
            MediaStore.MediaColumns.DATA
        }
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(relCol)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.DATA)
                add(MediaStore.MediaColumns.IS_PENDING)
            }
            if (isVideo) {
                add(MediaStore.Video.VideoColumns.DURATION)
            }
        }.toTypedArray()

        val selectionParts = mutableListOf<String>()
        val selectionArgsList = mutableListOf<String>()
        if (normalizedFolder != null) {
            selectionParts += "$relCol LIKE ?"
            selectionArgsList += "$normalizedFolder%"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selectionParts += "${MediaStore.MediaColumns.IS_PENDING} = 0"
        }
        val selection = selectionParts.takeIf { it.isNotEmpty() }?.joinToString(" AND ")
        val selectionArgs = selectionArgsList.takeIf { it.isNotEmpty() }?.toTypedArray()

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val modIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val mimeIdx = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val relIdx = c.getColumnIndexOrThrow(relCol)
                val dataIdx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                val pendingIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                } else -1
                val durIdx = if (isVideo) c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) else -1

                while (c.moveToNext()) {
                    if (pendingIdx >= 0 && !c.isNull(pendingIdx) && c.getInt(pendingIdx) != 0) {
                        continue
                    }
                    val fileName = c.getString(nameIdx) ?: continue
                    if (!MediaConstants.isSupportedMediaName(fileName)) continue
                    val size = c.getLong(sizeIdx)
                    if (size < minFileSizeBytes) continue

                    val rawRel = c.getString(relIdx) ?: ""
                    val relPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        rawRel.trimEnd('/')
                    } else {
                        File(rawRel).parent?.trimEnd('/') ?: rawRel.trimEnd('/')
                    }
                    if (exclude.isNotEmpty() && relPath.contains(exclude, ignoreCase = true)) continue

                    if (normalizedFolder != null) {
                        // Match folder prefix cleanly (avoid "Camera" matching "CameraRoll")
                        val insideFolder = relPath == normalizedFolder || relPath.startsWith("$normalizedFolder/")
                        if (!insideFolder && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) continue
                    }

                    val id = c.getLong(idIdx)
                    val contentUri = ContentUris.withAppendedId(collection, id).toString()
                    val realPath = if (dataIdx >= 0) c.getString(dataIdx) else null
                    val uniqueKey = realPath?.takeIf { it.isNotBlank() } ?: contentUri
                    if (!seen.add(uniqueKey)) continue

                    val modifiedSecs = c.getLong(modIdx)
                    val modifiedAt = if (modifiedSecs > 0L) {
                        MediaConstants.formatDbTimestamp(modifiedSecs * 1000L)
                    } else {
                        "Unknown"
                    }
                    val durationMs = if (durIdx >= 0 && !c.isNull(durIdx)) c.getLong(durIdx) else 0L
                    val itemFolderPath = normalizedFolder ?: relPath
                    val itemFolderName = folderDisplayNameOverride ?: MediaConstants.shortFolderName(relPath)

                    out += LocalMediaItem(
                        path = uniqueKey,
                        contentUri = contentUri,
                        fileName = fileName,
                        fileSize = size,
                        modifiedAt = modifiedAt,
                        folderPath = itemFolderPath,
                        folderName = itemFolderName,
                        mimeType = c.getString(mimeIdx) ?: "",
                        durationMs = durationMs
                    )
                }
            }
        }
    }

    private fun scanSafTree(
        treeUri: Uri,
        folder: SelectedFolder,
        minFileSizeBytes: Long,
        exclude: String,
        seen: MutableSet<String>,
        out: MutableList<LocalMediaItem>
    ) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return
        val stack = ArrayDeque<DocumentFile>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeFirst()
            val dirName = dir.name ?: ""
            if (exclude.isNotEmpty() && dirName.contains(exclude, ignoreCase = true)) continue
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    val cname = child.name ?: ""
                    if (cname != "Modules" && (exclude.isEmpty() || !cname.contains(exclude, ignoreCase = true))) {
                        stack.add(child)
                    }
                } else if (child.isFile) {
                    val name = child.name ?: continue
                    if (!MediaConstants.isSupportedMediaName(name)) continue
                    val size = child.length()
                    if (size < minFileSizeBytes) continue
                    val uriStr = child.uri.toString()
                    if (!seen.add(uriStr)) continue
                    out += LocalMediaItem(
                        path = uriStr,
                        contentUri = uriStr,
                        fileName = name,
                        fileSize = size,
                        modifiedAt = MediaConstants.formatDbTimestamp(
                            child.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                        ),
                        folderPath = folder.path,
                        folderName = folder.displayName,
                        mimeType = child.type ?: ""
                    )
                }
            }
        }
    }

    fun computeSha256(item: LocalMediaItem): String? {
        return runCatching {
            val input: InputStream? = if (item.contentUri.startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(item.contentUri))
            } else {
                File(item.path).takeIf { it.isFile }?.inputStream()
            }
            input?.use { stream ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        }.getOrNull()
    }

    /**
     * Copies a content:// URI to a temporary file inside cacheDir so native CLI
     * uploaders (`libgotohp.so`) can read it directly if the raw path isn't readable.
     */
    fun materializeToTempFile(item: LocalMediaItem): File? {
        val direct = File(item.path)
        if (!item.path.startsWith("content://") && direct.isFile && direct.canRead()) {
            return direct
        }
        return runCatching {
            val tmpDir = File(context.cacheDir, "upload_stage").apply { mkdirs() }
            val safeName = item.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val dest = File(tmpDir, "${System.currentTimeMillis()}_$safeName")
            context.contentResolver.openInputStream(Uri.parse(item.contentUri))?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            dest
        }.getOrNull()
    }
}
