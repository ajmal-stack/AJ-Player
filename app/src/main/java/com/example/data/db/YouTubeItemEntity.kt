package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "youtube_items")
data class YouTubeItemEntity(
    @PrimaryKey val id: String,
    val title: String,
    val channelName: String = "",
    val sourceUrl: String,
    val videoId: String? = null,
    val playlistId: String? = null,
    val isPlaylist: Boolean = false,
    val thumbnailUrl: String? = null,
    val startIndex: Int = 0,
    val addedAtMs: Long = System.currentTimeMillis(),
    val lastPlayedAtMs: Long = 0L,
) {
    val openExternallyUrl: String
        get() = when {
            isPlaylist && !playlistId.isNullOrBlank() && !videoId.isNullOrBlank() ->
                "https://www.youtube.com/watch?v=$videoId&list=$playlistId"
            isPlaylist && !playlistId.isNullOrBlank() ->
                "https://www.youtube.com/playlist?list=$playlistId"
            !videoId.isNullOrBlank() ->
                "https://www.youtube.com/watch?v=$videoId"
            else -> sourceUrl
        }
}
