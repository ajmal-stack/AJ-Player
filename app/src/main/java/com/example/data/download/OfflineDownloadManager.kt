package com.example.data.download

import android.content.Context
import android.net.Uri
import com.example.data.db.VideoDao
import com.example.data.model.SyncStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

data class ActiveDownloadProgress(
    val videoId: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Pure offline synchronization & verification manager.
 * Verifies that imported local video URIs and paired subtitle files remain readable on disk
 * and keeps Room playback progress & subtitle metadata synchronized locally.
 */
class OfflineDownloadManager(
    private val context: Context,
    private val dao: VideoDao,
) {
    private val subtitleDir: File
        get() = File(context.filesDir, "offline_subtitles").apply { mkdirs() }

    private val _progressMap = MutableStateFlow<Map<String, ActiveDownloadProgress>>(emptyMap())
    val progressMap: StateFlow<Map<String, ActiveDownloadProgress>> = _progressMap.asStateFlow()

    private val _isSyncingAll = MutableStateFlow(false)
    val isSyncingAll: StateFlow<Boolean> = _isSyncingAll.asStateFlow()

    private val _lastSyncMessage = MutableStateFlow<String?>(null)
    val lastSyncMessage: StateFlow<String?> = _lastSyncMessage.asStateFlow()

    suspend fun getTotalOfflineStorageBytes(): Long = withContext(Dispatchers.IO) {
        subtitleDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    suspend fun getOfflineSubtitleCount(): Int = withContext(Dispatchers.IO) {
        subtitleDir.listFiles()?.count { it.isFile && it.length() > 0L } ?: 0
    }

    suspend fun syncAllOfflineData(onComplete: (Long) -> Unit) = withContext(Dispatchers.IO) {
        if (_isSyncingAll.value) return@withContext
        _isSyncingAll.value = true
        _lastSyncMessage.value = "Verifying local videos & subtitles…"
        try {
            val videos = dao.getAllVideosOnce()
            var verifiedVideos = 0
            var verifiedSubs = 0
            var missingVideos = 0
            val now = System.currentTimeMillis()

            for (video in videos) {
                val isReadable = checkUriReadable(video.localFilePath ?: video.streamUrl)
                if (isReadable) verifiedVideos++ else missingVideos++

                val subs = dao.getSubtitlesForVideoOnce(video.id)
                for (sub in subs) {
                    val path = sub.localFilePath
                    val subExists = !path.isNullOrBlank() && File(path).let { it.exists() && it.length() > 0L }
                    if (sub.isSyncedOffline != subExists) {
                        dao.updateSubtitleOfflineState(sub.id, path, subExists)
                    }
                    if (subExists) verifiedSubs++
                }

                val finalStatus = if (isReadable) SyncStatus.OFFLINE_ONLY else SyncStatus.PENDING
                if (video.syncStatus != finalStatus.name) {
                    dao.updateSyncState(video.id, finalStatus.name, now)
                }
            }

            val completedAt = System.currentTimeMillis()
            onComplete(completedAt)
            _lastSyncMessage.value = if (missingVideos > 0) {
                "Verified $verifiedVideos videos • $missingVideos missing • $verifiedSubs subtitles ready"
            } else {
                "Verified $verifiedVideos local videos • $verifiedSubs subtitles synced"
            }
        } catch (e: Exception) {
            _lastSyncMessage.value = "Verification interrupted: ${e.localizedMessage ?: "try again"}"
        } finally {
            _isSyncingAll.value = false
        }
    }

    fun clearSyncMessage() {
        _lastSyncMessage.value = null
    }

    private fun checkUriReadable(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return runCatching {
            if (uriString.startsWith("content://")) {
                context.contentResolver.openFileDescriptor(Uri.parse(uriString), "r")?.use { true } ?: false
            } else {
                val f = File(uriString.removePrefix("file://"))
                f.exists() && f.length() > 0L
            }
        }.getOrDefault(false)
    }
}
