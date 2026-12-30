package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.DownloadStatus
import com.example.data.model.SyncStatus

@Entity(tableName = "videos")
data class VideoEntity(
    @PrimaryKey val id: String,
    val title: String,
    val subtitle: String,
    val description: String,
    val category: String,
    val streamUrl: String,
    val downloadUrl: String,
    val localFilePath: String? = null,
    val posterResName: String = "img_hero_cosmos",
    val durationMs: Long = 0L,
    val lastPositionMs: Long = 0L,
    val estimatedSizeBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val downloadStatus: String = DownloadStatus.NOT_DOWNLOADED.name,
    val syncStatus: String = SyncStatus.SYNCED.name,
    val resolutionBadge: String = "1080p HD",
    val audioLanguagesCsv: String = "en",
    val subtitleLanguagesCsv: String = "en",
    val preferredAudioLang: String = "en",
    val preferredSubtitleLang: String = "en",
    val subtitleOffsetMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isFeatured: Boolean = false,
    val isLocalImport: Boolean = false,
    val lastPlayedAtMs: Long = 0L,
    val lastSyncedAtMs: Long = 0L,
    val addedAtMs: Long = System.currentTimeMillis(),
) {
    val downloadStatusEnum: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(downloadStatus) }.getOrDefault(DownloadStatus.NOT_DOWNLOADED)

    val syncStatusEnum: SyncStatus
        get() = runCatching { SyncStatus.valueOf(syncStatus) }.getOrDefault(SyncStatus.PENDING)

    val audioLanguages: List<String>
        get() = audioLanguagesCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }

    val subtitleLanguages: List<String>
        get() = subtitleLanguagesCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }

    val progressFraction: Float
        get() = if (durationMs > 0L) (lastPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val downloadFraction: Float
        get() = when (downloadStatusEnum) {
            DownloadStatus.DOWNLOADED -> 1f
            DownloadStatus.DOWNLOADING -> {
                if (estimatedSizeBytes > 0L) (downloadedBytes.toFloat() / estimatedSizeBytes.toFloat()).coerceIn(0.02f, 0.99f)
                else 0.1f
            }
            else -> 0f
        }

    fun isNewVideo(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (lastPlayedAtMs > 0L || lastPositionMs > 0L || addedAtMs <= 0L) return false
        val ageMs = nowMs - addedAtMs
        return ageMs in -FUTURE_SKEW_MS..NEW_VIDEO_WINDOW_MS
    }

    companion object {
        const val NEW_VIDEO_WINDOW_MS: Long = 7L * 24L * 60L * 60L * 1000L
        const val FUTURE_SKEW_MS: Long = 60L * 60L * 1000L
    }
}
