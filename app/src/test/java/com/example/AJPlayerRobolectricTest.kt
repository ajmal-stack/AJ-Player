package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.KinoPlayDatabase
import com.example.data.db.VideoEntity
import com.example.data.db.YouTubeItemEntity
import com.example.data.model.SyncStatus
import com.example.data.youtube.YouTubeUrlParser
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AJPlayerRobolectricTest {

    private lateinit var context: Context
    private lateinit var database: KinoPlayDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, KinoPlayDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun appName_and_newIntentFilters_areConfigured() {
        assertEquals("AJ Player", context.getString(R.string.app_name))

        val pm = context.packageManager
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            `package` = context.packageName
        }
        assertTrue(pm.queryIntentActivities(sendIntent, 0).isNotEmpty())

        val viewVideoIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://media/external/video/media/42"), "video/mp4")
            `package` = context.packageName
        }
        assertTrue(pm.queryIntentActivities(viewVideoIntent, 0).isNotEmpty())
    }

    @Test
    fun youTubeUrlParser_handlesPlaylistWatchAndSharedText() {
        val playlistOnly = YouTubeUrlParser.parse("https://www.youtube.com/playlist?list=PL1234567890abcdef")
        assertNotNull(playlistOnly)
        assertTrue(playlistOnly!!.isPlaylist)
        assertEquals("PL1234567890abcdef", playlistOnly.playlistId)

        val watchInList = YouTubeUrlParser.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL1234567890abcdef&index=3")
        assertNotNull(watchInList)
        assertTrue(watchInList!!.isPlaylist)
        assertEquals("dQw4w9WgXcQ", watchInList.videoId)
        assertEquals(2, watchInList.startIndex)

        val shared = YouTubeUrlParser.extractSupportedLink("Check this out: https://youtu.be/dQw4w9WgXcQ!")
        assertNotNull(shared)
        assertFalse(shared!!.isPlaylist)
        assertEquals("dQw4w9WgXcQ", shared.videoId)
    }

    @Test
    fun roomDatabase_persistsYouTubePlaylistMetadataUpdates() = runTest {
        val dao = database.youTubeDao()
        val initial = YouTubeItemEntity(
            id = "yt_p_PL1234567890",
            title = "YouTube Playlist (PL123456)",
            channelName = "Playlist",
            sourceUrl = "https://www.youtube.com/playlist?list=PL1234567890",
            videoId = null,
            playlistId = "PL1234567890",
            isPlaylist = true,
            thumbnailUrl = null,
            startIndex = 0,
            addedAtMs = 1_000L,
            lastPlayedAtMs = 1_000L,
        )
        dao.upsertItem(initial)

        dao.updateMetadata(
            id = initial.id,
            title = "Focus Coding Mix",
            channelName = "Lofi Studio",
            thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
        )

        val saved = dao.getItemById(initial.id)
        assertNotNull(saved)
        assertEquals("Focus Coding Mix", saved?.title)
        assertEquals("Lofi Studio", saved?.channelName)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", saved?.thumbnailUrl)
    }

    @Test
    fun roomDatabase_savesAndResetsVideoPlaybackProgress() = runTest {
        val dao = database.videoDao()
        val video = VideoEntity(
            id = "ms_99",
            title = "Sample Movie",
            subtitle = "Movies • MP4",
            description = "Local test video",
            category = "Movies",
            streamUrl = "content://media/external/video/media/99",
            downloadUrl = "content://media/external/video/media/99",
            localFilePath = "content://media/external/video/media/99",
            posterResName = "img_hero_cosmos",
            durationMs = 120_000L,
            estimatedSizeBytes = 10_000_000L,
            downloadedBytes = 10_000_000L,
            downloadStatus = "DOWNLOADED",
            syncStatus = SyncStatus.OFFLINE_ONLY.name,
            resolutionBadge = "1080P • MP4",
            isLocalImport = true,
        )
        dao.insertVideos(listOf(video))

        dao.updatePlaybackProgress(
            id = video.id,
            positionMs = 45_000L,
            durationMs = 120_000L,
            playedAtMs = 5_000L,
            syncStatus = SyncStatus.OFFLINE_ONLY.name,
        )
        assertEquals(45_000L, dao.getVideoById(video.id)?.lastPositionMs)

        // Mark watched resets progress cleanly
        dao.updatePlaybackProgress(
            id = video.id,
            positionMs = 0L,
            durationMs = 120_000L,
            playedAtMs = 6_000L,
            syncStatus = SyncStatus.OFFLINE_ONLY.name,
        )
        assertEquals(0L, dao.getVideoById(video.id)?.lastPositionMs)
    }
}
