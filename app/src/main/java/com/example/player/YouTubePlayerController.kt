package com.example.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.db.YouTubeItemEntity
import com.example.data.youtube.YouTubeOEmbedMeta
import com.example.data.youtube.YouTubeRepository
import com.example.data.youtube.YouTubeUrlParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import android.util.LruCache
import org.json.JSONArray
import java.net.URLEncoder

data class YouTubePlaylistEntry(
    val index: Int,
    val videoId: String,
    val title: String,
    val channelName: String,
    val thumbnailUrl: String?,
    val isMetadataLoaded: Boolean = false,
)

data class YouTubePlaybackState(
    val activeItem: YouTubeItemEntity? = null,
    val isExpanded: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isTransitioning: Boolean = false,
    val isRepeatEnabled: Boolean = false,
    val isShuffleEnabled: Boolean = false,
    val isMuted: Boolean = false,
    val isReady: Boolean = false,
    val backgroundAudioAllowed: Boolean = true,
    val isInBackground: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val currentSeconds: Float = 0f,
    val durationSeconds: Float = 0f,
    val currentVideoId: String? = null,
    val currentVideoTitle: String? = null,
    val playlistIndex: Int = 0,
    val playlistSize: Int = 0,
    val playlistItems: List<YouTubePlaylistEntry> = emptyList(),
    val errorMessage: String? = null,
    val lastErrorCode: Int? = null,
) {
    val isPlaylistActive: Boolean
        get() = activeItem?.isPlaylist == true || playlistSize > 1

    val shouldKeepPlaybackAlive: Boolean
        get() = activeItem != null && (isPlaying || isBuffering || isTransitioning)

    val currentThumbnailUrl: String?
        get() = playlistItems.getOrNull(playlistIndex)?.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: currentVideoId?.takeIf { YouTubeUrlParser.isSafeVideoId(it) }?.let { YouTubeUrlParser.thumbnailUrlForVideo(it) }
            ?: activeItem?.thumbnailUrl

    val currentChannelName: String?
        get() = playlistItems.getOrNull(playlistIndex)?.channelName?.takeIf { it.isNotBlank() }
            ?: activeItem?.channelName?.takeIf { it.isNotBlank() }

    val progressFraction: Float
        get() = if (durationSeconds > 0f) (currentSeconds / durationSeconds).coerceIn(0f, 1f) else 0f

    val openExternallyUrl: String?
        get() {
            val vid = currentVideoId?.takeIf { YouTubeUrlParser.isSafeVideoId(it) }
            val pid = activeItem?.playlistId?.takeIf { YouTubeUrlParser.isSafePlaylistId(it) }
            return when {
                vid != null && pid != null -> "https://www.youtube.com/watch?v=$vid&list=$pid"
                vid != null -> "https://www.youtube.com/watch?v=$vid"
                pid != null -> "https://www.youtube.com/playlist?list=$pid"
                else -> activeItem?.openExternallyUrl
            }
        }
}

/**
 * Pure decision helpers for YouTube playlist lifecycle and error recovery.
 * Kept side-effect-free for deterministic JVM unit testing.
 */
internal object YouTubePlaybackGuards {
    const val MAX_CONSECUTIVE_PLAYLIST_SKIPS = 3

    fun shouldKeepAliveInBackground(
        backgroundAudioAllowed: Boolean,
        hasActiveItem: Boolean,
        isPlaying: Boolean,
        isBuffering: Boolean,
        isTransitioning: Boolean,
        isInBackground: Boolean,
    ): Boolean {
        if (!backgroundAudioAllowed || !hasActiveItem) return false
        return isPlaying || isBuffering || isTransitioning || !isInBackground
    }

    fun shouldRestoreSeekPosition(
        allowRestore: Boolean,
        lastKnownVideoId: String?,
        lastKnownSeconds: Float,
        currentVideoId: String?,
    ): Boolean {
        if (!allowRestore || lastKnownSeconds <= 3f) return false
        if (lastKnownVideoId.isNullOrBlank() || currentVideoId.isNullOrBlank()) return false
        return lastKnownVideoId == currentVideoId
    }

    fun shouldAutoSkipPlaylistError(
        errorCode: Int,
        isPlaylistActive: Boolean,
        playlistIndex: Int,
        playlistSize: Int,
        consecutiveErrors: Int,
    ): Boolean {
        if (!isPlaylistActive) return false
        if (consecutiveErrors >= MAX_CONSECUTIVE_PLAYLIST_SKIPS) return false
        // Skip only track-specific availability/embed errors (not invalid request/playlist ID = 2)
        val skippable = errorCode == 5 || errorCode == 100 || errorCode == 101 || errorCode == 150
        if (!skippable) return false
        return playlistSize <= 0 || playlistIndex < playlistSize - 1
    }

    fun shouldOpenExternalNavigation(
        isForMainFrame: Boolean,
        hasGesture: Boolean,
        isAllowedEmbed: Boolean,
        path: String?,
        host: String,
    ): Boolean {
        if (!isForMainFrame || !hasGesture) return false
        return !isAllowedEmbed || path?.startsWith("/watch") == true || host == "youtu.be"
    }

    fun hasTrackChanged(
        previousVideoId: String?,
        newVideoId: String?,
        isPlaylistActive: Boolean,
        previousPlaylistIndex: Int,
        newPlaylistIndex: Int,
    ): Boolean {
        if (!newVideoId.isNullOrBlank()) {
            return previousVideoId != null && previousVideoId != newVideoId
        }
        return isPlaylistActive && newPlaylistIndex >= 0 && newPlaylistIndex != previousPlaylistIndex
    }
}

class YouTubePlayerController(private val appContext: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val originHost = appContext.packageName.ifBlank { "com.aistudio.kinoplay.xhxgwq" }
    private val originUrl = "https://$originHost"

    private val _state = MutableStateFlow(YouTubePlaybackState())
    val state: StateFlow<YouTubePlaybackState> = _state.asStateFlow()

    var onMetadataDiscovered: ((YouTubeItemEntity, String) -> Unit)? = null
    var onPlaylistMetadataDiscovered: ((YouTubeItemEntity, String?, String?) -> Unit)? = null
    var onPlaybackStarted: (() -> Unit)? = null

    private var webView: KeepAliveWebView? = null
    private var loadedKey: String? = null
    private var pendingLoadHtml: String? = null
    private var lastKnownSeconds: Float = 0f
    private var lastKnownVideoId: String? = null
    private var allowPositionRestoreOnReady: Boolean = false
    private var userPaused: Boolean = false
    private var consecutiveErrorCount: Int = 0
    private var wasPlayingBeforeBackground: Boolean = false
    private var serviceStartedForSession: Boolean = false

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val metadataCache = LruCache<String, YouTubeOEmbedMeta>(200)
    private var playlistFetchJob: Job? = null
    private var transitionTimeoutJob: Job? = null
    private var cuedAutoPlayJob: Job? = null
    private var errorSkipJob: Job? = null
    private var lastPlaylistSignature: String = ""

    fun clearMetadataCache() {
        metadataCache.evictAll()
    }

    fun trimCaches() {
        metadataCache.trimToSize(50)
    }

    fun onServiceDestroyed() {
        serviceStartedForSession = false
    }

    private val audioFocusHelper = YouTubeAudioFocusHelper(
        context = appContext,
        onPauseForInterruption = {
            pause()
        },
    )

    /**
     * WebView subclass that keeps active media playing during screen lock / app background
     * strictly when background playback is authorized by the user.
     */
    private class KeepAliveWebView(context: Context) : WebView(context) {
        @Volatile
        var keepAliveInBackground: Boolean = false

        override fun onWindowVisibilityChanged(visibility: Int) {
            if (keepAliveInBackground && visibility != View.VISIBLE) {
                super.onWindowVisibilityChanged(View.VISIBLE)
            } else {
                super.onWindowVisibilityChanged(visibility)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(context: Context): WebView {
        webView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }

        val created = KeepAliveWebView(context.applicationContext).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            val st = _state.value
            keepAliveInBackground = YouTubePlaybackGuards.shouldKeepAliveInBackground(
                backgroundAudioAllowed = st.backgroundAudioAllowed,
                hasActiveItem = st.activeItem != null,
                isPlaying = st.isPlaying,
                isBuffering = st.isBuffering,
                isTransitioning = st.isTransitioning,
                isInBackground = st.isInBackground,
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadWithOverviewMode = true
                useWideViewPort = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                setSupportMultipleWindows(false)
            }
            addJavascriptInterface(PlayerBridge(), "AJYouTubeBridge")
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    val isForMainFrame = request.isForMainFrame
                    val hasGesture = request.hasGesture()
                    if (scheme != "https") {
                        // Block non-HTTPS navigations inside WebView; only launch external HTTP links on user tap
                        if (scheme == "http" && isForMainFrame && hasGesture) {
                            openExternalUrl(uri.toString())
                        }
                        return true
                    }
                    val host = uri.host?.lowercase().orEmpty()
                    val isAllowedEmbed = host == originHost.lowercase() ||
                        isDomainOrSubdomain(host, "youtube.com") ||
                        isDomainOrSubdomain(host, "youtube-nocookie.com") ||
                        isDomainOrSubdomain(host, "googlevideo.com") ||
                        isDomainOrSubdomain(host, "ytimg.com") ||
                        isDomainOrSubdomain(host, "google.com")
                    val path = uri.path
                    if (isAllowedEmbed && path?.startsWith("/embed") == true) {
                        return false
                    }
                    if (!isForMainFrame) {
                        // Never allow background subframes to hijack playback by launching external apps
                        return !isAllowedEmbed || path?.startsWith("/watch") == true || host == "youtu.be"
                    }
                    return if (
                        YouTubePlaybackGuards.shouldOpenExternalNavigation(
                            isForMainFrame = isForMainFrame,
                            hasGesture = hasGesture,
                            isAllowedEmbed = isAllowedEmbed,
                            path = path,
                            host = host,
                        )
                    ) {
                        openExternalUrl(uri.toString())
                        true
                    } else {
                        !isAllowedEmbed || path?.startsWith("/watch") == true || host == "youtu.be"
                    }
                }
            }
        }
        webView = created
        pendingLoadHtml?.let { html ->
            pendingLoadHtml = null
            created.loadDataWithBaseURL(originUrl, html, "text/html", "UTF-8", null)
        }
        return created
    }

    fun playItem(item: YouTubeItemEntity, expand: Boolean = true) {
        onPlaybackStarted?.invoke()
        audioFocusHelper.registerNoisyReceiver()
        cancelTransientJobs()
        userPaused = false
        consecutiveErrorCount = 0

        val key = "${item.id}_${item.videoId.orEmpty()}_${item.playlistId.orEmpty()}_${item.startIndex}"
        val isSameLoaded = key == loadedKey && _state.value.activeItem?.id == item.id && webView != null

        if (!isSameLoaded) {
            lastKnownSeconds = 0f
            lastKnownVideoId = item.videoId
            allowPositionRestoreOnReady = false
            serviceStartedForSession = false
            playlistFetchJob?.cancel()
            lastPlaylistSignature = ""
        }

        _state.update {
            it.copy(
                activeItem = item,
                isExpanded = expand,
                errorMessage = null,
                lastErrorCode = null,
                isBuffering = !isSameLoaded,
                isTransitioning = !isSameLoaded && item.isPlaylist,
                currentVideoId = item.videoId ?: it.currentVideoId.takeIf { isSameLoaded },
                currentVideoTitle = item.title,
                currentSeconds = if (isSameLoaded) it.currentSeconds else 0f,
                durationSeconds = if (isSameLoaded) it.durationSeconds else 0f,
                playlistIndex = if (isSameLoaded) it.playlistIndex else item.startIndex.coerceAtLeast(0),
                playlistSize = if (isSameLoaded) it.playlistSize else 0,
                playlistItems = if (isSameLoaded) it.playlistItems else emptyList(),
            )
        }
        if (!isSameLoaded && item.isPlaylist) {
            scheduleTransitionTimeout()
        }
        syncKeepAliveFlag()

        if (isSameLoaded) {
            play()
            return
        }

        loadedKey = key
        val html = buildEmbedHtml(item)
        mainHandler.post {
            val wv = webView
            if (wv != null) {
                wv.loadDataWithBaseURL(originUrl, html, "text/html", "UTF-8", null)
            } else {
                pendingLoadHtml = html
            }
        }
    }

    fun reload() {
        val currentState = _state.value
        val current = currentState.activeItem ?: return
        val reloadItem = if (current.isPlaylist) {
            // Preserve the current song index instead of restarting the playlist from track 1
            val currentEntryVid = currentState.playlistItems.getOrNull(currentState.playlistIndex)?.videoId
                ?: currentState.currentVideoId
            current.copy(
                startIndex = currentState.playlistIndex.coerceAtLeast(0),
                videoId = currentEntryVid ?: current.videoId,
            )
        } else {
            current
        }
        val preserveSec = lastKnownSeconds
        val preserveVid = currentState.currentVideoId
        loadedKey = null
        playItem(reloadItem, expand = currentState.isExpanded)
        if (!current.isPlaylist && preserveSec > 3f && !preserveVid.isNullOrBlank()) {
            lastKnownSeconds = preserveSec
            lastKnownVideoId = preserveVid
            allowPositionRestoreOnReady = true
        }
    }

    fun minimize() {
        if (_state.value.activeItem != null) {
            _state.update { it.copy(isExpanded = false) }
        }
    }

    fun expand() {
        if (_state.value.activeItem != null) {
            _state.update { it.copy(isExpanded = true) }
        }
    }

    fun closeAndStop() {
        cancelTransientJobs()
        playlistFetchJob?.cancel()
        loadedKey = null
        pendingLoadHtml = null
        lastKnownSeconds = 0f
        lastKnownVideoId = null
        allowPositionRestoreOnReady = false
        userPaused = false
        consecutiveErrorCount = 0
        wasPlayingBeforeBackground = false
        serviceStartedForSession = false
        lastPlaylistSignature = ""
        audioFocusHelper.unregisterNoisyReceiver()
        YouTubePlaybackService.stop(appContext)
        mainHandler.post {
            webView?.apply {
                keepAliveInBackground = false
                runJs("try { if (window.stopProgressLoop) stopProgressLoop(); if (player && player.stopVideo) player.stopVideo(); } catch(e) {}")
                loadUrl("about:blank")
            }
        }
        val preserveSetting = _state.value.backgroundAudioAllowed
        _state.value = YouTubePlaybackState(backgroundAudioAllowed = preserveSetting)
    }

    fun play() {
        userPaused = false
        cancelTransientJobs()
        onPlaybackStarted?.invoke()
        audioFocusHelper.registerNoisyReceiver()
        syncKeepAliveFlag()
        ensureBackgroundServiceIfNeeded()
        val intervalMs = if (_state.value.isInBackground) 2000 else 500
        runJs("try { if (window.setPollingInterval) setPollingInterval($intervalMs); if (player && player.playVideo) player.playVideo(); } catch(e) {}")
    }

    fun pause() {
        userPaused = true
        wasPlayingBeforeBackground = false
        cancelTransientJobs()
        _state.update { it.copy(isTransitioning = false) }
        syncKeepAliveFlag()
        runJs("try { if (player && player.pauseVideo) player.pauseVideo(); } catch(e) {}")
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying || _state.value.isTransitioning) pause() else play()
    }

    fun seekTo(seconds: Float) {
        val safe = seconds.coerceAtLeast(0f)
        lastKnownSeconds = safe
        lastKnownVideoId = _state.value.currentVideoId
        allowPositionRestoreOnReady = false
        runJs("try { if (player && player.seekTo) player.seekTo($safe, true); } catch(e) {}")
        _state.update { it.copy(currentSeconds = safe) }
    }

    fun seekBy(deltaSeconds: Float) {
        val current = _state.value.currentSeconds
        val duration = _state.value.durationSeconds
        val target = if (duration > 0f) {
            (current + deltaSeconds).coerceIn(0f, duration)
        } else {
            (current + deltaSeconds).coerceAtLeast(0f)
        }
        seekTo(target)
    }

    fun nextVideo() {
        beginPlaylistTrackSwitch()
        runJs("try { if (player && player.nextVideo) player.nextVideo(); } catch(e) {}")
    }

    fun previousVideo() {
        beginPlaylistTrackSwitch()
        runJs("try { if (player && player.previousVideo) player.previousVideo(); } catch(e) {}")
    }

    fun playPlaylistIndex(index: Int) {
        val list = _state.value.playlistItems
        val safeIdx = if (list.isNotEmpty()) index.coerceIn(0, list.lastIndex) else index.coerceAtLeast(0)
        val target = list.getOrNull(safeIdx)
        onPlaybackStarted?.invoke()
        audioFocusHelper.registerNoisyReceiver()
        beginPlaylistTrackSwitch(
            targetIndex = safeIdx,
            targetVideoId = target?.videoId,
            targetTitle = target?.takeIf { e -> e.isMetadataLoaded }?.title,
        )
        runJs("try { if (player && player.playVideoAt) player.playVideoAt($safeIdx); } catch(e) {}")
    }

    private fun beginPlaylistTrackSwitch(
        targetIndex: Int? = null,
        targetVideoId: String? = null,
        targetTitle: String? = null,
    ) {
        userPaused = false
        lastKnownSeconds = 0f
        lastKnownVideoId = targetVideoId
        allowPositionRestoreOnReady = false
        cancelTransientJobs()
        _state.update {
            it.copy(
                playlistIndex = targetIndex ?: it.playlistIndex,
                currentVideoId = targetVideoId ?: it.currentVideoId,
                currentVideoTitle = targetTitle ?: it.currentVideoTitle,
                currentSeconds = 0f,
                durationSeconds = if (targetIndex != null) 0f else it.durationSeconds,
                isBuffering = true,
                isTransitioning = true,
                errorMessage = null,
                lastErrorCode = null,
            )
        }
        scheduleTransitionTimeout()
        syncKeepAliveFlag()
        ensureBackgroundServiceIfNeeded()
        val intervalMs = if (_state.value.isInBackground) 2000 else 500
        runJs("try { if (window.setPollingInterval) setPollingInterval($intervalMs); } catch(e) {}")
    }

    fun setPlaybackSpeed(speed: Float) {
        val safe = speed.coerceIn(0.25f, 2.0f)
        runJs("try { if (player && player.setPlaybackRate) player.setPlaybackRate($safe); } catch(e) {}")
        _state.update { it.copy(playbackSpeed = safe) }
    }

    fun toggleMute() {
        val nextMuted = !_state.value.isMuted
        runJs(
            if (nextMuted) {
                "try { if (player && player.mute) player.mute(); } catch(e) {}"
            } else {
                "try { if (player && player.unMute) player.unMute(); } catch(e) {}"
            }
        )
        _state.update { it.copy(isMuted = nextMuted) }
    }

    fun toggleRepeatTrack() {
        _state.update { it.copy(isRepeatEnabled = !it.isRepeatEnabled) }
    }

    fun toggleShufflePlaylist() {
        val nextShuffle = !_state.value.isShuffleEnabled
        runJs("try { if (player && player.setShuffle) player.setShuffle($nextShuffle); } catch(e) {}")
        _state.update { it.copy(isShuffleEnabled = nextShuffle) }
    }

    fun setBackgroundAudioAllowed(allowed: Boolean) {
        _state.update { it.copy(backgroundAudioAllowed = allowed) }
        syncKeepAliveFlag()
        val st = _state.value
        if (allowed && st.shouldKeepPlaybackAlive) {
            ensureBackgroundServiceIfNeeded()
        } else if (!allowed && st.isInBackground) {
            pause()
            YouTubePlaybackService.stop(appContext)
        }
    }

    fun onAppForegrounded() {
        _state.update { it.copy(isInBackground = false) }
        // Switch back to responsive 500ms progress polling & sync exact live player state
        runJs("try { if (window.setPollingInterval) setPollingInterval(500); if (window.syncFromPlayer) syncFromPlayer(); } catch(e) {}")
        syncKeepAliveFlag()
    }

    fun onAppBackgrounded(isInPip: Boolean) {
        _state.update { it.copy(isInBackground = !isInPip) }
        val st = _state.value
        val active = st.activeItem != null
        val allowed = st.backgroundAudioAllowed
        if (isInPip && active) {
            // PiP remains visibly rendered on screen
            syncKeepAliveFlag()
            return
        }
        if (active && allowed) {
            wasPlayingBeforeBackground = st.isPlaying
            syncKeepAliveFlag()
            // Keep polling (throttled) while playing, buffering, OR transitioning between playlist songs
            if (st.shouldKeepPlaybackAlive) {
                runJs("try { if (window.setPollingInterval) setPollingInterval(2000); } catch(e) {}")
                audioFocusHelper.registerNoisyReceiver()
                ensureBackgroundServiceIfNeeded()
            } else {
                runJs("try { if (window.stopProgressLoop) stopProgressLoop(); } catch(e) {}")
            }
        } else if (active) {
            // Background audio not authorized: pause cleanly and avoid holding resources
            pause()
            serviceStartedForSession = false
            YouTubePlaybackService.stop(appContext)
            runJs("try { if (window.stopProgressLoop) stopProgressLoop(); } catch(e) {}")
        }
    }

    private fun ensureBackgroundServiceIfNeeded() {
        val st = _state.value
        if (st.backgroundAudioAllowed && st.activeItem != null && !serviceStartedForSession) {
            serviceStartedForSession = true
            YouTubePlaybackService.startOrUpdate(appContext)
        }
    }

    private fun cancelTransientJobs() {
        transitionTimeoutJob?.cancel()
        transitionTimeoutJob = null
        cuedAutoPlayJob?.cancel()
        cuedAutoPlayJob = null
        errorSkipJob?.cancel()
        errorSkipJob = null
    }

    private fun scheduleTransitionTimeout() {
        transitionTimeoutJob?.cancel()
        transitionTimeoutJob = controllerScope.launch {
            delay(TRANSITION_TIMEOUT_MS)
            val current = _state.value
            if (current.isTransitioning && !current.isPlaying) {
                _state.update { it.copy(isTransitioning = false, isBuffering = false) }
                syncKeepAliveFlag()
                if (current.isInBackground) {
                    runJs("try { if (window.stopProgressLoop) stopProgressLoop(); } catch(e) {}")
                }
            }
        }
    }

    private fun scheduleCuedAutoPlay() {
        cuedAutoPlayJob?.cancel()
        cuedAutoPlayJob = controllerScope.launch {
            delay(CUED_AUTO_PLAY_DELAY_MS)
            val current = _state.value
            if (!userPaused && current.activeItem != null && current.isPlaylistActive && !current.isPlaying) {
                runJs("try { if (player && player.playVideo) player.playVideo(); } catch(e) {}")
            }
        }
    }

    private fun schedulePlaylistErrorSkip() {
        errorSkipJob?.cancel()
        errorSkipJob = controllerScope.launch {
            delay(ERROR_AUTO_SKIP_DELAY_MS)
            val current = _state.value
            if (!userPaused && current.isPlaylistActive && current.activeItem != null) {
                runJs("try { if (player && player.nextVideo) player.nextVideo(); } catch(e) {}")
            }
        }
    }

    private fun syncKeepAliveFlag() {
        val st = _state.value
        val keepAlive = YouTubePlaybackGuards.shouldKeepAliveInBackground(
            backgroundAudioAllowed = st.backgroundAudioAllowed,
            hasActiveItem = st.activeItem != null,
            isPlaying = st.isPlaying,
            isBuffering = st.isBuffering,
            isTransitioning = st.isTransitioning,
            isInBackground = st.isInBackground,
        )
        mainHandler.post {
            webView?.keepAliveInBackground = keepAlive
        }
    }

    fun openExternalUrl(url: String) {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = parsed.scheme?.lowercase().orEmpty()
        if (scheme != "https" && scheme != "http") return
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }
    }

    private fun isDomainOrSubdomain(host: String, domain: String): Boolean {
        return host == domain || host.endsWith(".$domain")
    }

    fun destroy() {
        cancelTransientJobs()
        serviceStartedForSession = false
        playlistFetchJob?.cancel()
        controllerScope.cancel()
        audioFocusHelper.unregisterNoisyReceiver()
        YouTubePlaybackService.stop(appContext)
        mainHandler.post {
            webView?.apply {
                keepAliveInBackground = false
                removeJavascriptInterface("AJYouTubeBridge")
                stopLoading()
                loadUrl("about:blank")
                (parent as? ViewGroup)?.removeView(this)
                destroy()
            }
            webView = null
        }
    }

    private fun runJs(script: String) {
        mainHandler.post {
            webView?.evaluateJavascript(script, null)
        }
    }

    private fun buildEmbedHtml(item: YouTubeItemEntity): String {
        val encodedOrigin = URLEncoder.encode(originUrl, "UTF-8")
        val safeVid = item.videoId?.takeIf { YouTubeUrlParser.isSafeVideoId(it) }
        val safePid = item.playlistId?.takeIf { YouTubeUrlParser.isSafePlaylistId(it) }
        val startIdx = item.startIndex.coerceAtLeast(0)

        val embedSrc = when {
            safePid != null && safeVid != null ->
                "https://www.youtube.com/embed/$safeVid?list=$safePid&index=$startIdx&enablejsapi=1&playsinline=1&rel=0&modestbranding=1&autoplay=1&iv_load_policy=3&origin=$encodedOrigin"
            safePid != null ->
                "https://www.youtube.com/embed/videoseries?list=$safePid&index=$startIdx&enablejsapi=1&playsinline=1&rel=0&modestbranding=1&autoplay=1&iv_load_policy=3&origin=$encodedOrigin"
            safeVid != null ->
                "https://www.youtube.com/embed/$safeVid?enablejsapi=1&playsinline=1&rel=0&modestbranding=1&autoplay=1&iv_load_policy=3&origin=$encodedOrigin"
            else -> ""
        }

        if (embedSrc.isEmpty()) {
            return "<!DOCTYPE html><html><body style=\"margin:0;background:#000;\"></body></html>"
        }

        // Explicit iframe with referrerpolicy="strict-origin-when-cross-origin" avoids YouTube Error 152/153
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
              <meta name="referrer" content="strict-origin-when-cross-origin" />
              <style>
                html, body {
                  margin: 0;
                  padding: 0;
                  width: 100%;
                  height: 100%;
                  background: #000000;
                  overflow: hidden;
                }
                iframe {
                  position: absolute;
                  inset: 0;
                  width: 100%;
                  height: 100%;
                  border: 0;
                }
              </style>
            </head>
            <body>
              <iframe
                id="ytplayer"
                src="$embedSrc"
                title="YouTube video player"
                referrerpolicy="strict-origin-when-cross-origin"
                allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture; web-share"
                allowfullscreen>
              </iframe>
              <script src="https://www.youtube.com/iframe_api"></script>
              <script>
                var player = null;
                var progressTimer = null;
                var pollIntervalMs = 500;
                var lastPlaylistKey = "";
                var lastVideoId = "";

                function reportInfo() {
                  if (!player || !window.AJYouTubeBridge) return;
                  try {
                    var data = player.getVideoData ? player.getVideoData() : {};
                    var list = player.getPlaylist ? player.getPlaylist() : null;
                    var pIdx = player.getPlaylistIndex ? player.getPlaylistIndex() : 0;
                    var pSize = Array.isArray(list) ? list.length : 0;
                    if (Array.isArray(list) && list.length > 0) {
                      var pKey = list.length + ":" + list[0] + ":" + list[list.length - 1];
                      if (pKey !== lastPlaylistKey) {
                        lastPlaylistKey = pKey;
                        try {
                          AJYouTubeBridge.onPlaylistLoaded(JSON.stringify(list));
                        } catch (e) {}
                      }
                    }
                    var vid = (data && data.video_id) ? String(data.video_id) : "";
                    if (vid) lastVideoId = vid;
                    AJYouTubeBridge.onVideoInfo(
                      vid,
                      (data && data.title) ? String(data.title) : "",
                      pIdx >= 0 ? pIdx : 0,
                      pSize
                    );
                  } catch (e) {}
                }

                function stopProgressLoop() {
                  if (progressTimer) {
                    clearInterval(progressTimer);
                    progressTimer = null;
                  }
                }

                function setPollingInterval(ms) {
                  pollIntervalMs = ms;
                  startProgressLoop();
                }

                function startProgressLoop() {
                  stopProgressLoop();
                  progressTimer = setInterval(function() {
                    if (!player || !window.AJYouTubeBridge) return;
                    try {
                      var cur = player.getCurrentTime ? player.getCurrentTime() : 0;
                      var dur = player.getDuration ? player.getDuration() : 0;
                      AJYouTubeBridge.onProgress(cur || 0, dur || 0);
                      if (player.getVideoData) {
                        var vData = player.getVideoData();
                        var curVid = (vData && vData.video_id) ? String(vData.video_id) : "";
                        if (curVid && curVid !== lastVideoId) {
                          reportInfo();
                        }
                      }
                      if (player.getPlaylist) {
                        var list = player.getPlaylist();
                        if (Array.isArray(list) && list.length > 0) {
                          var pKey = list.length + ":" + list[0] + ":" + list[list.length - 1];
                          if (pKey !== lastPlaylistKey) {
                            reportInfo();
                          }
                        }
                      }
                    } catch (e) {}
                  }, pollIntervalMs);
                }

                function syncFromPlayer() {
                  if (!player || !window.AJYouTubeBridge) return;
                  try {
                    var state = player.getPlayerState ? player.getPlayerState() : -1;
                    var cur = player.getCurrentTime ? player.getCurrentTime() : 0;
                    var dur = player.getDuration ? player.getDuration() : 0;
                    AJYouTubeBridge.onStateChange(state);
                    AJYouTubeBridge.onProgress(cur || 0, dur || 0);
                    reportInfo();
                  } catch (e) {}
                }

                function onYouTubeIframeAPIReady() {
                  player = new YT.Player('ytplayer', {
                    events: {
                      'onReady': function() {
                        if (window.AJYouTubeBridge) AJYouTubeBridge.onReady();
                        syncFromPlayer();
                        startProgressLoop();
                      },
                      'onStateChange': function(event) {
                        if (window.AJYouTubeBridge) AJYouTubeBridge.onStateChange(event.data);
                        if (event.data === 0 || event.data === 1 || event.data === 2 || event.data === 3 || event.data === 5 || event.data === -1) {
                          reportInfo();
                        }
                      },
                      'onPlaybackRateChange': function(event) {
                        if (window.AJYouTubeBridge) AJYouTubeBridge.onRateChange(event.data);
                      },
                      'onError': function(event) {
                        if (window.AJYouTubeBridge) AJYouTubeBridge.onError(event.data);
                      }
                    }
                  });
                }
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun fetchPlaylistMetadata(
        videoIds: List<String>,
        signature: String,
        startIndex: Int,
        expectedPlaylistId: String?,
    ) {
        playlistFetchJob?.cancel()
        playlistFetchJob = controllerScope.launch {
            val orderedIndices = buildList(videoIds.size) {
                for (i in startIndex until videoIds.size) add(i)
                for (i in 0 until startIndex) add(i)
            }.filter { idx ->
                val cached = metadataCache.get(videoIds[idx])
                cached == null || cached.authorName.isBlank()
            }

            if (orderedIndices.isEmpty()) return@launch

            // Keep concurrency modest (2) so oEmbed fetches do not contend with streaming audio/video
            val semaphore = Semaphore(2)
            orderedIndices.chunked(2).forEach { batch ->
                if (!isActive || lastPlaylistSignature != signature) return@launch
                val resolved = batch.map { idx ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            val vid = videoIds[idx]
                            val meta = YouTubeRepository.fetchOEmbedMeta("https://www.youtube.com/watch?v=$vid")
                            if (meta != null) {
                                metadataCache.put(vid, meta)
                                idx to meta
                            } else {
                                null
                            }
                        }
                    }
                }.awaitAll().filterNotNull()

                if (resolved.isNotEmpty() && isActive && lastPlaylistSignature == signature) {
                    val byIndex = resolved.toMap()
                    val preferredMeta = byIndex[0] ?: resolved.first().second
                    val activePlaylistItem = _state.value.activeItem
                    if (activePlaylistItem?.isPlaylist == true && activePlaylistItem.playlistId == expectedPlaylistId) {
                        onPlaylistMetadataDiscovered?.invoke(
                            activePlaylistItem,
                            preferredMeta.thumbnailUrl,
                            preferredMeta.authorName.takeIf { it.isNotBlank() },
                        )
                    }
                    _state.update { current ->
                        if (current.playlistItems.isEmpty()) return@update current
                        current.copy(
                            playlistItems = current.playlistItems.map { entry ->
                                val meta = byIndex[entry.index]
                                if (meta != null) {
                                    entry.copy(
                                        title = meta.title,
                                        channelName = meta.authorName,
                                        thumbnailUrl = meta.thumbnailUrl ?: entry.thumbnailUrl,
                                        isMetadataLoaded = true,
                                    )
                                } else entry
                            }
                        )
                    }
                }
            }
        }
    }

    private fun mapYouTubeError(code: Int): String {
        return when (code) {
            2 -> "Invalid YouTube video or playlist ID."
            5 -> "Playback error in the HTML5 player. Try reloading."
            100 -> "This video was removed or marked private."
            101, 150 -> "The video owner disabled embedded playback. Tap Open in YouTube to watch."
            152, 153 -> "YouTube blocked this embedded request (Code $code). Tap Open in YouTube to watch."
            else -> "Unable to play this YouTube video (Error $code)."
        }
    }

    private inner class PlayerBridge {
        @JavascriptInterface
        fun onReady() {
            mainHandler.post {
                val current = _state.value
                _state.update { it.copy(isReady = true, isBuffering = false) }
                // Only restore saved position on an explicit same-video reload — never across playlist songs
                if (
                    YouTubePlaybackGuards.shouldRestoreSeekPosition(
                        allowRestore = allowPositionRestoreOnReady,
                        lastKnownVideoId = lastKnownVideoId,
                        lastKnownSeconds = lastKnownSeconds,
                        currentVideoId = current.currentVideoId,
                    )
                ) {
                    allowPositionRestoreOnReady = false
                    seekTo(lastKnownSeconds)
                }
            }
        }

        @JavascriptInterface
        fun onStateChange(stateCode: Int) {
            mainHandler.post {
                val current = _state.value
                when (stateCode) {
                    1 -> { // PLAYING
                        userPaused = false
                        consecutiveErrorCount = 0
                        cancelTransientJobs()
                        _state.update {
                            it.copy(
                                isPlaying = true,
                                isBuffering = false,
                                isTransitioning = false,
                                errorMessage = null,
                                lastErrorCode = null,
                            )
                        }
                        syncKeepAliveFlag()
                        if (current.backgroundAudioAllowed && current.activeItem != null) {
                            audioFocusHelper.registerNoisyReceiver()
                            ensureBackgroundServiceIfNeeded()
                        }
                        val intervalMs = if (current.isInBackground) 2000 else 500
                        runJs("try { if (window.setPollingInterval) setPollingInterval($intervalMs); } catch(e) {}")
                    }
                    3 -> { // BUFFERING
                        cuedAutoPlayJob?.cancel()
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = true,
                            )
                        }
                        syncKeepAliveFlag()
                        if (current.backgroundAudioAllowed && current.activeItem != null && !userPaused) {
                            ensureBackgroundServiceIfNeeded()
                        }
                    }
                    0 -> { // ENDED
                        lastKnownSeconds = 0f
                        allowPositionRestoreOnReady = false
                        cuedAutoPlayJob?.cancel()
                        if (current.isRepeatEnabled && !userPaused && current.activeItem != null) {
                            _state.update {
                                it.copy(
                                    isPlaying = false,
                                    isBuffering = true,
                                    isTransitioning = true,
                                    currentSeconds = 0f,
                                )
                            }
                            scheduleTransitionTimeout()
                            syncKeepAliveFlag()
                            if (current.backgroundAudioAllowed) {
                                ensureBackgroundServiceIfNeeded()
                            }
                            runJs("try { if (player && player.seekTo) player.seekTo(0, true); if (player && player.playVideo) player.playVideo(); } catch(e) {}")
                            return@post
                        }
                        val hasNextInPlaylist = current.isPlaylistActive &&
                            !userPaused &&
                            (current.playlistSize <= 0 || current.playlistIndex < current.playlistSize - 1)
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = hasNextInPlaylist,
                                isTransitioning = hasNextInPlaylist,
                            )
                        }
                        if (hasNextInPlaylist) {
                            scheduleTransitionTimeout()
                            syncKeepAliveFlag()
                            if (current.backgroundAudioAllowed) {
                                ensureBackgroundServiceIfNeeded()
                            }
                        } else {
                            transitionTimeoutJob?.cancel()
                            syncKeepAliveFlag()
                            if (current.isInBackground) {
                                runJs("try { if (window.stopProgressLoop) stopProgressLoop(); } catch(e) {}")
                            }
                        }
                    }
                    5 -> { // CUED
                        lastKnownSeconds = 0f
                        allowPositionRestoreOnReady = false
                        val shouldContinue = current.isPlaylistActive && !userPaused && current.activeItem != null
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = shouldContinue,
                                isTransitioning = shouldContinue,
                            )
                        }
                        if (shouldContinue) {
                            scheduleTransitionTimeout()
                            syncKeepAliveFlag()
                            scheduleCuedAutoPlay()
                        } else {
                            transitionTimeoutJob?.cancel()
                            syncKeepAliveFlag()
                            if (current.isInBackground) {
                                runJs("try { if (window.stopProgressLoop) stopProgressLoop(); } catch(e) {}")
                            }
                        }
                    }
                    -1 -> { // UNSTARTED
                        val keepTransition = current.isPlaylistActive &&
                            !userPaused &&
                            (current.isTransitioning || current.isPlaying || current.isBuffering)
                        _state.update {
                            it.copy(
                                isPlaying = false,
                                isBuffering = keepTransition,
                                isTransitioning = keepTransition,
                            )
                        }
                        if (keepTransition) {
                            scheduleTransitionTimeout()
                            syncKeepAliveFlag()
                        } else {
                            syncKeepAliveFlag()
                            if (current.isInBackground && !current.isTransitioning) {
                                runJs("try { if (window.stopProgressLoop) stopProgressLoop(); } catch(e) {}")
                            }
                        }
                    }
                    2 -> { // PAUSED
                        // YouTube IFrame sometimes emits a transient PAUSED during playlist track skips.
                        // Keep transition locks alive until timeout or PLAYING when user didn't pause.
                        val ignoreAsTransient = !userPaused && current.isTransitioning
                        if (ignoreAsTransient) {
                            _state.update { it.copy(isPlaying = false) }
                            syncKeepAliveFlag()
                        } else {
                            transitionTimeoutJob?.cancel()
                            cuedAutoPlayJob?.cancel()
                            wasPlayingBeforeBackground = false
                            _state.update {
                                it.copy(
                                    isPlaying = false,
                                    isBuffering = false,
                                    isTransitioning = false,
                                )
                            }
                            syncKeepAliveFlag()
                            if (current.isInBackground) {
                                runJs("try { if (window.stopProgressLoop) stopProgressLoop(); } catch(e) {}")
                            }
                        }
                    }
                    else -> {
                        syncKeepAliveFlag()
                    }
                }
            }
        }

        @JavascriptInterface
        fun onProgress(currentSec: Double, durationSec: Double) {
            mainHandler.post {
                val cur = currentSec.toFloat().coerceAtLeast(0f)
                val dur = durationSec.toFloat().coerceAtLeast(0f)
                val activeVid = _state.value.currentVideoId
                if (cur > 0.5f) {
                    lastKnownSeconds = cur
                    if (!activeVid.isNullOrBlank()) {
                        lastKnownVideoId = activeVid
                    }
                }
                _state.update {
                    it.copy(
                        currentSeconds = if (cur > 0f || it.currentSeconds < 1f) cur else it.currentSeconds,
                        durationSeconds = if (dur > 0f) dur else it.durationSeconds,
                    )
                }
            }
        }

        @JavascriptInterface
        fun onRateChange(rate: Double) {
            mainHandler.post {
                _state.update { it.copy(playbackSpeed = rate.toFloat().coerceIn(0.25f, 2.0f)) }
            }
        }

        @JavascriptInterface
        fun onPlaylistLoaded(videoIdsJson: String) {
            mainHandler.post {
                val parsedIds = runCatching {
                    val json = JSONArray(videoIdsJson)
                    buildList(json.length()) {
                        for (i in 0 until json.length()) {
                            val vid = json.optString(i).trim()
                            if (YouTubeUrlParser.isSafeVideoId(vid)) {
                                add(vid)
                            }
                        }
                    }
                }.getOrDefault(emptyList())

                if (parsedIds.isEmpty()) return@post
                val signature = "${parsedIds.size}:${parsedIds.first()}:${parsedIds.last()}"
                if (signature == lastPlaylistSignature) return@post
                lastPlaylistSignature = signature

                val currentState = _state.value
                val curVid = currentState.currentVideoId
                val entries = parsedIds.mapIndexed { idx, vid ->
                    val cached = metadataCache.get(vid)
                    val matchesCurrent = if (!curVid.isNullOrBlank()) {
                        vid == curVid
                    } else {
                        idx == currentState.playlistIndex
                    }
                    val liveTitle = currentState.currentVideoTitle?.takeIf {
                        it.isNotBlank() && matchesCurrent
                    }
                    when {
                        cached != null -> YouTubePlaylistEntry(
                            index = idx,
                            videoId = vid,
                            title = cached.title,
                            channelName = cached.authorName,
                            thumbnailUrl = cached.thumbnailUrl ?: YouTubeUrlParser.thumbnailUrlForVideo(vid),
                            isMetadataLoaded = true,
                        )
                        liveTitle != null -> YouTubePlaylistEntry(
                            index = idx,
                            videoId = vid,
                            title = liveTitle,
                            channelName = "",
                            thumbnailUrl = YouTubeUrlParser.thumbnailUrlForVideo(vid),
                            isMetadataLoaded = true,
                        )
                        else -> YouTubePlaylistEntry(
                            index = idx,
                            videoId = vid,
                            title = "Video ${idx + 1}",
                            channelName = "",
                            thumbnailUrl = YouTubeUrlParser.thumbnailUrlForVideo(vid),
                            isMetadataLoaded = false,
                        )
                    }
                }

                _state.update {
                    it.copy(
                        playlistItems = entries,
                        playlistSize = entries.size,
                    )
                }

                currentState.activeItem?.takeIf { it.isPlaylist }?.let { activePlaylist ->
                    val firstThumb = entries.firstOrNull()?.thumbnailUrl
                        ?: YouTubeUrlParser.thumbnailUrlForVideo(parsedIds.first())
                    val firstChannel = entries.firstOrNull()?.channelName?.takeIf { it.isNotBlank() }
                    if (firstThumb != null || firstChannel != null) {
                        onPlaylistMetadataDiscovered?.invoke(activePlaylist, firstThumb, firstChannel)
                    }
                }

                fetchPlaylistMetadata(
                    videoIds = parsedIds,
                    signature = signature,
                    startIndex = currentState.playlistIndex.coerceIn(0, parsedIds.lastIndex),
                    expectedPlaylistId = currentState.activeItem?.playlistId,
                )
            }
        }

        @JavascriptInterface
        fun onVideoInfo(videoId: String, title: String, playlistIndex: Int, playlistSize: Int) {
            mainHandler.post {
                val currentItem = _state.value.activeItem
                val safeVideoId = videoId.trim().takeIf { YouTubeUrlParser.isSafeVideoId(it) }
                val cleanedTitle = title.trim()
                if (safeVideoId != null && cleanedTitle.isNotEmpty()) {
                    val prev = metadataCache.get(safeVideoId)
                    if (prev == null || prev.title.isBlank()) {
                        metadataCache.put(
                            safeVideoId,
                            YouTubeOEmbedMeta(
                                title = cleanedTitle,
                                authorName = prev?.authorName.orEmpty(),
                                thumbnailUrl = prev?.thumbnailUrl ?: YouTubeUrlParser.thumbnailUrlForVideo(safeVideoId),
                            ),
                        )
                    }
                }
                _state.update { prevState ->
                    val trackChanged = YouTubePlaybackGuards.hasTrackChanged(
                        previousVideoId = prevState.currentVideoId,
                        newVideoId = safeVideoId,
                        isPlaylistActive = prevState.isPlaylistActive,
                        previousPlaylistIndex = prevState.playlistIndex,
                        newPlaylistIndex = playlistIndex,
                    )
                    if (trackChanged) {
                        lastKnownSeconds = 0f
                        lastKnownVideoId = safeVideoId
                        allowPositionRestoreOnReady = false
                    } else if (safeVideoId != null && lastKnownVideoId == null) {
                        lastKnownVideoId = safeVideoId
                    }

                    val updatedList = if (cleanedTitle.isNotEmpty() && prevState.playlistItems.isNotEmpty()) {
                        prevState.playlistItems.map { entry ->
                            // Match strictly by videoId when available to avoid overwriting the wrong track title
                            val isMatch = if (safeVideoId != null) {
                                entry.videoId == safeVideoId
                            } else {
                                entry.index == playlistIndex
                            }
                            if (isMatch && (!entry.isMetadataLoaded || entry.title != cleanedTitle)) {
                                entry.copy(
                                    title = cleanedTitle,
                                    isMetadataLoaded = true,
                                )
                            } else {
                                entry
                            }
                        }
                    } else {
                        prevState.playlistItems
                    }

                    prevState.copy(
                        currentVideoId = safeVideoId ?: prevState.currentVideoId,
                        currentVideoTitle = cleanedTitle.ifBlank { prevState.currentVideoTitle },
                        currentSeconds = if (trackChanged) 0f else prevState.currentSeconds,
                        durationSeconds = if (trackChanged) 0f else prevState.durationSeconds,
                        playlistIndex = playlistIndex.coerceAtLeast(0),
                        playlistSize = maxOf(playlistSize.coerceAtLeast(0), updatedList.size),
                        playlistItems = updatedList,
                        errorMessage = if (trackChanged) null else prevState.errorMessage,
                        lastErrorCode = if (trackChanged) null else prevState.lastErrorCode,
                    )
                }
                if (currentItem != null && cleanedTitle.isNotEmpty() && !currentItem.isPlaylist) {
                    onMetadataDiscovered?.invoke(currentItem, cleanedTitle)
                }
            }
        }

        @JavascriptInterface
        fun onError(errorCode: Int) {
            mainHandler.post {
                cuedAutoPlayJob?.cancel()
                val current = _state.value
                val shouldSkip = YouTubePlaybackGuards.shouldAutoSkipPlaylistError(
                    errorCode = errorCode,
                    isPlaylistActive = current.isPlaylistActive,
                    playlistIndex = current.playlistIndex,
                    playlistSize = current.playlistSize,
                    consecutiveErrors = consecutiveErrorCount,
                )
                if (shouldSkip && !userPaused) {
                    consecutiveErrorCount += 1
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = true,
                            isTransitioning = true,
                            lastErrorCode = errorCode,
                            errorMessage = "Skipping unavailable video (Error $errorCode)…",
                        )
                    }
                    scheduleTransitionTimeout()
                    syncKeepAliveFlag()
                    schedulePlaylistErrorSkip()
                } else {
                    transitionTimeoutJob?.cancel()
                    errorSkipJob?.cancel()
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isBuffering = false,
                            isTransitioning = false,
                            lastErrorCode = errorCode,
                            errorMessage = mapYouTubeError(errorCode),
                        )
                    }
                    syncKeepAliveFlag()
                }
            }
        }
    }

    companion object {
        private const val TRANSITION_TIMEOUT_MS = 15_000L
        private const val CUED_AUTO_PLAY_DELAY_MS = 700L
        private const val ERROR_AUTO_SKIP_DELAY_MS = 900L
    }
}
