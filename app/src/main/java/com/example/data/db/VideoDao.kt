package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoDao {

    @Query("SELECT * FROM videos ORDER BY isFeatured DESC, lastPlayedAtMs DESC, addedAtMs DESC")
    fun observeAllVideos(): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos WHERE downloadStatus IN ('DOWNLOADED', 'DOWNLOADING', 'QUEUED', 'FAILED') ORDER BY addedAtMs DESC")
    fun observeDownloads(): Flow<List<VideoEntity>>

    @Query("SELECT * FROM videos WHERE id = :id LIMIT 1")
    fun observeVideoById(id: String): Flow<VideoEntity?>

    @Query("SELECT * FROM videos WHERE id = :id LIMIT 1")
    suspend fun getVideoById(id: String): VideoEntity?

    @Query("SELECT * FROM videos")
    suspend fun getAllVideosOnce(): List<VideoEntity>

    @Query("SELECT COUNT(*) FROM videos")
    suspend fun countVideos(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideos(videos: List<VideoEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVideo(video: VideoEntity)

    @Update
    suspend fun updateVideo(video: VideoEntity)

    @Query("UPDATE videos SET lastPositionMs = :positionMs, durationMs = CASE WHEN :durationMs > 0 THEN :durationMs ELSE durationMs END, lastPlayedAtMs = :playedAtMs, syncStatus = :syncStatus WHERE id = :id")
    suspend fun updatePlaybackProgress(
        id: String,
        positionMs: Long,
        durationMs: Long,
        playedAtMs: Long,
        syncStatus: String,
    )

    @Query("UPDATE videos SET downloadStatus = :status, downloadedBytes = :downloadedBytes, estimatedSizeBytes = CASE WHEN :totalBytes > 0 THEN :totalBytes ELSE estimatedSizeBytes END, localFilePath = :localPath, syncStatus = :syncStatus WHERE id = :id")
    suspend fun updateDownloadState(
        id: String,
        status: String,
        downloadedBytes: Long,
        totalBytes: Long,
        localPath: String?,
        syncStatus: String,
    )

    @Query("UPDATE videos SET preferredAudioLang = :audioLang WHERE id = :id")
    suspend fun updatePreferredAudioLang(id: String, audioLang: String)

    @Query("UPDATE videos SET preferredSubtitleLang = :subLang, subtitleOffsetMs = :offsetMs WHERE id = :id")
    suspend fun updateSubtitlePrefs(id: String, subLang: String, offsetMs: Long)

    @Query("UPDATE videos SET playbackSpeed = :speed WHERE id = :id")
    suspend fun updatePlaybackSpeed(id: String, speed: Float)

    @Query("UPDATE videos SET syncStatus = :syncStatus, lastSyncedAtMs = :syncedAtMs WHERE id = :id")
    suspend fun updateSyncState(id: String, syncStatus: String, syncedAtMs: Long)

    @Query("DELETE FROM videos WHERE id = :id")
    suspend fun deleteVideoById(id: String)

    // Subtitles
    @Query("SELECT * FROM subtitles WHERE videoId = :videoId ORDER BY isUserImported DESC, label ASC")
    fun observeSubtitlesForVideo(videoId: String): Flow<List<SubtitleEntity>>

    @Query("SELECT * FROM subtitles WHERE videoId = :videoId ORDER BY isUserImported DESC, label ASC")
    suspend fun getSubtitlesForVideoOnce(videoId: String): List<SubtitleEntity>

    @Query("SELECT * FROM subtitles")
    fun observeAllSubtitles(): Flow<List<SubtitleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubtitles(subtitles: List<SubtitleEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSubtitle(subtitle: SubtitleEntity)

    @Query("UPDATE subtitles SET localFilePath = :localPath, isSyncedOffline = :synced WHERE id = :id")
    suspend fun updateSubtitleOfflineState(id: String, localPath: String?, synced: Boolean)
}
