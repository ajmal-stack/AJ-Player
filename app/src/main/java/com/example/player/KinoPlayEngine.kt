package com.example.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.example.data.db.SubtitleEntity
import com.example.data.db.VideoEntity
import com.example.data.model.BufferTelemetry
import com.example.data.model.PlayerAudioTrack
import com.example.data.model.PlayerSettingsState
import com.example.data.model.PlayerSubtitleTrack
import com.example.data.model.SleepTimerOption
import com.example.data.model.SubtitleCue
import com.example.data.model.VideoAspectMode
import com.example.data.model.languageDisplayName
import com.example.data.subtitle.SubtitleParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ActivePlaybackState(
    val currentVideo: VideoEntity? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isAudioOnlyMode: Boolean = false,
    val isBackgroundServiceActive: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT,
    val sleepTimerOption: SleepTimerOption = SleepTimerOption.OFF,
    val sleepTimerRemainingMs: Long? = null,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val audioTracks: List<PlayerAudioTrack> = emptyList(),
    val subtitleTracks: List<PlayerSubtitleTrack> = emptyList(),
    val activeSubtitleTrackId: String? = null,
    val activeSubtitleCue: String? = null,
    val subtitleOffsetMs: Long = 0L,
    val bufferTelemetry: BufferTelemetry = BufferTelemetry(),
    val errorMessage: String? = null,
    val isOfflineSource: Boolean = true,
)

@OptIn(UnstableApi::class)
class KinoPlayEngine(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var progressJob: Job? = null
    private var currentSettings: PlayerSettingsState = PlayerSettingsState()
    private var loadedSubtitleEntities: List<SubtitleEntity> = emptyList()
    private var activeCues: List<SubtitleCue> = emptyList()
    private var playlist: List<VideoEntity> = emptyList()
    private var sleepTimerDeadlineMs: Long? = null

    private var trackSelector: DefaultTrackSelector = createTrackSelector()
    private var exoPlayer: ExoPlayer = createExoPlayer(currentSettings)

    private val _state = MutableStateFlow(ActivePlaybackState())
    val state: StateFlow<ActivePlaybackState> = _state.asStateFlow()

    val onSaveProgress: MutableStateFlow<((String, Long, Long) -> Unit)?> = MutableStateFlow(null)
    val onRequestPlayVideo: MutableStateFlow<((VideoEntity) -> Unit)?> = MutableStateFlow(null)
    val onSleepTimerExpired: MutableStateFlow<(() -> Unit)?> = MutableStateFlow(null)

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
            if (isPlaying) startProgressPolling() else saveCurrentProgressNow()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val isBuffering = playbackState == Player.STATE_BUFFERING
            val duration = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                ?: _state.value.currentVideo?.durationMs ?: 0L
            _state.value = _state.value.copy(
                isBuffering = isBuffering,
                durationMs = duration,
                errorMessage = if (playbackState == Player.STATE_READY) null else _state.value.errorMessage,
            )
            updateBufferTelemetry()

            if (playbackState == Player.STATE_ENDED) {
                val endedVideo = _state.value.currentVideo
                if (endedVideo != null) {
                    onSaveProgress.value?.invoke(endedVideo.id, 0L, duration)
                }
                if (_state.value.sleepTimerOption == SleepTimerOption.END_OF_VIDEO) {
                    exoPlayer.pause()
                    clearSleepTimer()
                    onSleepTimerExpired.value?.invoke()
                } else if (currentSettings.autoPlayNext && _state.value.hasNext) {
                    playNext()
                } else {
                    exoPlayer.seekTo(0L)
                    exoPlayer.pause()
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            refreshTracksFromPlayer(tracks)
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _state.value = _state.value.copy(playbackSpeed = playbackParameters.speed)
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.value = _state.value.copy(
                errorMessage = "Could not play this local file. It may have been moved or uses an unsupported codec.",
                isBuffering = false,
                isPlaying = false,
            )
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        startProgressPolling()
    }

    fun getPlayer(): ExoPlayer = exoPlayer

    private fun createTrackSelector(): DefaultTrackSelector {
        return DefaultTrackSelector(context.applicationContext).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguage(currentSettings.preferredAudioLanguage)
                .setPreferredTextLanguage(currentSettings.preferredSubtitleLanguage)
                .build()
        }
    }

    private fun createExoPlayer(settings: PlayerSettingsState): ExoPlayer {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val mediaSourceFactory = DefaultMediaSourceFactory(
            AudioBufferConfig.buildLocalDataSourceFactory(context)
        )

        return ExoPlayer.Builder(context.applicationContext)
            .setTrackSelector(trackSelector)
            .setLoadControl(AudioBufferConfig.buildLoadControl(settings))
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
    }

    fun applySettings(settings: PlayerSettingsState, rebuildBufferEngine: Boolean = false) {
        val bufferChanged = settings.minBufferMs != currentSettings.minBufferMs ||
            settings.maxBufferMs != currentSettings.maxBufferMs ||
            settings.bufferForPlaybackMs != currentSettings.bufferForPlaybackMs ||
            settings.backBufferMs != currentSettings.backBufferMs
        currentSettings = settings

        trackSelector.parameters = trackSelector.buildUponParameters()
            .setPreferredAudioLanguage(settings.preferredAudioLanguage)
            .setPreferredTextLanguage(settings.preferredSubtitleLanguage)
            .build()

        if (rebuildBufferEngine && bufferChanged) {
            val prevVideo = _state.value.currentVideo
            val prevPos = exoPlayer.currentPosition
            val wasPlaying = exoPlayer.isPlaying
            val prevSpeed = exoPlayer.playbackParameters.speed

            exoPlayer.removeListener(playerListener)
            exoPlayer.release()
            trackSelector = createTrackSelector()
            exoPlayer = createExoPlayer(settings)
            exoPlayer.addListener(playerListener)

            if (prevVideo != null) {
                prepareAndPlay(
                    video = prevVideo,
                    subtitles = loadedSubtitleEntities,
                    startPositionMs = prevPos,
                    autoPlay = wasPlaying,
                    speedOverride = prevSpeed,
                    preserveAudioOnly = _state.value.isAudioOnlyMode,
                )
            }
        }
        updateBufferTelemetry()
    }

    fun setPlaylist(videos: List<VideoEntity>) {
        playlist = videos
        updatePlaylistBounds()
    }

    private fun updatePlaylistBounds() {
        val currentId = _state.value.currentVideo?.id
        val idx = if (currentId != null) playlist.indexOfFirst { it.id == currentId } else -1
        _state.value = _state.value.copy(
            hasPrevious = idx > 0,
            hasNext = idx >= 0 && idx < playlist.lastIndex,
        )
    }

    fun playNext(): Boolean {
        val currentId = _state.value.currentVideo?.id ?: return false
        val idx = playlist.indexOfFirst { it.id == currentId }
        if (idx < 0 || idx >= playlist.lastIndex) return false
        val nextVideo = playlist[idx + 1]
        onRequestPlayVideo.value?.invoke(nextVideo)
        return true
    }

    fun playPrevious(): Boolean {
        val currentId = _state.value.currentVideo?.id ?: return false
        val idx = playlist.indexOfFirst { it.id == currentId }
        if (idx <= 0) return false
        val prevVideo = playlist[idx - 1]
        onRequestPlayVideo.value?.invoke(prevVideo)
        return true
    }

    fun prepareAndPlay(
        video: VideoEntity,
        subtitles: List<SubtitleEntity>,
        startPositionMs: Long? = null,
        autoPlay: Boolean = true,
        speedOverride: Float? = null,
        preserveAudioOnly: Boolean = false,
    ) {
        loadedSubtitleEntities = subtitles

        // Fix: reset Audio-Only mode and re-enable video track when opening a new video
        val nextAudioOnly = if (preserveAudioOnly) _state.value.isAudioOnlyMode else false
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, nextAudioOnly)
            .build()

        val localPath = video.localFilePath ?: video.streamUrl
        val uriString = if (localPath.startsWith("content://") || localPath.startsWith("file://")) {
            localPath
        } else {
            Uri.fromFile(File(localPath)).toString()
        }

        val mediaItem = MediaItem.Builder()
            .setMediaId(video.id)
            .setUri(Uri.parse(uriString))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(video.title)
                    .setArtist(video.subtitle)
                    .setDescription(video.description)
                    .build()
            )
            .build()

        val initialSpeed = speedOverride ?: video.playbackSpeed.takeIf { it > 0.2f } ?: currentSettings.defaultSpeed
        val startPos = startPositionMs ?: video.lastPositionMs.takeIf { it > 2_000L && it < (video.durationMs - 5_000L) } ?: 0L

        _state.value = _state.value.copy(
            currentVideo = video,
            isAudioOnlyMode = nextAudioOnly,
            durationMs = video.durationMs,
            currentPositionMs = startPos,
            playbackSpeed = initialSpeed,
            subtitleOffsetMs = video.subtitleOffsetMs,
            errorMessage = null,
            isOfflineSource = true,
        )
        updatePlaylistBounds()

        exoPlayer.setMediaItem(mediaItem, startPos)
        exoPlayer.setPlaybackSpeed(initialSpeed)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = autoPlay

        if (currentSettings.backgroundAudioEnabled) {
            startPlaybackService()
        }

        buildInitialSubtitleList(subtitles)
        val preferredSub = subtitles.firstOrNull { it.languageCode.equals(video.preferredSubtitleLang, ignoreCase = true) }
            ?: subtitles.firstOrNull { it.languageCode.equals(currentSettings.preferredSubtitleLanguage, ignoreCase = true) }
            ?: subtitles.firstOrNull()
        if (video.preferredSubtitleLang != "off" && preferredSub != null) {
            selectSubtitleTrack(preferredSub.id)
        } else {
            selectSubtitleTrack(null)
        }
    }

    private fun buildInitialSubtitleList(subtitles: List<SubtitleEntity>) {
        val subTracks = subtitles.map { entity ->
            PlayerSubtitleTrack(
                id = entity.id,
                label = entity.label,
                languageCode = entity.languageCode,
                isSelected = entity.id == _state.value.activeSubtitleTrackId,
                isEmbedded = false,
                isSyncedOffline = entity.isSyncedOffline,
                localPath = entity.localFilePath,
                remoteUrl = null,
            )
        }
        _state.value = _state.value.copy(subtitleTracks = subTracks)
    }

    private fun refreshTracksFromPlayer(tracks: Tracks) {
        val liveAudio = mutableListOf<PlayerAudioTrack>()
        val liveSubs = mutableListOf<PlayerSubtitleTrack>()

        tracks.groups.forEachIndexed { groupIdx, group ->
            when (group.type) {
                C.TRACK_TYPE_AUDIO -> {
                    for (trackIdx in 0 until group.length) {
                        val format = group.getTrackFormat(trackIdx)
                        val lang = format.language ?: "und"
                        val display = format.label?.takeIf { it.isNotBlank() }
                            ?: languageDisplayName(lang)
                        val channels = when (format.channelCount) {
                            6 -> "5.1 Surround"
                            8 -> "7.1 Spatial"
                            2 -> "Stereo 2.0"
                            1 -> "Mono"
                            else -> "Audio"
                        }
                        val bitrate = if (format.bitrate > 0) format.bitrate / 1000 else 0
                        liveAudio.add(
                            PlayerAudioTrack(
                                id = "live_audio_${groupIdx}_$trackIdx",
                                label = display,
                                languageCode = lang,
                                channels = channels,
                                bitrateKbps = bitrate,
                                isSelected = group.isTrackSelected(trackIdx),
                                isEmbedded = true,
                                groupIndex = groupIdx,
                                trackIndex = trackIdx,
                            )
                        )
                    }
                }
                C.TRACK_TYPE_TEXT -> {
                    for (trackIdx in 0 until group.length) {
                        val format = group.getTrackFormat(trackIdx)
                        val lang = format.language ?: "und"
                        val display = format.label?.takeIf { it.isNotBlank() }
                            ?: "${languageDisplayName(lang)} (Embedded)"
                        liveSubs.add(
                            PlayerSubtitleTrack(
                                id = "live_sub_${groupIdx}_$trackIdx",
                                label = display,
                                languageCode = lang,
                                isSelected = group.isTrackSelected(trackIdx),
                                isEmbedded = true,
                                isSyncedOffline = true,
                                groupIndex = groupIdx,
                                trackIndex = trackIdx,
                            )
                        )
                    }
                }
            }
        }

        val offlineSubs = loadedSubtitleEntities.map { entity ->
            PlayerSubtitleTrack(
                id = entity.id,
                label = entity.label,
                languageCode = entity.languageCode,
                isSelected = entity.id == _state.value.activeSubtitleTrackId,
                isEmbedded = false,
                isSyncedOffline = entity.isSyncedOffline,
                localPath = entity.localFilePath,
                remoteUrl = null,
            )
        }

        _state.value = _state.value.copy(
            audioTracks = liveAudio,
            subtitleTracks = liveSubs + offlineSubs,
        )
    }

    fun selectAudioTrack(track: PlayerAudioTrack) {
        if (track.isEmbedded && track.groupIndex >= 0 && track.trackIndex >= 0) {
            val groups = exoPlayer.currentTracks.groups
            if (track.groupIndex < groups.size) {
                val mediaGroup = groups[track.groupIndex].mediaTrackGroup
                trackSelector.parameters = trackSelector.buildUponParameters()
                    .setPreferredAudioLanguage(track.languageCode)
                    .setOverrideForType(TrackSelectionOverride(mediaGroup, track.trackIndex))
                    .build()
            }
        }
        val updated = _state.value.audioTracks.map { it.copy(isSelected = it.id == track.id) }
        _state.value = _state.value.copy(audioTracks = updated)
    }

    fun selectSubtitleTrack(trackId: String?) {
        if (trackId == null) {
            trackSelector.parameters = trackSelector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            activeCues = emptyList()
            _state.value = _state.value.copy(
                activeSubtitleTrackId = null,
                activeSubtitleCue = null,
                subtitleTracks = _state.value.subtitleTracks.map { it.copy(isSelected = false) },
            )
            return
        }

        val target = _state.value.subtitleTracks.firstOrNull { it.id == trackId }
            ?: loadedSubtitleEntities.firstOrNull { it.id == trackId }?.let {
                PlayerSubtitleTrack(
                    id = it.id,
                    label = it.label,
                    languageCode = it.languageCode,
                    isSelected = true,
                    isEmbedded = false,
                    isSyncedOffline = it.isSyncedOffline,
                    localPath = it.localFilePath,
                )
            } ?: return

        if (target.isEmbedded && target.groupIndex >= 0 && target.trackIndex >= 0) {
            val groups = exoPlayer.currentTracks.groups
            if (target.groupIndex < groups.size) {
                val mediaGroup = groups[target.groupIndex].mediaTrackGroup
                trackSelector.parameters = trackSelector.buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(mediaGroup, target.trackIndex))
                    .build()
            }
            activeCues = emptyList()
        } else {
            trackSelector.parameters = trackSelector.buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
            loadExternalSubtitleCues(target)
        }

        _state.value = _state.value.copy(
            activeSubtitleTrackId = target.id,
            subtitleTracks = _state.value.subtitleTracks.map { it.copy(isSelected = it.id == target.id) },
        )
    }

    fun updateSubtitleOffset(offsetMs: Long) {
        val clamped = offsetMs.coerceIn(-15_000L, 15_000L)
        _state.value = _state.value.copy(subtitleOffsetMs = clamped)
        val cue = SubtitleParser.findActiveCue(activeCues, exoPlayer.currentPosition, clamped)
        _state.value = _state.value.copy(activeSubtitleCue = cue?.text)
    }

    fun updateSubtitlesList(subtitles: List<SubtitleEntity>) {
        loadedSubtitleEntities = subtitles
        refreshTracksFromPlayer(exoPlayer.currentTracks)
        val active = _state.value.activeSubtitleTrackId
        if (active != null && subtitles.any { it.id == active }) {
            selectSubtitleTrack(active)
        }
    }

    private fun loadExternalSubtitleCues(track: PlayerSubtitleTrack) {
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                val localPath = track.localPath
                val rawText = if (!localPath.isNullOrBlank() && File(localPath).exists()) {
                    File(localPath).readText()
                } else {
                    ""
                }
                SubtitleParser.parse(rawText)
            }
            activeCues = parsed
            val cue = SubtitleParser.findActiveCue(activeCues, exoPlayer.currentPosition, _state.value.subtitleOffsetMs)
            _state.value = _state.value.copy(activeSubtitleCue = cue?.text)
        }
    }

    fun togglePlayPause() {
        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
    }

    fun seekTo(positionMs: Long) {
        val max = _state.value.durationMs.coerceAtLeast(0L)
        val clamped = if (max > 0L) positionMs.coerceIn(0L, max) else positionMs.coerceAtLeast(0L)
        exoPlayer.seekTo(clamped)
        val cue = SubtitleParser.findActiveCue(activeCues, clamped, _state.value.subtitleOffsetMs)
        _state.value = _state.value.copy(
            currentPositionMs = clamped,
            activeSubtitleCue = cue?.text,
        )
        updateBufferTelemetry()
    }

    fun seekBy(deltaMs: Long) {
        seekTo(exoPlayer.currentPosition + deltaMs)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        exoPlayer.setPlaybackSpeed(clamped)
        _state.value = _state.value.copy(playbackSpeed = clamped)
    }

    fun setAudioOnlyMode(enabled: Boolean) {
        _state.value = _state.value.copy(isAudioOnlyMode = enabled)
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, enabled)
            .build()
        if (enabled && currentSettings.backgroundAudioEnabled) {
            startPlaybackService()
        }
    }

    fun cycleAspectMode(): VideoAspectMode {
        val next = when (_state.value.aspectMode) {
            VideoAspectMode.FIT -> VideoAspectMode.ZOOM
            VideoAspectMode.ZOOM -> VideoAspectMode.FILL
            VideoAspectMode.FILL -> VideoAspectMode.FIT
        }
        _state.value = _state.value.copy(aspectMode = next)
        return next
    }

    fun setSleepTimer(option: SleepTimerOption) {
        if (option == SleepTimerOption.OFF) {
            clearSleepTimer()
            return
        }
        if (option == SleepTimerOption.END_OF_VIDEO) {
            sleepTimerDeadlineMs = null
            _state.value = _state.value.copy(
                sleepTimerOption = option,
                sleepTimerRemainingMs = null,
            )
        } else {
            val totalMs = option.minutes * 60_000L
            sleepTimerDeadlineMs = System.currentTimeMillis() + totalMs
            _state.value = _state.value.copy(
                sleepTimerOption = option,
                sleepTimerRemainingMs = totalMs,
            )
        }
    }

    fun clearSleepTimer() {
        sleepTimerDeadlineMs = null
        _state.value = _state.value.copy(
            sleepTimerOption = SleepTimerOption.OFF,
            sleepTimerRemainingMs = null,
        )
    }

    fun stopAndClear() {
        saveCurrentProgressNow()
        clearSleepTimer()
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        activeCues = emptyList()
        _state.value = ActivePlaybackState(bufferTelemetry = _state.value.bufferTelemetry)
        runCatching {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }

    fun onAppBackgrounded() {
        if (!currentSettings.backgroundAudioEnabled) {
            exoPlayer.pause()
        } else if (exoPlayer.isPlaying) {
            startPlaybackService()
            _state.value = _state.value.copy(isBackgroundServiceActive = true)
        }
    }

    fun onAppForegrounded() {
        _state.value = _state.value.copy(isBackgroundServiceActive = false)
    }

    private fun startPlaybackService() {
        runCatching {
            context.startService(Intent(context, PlaybackService::class.java))
        }
    }

    private fun saveCurrentProgressNow() {
        val video = _state.value.currentVideo ?: return
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val dur = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: video.durationMs
        onSaveProgress.value?.invoke(video.id, pos, dur)
    }

    private fun updateBufferTelemetry() {
        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val buffered = exoPlayer.bufferedPosition.coerceAtLeast(pos)
        val ahead = (buffered - pos).coerceAtLeast(0L)
        _state.value = _state.value.copy(
            bufferTelemetry = BufferTelemetry(
                bufferedPositionMs = buffered,
                bufferedAheadMs = ahead,
                bufferedPercent = exoPlayer.bufferedPercentage.coerceIn(0, 100),
                isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING,
                activeProfile = currentSettings.bufferProfile,
                minBufferMs = currentSettings.minBufferMs,
                maxBufferMs = currentSettings.maxBufferMs,
                backBufferMs = currentSettings.backBufferMs,
                playbackBufferMs = currentSettings.bufferForPlaybackMs,
                cacheUsedBytes = 0L,
            )
        )
    }

    private fun startProgressPolling() {
        progressJob?.cancel()
        progressJob = scope.launch {
            var tickCount = 0
            while (isActive) {
                if (_state.value.currentVideo != null) {
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val dur = exoPlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                        ?: _state.value.currentVideo?.durationMs ?: 0L
                    val cue = SubtitleParser.findActiveCue(activeCues, pos, _state.value.subtitleOffsetMs)

                    var remainingSleepMs = _state.value.sleepTimerRemainingMs
                    val deadline = sleepTimerDeadlineMs
                    if (deadline != null) {
                        val left = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
                        if (left <= 0L) {
                            exoPlayer.pause()
                            clearSleepTimer()
                            onSleepTimerExpired.value?.invoke()
                            remainingSleepMs = null
                        } else {
                            remainingSleepMs = left
                        }
                    }

                    _state.value = _state.value.copy(
                        currentPositionMs = pos,
                        durationMs = dur,
                        activeSubtitleCue = cue?.text,
                        sleepTimerRemainingMs = remainingSleepMs,
                    )
                    updateBufferTelemetry()

                    tickCount++
                    if (tickCount % 20 == 0 && exoPlayer.isPlaying) {
                        saveCurrentProgressNow()
                    }
                }
                delay(250L)
            }
        }
    }
}
