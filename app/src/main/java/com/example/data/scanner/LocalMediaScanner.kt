package com.example.data.scanner

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ScannedLocalVideo(
    val mediaStoreId: Long,
    val contentUri: Uri,
    val title: String,
    val folderName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val dateModifiedMs: Long,
    val dateAddedMs: Long = dateModifiedMs,
) {
    val resolutionBadge: String
        get() = when {
            height >= 2160 -> "4K"
            height >= 1440 -> "2K"
            height >= 1080 -> "1080p"
            height >= 720 -> "720p"
            height > 0 -> "${height}p"
            else -> containerLabel
        }

    val containerLabel: String
        get() = when {
            mimeType.contains("matroska", ignoreCase = true) || mimeType.contains("mkv", ignoreCase = true) -> "MKV"
            mimeType.contains("webm", ignoreCase = true) -> "WebM"
            mimeType.contains("quicktime", ignoreCase = true) -> "MOV"
            mimeType.contains("avi", ignoreCase = true) -> "AVI"
            else -> "MP4"
        }
}

data class MediaScanResult(
    val videos: List<ScannedLocalVideo>,
    val succeeded: Boolean,
    val errorMessage: String? = null,
)

object LocalMediaScanner {

    private val maxCacheBytes: Int = run {
        val maxMem = Runtime.getRuntime().maxMemory().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        (maxMem / 12).coerceIn(4 * 1024 * 1024, 16 * 1024 * 1024)
    }

    private val thumbnailCache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearThumbnailCache() {
        thumbnailCache.evictAll()
    }

    fun trimMemory(critical: Boolean) {
        if (critical) {
            thumbnailCache.evictAll()
        } else {
            thumbnailCache.trimToSize(maxCacheBytes / 2)
        }
    }

    suspend fun scanAllDeviceVideos(context: Context): List<ScannedLocalVideo> {
        return scanAllDeviceVideosWithStatus(context).videos
    }

    suspend fun scanAllDeviceVideosWithStatus(context: Context): MediaScanResult =
        withContext(Dispatchers.IO) {
            val collections = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    runCatching { add(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)) }
                }
                add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            }.distinct()

            var anySucceeded = false
            var lastError: String? = null
            val mergedById = LinkedHashMap<Long, Triple<ScannedLocalVideo, String, String>>()

            for (collection in collections) {
                val queryResult = queryCollection(context, collection)
                if (queryResult.isSuccess) {
                    anySucceeded = true
                    queryResult.getOrThrow().forEach { entry ->
                        val id = entry.first.mediaStoreId
                        if (!mergedById.containsKey(id)) {
                            mergedById[id] = entry
                        }
                    }
                    // Skip fallback query if primary VOLUME_EXTERNAL already succeeded with results
                    if (mergedById.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        break
                    }
                } else {
                    lastError = queryResult.exceptionOrNull()?.localizedMessage ?: "Storage query failed"
                }
            }

            if (!anySucceeded) {
                return@withContext MediaScanResult(
                    videos = emptyList(),
                    succeeded = false,
                    errorMessage = lastError ?: "Unable to read device video library",
                )
            }

            val rawResults = mergedById.values.toList()
            val distinctKeysPerName = rawResults
                .groupBy { it.first.folderName }
                .mapValues { (_, list) -> list.map { it.second }.distinct().size }

            val finalVideos = rawResults
                .map { (video, _, qualifier) ->
                    if ((distinctKeysPerName[video.folderName] ?: 1) > 1 && qualifier.isNotBlank()) {
                        video.copy(folderName = "${video.folderName} ($qualifier)")
                    } else {
                        video
                    }
                }
                .sortedByDescending { maxOf(it.dateModifiedMs, it.dateAddedMs) }

            MediaScanResult(
                videos = finalVideos,
                succeeded = true,
                errorMessage = null,
            )
        }

    private fun queryCollection(
        context: Context,
        collection: Uri,
    ): Result<List<Triple<ScannedLocalVideo, String, String>>> = runCatching {
        val projectionList = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projectionList.add(MediaStore.Video.Media.RELATIVE_PATH)
            projectionList.add(MediaStore.Video.Media.VOLUME_NAME)
        } else {
            @Suppress("DEPRECATION")
            projectionList.add(MediaStore.Video.Media.DATA)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projectionList.add(MediaStore.MediaColumns.IS_TRASHED)
        }

        val sortOrder = "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
        val results = mutableListOf<Triple<ScannedLocalVideo, String, String>>()

        val cursor = context.contentResolver.query(
            collection,
            projectionList.toTypedArray(),
            null,
            null,
            sortOrder,
        ) ?: return@runCatching emptyList()

        cursor.use { c ->
            val idCol = c.getColumnIndex(MediaStore.Video.Media._ID)
            if (idCol < 0) return@use

            val nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
            val durCol = c.getColumnIndex(MediaStore.Video.Media.DURATION)
            val sizeCol = c.getColumnIndex(MediaStore.Video.Media.SIZE)
            val widthCol = c.getColumnIndex(MediaStore.Video.Media.WIDTH)
            val heightCol = c.getColumnIndex(MediaStore.Video.Media.HEIGHT)
            val mimeCol = c.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
            val modCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
            val addCol = c.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
            val bucketCol = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
            } else -1
            val volCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                c.getColumnIndex(MediaStore.Video.Media.VOLUME_NAME)
            } else -1
            @Suppress("DEPRECATION")
            val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                c.getColumnIndex(MediaStore.Video.Media.DATA)
            } else -1
            val trashedCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
            } else -1

            while (c.moveToNext()) {
                if (trashedCol >= 0 && !c.isNull(trashedCol) && c.getInt(trashedCol) == 1) {
                    continue
                }

                val id = c.getLong(idCol)
                val uri = ContentUris.withAppendedId(collection, id)
                val rawName = if (nameCol >= 0 && !c.isNull(nameCol)) c.getString(nameCol) else "Video_$id"
                var sizeBytes = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol).coerceAtLeast(0L) else 0L
                val durationMs = if (durCol >= 0 && !c.isNull(durCol)) c.getLong(durCol).coerceAtLeast(0L) else 0L

                // Some MediaStore providers leave SIZE null/0 briefly after saving; verify readability instead of skipping
                if (sizeBytes <= 0L) {
                    val actualSize = runCatching {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                    }.getOrDefault(0L)
                    if (actualSize > 0L) {
                        sizeBytes = actualSize
                    } else if (durationMs <= 0L) {
                        continue
                    }
                }

                val folder = if (bucketCol >= 0 && !c.isNull(bucketCol)) {
                    c.getString(bucketCol)?.takeIf { it.isNotBlank() } ?: "Device"
                } else {
                    "Device"
                }

                val parentKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rel = if (relPathCol >= 0 && !c.isNull(relPathCol)) c.getString(relPathCol).orEmpty().trim('/') else ""
                    val vol = if (volCol >= 0 && !c.isNull(volCol)) c.getString(volCol).orEmpty() else ""
                    "$vol:$rel"
                } else {
                    val path = if (dataCol >= 0 && !c.isNull(dataCol)) c.getString(dataCol).orEmpty() else ""
                    path.substringBeforeLast('/', "")
                }

                val qualifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val vol = if (volCol >= 0 && !c.isNull(volCol)) c.getString(volCol).orEmpty() else ""
                    val rel = if (relPathCol >= 0 && !c.isNull(relPathCol)) c.getString(relPathCol).orEmpty().trim('/') else ""
                    val segments = rel.split('/').filter { it.isNotBlank() }
                    val parentSeg = if (segments.size >= 2) segments[segments.size - 2] else ""
                    when {
                        vol.isNotBlank() && !vol.equals(MediaStore.VOLUME_EXTERNAL_PRIMARY, ignoreCase = true) -> "SD"
                        parentSeg.isNotBlank() -> parentSeg
                        else -> "Internal"
                    }
                } else {
                    val path = if (dataCol >= 0 && !c.isNull(dataCol)) c.getString(dataCol).orEmpty() else ""
                    val dir = path.substringBeforeLast('/', "")
                    dir.substringBeforeLast('/', "").substringAfterLast('/', "Device")
                }

                val width = if (widthCol >= 0 && !c.isNull(widthCol)) c.getInt(widthCol).coerceAtLeast(0) else 0
                val height = if (heightCol >= 0 && !c.isNull(heightCol)) c.getInt(heightCol).coerceAtLeast(0) else 0
                val mimeType = if (mimeCol >= 0 && !c.isNull(mimeCol)) c.getString(mimeCol).orEmpty() else ""
                val modMs = if (modCol >= 0 && !c.isNull(modCol)) c.getLong(modCol).coerceAtLeast(0L) * 1000L else 0L
                val addedMs = if (addCol >= 0 && !c.isNull(addCol)) c.getLong(addCol).coerceAtLeast(0L) * 1000L else 0L
                val effectiveModMs = modMs.takeIf { it > 0L } ?: addedMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                val effectiveAddedMs = maxOf(effectiveModMs, addedMs)

                results.add(
                    Triple(
                        ScannedLocalVideo(
                            mediaStoreId = id,
                            contentUri = uri,
                            title = rawName.substringBeforeLast(".").ifBlank { rawName },
                            folderName = folder,
                            durationMs = durationMs,
                            sizeBytes = sizeBytes,
                            width = width,
                            height = height,
                            mimeType = mimeType,
                            dateModifiedMs = effectiveModMs,
                            dateAddedMs = effectiveAddedMs,
                        ),
                        parentKey,
                        qualifier,
                    )
                )
            }
        }
        results
    }

    suspend fun loadThumbnail(context: Context, uriString: String): Bitmap? {
        thumbnailCache.get(uriString)?.let { return it }
        return withContext(Dispatchers.IO) {
            val bitmap = runCatching {
                val uri = Uri.parse(uriString)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(uri, Size(320, 180), null)
                } else {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } finally {
                        runCatching { retriever.release() }
                    }
                }
            }.getOrNull()
            if (bitmap != null) {
                thumbnailCache.put(uriString, bitmap)
            }
            bitmap
        }
    }
}
