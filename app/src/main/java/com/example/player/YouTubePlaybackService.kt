package com.example.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import com.example.KinoPlayApp
import com.example.MainActivity
import com.example.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Foreground mediaPlayback service that keeps authorized YouTube audio active
 * when the screen is off or app is backgrounded, exposes Media3 MediaSession
 * controls on the lock screen / notification panel / Bluetooth headsets, and
 * acquires/releases partial WakeLock + WifiLock strictly while playing to
 * minimize battery consumption.
 */
@OptIn(UnstableApi::class)
class YouTubePlaybackService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: YouTubePlayerController
    private var mediaSession: MediaSession? = null
    private var playerAdapter: YouTubeMediaPlayerAdapter? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private var cachedArtworkUrl: String? = null
    private var cachedArtworkBitmap: Bitmap? = null
    private var artworkJob: Job? = null
    private var isForeground = false

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        controller = (application as KinoPlayApp).container.youTubeController

        val adapter = YouTubeMediaPlayerAdapter(controller)
        playerAdapter = adapter

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_YOUTUBE_PLAYER, true)
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        mediaSession = MediaSession.Builder(this, adapter)
            .setId("ajplayer_youtube_session")
            .setSessionActivity(sessionActivity)
            .build()

        serviceScope.launch {
            var lastNotifiedSignature: String? = null
            var lastArtworkRequestedUrl: String? = null
            controller.state.collect { ytState ->
                if (ytState.activeItem == null) {
                    lastNotifiedSignature = null
                    lastArtworkRequestedUrl = null
                    artworkJob?.cancel()
                    stopPlaybackService()
                    return@collect
                }
                val thumbUrl = ytState.currentThumbnailUrl
                if (!thumbUrl.isNullOrBlank() && thumbUrl != lastArtworkRequestedUrl) {
                    lastArtworkRequestedUrl = thumbUrl
                    artworkJob?.cancel()
                    artworkJob = serviceScope.launch {
                        val bmp = loadArtworkBitmap(thumbUrl)
                        if (bmp != null && lastArtworkRequestedUrl == thumbUrl) {
                            cachedArtworkUrl = thumbUrl
                            cachedArtworkBitmap = bmp
                            val latest = controller.state.value
                            if (latest.activeItem != null) {
                                updateNotification(latest)
                            }
                        } else if (bmp == null && lastArtworkRequestedUrl == thumbUrl) {
                            // Allow retry on a subsequent track/state update if network hiccuped
                            lastArtworkRequestedUrl = null
                        }
                    }
                }
                // Only update MediaSession + Notification when state/metadata meaningfully changes
                // (ignore raw 500ms progress ticks; PositionSupplier extrapolates smoothly!)
                val signature = buildString {
                    append(ytState.activeItem.id)
                    append('|').append(ytState.currentVideoId.orEmpty())
                    append('|').append(ytState.currentVideoTitle.orEmpty())
                    append('|').append(ytState.currentChannelName.orEmpty())
                    append('|').append(ytState.isPlaying)
                    append('|').append(ytState.isBuffering)
                    append('|').append(ytState.isTransitioning)
                    append('|').append(ytState.backgroundAudioAllowed)
                    append('|').append(ytState.playlistIndex)
                    append('|').append(ytState.playlistSize)
                    append('|').append(ytState.playbackSpeed)
                    append('|').append(ytState.durationSeconds.toInt())
                    append('|').append(cachedArtworkUrl.orEmpty())
                }
                if (signature != lastNotifiedSignature) {
                    lastNotifiedSignature = signature
                    adapter.syncState(ytState)
                    updatePowerLocks(ytState)
                    updateNotification(ytState)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> controller.togglePlayPause()
            ACTION_PREV -> controller.previousVideo()
            ACTION_NEXT -> controller.nextVideo()
            ACTION_STOP -> {
                controller.closeAndStop()
                stopPlaybackService()
                return START_NOT_STICKY
            }
            else -> {
                // Always enter foreground promptly when started via startForegroundService
                val current = controller.state.value
                promoteToForeground(buildNotification(current))
                updatePowerLocks(current)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        val ytState = controller.state.value
        if (!ytState.shouldKeepPlaybackAlive) {
            stopPlaybackService()
        }
    }

    override fun onDestroy() {
        artworkJob?.cancel()
        releasePowerLocks()
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        playerAdapter = null
        cachedArtworkBitmap = null
        if (::controller.isInitialized) {
            controller.onServiceDestroyed()
        }
        super.onDestroy()
    }

    private fun promoteToForeground(notification: Notification) {
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
            isForeground = true
        }
    }

    private fun updateNotification(ytState: YouTubePlaybackState) {
        val notification = buildNotification(ytState)
        val manager = getSystemService(NotificationManager::class.java)
        if (ytState.shouldKeepPlaybackAlive && ytState.backgroundAudioAllowed) {
            if (!isForeground) {
                promoteToForeground(notification)
            } else {
                manager?.notify(NOTIFICATION_ID, notification)
            }
        } else {
            // Detach foreground lock when paused so Android can reclaim resources & user can swipe away
            if (isForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
                isForeground = false
            }
            manager?.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun stopPlaybackService() {
        releasePowerLocks()
        val manager = getSystemService(NotificationManager::class.java)
        manager?.cancel(NOTIFICATION_ID)
        if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        stopSelf()
    }

    private fun updatePowerLocks(ytState: YouTubePlaybackState) {
        val shouldHoldLocks = ytState.shouldKeepPlaybackAlive &&
            ytState.backgroundAudioAllowed
        if (shouldHoldLocks) {
            acquirePowerLocks()
        } else {
            releasePowerLocks()
        }
    }

    private fun acquirePowerLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AJPlayer:YouTubeBgAudio")?.apply {
                setReferenceCounted(false)
            }
        }
        wakeLock?.let { wl ->
            if (!wl.isHeld) {
                // Bounded timeout prevents runaway battery drain if process stalls
                wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }

        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "AJPlayer:YouTubeBgWifi")?.apply {
                setReferenceCounted(false)
            }
        }
        wifiLock?.let { wfl ->
            if (!wfl.isHeld) {
                wfl.acquire()
            }
        }
    }

    private fun releasePowerLocks() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        runCatching {
            wifiLock?.let { if (it.isHeld) it.release() }
        }
    }

    private fun buildNotification(ytState: YouTubePlaybackState): Notification {
        val item = ytState.activeItem
        val title = ytState.currentVideoTitle?.takeIf { it.isNotBlank() }
            ?: item?.title
            ?: getString(R.string.app_name)
        val subtitle = buildString {
            val channel = ytState.currentChannelName
            if (ytState.isPlaylistActive && ytState.playlistSize > 0) {
                append("Playlist ${ytState.playlistIndex + 1}/${ytState.playlistSize}")
                if (channel != null) append(" • $channel")
            } else {
                append(channel ?: "YouTube Audio")
            }
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_YOUTUBE_PLAYER, true)
        }
        val contentPending = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val prevAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_media_previous,
            "Previous",
            actionPendingIntent(ACTION_PREV, REQ_PREV),
        ).build()

        val playPauseAction = NotificationCompat.Action.Builder(
            if (ytState.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (ytState.isPlaying) "Pause" else "Play",
            actionPendingIntent(ACTION_PLAY_PAUSE, REQ_PLAY_PAUSE),
        ).build()

        val nextAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_media_next,
            "Next",
            actionPendingIntent(ACTION_NEXT, REQ_NEXT),
        ).build()

        val stopAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Close",
            actionPendingIntent(ACTION_STOP, REQ_STOP),
        ).build()

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText(
                when {
                    ytState.isPlaying -> "Playing in background"
                    ytState.isBuffering || ytState.isTransitioning -> "Loading next track"
                    else -> "Paused"
                }
            )
            .setContentIntent(contentPending)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(ytState.shouldKeepPlaybackAlive)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(stopAction)

        cachedArtworkBitmap?.let { builder.setLargeIcon(it) }

        mediaSession?.let { session ->
            builder.setStyle(
                MediaStyleNotificationHelper.MediaStyle(session)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        }

        return builder.build()
    }

    private fun actionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, YouTubePlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private suspend fun loadArtworkBitmap(urlString: String): Bitmap? = withContext(Dispatchers.IO) {
        if (!urlString.startsWith("https://")) return@withContext null
        runCatching {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "YouTube Background Audio",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Lock screen and notification controls for authorized YouTube audio playback"
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    /**
     * Bridges YouTubePlayerController into a Media3 Player so lock screen,
     * System Media Controls, and Bluetooth AVRCP headset buttons work seamlessly.
     */
    private class YouTubeMediaPlayerAdapter(
        private val controller: YouTubePlayerController,
    ) : SimpleBasePlayer(Looper.getMainLooper()) {

        private var latestState: YouTubePlaybackState = controller.state.value

        fun syncState(newState: YouTubePlaybackState) {
            latestState = newState
            invalidateState()
        }

        override fun getState(): State {
            val s = latestState
            val item = s.activeItem
            val durationUs = if (s.durationSeconds > 0f) {
                (s.durationSeconds * 1_000_000f).toLong()
            } else {
                C.TIME_UNSET
            }
            val positionMs = (s.currentSeconds * 1000f).toLong().coerceAtLeast(0L)

            val metadata = MediaMetadata.Builder()
                .setTitle(s.currentVideoTitle ?: item?.title ?: "YouTube")
                .setArtist(s.currentChannelName ?: "YouTube")
                .build()

            val commands = Player.Commands.Builder()
                .addAll(
                    COMMAND_PLAY_PAUSE,
                    COMMAND_STOP,
                    COMMAND_GET_CURRENT_MEDIA_ITEM,
                    COMMAND_GET_METADATA,
                    COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    COMMAND_SET_SPEED_AND_PITCH,
                )
                .apply {
                    if (s.isPlaylistActive) {
                        add(COMMAND_SEEK_TO_NEXT)
                        add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                        add(COMMAND_SEEK_TO_PREVIOUS)
                        add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    }
                }
                .build()

            val playlistData = if (item != null) {
                listOf(
                    MediaItemData.Builder(item.id)
                        .setMediaItem(
                            MediaItem.Builder()
                                .setMediaId(item.id)
                                .setMediaMetadata(metadata)
                                .build()
                        )
                        .setMediaMetadata(metadata)
                        .setDurationUs(durationUs)
                        .setIsSeekable(s.durationSeconds > 0f)
                        .build()
                )
            } else {
                emptyList()
            }

            val playbackState = when {
                item == null -> STATE_IDLE
                s.isBuffering || s.isTransitioning -> STATE_BUFFERING
                else -> STATE_READY
            }

            val builder = State.Builder()
                .setAvailableCommands(commands)
                .setPlayWhenReady(s.shouldKeepPlaybackAlive, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(playbackState)
                .setPlaybackParameters(PlaybackParameters(s.playbackSpeed))
                .setPlaylist(playlistData)

            if (playlistData.isNotEmpty()) {
                builder.setCurrentMediaItemIndex(0)
                val supplier = if (s.isPlaying) {
                    PositionSupplier.getExtrapolating(positionMs, s.playbackSpeed)
                } else {
                    PositionSupplier.getConstant(positionMs)
                }
                builder.setContentPositionMs(supplier)
            }

            return builder.build()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            if (playWhenReady) controller.play() else controller.pause()
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(
            mediaItemIndex: Int,
            positionMs: Long,
            seekCommand: Int,
        ): ListenableFuture<*> {
            when (seekCommand) {
                COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> controller.nextVideo()
                COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> controller.previousVideo()
                else -> controller.seekTo((positionMs / 1000f).coerceAtLeast(0f))
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleSetPlaybackParameters(
            playbackParameters: PlaybackParameters,
        ): ListenableFuture<*> {
            controller.setPlaybackSpeed(playbackParameters.speed)
            return Futures.immediateVoidFuture()
        }

        override fun handleStop(): ListenableFuture<*> {
            controller.closeAndStop()
            return Futures.immediateVoidFuture()
        }
    }

    companion object {
        private const val CHANNEL_ID = "ajplayer_youtube_bg_audio"
        private const val NOTIFICATION_ID = 1002
        private const val WAKE_LOCK_TIMEOUT_MS = 4 * 60 * 60 * 1000L // 4 hours max safety cap

        const val EXTRA_OPEN_YOUTUBE_PLAYER = "extra_open_youtube_player"
        const val ACTION_PLAY_PAUSE = "com.example.player.YT_PLAY_PAUSE"
        const val ACTION_PREV = "com.example.player.YT_PREV"
        const val ACTION_NEXT = "com.example.player.YT_NEXT"
        const val ACTION_STOP = "com.example.player.YT_STOP"

        private const val REQ_OPEN_APP = 200
        private const val REQ_PLAY_PAUSE = 201
        private const val REQ_PREV = 202
        private const val REQ_NEXT = 203
        private const val REQ_STOP = 204

        fun startOrUpdate(context: Context) {
            val intent = Intent(context, YouTubePlaybackService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, YouTubePlaybackService::class.java))
            }
        }
    }
}
