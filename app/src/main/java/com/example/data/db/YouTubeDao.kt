package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface YouTubeDao {

    @Query("SELECT * FROM youtube_items ORDER BY lastPlayedAtMs DESC, addedAtMs DESC")
    fun observeAllItems(): Flow<List<YouTubeItemEntity>>

    @Query("SELECT * FROM youtube_items WHERE id = :id LIMIT 1")
    suspend fun getItemById(id: String): YouTubeItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: YouTubeItemEntity)

    @Query("UPDATE youtube_items SET lastPlayedAtMs = :playedAtMs WHERE id = :id")
    suspend fun updateLastPlayed(id: String, playedAtMs: Long)

    @Query("UPDATE youtube_items SET title = :title, channelName = :channelName, thumbnailUrl = COALESCE(:thumbnailUrl, thumbnailUrl) WHERE id = :id")
    suspend fun updateMetadata(
        id: String,
        title: String,
        channelName: String,
        thumbnailUrl: String?,
    )

    @Query("DELETE FROM youtube_items WHERE id = :id")
    suspend fun deleteItemById(id: String)
}
