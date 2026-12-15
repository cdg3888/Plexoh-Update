package com.cdgapp.plexoh.data.repository

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.cdgapp.plexoh.data.local.DownloadItemEntity
import com.cdgapp.plexoh.data.worker.MediaDownloadWorker
import com.cdgapp.plexoh.data.worker.VideoThumbnailExtractor
import java.io.File
import java.util.Locale
import java.util.UUID

internal data class DiscoveredDownloadFile(
    val pathOrUri: String,
    val displayName: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val mimeType: String?,
    val batchFolderName: String?,
    val sourcePriority: Int
)

internal data class FolderScanOutcome(
    val files: List<DiscoveredDownloadFile>,
    val hasValidSafGrant: Boolean
)

internal object PlexohDownloadsFolderScanner {

    private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "weba")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg")
    private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mkv", "webm", "avi", "mov", "flv", "3gp", "ts")
    private val TEMP_EXTENSIONS = setOf("part", "tmp", "temp", "crdownload", "nomedia")

    fun sanitizeSubfolderName(raw: String): String =
        raw.trim().replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "Plexoh" }

    fun buildInitialDownloadsPlexohUri(subfolder: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val clean = sanitizeSubfolderName(subfolder)
        return runCatching {
            DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:${Environment.DIRECTORY_DOWNLOADS}/$clean"
            )
        }.getOrNull()
    }

    fun buildFileSignature(fileName: String, sizeBytes: Long): String {
        val normalized = fileName.trim().substringAfterLast('/').lowercase(Locale.US)
        return "$normalized|$sizeBytes"
    }

    fun scanAllSources(
        context: Context,
        subfolder: String,
        persistedTreeUri: String?,
        additionalRoots: List<File> = emptyList()
    ): FolderScanOutcome {
        val cleanSubfolder = sanitizeSubfolderName(subfolder)
        val candidates = mutableListOf<DiscoveredDownloadFile>()
        var hasValidSafGrant = false

        val cleanTree = persistedTreeUri?.trim().orEmpty()
        if (cleanTree.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(cleanTree) }.getOrNull()
            if (treeUri != null) {
                val safResult = scanSafTree(context, treeUri)
                hasValidSafGrant = safResult.first
                candidates += safResult.second
            }
        }

        candidates += scanMediaStore(context, cleanSubfolder)

        val roots = buildList {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?.let { add(File(it, cleanSubfolder)) }
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?.let { add(File(it, cleanSubfolder)) }
            additionalRoots.forEach { add(it) }
        }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

        roots.forEach { root ->
            candidates += scanFileDirectory(root)
        }

        val deduplicated = candidates
            .sortedBy { it.sourcePriority }
            .distinctBy { buildFileSignature(it.displayName, it.sizeBytes) }

        return FolderScanOutcome(
            files = deduplicated,
            hasValidSafGrant = hasValidSafGrant
        )
    }

    fun buildImportedEntity(
        context: Context,
        discovered: DiscoveredDownloadFile,
        thumbsDir: File
    ): DownloadItemEntity {
        val entityId = UUID.randomUUID().toString()
        val displayName = discovered.displayName.trim().ifBlank { "archivo" }
        val rawExt = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        val cleanMime = discovered.mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        val extFromMime = cleanMime.takeIf { it.isNotBlank() }?.let {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(it)?.lowercase(Locale.US)
        }.orEmpty()
        val resolvedExt = when {
            rawExt.isNotBlank() && rawExt.length <= 8 -> rawExt
            extFromMime.isNotBlank() -> extFromMime
            else -> "bin"
        }

        val category = when {
            cleanMime.startsWith("audio/") || resolvedExt in AUDIO_EXTENSIONS -> "MUSIC"
            cleanMime.startsWith("image/") || resolvedExt in IMAGE_EXTENSIONS -> "IMAGE"
            cleanMime.startsWith("video/") || resolvedExt in VIDEO_EXTENSIONS -> "VIDEO"
            else -> "OTHERS"
        }

        val cleanTitle = if (displayName.contains('.')) {
            displayName.substringBeforeLast('.').ifBlank { displayName }
        } else {
            displayName
        }.take(160)

        var durationSeconds = 0L
        var thumbPath: String? = null
        var resolutionLabel = when (category) {
            "IMAGE" -> "IMG"
            "MUSIC" -> resolvedExt.uppercase(Locale.US)
            "VIDEO" -> resolvedExt.uppercase(Locale.US)
            else -> resolvedExt.uppercase(Locale.US)
        }

        when (category) {
            "VIDEO" -> {
                val (duration, extractedThumb) = VideoThumbnailExtractor.extractBestThumbnailFromVideo(
                    context = context,
                    videoPathOrUri = discovered.pathOrUri,
                    thumbsDir = thumbsDir,
                    outputBaseName = entityId
                )
                durationSeconds = duration
                thumbPath = extractedThumb
                extractVideoResolutionLabel(context, discovered.pathOrUri)?.let {
                    resolutionLabel = it
                }
            }
            "MUSIC" -> {
                durationSeconds = extractAudioDurationSeconds(context, discovered.pathOrUri)
            }
            "IMAGE" -> {
                thumbPath = discovered.pathOrUri
            }
        }

        val batchId = discovered.batchFolderName?.takeIf { it.isNotBlank() }?.let { "imported_bulk_$it" }
        val normalizedSig = Uri.encode(displayName.lowercase(Locale.US))
        return DownloadItemEntity(
            id = entityId,
            sourceUrl = "local://plexoh/$normalizedSig/${discovered.sizeBytes}",
            title = cleanTitle,
            localFilePath = discovered.pathOrUri,
            format = resolvedExt,
            resolution = resolutionLabel,
            sizeBytes = discovered.sizeBytes,
            category = category,
            status = MediaDownloadWorker.STATUS_COMPLETED,
            progress = 100,
            speedLabel = "Importado",
            batchId = batchId,
            outputDirectory = null,
            createdAtMillis = discovered.lastModifiedMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
            platform = "LOCAL",
            durationSeconds = durationSeconds,
            downloadedBytes = discovered.sizeBytes,
            thumbnailPath = thumbPath
        )
    }

    private fun scanSafTree(context: Context, treeUri: Uri): Pair<Boolean, List<DiscoveredDownloadFile>> {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return false to emptyList()

        val results = mutableListOf<DiscoveredDownloadFile>()
        val queue = ArrayDeque<Triple<String, Int, Pair<Boolean, String?>>>()
        queue.add(Triple(rootDocId, 0, false to null))

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        var queriedAnyFolder = false
        while (queue.isNotEmpty()) {
            val (docId, depth, batchContext) = queue.removeFirst()
            val (inBulkRoot, currentBatchName) = batchContext
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val cursor = try {
                context.contentResolver.query(childrenUri, projection, null, null, null)
            } catch (_: SecurityException) {
                return false to emptyList()
            } catch (_: Exception) {
                null
            } ?: continue

            queriedAnyFolder = true
            cursor.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (c.moveToNext()) {
                    val childId = if (idIdx >= 0) c.getString(idIdx).orEmpty() else ""
                    val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty() else ""
                    if (childId.isBlank() || name.isBlank() || name.startsWith(".")) continue
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx) else null
                    val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L
                    val modified = if (modIdx >= 0 && !c.isNull(modIdx)) c.getLong(modIdx) else 0L

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < MAX_SCAN_DEPTH && !name.equals("thumbnails", ignoreCase = true)) {
                            val nextBatch = when {
                                name.equals("Bulk", ignoreCase = true) -> true to currentBatchName
                                inBulkRoot && currentBatchName == null -> true to name
                                else -> inBulkRoot to currentBatchName
                            }
                            queue.add(Triple(childId, depth + 1, nextBatch))
                        }
                    } else if (size > 0L && !isIgnoredTempFile(name)) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        results += DiscoveredDownloadFile(
                            pathOrUri = docUri.toString(),
                            displayName = name,
                            sizeBytes = size,
                            lastModifiedMillis = normalizeEpochMillis(modified),
                            mimeType = mime,
                            batchFolderName = currentBatchName,
                            sourcePriority = PRIORITY_SAF
                        )
                    }
                }
            }
        }
        return queriedAnyFolder to results
    }

    private fun scanMediaStore(context: Context, subfolder: String): List<DiscoveredDownloadFile> {
        val results = mutableListOf<DiscoveredDownloadFile>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collections = listOf(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI to PRIORITY_MEDIASTORE_DOWNLOADS,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI to PRIORITY_MEDIASTORE_MEDIA,
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to PRIORITY_MEDIASTORE_MEDIA,
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI to PRIORITY_MEDIASTORE_MEDIA
            )
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.RELATIVE_PATH
            )
            val relMarker = "${Environment.DIRECTORY_DOWNLOADS}/$subfolder"
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            val selectionArgs = arrayOf("%$relMarker%")

            for ((collectionUri, priority) in collections) {
                runCatching {
                    context.contentResolver.query(
                        collectionUri,
                        projection,
                        selection,
                        selectionArgs,
                        "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                    )?.use { cursor ->
                        val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                        val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                        val mimeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                        val relIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)

                        while (cursor.moveToNext()) {
                            val id = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                            val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                            val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                            val relPath = if (relIdx >= 0) cursor.getString(relIdx).orEmpty() else ""
                            if (id < 0L || name.isBlank() || size <= 0L || isIgnoredTempFile(name)) continue
                            if (relPath.isNotBlank() && !isInsidePlexohRelativePath(relPath, subfolder)) continue

                            val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                            val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                            val itemUri = ContentUris.withAppendedId(collectionUri, id)
                            results += DiscoveredDownloadFile(
                                pathOrUri = itemUri.toString(),
                                displayName = name,
                                sizeBytes = size,
                                lastModifiedMillis = normalizeEpochMillis(modified),
                                mimeType = mime,
                                batchFolderName = extractBatchFolderFromRelativePath(relPath, subfolder),
                                sourcePriority = priority
                            )
                        }
                    }
                }
            }
        }
        return results
    }

    private fun scanFileDirectory(rootDir: File): List<DiscoveredDownloadFile> {
        if (!rootDir.isDirectory || !rootDir.canRead()) return emptyList()
        val results = mutableListOf<DiscoveredDownloadFile>()
        val queue = ArrayDeque<Triple<File, Int, Pair<Boolean, String?>>>()
        queue.add(Triple(rootDir, 0, false to null))

        while (queue.isNotEmpty()) {
            val (dir, depth, batchContext) = queue.removeFirst()
            val (inBulkRoot, currentBatchName) = batchContext
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (child in children) {
                val name = child.name
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (depth < MAX_SCAN_DEPTH && !name.equals("thumbnails", ignoreCase = true)) {
                        val nextBatch = when {
                            name.equals("Bulk", ignoreCase = true) -> true to currentBatchName
                            inBulkRoot && currentBatchName == null -> true to name
                            else -> inBulkRoot to currentBatchName
                        }
                        queue.add(Triple(child, depth + 1, nextBatch))
                    }
                } else if (child.isFile && child.length() > 0L && !isIgnoredTempFile(name)) {
                    val ext = child.extension.lowercase(Locale.US)
                    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                    results += DiscoveredDownloadFile(
                        pathOrUri = child.absolutePath,
                        displayName = name,
                        sizeBytes = child.length(),
                        lastModifiedMillis = child.lastModified(),
                        mimeType = mime,
                        batchFolderName = currentBatchName,
                        sourcePriority = PRIORITY_FILESYSTEM
                    )
                }
            }
        }
        return results
    }

    internal fun isIgnoredTempFile(name: String): Boolean {
        val lower = name.trim().lowercase(Locale.US)
        if (lower.isBlank() || lower.startsWith(".")) return true
        if (lower.endsWith(".part.json")) return true
        val ext = lower.substringAfterLast('.', "")
        return ext in TEMP_EXTENSIONS
    }

    internal fun isInsidePlexohRelativePath(relativePath: String, subfolder: String): Boolean {
        val normalized = relativePath.replace('\\', '/').trim('/')
        val expectedPrefix = "${Environment.DIRECTORY_DOWNLOADS}/$subfolder"
        return normalized.equals(expectedPrefix, ignoreCase = true) ||
            normalized.startsWith("$expectedPrefix/", ignoreCase = true)
    }

    internal fun extractBatchFolderFromRelativePath(relativePath: String, subfolder: String): String? {
        val normalized = relativePath.replace('\\', '/').trim('/')
        val bulkPrefix = "${Environment.DIRECTORY_DOWNLOADS}/$subfolder/Bulk/"
        val idx = normalized.indexOf(bulkPrefix, ignoreCase = true)
        if (idx < 0) return null
        val tail = normalized.substring(idx + bulkPrefix.length)
        return tail.substringBefore('/').takeIf { it.isNotBlank() }
    }

    private fun normalizeEpochMillis(raw: Long): Long {
        if (raw <= 0L) return 0L
        return if (raw < 10_000_000_000L) raw * 1000L else raw
    }

    private fun extractVideoResolutionLabel(context: Context, pathOrUri: String): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (pathOrUri.startsWith("content://", ignoreCase = true)) {
                retriever.setDataSource(context, Uri.parse(pathOrUri))
            } else {
                retriever.setDataSource(pathOrUri.removePrefix("file://"))
            }
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val shortSide = minOf(width, height).takeIf { it > 0 } ?: maxOf(width, height)
            when {
                shortSide >= 2160 -> "2160p"
                shortSide >= 1440 -> "1440p"
                shortSide >= 1080 -> "1080p"
                shortSide >= 720 -> "720p"
                shortSide >= 480 -> "480p"
                shortSide >= 360 -> "360p"
                shortSide > 0 -> "${shortSide}p"
                else -> null
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractAudioDurationSeconds(context: Context, pathOrUri: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            if (pathOrUri.startsWith("content://", ignoreCase = true)) {
                retriever.setDataSource(context, Uri.parse(pathOrUri))
            } else {
                retriever.setDataSource(pathOrUri.removePrefix("file://"))
            }
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            durationMs / 1000L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    private const val MAX_SCAN_DEPTH = 4
    private const val PRIORITY_SAF = 0
    private const val PRIORITY_MEDIASTORE_DOWNLOADS = 1
    private const val PRIORITY_MEDIASTORE_MEDIA = 2
    private const val PRIORITY_FILESYSTEM = 3
}
