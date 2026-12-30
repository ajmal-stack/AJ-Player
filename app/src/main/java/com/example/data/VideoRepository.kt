package com.example.data

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.data.db.SubtitleEntity
import com.example.data.db.VideoDao
import com.example.data.db.VideoEntity
import com.example.data.download.ActiveDownloadProgress
import com.example.data.download.OfflineDownloadManager
import com.example.data.model.DownloadStatus
import com.example.data.model.SyncStatus
import com.example.data.model.languageDisplayName
import com.example.data.scanner.LocalMediaScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed interface DeleteVideoResult {
    data object Deleted : DeleteVideoResult
    data class RequiresConfirmation(
        val intentSender: IntentSender,
        val needsRetryAfterGrant: Boolean,
    ) : DeleteVideoResult
    data class Failed(val message: String) : DeleteVideoResult
}

class VideoRepository(
    private val context: Context,
    private val dao: VideoDao,
    private val downloadManager: OfflineDownloadManager,
) {
    val allVideos: Flow<List<VideoEntity>> = dao.observeAllVideos()
    val allSubtitles: Flow<List<SubtitleEntity>> = dao.observeAllSubtitles()
    val isSyncingAll: StateFlow<Boolean> = downloadManager.isSyncingAll
    val lastSyncMessage: StateFlow<String?> = downloadManager.lastSyncMessage

    suspend fun getSubtitles(videoId: String): List<SubtitleEntity> = dao.getSubtitlesForVideoOnce(videoId)

    /** Purges any legacy online/stream entries so AJ Player stays strictly offline-only. */
    suspend fun ensureOfflineOnlyLibrary() = withContext(Dispatchers.IO) {
        val existing = dao.getAllVideosOnce()
        existing.forEach { video ->
            val isRemote = !video.isLocalImport ||
                video.streamUrl.startsWith("http://", ignoreCase = true) ||
                video.streamUrl.startsWith("https://", ignoreCase = true)
            if (isRemote) {
                dao.deleteVideoById(video.id)
            }
        }
    }

    /**
     * Scans the entire device storage via MediaStore and merges all discovered videos into Room,
     * preserving saved resume positions, playback speeds, language choices, and attached subtitles.
     */
    suspend fun scanDeviceVideos(hiddenIds: Set<String> = emptySet()): Int = withContext(Dispatchers.IO) {
        val result = LocalMediaScanner.scanAllDeviceVideosWithStatus(context)
        if (!result.succeeded) {
            return@withContext dao.getAllVideosOnce().size
        }
        val scanned = result.videos
        val existing = dao.getAllVideosOnce()
        val existingById = existing.associateBy { it.id }
        val existingByUri = existing.associateBy { it.localFilePath ?: it.streamUrl }
        val posterPool = listOf("img_hero_cosmos", "img_thumb_nature", "img_thumb_ocean", "img_thumb_tokyo")

        val activeScannedIds = mutableSetOf<String>()
        val toInsert = mutableListOf<VideoEntity>()
        var visibleCount = 0

        scanned.forEachIndexed { idx, item ->
            val stableId = "ms_${item.mediaStoreId}"
            if (stableId in hiddenIds) return@forEachIndexed
            val uriStr = item.contentUri.toString()
            activeScannedIds.add(stableId)
            visibleCount++

            val prev = existingById[stableId] ?: existingByUri[uriStr]
            if (prev != null) {
                if (prev.id in hiddenIds) return@forEachIndexed
                activeScannedIds.add(prev.id)
                val updated = prev.copy(
                    title = item.title,
                    category = item.folderName,
                    subtitle = "${item.folderName} • ${item.containerLabel}",
                    streamUrl = uriStr,
                    downloadUrl = uriStr,
                    localFilePath = uriStr,
                    durationMs = if (item.durationMs > 0L) item.durationMs else prev.durationMs,
                    estimatedSizeBytes = if (item.sizeBytes > 0L) item.sizeBytes else prev.estimatedSizeBytes,
                    downloadedBytes = if (item.sizeBytes > 0L) item.sizeBytes else prev.downloadedBytes,
                    resolutionBadge = "${item.resolutionBadge} • ${item.containerLabel}",
                    downloadStatus = DownloadStatus.DOWNLOADED.name,
                    syncStatus = SyncStatus.OFFLINE_ONLY.name,
                    isLocalImport = true,
                )
                if (updated != prev) {
                    dao.updateVideo(updated)
                }
            } else {
                toInsert.add(
                    VideoEntity(
                        id = stableId,
                        title = item.title,
                        subtitle = "${item.folderName} • ${item.containerLabel}",
                        description = "Discovered automatically from ${item.folderName} folder on device storage.",
                        category = item.folderName,
                        streamUrl = uriStr,
                        downloadUrl = uriStr,
                        localFilePath = uriStr,
                        posterResName = posterPool[idx % posterPool.size],
                        durationMs = item.durationMs,
                        estimatedSizeBytes = item.sizeBytes,
                        downloadedBytes = item.sizeBytes,
                        downloadStatus = DownloadStatus.DOWNLOADED.name,
                        syncStatus = SyncStatus.OFFLINE_ONLY.name,
                        resolutionBadge = "${item.resolutionBadge} • ${item.containerLabel}",
                        audioLanguagesCsv = "",
                        subtitleLanguagesCsv = "",
                        preferredAudioLang = "",
                        preferredSubtitleLang = "",
                        isLocalImport = true,
                        addedAtMs = maxOf(item.dateModifiedMs, item.dateAddedMs).takeIf { it > 0L } ?: System.currentTimeMillis(),
                    )
                )
            }
        }

        if (toInsert.isNotEmpty()) {
            dao.insertVideos(toInsert)
        }

        // Remove previously scanned MediaStore entries that no longer exist or were hidden
        existing.forEach { old ->
            if (old.id in hiddenIds || (old.id.startsWith("ms_") && old.id !in activeScannedIds)) {
                dao.deleteVideoById(old.id)
            }
        }

        visibleCount
    }

    suspend fun savePlaybackProgress(id: String, positionMs: Long, durationMs: Long) {
        dao.updatePlaybackProgress(
            id = id,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            playedAtMs = System.currentTimeMillis(),
            syncStatus = SyncStatus.OFFLINE_ONLY.name,
        )
    }

    suspend fun saveAudioLanguage(id: String, langCode: String) {
        dao.updatePreferredAudioLang(id, langCode)
    }

    suspend fun saveSubtitlePrefs(id: String, langCode: String, offsetMs: Long) {
        dao.updateSubtitlePrefs(id, langCode, offsetMs)
    }

    suspend fun savePlaybackSpeed(id: String, speed: Float) {
        dao.updatePlaybackSpeed(id, speed.coerceIn(0.25f, 3.0f))
    }

    suspend fun markVideosWatched(videos: List<VideoEntity>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        videos.forEach { video ->
            dao.updatePlaybackProgress(
                id = video.id,
                positionMs = 0L,
                durationMs = video.durationMs,
                playedAtMs = now,
                syncStatus = SyncStatus.OFFLINE_ONLY.name,
            )
        }
    }

    suspend fun resolveExternalVideoUri(uri: Uri): VideoEntity? = withContext(Dispatchers.IO) {
        val scheme = uri.scheme?.lowercase() ?: return@withContext null
        if (scheme != "content" && scheme != "file") return@withContext null

        val uriStr = uri.toString()
        val existing = dao.getAllVideosOnce().firstOrNull {
            it.localFilePath == uriStr || it.streamUrl == uriStr
        }
        if (existing != null) return@withContext existing

        val displayName = queryDisplayName(uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "Video"
        val cleanTitle = displayName.substringBeforeLast('.').ifBlank { displayName }
        val sizeBytes = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L).coerceAtLeast(0L)

        val durationMs = runCatching {
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrDefault(0L).coerceAtLeast(0L)

        val stableId = "ext_${uriStr.hashCode().toUInt().toString(16)}"
        val ext = displayName.substringAfterLast('.', "").uppercase().ifBlank { "VIDEO" }
        VideoEntity(
            id = stableId,
            title = cleanTitle,
            subtitle = "External • $ext",
            description = "Opened directly from another app.",
            category = "External",
            streamUrl = uriStr,
            downloadUrl = uriStr,
            localFilePath = uriStr,
            posterResName = "img_hero_cosmos",
            durationMs = durationMs,
            estimatedSizeBytes = sizeBytes,
            downloadedBytes = sizeBytes,
            downloadStatus = DownloadStatus.DOWNLOADED.name,
            syncStatus = SyncStatus.OFFLINE_ONLY.name,
            resolutionBadge = ext,
            isLocalImport = true,
            addedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun syncAllOffline(onTimestampUpdated: (Long) -> Unit) =
        downloadManager.syncAllOfflineData(onTimestampUpdated)

    suspend fun getTotalOfflineStorageBytes(): Long = downloadManager.getTotalOfflineStorageBytes()

    suspend fun getOfflineSubtitleCount(): Int = downloadManager.getOfflineSubtitleCount()

    suspend fun importSubtitleFile(videoId: String, uri: Uri, languageCode: String = "en"): SubtitleEntity? =
        withContext(Dispatchers.IO) {
            val content = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull() ?: return@withContext null

            val fileName = queryDisplayName(uri) ?: "Custom Subtitle"
            val detectedLang = detectSubtitleLangFromName(fileName) ?: languageCode
            val subDir = File(context.filesDir, "offline_subtitles").apply { mkdirs() }
            val id = "${videoId}_sub_${UUID.randomUUID().toString().take(6)}"
            val outFile = File(subDir, "$id.vtt")
            outFile.writeText(content)

            val entity = SubtitleEntity(
                id = id,
                videoId = videoId,
                languageCode = detectedLang,
                label = "${fileName.substringBeforeLast(".")} (${languageDisplayName(detectedLang)})",
                localFilePath = outFile.absolutePath,
                isSyncedOffline = true,
                isUserImported = true,
            )
            dao.insertSubtitle(entity)

            val currentVideo = dao.getVideoById(videoId)
            if (currentVideo != null) {
                val updatedLangs = (currentVideo.subtitleLanguages + detectedLang).distinct().joinToString(",")
                dao.updateVideo(currentVideo.copy(subtitleLanguagesCsv = updatedLangs))
            }
            entity
        }

    suspend fun deleteMultipleVideosPermanently(videos: List<VideoEntity>): DeleteVideoResult =
        withContext(Dispatchers.IO) {
            if (videos.isEmpty()) return@withContext DeleteVideoResult.Deleted
            if (videos.size == 1) return@withContext deleteLocalVideoPermanently(videos.first())

            val uris = videos.mapNotNull { v ->
                val raw = v.localFilePath ?: v.streamUrl
                if (raw.isBlank()) null else Uri.parse(raw)
            }
            val allMediaStore = uris.isNotEmpty() && uris.all { uri ->
                uri.scheme.equals("content", ignoreCase = true) &&
                    (uri.authority.equals(MediaStore.AUTHORITY, ignoreCase = true) ||
                        uri.authority?.startsWith("media", ignoreCase = true) == true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && allMediaStore) {
                val pending = runCatching {
                    MediaStore.createDeleteRequest(context.contentResolver, uris)
                }.getOrNull()
                if (pending != null) {
                    return@withContext DeleteVideoResult.RequiresConfirmation(
                        intentSender = pending.intentSender,
                        needsRetryAfterGrant = false,
                    )
                }
            }

            var failedCount = 0
            videos.forEach { v ->
                when (deleteLocalVideoPermanently(v)) {
                    is DeleteVideoResult.Deleted -> finalizeDeletedVideo(v.id)
                    else -> failedCount++
                }
            }
            if (failedCount == 0) {
                DeleteVideoResult.Deleted
            } else {
                DeleteVideoResult.Failed("Could not delete $failedCount selected video(s)")
            }
        }

    suspend fun deleteLocalVideoPermanently(video: VideoEntity): DeleteVideoResult =
        withContext(Dispatchers.IO) {
            val rawPath = video.localFilePath ?: video.streamUrl
            if (rawPath.isBlank()) {
                return@withContext DeleteVideoResult.Failed("Video path is missing")
            }

            val parsedUri = Uri.parse(rawPath)
            val isContentUri = parsedUri.scheme.equals("content", ignoreCase = true)

            if (!isContentUri) {
                val filePath = rawPath.removePrefix("file://")
                val file = File(filePath)
                return@withContext if (!file.exists() || file.delete()) {
                    DeleteVideoResult.Deleted
                } else {
                    DeleteVideoResult.Failed("Could not delete file from device storage")
                }
            }

            val isMediaStoreUri = parsedUri.authority.equals(MediaStore.AUTHORITY, ignoreCase = true) ||
                parsedUri.authority?.startsWith("media", ignoreCase = true) == true

            if (isMediaStoreUri && !mediaStoreRowExists(parsedUri)) {
                return@withContext DeleteVideoResult.Deleted
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isMediaStoreUri) {
                val pendingResult = runCatching {
                    MediaStore.createDeleteRequest(context.contentResolver, listOf(parsedUri))
                }
                pendingResult.getOrNull()?.let { pendingIntent ->
                    return@withContext DeleteVideoResult.RequiresConfirmation(
                        intentSender = pendingIntent.intentSender,
                        needsRetryAfterGrant = false,
                    )
                }
                // Fallback if createDeleteRequest is not supported for this specific URI
                return@withContext performDirectContentDelete(parsedUri)
            }

            performDirectContentDelete(parsedUri)
        }

    suspend fun retryDirectDeleteAfterGrant(video: VideoEntity): DeleteVideoResult =
        withContext(Dispatchers.IO) {
            val rawPath = video.localFilePath ?: video.streamUrl
            val parsedUri = Uri.parse(rawPath)
            if (!parsedUri.scheme.equals("content", ignoreCase = true)) {
                val file = File(rawPath.removePrefix("file://"))
                return@withContext if (!file.exists() || file.delete()) {
                    DeleteVideoResult.Deleted
                } else {
                    DeleteVideoResult.Failed("Could not delete file from device storage")
                }
            }
            if (!mediaStoreRowExists(parsedUri)) {
                return@withContext DeleteVideoResult.Deleted
            }
            performDirectContentDelete(parsedUri)
        }

    private fun performDirectContentDelete(uri: Uri): DeleteVideoResult {
        return try {
            val deletedRows = context.contentResolver.delete(uri, null, null)
            if (deletedRows > 0 || !mediaStoreRowExists(uri)) {
                DeleteVideoResult.Deleted
            } else {
                DeleteVideoResult.Failed("Could not delete video from device storage")
            }
        } catch (securityException: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                securityException is RecoverableSecurityException
            ) {
                DeleteVideoResult.RequiresConfirmation(
                    intentSender = securityException.userAction.actionIntent.intentSender,
                    needsRetryAfterGrant = true,
                )
            } else {
                DeleteVideoResult.Failed("Storage permission denied while deleting video")
            }
        } catch (e: Exception) {
            DeleteVideoResult.Failed(e.localizedMessage ?: "Failed to delete video from device")
        }
    }

    private fun mediaStoreRowExists(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null,
            )?.use { cursor -> cursor.count > 0 } ?: false
        }.getOrDefault(false)
    }

    suspend fun finalizeDeletedVideo(id: String) = withContext(Dispatchers.IO) {
        val subs = dao.getSubtitlesForVideoOnce(id)
        subs.forEach { sub ->
            sub.localFilePath?.let { path ->
                runCatching { File(path).delete() }
            }
        }
        dao.deleteVideoById(id)
    }

    suspend fun removeVideo(id: String) = finalizeDeletedVideo(id)

    private fun detectSubtitleLangFromName(fileName: String): String? {
        val tokens = fileName.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        return when {
            tokens.any { it == "hi" || it == "hin" || it == "hindi" } -> "hi"
            tokens.any { it == "en" || it == "eng" || it == "english" } -> "en"
            else -> {
                val codes = listOf("es", "fr", "de", "ja", "ko", "pt", "zh")
                codes.firstOrNull { code -> code in tokens }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
