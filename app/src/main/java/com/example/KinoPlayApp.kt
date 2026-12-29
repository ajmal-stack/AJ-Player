package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import com.example.data.VideoRepository
import com.example.data.db.KinoPlayDatabase
import com.example.data.download.OfflineDownloadManager
import com.example.data.prefs.PlayerPreferences
import com.example.data.scanner.LocalMediaScanner
import com.example.data.youtube.YouTubeRepository
import com.example.player.KinoPlayEngine
import com.example.player.YouTubePlayerController

class AppContainer(val application: Application) {
    val database: KinoPlayDatabase by lazy { KinoPlayDatabase.getInstance(application) }
    val preferences: PlayerPreferences by lazy { PlayerPreferences(application) }
    val downloadManager: OfflineDownloadManager by lazy {
        OfflineDownloadManager(application, database.videoDao())
    }
    val repository: VideoRepository by lazy {
        VideoRepository(application, database.videoDao(), downloadManager)
    }
    val youTubeRepository: YouTubeRepository by lazy {
        YouTubeRepository(database.youTubeDao())
    }
    val playerEngine: KinoPlayEngine by lazy { KinoPlayEngine(application) }
    val youTubeController: YouTubePlayerController by lazy { YouTubePlayerController(application) }
}

class KinoPlayApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            val critical = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
            LocalMediaScanner.trimMemory(critical)
            if (::container.isInitialized && critical) {
                container.youTubeController.trimCaches()
            }
        }
    }
}
