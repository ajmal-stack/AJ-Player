package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "subtitles",
    foreignKeys = [
        ForeignKey(
            entity = VideoEntity::class,
            parentColumns = ["id"],
            childColumns = ["videoId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("videoId")],
)
data class SubtitleEntity(
    @PrimaryKey val id: String,
    val videoId: String,
    val languageCode: String,
    val label: String,
    val remoteUrl: String? = null,
    val localFilePath: String? = null,
    val isSyncedOffline: Boolean = false,
    val isUserImported: Boolean = false,
)
