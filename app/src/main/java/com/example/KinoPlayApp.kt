package com.example

import android.app.Application
import com.example.data.VideoRepository
import com.example.data.db.KinoPlayDatabase
import com.example.data.download.OfflineDownloadManager
import com.example.data.prefs.PlayerPreferences
import com.example.data.youtube.YouTubeRepository
import com.example.player.KinoPlayEngine
import com.example.player.YouTubePlayerController

class AppContainer(application: Application) {
    val database: KinoPlayDatabase = KinoPlayDatabase.getInstance(application)
    val preferences: PlayerPreferences = PlayerPreferences(application)
    val downloadManager: OfflineDownloadManager = OfflineDownloadManager(application, database.videoDao())
    val repository: VideoRepository = VideoRepository(application, database.videoDao(), downloadManager)
    val youTubeRepository: YouTubeRepository = YouTubeRepository(database.youTubeDao())
    val playerEngine: KinoPlayEngine = KinoPlayEngine(application)
    val youTubeController: YouTubePlayerController = YouTubePlayerController(application)
}

class KinoPlayApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
