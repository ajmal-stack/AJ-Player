package com.example.ui

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.example.AppContainer
import com.example.data.DeleteVideoResult
import com.example.data.db.SubtitleEntity
import com.example.data.db.VideoEntity
import com.example.data.db.YouTubeItemEntity
import com.example.data.model.AppTab
import com.example.data.model.AppThemeMode
import com.example.data.model.BufferProfile
import com.example.data.model.PlayerAudioTrack
import com.example.data.model.PlayerSettingsState
import com.example.data.model.SleepTimerOption
import com.example.data.model.formatBytes
import com.example.data.scanner.LocalMediaScanner
import com.example.data.youtube.YouTubeUrlParser
import com.example.player.ActivePlaybackState
import com.example.player.YouTubePlaybackState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class MainUiState(
    val selectedTab: AppTab = AppTab.LIBRARY,
    val selectedFolder: String = "All",
    val selectedSort: String = "Recent",
    val searchQuery: String = "",
    val hasStoragePermission: Boolean = false,
    val isPartialAccess: Boolean = false,
    val isScanning: Boolean = false,
    val isPlayerExpanded: Boolean = false,
    val offlineSubtitleBytes: Long = 0L,
    val offlineSubtitleCount: Int = 0,
    val cacheSizeBytes: Long = 0L,
    val isAddingYouTube: Boolean = false,
    val isRefreshingYouTubeMetadata: Boolean = false,
    val youTubeInputError: String? = null,
    val toastMessage: String? = null,
    val resumeBannerText: String? = null,
    val lastDeletedYouTubeItem: YouTubeItemEntity? = null,
)

data class DeleteConfirmationRequest(
    val videos: List<VideoEntity>,
    val intentSender: IntentSender,
    val needsRetryAfterGrant: Boolean,
) {
    val video: VideoEntity get() = videos.first()
}

class KinoPlayViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.repository
    private val youTubeRepo = container.youTubeRepository
    private val prefs = container.preferences
    val playerEngine = container.playerEngine
    val youTubeController = container.youTubeController

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _deleteConfirmationEvent = MutableStateFlow<DeleteConfirmationRequest?>(null)
    val deleteConfirmationEvent: StateFlow<DeleteConfirmationRequest?> = _deleteConfirmationEvent.asStateFlow()
    private var activeDeleteRequest: DeleteConfirmationRequest? = null

    val settings: StateFlow<PlayerSettingsState> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlayerSettingsState())

    val allVideos: StateFlow<List<VideoEntity>> = repo.allVideos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allSubtitles: StateFlow<List<SubtitleEntity>> = repo.allSubtitles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val youTubeItems: StateFlow<List<YouTubeItemEntity>> = youTubeRepo.allItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isSyncingAll: StateFlow<Boolean> = repo.isSyncingAll
    val lastSyncMessage: StateFlow<String?> = repo.lastSyncMessage
    val playbackState: StateFlow<ActivePlaybackState> = playerEngine.state
    val youTubeState: StateFlow<YouTubePlaybackState> = youTubeController.state

    val totalVideoBytes: StateFlow<Long> = allVideos
        .map { videos -> videos.sumOf { it.estimatedSizeBytes } }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    val pendingSyncCount: StateFlow<Int> = allVideos.combine(allSubtitles) { videos, subs ->
        videos.count { it.syncStatus == "PENDING" } + subs.count { !it.isSyncedOffline }
    }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    init {
        viewModelScope.launch {
            repo.ensureOfflineOnlyLibrary()
            refreshStorageStats()
        }
        viewModelScope.launch {
            prefs.settingsFlow.collect { latest ->
                playerEngine.applySettings(
                    settings = latest,
                    rebuildBufferEngine = playbackState.value.currentVideo == null,
                )
                youTubeController.setBackgroundAudioAllowed(latest.youtubeBackgroundEnabled)
            }
        }
        playerEngine.onSaveProgress.value = { id, pos, dur ->
            viewModelScope.launch {
                repo.savePlaybackProgress(id, pos, dur)
            }
        }
        playerEngine.onRequestPlayVideo.value = { nextVideo ->
            openPlayer(nextVideo, playlist = null)
        }
        playerEngine.onSleepTimerExpired.value = {
            showToast("Sleep timer paused playback")
        }
        youTubeController.onPlaybackStarted = {
            if (playbackState.value.currentVideo != null) {
                playerEngine.stopAndClear()
            }
            if (_uiState.value.isPlayerExpanded) {
                _uiState.value = _uiState.value.copy(isPlayerExpanded = false)
            }
        }
        youTubeController.onMetadataDiscovered = { item, title ->
            viewModelScope.launch {
                youTubeRepo.updateTitleIfMissing(item, title)
            }
        }
        youTubeController.onPlaylistMetadataDiscovered = { item, thumbnailUrl, channelName ->
            viewModelScope.launch {
                youTubeRepo.updatePlaylistMetadataIfMissing(item, thumbnailUrl, channelName)
            }
        }
        viewModelScope.launch {
            val savedItems = youTubeRepo.allItems.first()
            if (savedItems.isNotEmpty()) {
                youTubeRepo.backfillMissingMetadata(savedItems)
            }
        }
    }

    private var mediaObserverJob: Job? = null
    private var lastAutoScanMs: Long = 0L

    fun updateStoragePermission(
        hasAccess: Boolean,
        isPartial: Boolean,
        triggerScan: Boolean = true,
    ) {
        val wasGranted = _uiState.value.hasStoragePermission
        _uiState.value = _uiState.value.copy(
            hasStoragePermission = hasAccess,
            isPartialAccess = isPartial,
        )
        if (triggerScan && hasAccess && !wasGranted) {
            scanDeviceStorage(showFeedback = false)
        }
    }

    fun onMediaStoreChanged() {
        if (!_uiState.value.hasStoragePermission) return
        mediaObserverJob?.cancel()
        mediaObserverJob = viewModelScope.launch {
            delay(800L)
            scanDeviceStorage(showFeedback = false)
        }
    }

    fun scanDeviceStorage(showFeedback: Boolean = true) {
        if (!_uiState.value.hasStoragePermission || _uiState.value.isScanning) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isScanning = true)
            try {
                val hidden = prefs.settingsFlow.first().hiddenVideoIds
                val count = repo.scanDeviceVideos(hiddenIds = hidden)
                lastAutoScanMs = System.currentTimeMillis()
                refreshStorageStats()
                if (showFeedback) {
                    showToast("Synced $count local video${if (count == 1) "" else "s"}")
                }
            } catch (e: Exception) {
                if (showFeedback) {
                    showToast("Could not sync device videos: ${e.localizedMessage ?: "try again"}")
                }
            } finally {
                _uiState.value = _uiState.value.copy(isScanning = false)
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.value = _uiState.value.copy(selectedTab = tab)
        if (tab == AppTab.LIBRARY && _uiState.value.hasStoragePermission) {
            val elapsed = System.currentTimeMillis() - lastAutoScanMs
            if (elapsed > 2_000L || allVideos.value.isEmpty()) {
                scanDeviceStorage(showFeedback = false)
            }
        } else if (tab == AppTab.DOWNLOADS || tab == AppTab.SETTINGS) {
            refreshStorageStats()
        }
    }

    fun selectFolder(folder: String) {
        _uiState.value = _uiState.value.copy(selectedFolder = folder)
    }

    fun selectSort(sort: String) {
        _uiState.value = _uiState.value.copy(selectedSort = sort)
    }

    fun updateSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
    }

    fun openPlayer(video: VideoEntity, playlist: List<VideoEntity>? = null) {
        if (youTubeState.value.activeItem != null) {
            youTubeController.closeAndStop()
        }
        viewModelScope.launch {
            if (playlist != null) {
                playerEngine.setPlaylist(playlist)
            } else {
                val sameFolder = allVideos.value.filter { it.category == video.category }
                if (sameFolder.size > 1) {
                    playerEngine.setPlaylist(sameFolder)
                }
            }
            val subs = repo.getSubtitles(video.id)
            playerEngine.prepareAndPlay(video = video, subtitles = subs, autoPlay = true)
            val resumedFrom = video.lastPositionMs.takeIf { it > 10_000L && it < (video.durationMs - 5_000L) }
            _uiState.value = _uiState.value.copy(
                isPlayerExpanded = true,
                resumeBannerText = resumedFrom?.let { com.example.data.model.formatDuration(it) },
            )
        }
    }

    fun handleExternalVideoUri(uri: Uri) {
        viewModelScope.launch {
            val video = repo.resolveExternalVideoUri(uri)
            if (video == null) {
                showToast("Could not open that video file")
                return@launch
            }
            openPlayer(video, playlist = listOf(video))
        }
    }

    fun clearResumeBanner() {
        _uiState.value = _uiState.value.copy(resumeBannerText = null)
    }

    fun startCurrentVideoOver() {
        playerEngine.seekTo(0L)
        clearResumeBanner()
    }

    fun refreshYouTubeMetadata() {
        if (_uiState.value.isRefreshingYouTubeMetadata) return
        viewModelScope.launch {
            val items = youTubeItems.value
            if (items.isEmpty()) return@launch
            _uiState.value = _uiState.value.copy(isRefreshingYouTubeMetadata = true)
            val updated = youTubeRepo.backfillMissingMetadata(items)
            _uiState.value = _uiState.value.copy(isRefreshingYouTubeMetadata = false)
            showToast(
                if (updated > 0) "Updated $updated saved item${if (updated == 1) "" else "s"}"
                else "All saved items are already up to date"
            )
        }
    }

    fun addYouTubeUrl(rawUrl: String, playImmediately: Boolean) {
        if (_uiState.value.isAddingYouTube) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isAddingYouTube = true, youTubeInputError = null)
            val result = youTubeRepo.addOrUpdateFromUrl(rawUrl)
            _uiState.value = _uiState.value.copy(isAddingYouTube = false)
            result.onSuccess { savedItem ->
                if (playImmediately) {
                    playYouTubeItem(savedItem)
                } else {
                    showToast(
                        if (savedItem.isPlaylist) "Playlist saved to YouTube tab"
                        else "Video saved to YouTube tab"
                    )
                }
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    youTubeInputError = err.message ?: "Enter a valid YouTube video or playlist link"
                )
            }
        }
    }

    fun playYouTubeItem(item: YouTubeItemEntity) {
        viewModelScope.launch {
            youTubeRepo.markPlayed(item.id)
        }
        youTubeController.playItem(item, expand = true)
    }

    fun deleteYouTubeItem(id: String) {
        viewModelScope.launch {
            val removed = youTubeItems.value.firstOrNull { it.id == id }
            if (youTubeState.value.activeItem?.id == id) {
                youTubeController.closeAndStop()
            }
            youTubeRepo.deleteItem(id)
            if (removed != null) {
                _uiState.value = _uiState.value.copy(lastDeletedYouTubeItem = removed)
            } else {
                showToast("Removed from YouTube list")
            }
        }
    }

    fun undoDeleteYouTubeItem() {
        val item = _uiState.value.lastDeletedYouTubeItem ?: return
        _uiState.value = _uiState.value.copy(lastDeletedYouTubeItem = null)
        viewModelScope.launch {
            youTubeRepo.restoreItem(item)
            showToast("Restored to YouTube list")
        }
    }

    fun clearLastDeletedYouTubeItem() {
        if (_uiState.value.lastDeletedYouTubeItem != null) {
            _uiState.value = _uiState.value.copy(lastDeletedYouTubeItem = null)
        }
    }

    fun clearYouTubeError() {
        _uiState.value = _uiState.value.copy(youTubeInputError = null)
    }

    fun expandMiniPlayer() {
        if (playbackState.value.currentVideo != null) {
            _uiState.value = _uiState.value.copy(isPlayerExpanded = true)
        }
    }

    fun minimizePlayer() {
        _uiState.value = _uiState.value.copy(isPlayerExpanded = false)
    }

    fun closeAndStopPlayer() {
        playerEngine.stopAndClear()
        _uiState.value = _uiState.value.copy(isPlayerExpanded = false)
    }

    fun handleSharedText(rawText: String?) {
        val parsed = YouTubeUrlParser.extractSupportedLink(rawText)
        if (parsed == null) {
            showToast("Unsupported link. Share a YouTube video or playlist URL.")
            return
        }
        _uiState.value = _uiState.value.copy(selectedTab = AppTab.YOUTUBE, youTubeInputError = null)
        addYouTubeUrl(parsed.normalizedUrl, playImmediately = true)
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    fun toggleDarkMode() {
        val current = settings.value.themeMode
        val next = if (current == AppThemeMode.LIGHT) AppThemeMode.DARK else AppThemeMode.LIGHT
        viewModelScope.launch { prefs.setThemeMode(next) }
    }

    fun setDarkMode(enabled: Boolean) {
        viewModelScope.launch { prefs.setDarkMode(enabled) }
    }

    fun setDefaultSpeed(speed: Float) {
        viewModelScope.launch { prefs.setDefaultSpeed(speed) }
    }

    fun setSeekDurationSeconds(seconds: Int) {
        viewModelScope.launch {
            prefs.setSeekDurationSeconds(seconds)
            showToast("Seek duration set to ${seconds}s")
        }
    }

    fun toggleRepeatCurrentVideo() {
        val enabled = playerEngine.toggleRepeatCurrentVideo()
        showToast(if (enabled) "Repeat current video: On" else "Repeat current video: Off")
    }

    fun setAudioBoostPercent(percent: Int) {
        playerEngine.setAudioBoostPercent(percent)
    }

    fun setAbLoopPointA() {
        playerEngine.setAbLoopPointA()
        showToast("Loop point A set")
    }

    fun setAbLoopPointB() {
        val start = playbackState.value.abLoopStartMs ?: 0L
        val pos = playbackState.value.currentPositionMs
        if (pos <= start + 500L) {
            showToast("Move past point A to set point B")
            return
        }
        playerEngine.setAbLoopPointB()
        showToast("A-B loop enabled")
    }

    fun clearAbLoop() {
        playerEngine.clearAbLoop()
        showToast("A-B loop cleared")
    }

    fun playFromQueue(video: VideoEntity) {
        playerEngine.playFromQueue(video)
    }

    fun setActivePlaybackSpeed(speed: Float) {
        playerEngine.setPlaybackSpeed(speed)
        playbackState.value.currentVideo?.let { video ->
            viewModelScope.launch { repo.savePlaybackSpeed(video.id, speed) }
        }
    }

    fun setBackgroundAudioEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setBackgroundAudio(enabled) }
    }

    fun setYouTubeBackgroundAudioEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setYouTubeBackgroundAudio(enabled)
            youTubeController.setBackgroundAudioAllowed(enabled)
            showToast(
                if (enabled) "YouTube background audio enabled"
                else "YouTube background audio paused when locked"
            )
        }
    }

    fun setAutoPlayNext(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoPlayNext(enabled) }
    }

    fun cycleAspectMode() {
        val next = playerEngine.cycleAspectMode()
        showToast("Aspect ratio: ${next.label}")
    }

    fun setSleepTimer(option: SleepTimerOption) {
        playerEngine.setSleepTimer(option)
        val msg = if (option == SleepTimerOption.OFF) {
            "Sleep timer turned off"
        } else {
            "Sleep timer set: ${option.label}"
        }
        showToast(msg)
    }

    fun applyBufferProfile(profile: BufferProfile) {
        viewModelScope.launch {
            prefs.setBufferProfile(profile)
            val updated = settings.value.copy(
                bufferProfile = profile,
                minBufferMs = profile.minBufferMs,
                maxBufferMs = profile.maxBufferMs,
                bufferForPlaybackMs = profile.bufferForPlaybackMs,
                backBufferMs = profile.backBufferMs,
            )
            playerEngine.applySettings(updated, rebuildBufferEngine = true)
            showToast("Audio buffer set to ${profile.label}")
        }
    }

    fun applyCustomBuffer(
        minBufferMs: Int,
        maxBufferMs: Int,
        playbackBufferMs: Int,
        backBufferMs: Int,
    ) {
        viewModelScope.launch {
            prefs.setCustomBuffer(minBufferMs, maxBufferMs, playbackBufferMs, backBufferMs)
            val updated = settings.value.copy(
                bufferProfile = BufferProfile.CUSTOM,
                minBufferMs = minBufferMs,
                maxBufferMs = maxBufferMs,
                bufferForPlaybackMs = playbackBufferMs,
                backBufferMs = backBufferMs,
            )
            playerEngine.applySettings(updated, rebuildBufferEngine = true)
            showToast("Custom audio buffer applied")
        }
    }

    fun setPreferredAudioLanguage(code: String) {
        viewModelScope.launch { prefs.setPreferredAudioLanguage(code) }
    }

    fun setPreferredSubtitleLanguage(code: String) {
        viewModelScope.launch { prefs.setPreferredSubtitleLanguage(code) }
    }

    fun setAutoSelectPreferredTracks(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoSelectPreferredTracks(enabled) }
    }

    fun setSubtitleAppearance(fontSizeSp: Float, bgOpacity: Float) {
        viewModelScope.launch { prefs.setSubtitleAppearance(fontSizeSp, bgOpacity) }
    }

    fun selectAudioTrack(track: PlayerAudioTrack) {
        playerEngine.selectAudioTrack(track)
        playbackState.value.currentVideo?.let { video ->
            viewModelScope.launch {
                prefs.markManualAudioSelection(video.id)
                repo.saveAudioLanguage(video.id, track.languageCode)
            }
        }
    }

    fun selectSubtitleTrack(trackId: String?) {
        playerEngine.selectSubtitleTrack(trackId)
        val video = playbackState.value.currentVideo ?: return
        val lang = if (trackId == null) {
            "off"
        } else {
            playbackState.value.subtitleTracks.firstOrNull { it.id == trackId }?.languageCode ?: "en"
        }
        viewModelScope.launch {
            prefs.markManualSubtitleSelection(video.id)
            repo.saveSubtitlePrefs(video.id, lang, playbackState.value.subtitleOffsetMs)
        }
    }

    fun adjustSubtitleOffset(deltaMs: Long) {
        val next = (playbackState.value.subtitleOffsetMs + deltaMs).coerceIn(-15_000L, 15_000L)
        playerEngine.updateSubtitleOffset(next)
        val video = playbackState.value.currentVideo ?: return
        val activeLang = playbackState.value.subtitleTracks
            .firstOrNull { it.id == playbackState.value.activeSubtitleTrackId }?.languageCode ?: "off"
        viewModelScope.launch {
            repo.saveSubtitlePrefs(video.id, activeLang, next)
        }
    }

    fun resetSubtitleOffset() {
        playerEngine.updateSubtitleOffset(0L)
        val video = playbackState.value.currentVideo ?: return
        val activeLang = playbackState.value.subtitleTracks
            .firstOrNull { it.id == playbackState.value.activeSubtitleTrackId }?.languageCode ?: "off"
        viewModelScope.launch {
            repo.saveSubtitlePrefs(video.id, activeLang, 0L)
        }
    }

    fun removeVideo(id: String) {
        val video = allVideos.value.firstOrNull { it.id == id } ?: return
        requestDeleteVideo(video)
    }

    fun markVideosWatched(videos: List<VideoEntity>) {
        if (videos.isEmpty()) return
        viewModelScope.launch {
            repo.markVideosWatched(videos)
            showToast("Marked ${videos.size} video${if (videos.size == 1) "" else "s"} as watched")
        }
    }

    fun clearContinueWatching(videos: List<VideoEntity>) {
        if (videos.isEmpty()) return
        viewModelScope.launch {
            repo.markVideosWatched(videos)
            showToast("Cleared Continue Watching")
        }
    }

    fun requestDeleteVideos(videos: List<VideoEntity>) {
        if (videos.isEmpty()) return
        if (videos.size == 1) {
            requestDeleteVideo(videos.first())
            return
        }
        viewModelScope.launch {
            val currentId = playbackState.value.currentVideo?.id
            val deletingCurrent = currentId != null && videos.any { it.id == currentId }
            if (deletingCurrent && playbackState.value.isPlaying) {
                playerEngine.togglePlayPause()
            }
            when (val result = repo.deleteMultipleVideosPermanently(videos)) {
                is DeleteVideoResult.Deleted -> {
                    if (deletingCurrent) {
                        closeAndStopPlayer()
                    }
                    videos.forEach { repo.finalizeDeletedVideo(it.id) }
                    refreshStorageStats()
                    showToast("Deleted ${videos.size} videos permanently")
                }
                is DeleteVideoResult.RequiresConfirmation -> {
                    val req = DeleteConfirmationRequest(
                        videos = videos,
                        intentSender = result.intentSender,
                        needsRetryAfterGrant = result.needsRetryAfterGrant,
                    )
                    activeDeleteRequest = req
                    _deleteConfirmationEvent.value = req
                }
                is DeleteVideoResult.Failed -> {
                    showToast(result.message)
                }
            }
        }
    }

    fun requestDeleteVideo(video: VideoEntity) {
        viewModelScope.launch {
            val isCurrentVideo = playbackState.value.currentVideo?.id == video.id
            if (isCurrentVideo && playbackState.value.isPlaying) {
                playerEngine.togglePlayPause()
            }
            when (val result = repo.deleteLocalVideoPermanently(video)) {
                is DeleteVideoResult.Deleted -> {
                    if (isCurrentVideo) {
                        closeAndStopPlayer()
                    }
                    repo.finalizeDeletedVideo(video.id)
                    refreshStorageStats()
                    showToast("Video deleted permanently from device")
                }
                is DeleteVideoResult.RequiresConfirmation -> {
                    val req = DeleteConfirmationRequest(
                        videos = listOf(video),
                        intentSender = result.intentSender,
                        needsRetryAfterGrant = result.needsRetryAfterGrant,
                    )
                    activeDeleteRequest = req
                    _deleteConfirmationEvent.value = req
                }
                is DeleteVideoResult.Failed -> {
                    showToast(result.message)
                }
            }
        }
    }

    fun markDeleteConfirmationLaunched() {
        _deleteConfirmationEvent.value = null
    }

    fun onDeleteConfirmationResult(granted: Boolean) {
        val req = activeDeleteRequest ?: return
        activeDeleteRequest = null
        _deleteConfirmationEvent.value = null
        if (!granted) {
            showToast("Delete cancelled")
            return
        }
        viewModelScope.launch {
            val currentId = playbackState.value.currentVideo?.id
            val deletingCurrent = currentId != null && req.videos.any { it.id == currentId }
            if (deletingCurrent) {
                closeAndStopPlayer()
            }
            if (req.needsRetryAfterGrant) {
                when (val retry = repo.retryDirectDeleteAfterGrant(req.video)) {
                    is DeleteVideoResult.Deleted -> {
                        repo.finalizeDeletedVideo(req.video.id)
                        refreshStorageStats()
                        showToast("Video deleted permanently from device")
                    }
                    is DeleteVideoResult.RequiresConfirmation -> {
                        val nextReq = DeleteConfirmationRequest(
                            videos = req.videos,
                            intentSender = retry.intentSender,
                            needsRetryAfterGrant = retry.needsRetryAfterGrant,
                        )
                        activeDeleteRequest = nextReq
                        _deleteConfirmationEvent.value = nextReq
                    }
                    is DeleteVideoResult.Failed -> {
                        showToast(retry.message)
                    }
                }
            } else {
                // On API 30+, MediaStore.createDeleteRequest already removed all requested files on RESULT_OK.
                req.videos.forEach { repo.finalizeDeletedVideo(it.id) }
                refreshStorageStats()
                showToast(
                    if (req.videos.size == 1) "Video deleted permanently from device"
                    else "Deleted ${req.videos.size} videos permanently"
                )
            }
        }
    }

    fun restoreHiddenVideos() {
        viewModelScope.launch {
            prefs.clearHiddenVideoIds()
            if (_uiState.value.hasStoragePermission) {
                val count = repo.scanDeviceVideos(hiddenIds = emptySet())
                refreshStorageStats()
                showToast("Restored hidden videos ($count total)")
            } else {
                showToast("Hidden list cleared")
            }
        }
    }

    fun importSubtitleForVideo(videoId: String, uri: Uri, activateInPlayer: Boolean = false) {
        viewModelScope.launch {
            val imported = repo.importSubtitleFile(videoId, uri)
            if (imported != null) {
                if (activateInPlayer && playbackState.value.currentVideo?.id == videoId) {
                    val updated = repo.getSubtitles(videoId)
                    playerEngine.updateSubtitlesList(updated)
                    playerEngine.selectSubtitleTrack(imported.id)
                }
                showToast("Synced subtitle: ${imported.label}")
                refreshStorageStats()
            } else {
                showToast("Could not read subtitle file")
            }
        }
    }

    fun syncAllOffline() {
        viewModelScope.launch {
            if (_uiState.value.hasStoragePermission) {
                val hidden = prefs.settingsFlow.first().hiddenVideoIds
                repo.scanDeviceVideos(hiddenIds = hidden)
            }
            repo.syncAllOffline { ts ->
                viewModelScope.launch { prefs.setLastSyncTimestamp(ts) }
            }
            refreshStorageStats()
        }
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            val subBytes = repo.getTotalOfflineStorageBytes()
            val subCount = repo.getOfflineSubtitleCount()
            val cacheBytes = withContext(Dispatchers.IO) {
                computeDirBytes(container.application.cacheDir)
            }
            _uiState.value = _uiState.value.copy(
                offlineSubtitleBytes = subBytes,
                offlineSubtitleCount = subCount,
                cacheSizeBytes = cacheBytes,
            )
        }
    }

    fun clearAppCache() {
        viewModelScope.launch {
            val beforeBytes = withContext(Dispatchers.IO) {
                computeDirBytes(container.application.cacheDir)
            }
            withContext(Dispatchers.IO) {
                // Only clear ephemeral cache files; never touch offline_subtitles, Room DB, DataStore, or device media.
                container.application.cacheDir.listFiles()?.forEach { child ->
                    runCatching { child.deleteRecursively() }
                }
            }
            LocalMediaScanner.clearThumbnailCache()
            youTubeController.clearMetadataCache()
            runCatching { container.application.imageLoader.memoryCache?.clear() }
            val afterBytes = withContext(Dispatchers.IO) {
                computeDirBytes(container.application.cacheDir)
            }
            _uiState.value = _uiState.value.copy(cacheSizeBytes = afterBytes)
            val freed = (beforeBytes - afterBytes).coerceAtLeast(0L)
            showToast(
                if (freed > 0L) "Cleared ${formatBytes(freed)} cache"
                else "App cache cleared"
            )
        }
    }

    private fun computeDirBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    fun showToast(message: String) {
        _uiState.value = _uiState.value.copy(toastMessage = message)
    }

    fun clearToast() {
        _uiState.value = _uiState.value.copy(toastMessage = null)
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return KinoPlayViewModel(container) as T
                }
            }
    }
}
