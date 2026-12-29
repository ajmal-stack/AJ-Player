package com.example.player

import android.content.Context
import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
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
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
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
    val repeatCurrentVideo: Boolean = false,
    val audioBoostPercent: Int = 100,
    val abLoopStartMs: Long? = null,
    val abLoopEndMs: Long? = null,
    val queue: List<VideoEntity> = emptyList(),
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

    private var trackSelectorInstance: DefaultTrackSelector? = null
    private var exoPlayerInstance: ExoPlayer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var attachedAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
    private var autoAudioAppliedForVideoId: String? = null
    private var autoSubAppliedForVideoId: String? = null

    private val _state = MutableStateFlow(ActivePlaybackState())
    val state: StateFlow<ActivePlaybackState> = _state.asStateFlow()

    val onSaveProgress: MutableStateFlow<((String, Long, Long) -> Unit)?> = MutableStateFlow(null)
    val onRequestPlayVideo: MutableStateFlow<((VideoEntity) -> Unit)?> = MutableStateFlow(null)
    val onSleepTimerExpired: MutableStateFlow<(() -> Unit)?> = MutableStateFlow(null)

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
            if (isPlaying) {
                startProgressPolling()
            } else {
                saveCurrentProgressNow()
                stopProgressPollingIfIdle()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = exoPlayerInstance ?: return
            val isBuffering = playbackState == Player.STATE_BUFFERING
            val duration = player.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                ?: _state.value.currentVideo?.durationMs ?: 0L
            val prev = _state.value
            val pos = player.currentPosition.coerceAtLeast(0L)
            val buffered = player.bufferedPosition.coerceAtLeast(pos)
            _state.value = prev.copy(
                isBuffering = isBuffering,
                durationMs = duration,
                errorMessage = if (playbackState == Player.STATE_READY) null else prev.errorMessage,
                bufferTelemetry = buildBufferTelemetry(pos, buffered, player),
            )

            if (playbackState == Player.STATE_ENDED) {
                val endedVideo = _state.value.currentVideo
                if (endedVideo != null) {
                    onSaveProgress.value?.invoke(endedVideo.id, 0L, duration)
                }
                if (_state.value.sleepTimerOption == SleepTimerOption.END_OF_VIDEO) {
                    player.pause()
                    clearSleepTimer()
                    onSleepTimerExpired.value?.invoke()
                } else if (_state.value.repeatCurrentVideo) {
                    player.seekTo(0L)
                    player.play()
                } else if (currentSettings.autoPlayNext && _state.value.hasNext) {
                    playNext()
                } else {
                    player.seekTo(0L)
                    player.pause()
                    stopProgressPollingIfIdle()
                }
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            refreshTracksFromPlayer(tracks)
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (_state.value.playbackSpeed != playbackParameters.speed) {
                _state.value = _state.value.copy(playbackSpeed = playbackParameters.speed)
            }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            attachLoudnessEnhancer(audioSessionId)
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.value = _state.value.copy(
                errorMessage = "Could not play this local file. It may have been moved or uses an unsupported codec.",
                isBuffering = false,
                isPlaying = false,
            )
            stopProgressPollingIfIdle()
        }
    }

    private fun ensureTrackSelector(): DefaultTrackSelector {
        return trackSelectorInstance ?: createTrackSelector().also { trackSelectorInstance = it }
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayerInstance?.let { return it }
        val selector = ensureTrackSelector()
        val created = createExoPlayer(currentSettings, selector).apply {
            repeatMode = if (_state.value.repeatCurrentVideo) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            addListener(playerListener)
        }
        exoPlayerInstance = created
        return created
    }

    private val exoPlayer: ExoPlayer
        get() = ensurePlayer()

    private val trackSelector: DefaultTrackSelector
        get() = ensureTrackSelector()

    fun getPlayer(): ExoPlayer = ensurePlayer()

    private fun createTrackSelector(): DefaultTrackSelector {
        return DefaultTrackSelector(context.applicationContext).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguage(
                    currentSettings.preferredAudioLanguage.takeIf { currentSettings.autoSelectPreferredTracks }
                )
                .setPreferredTextLanguage(null)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .setAllowAudioMixedMimeTypeAdaptiveness(true)
                .setAllowAudioMixedSampleRateAdaptiveness(true)
                .setAllowAudioMixedChannelCountAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
                .build()
        }
    }

    private fun createExoPlayer(
        settings: PlayerSettingsState,
        selector: DefaultTrackSelector,
    ): ExoPlayer {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val renderersFactory = DefaultRenderersFactory(context.applicationContext)
            .setEnableDecoderFallback(true)
            .setEnableAudioTrackPlaybackParams(true)

        val mediaSourceFactory = DefaultMediaSourceFactory(
            AudioBufferConfig.buildLocalDataSourceFactory(context)
        )

        return ExoPlayer.Builder(context.applicationContext, renderersFactory)
            .setTrackSelector(selector)
            .setLoadControl(AudioBufferConfig.buildLoadControl(settings))
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build().apply {
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
            }
    }

    fun applySettings(settings: PlayerSettingsState, rebuildBufferEngine: Boolean = false) {
        val bufferChanged = settings.bufferProfile != currentSettings.bufferProfile ||
            settings.minBufferMs != currentSettings.minBufferMs ||
            settings.maxBufferMs != currentSettings.maxBufferMs ||
            settings.bufferForPlaybackMs != currentSettings.bufferForPlaybackMs ||
            settings.backBufferMs != currentSettings.backBufferMs
        currentSettings = settings

        trackSelectorInstance?.let { selector ->
            selector.parameters = selector.buildUponParameters()
                .setPreferredAudioLanguage(
                    settings.preferredAudioLanguage.takeIf { settings.autoSelectPreferredTracks }
                )
                .setPreferredTextLanguage(null)
                .setAllowAudioMixedMimeTypeAdaptiveness(true)
                .setAllowAudioMixedSampleRateAdaptiveness(true)
                .setAllowAudioMixedChannelCountAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
                .build()
        }

        val currentPlayer = exoPlayerInstance
        if (rebuildBufferEngine && bufferChanged && currentPlayer != null) {
            val prevVideo = _state.value.currentVideo
            val prevPos = currentPlayer.currentPosition
            val wasPlaying = currentPlayer.isPlaying
            val prevSpeed = currentPlayer.playbackParameters.speed

            currentPlayer.removeListener(playerListener)
            currentPlayer.release()
            val newSelector = createTrackSelector()
            trackSelectorInstance = newSelector
            val newPlayer = createExoPlayer(settings, newSelector).apply {
                repeatMode = if (_state.value.repeatCurrentVideo) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                addListener(playerListener)
            }
            exoPlayerInstance = newPlayer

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
        if (exoPlayerInstance != null) {
            updateBufferTelemetry()
        }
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
            queue = playlist,
        )
    }

    fun playFromQueue(video: VideoEntity) {
        if (video.id == _state.value.currentVideo?.id) return
        onRequestPlayVideo.value?.invoke(video)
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
        autoAudioAppliedForVideoId = null
        autoSubAppliedForVideoId = null
        activeCues = emptyList()

        // Reset Audio-Only mode, re-enable video track, keep text disabled until TrackLanguageMatcher decides
        val nextAudioOnly = if (preserveAudioOnly) _state.value.isAudioOnlyMode else false
        val manualAudio = video.preferredAudioLang.takeIf {
            it.isNotBlank() && video.id in currentSettings.manualAudioVideoIds
        }
        val initialPreferredAudio = manualAudio
            ?: currentSettings.preferredAudioLanguage.takeIf { currentSettings.autoSelectPreferredTracks }
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, nextAudioOnly)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setPreferredAudioLanguage(initialPreferredAudio)
            .setPreferredTextLanguage(null)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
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
            activeSubtitleTrackId = null,
            activeSubtitleCue = null,
            errorMessage = null,
            isOfflineSource = true,
            abLoopStartMs = null,
            abLoopEndMs = null,
        )
        updatePlaylistBounds()

        exoPlayer.setMediaItem(mediaItem, startPos)
        attachLoudnessEnhancer(exoPlayer.audioSessionId)
        exoPlayer.setPlaybackSpeed(initialSpeed)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = autoPlay

        if (currentSettings.backgroundAudioEnabled) {
            startPlaybackService()
        }

        buildInitialSubtitleList(subtitles)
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
        val audioCandidates = mutableListOf<TrackMatchCandidate>()
        val liveSubs = mutableListOf<PlayerSubtitleTrack>()
        val subCandidates = mutableListOf<TrackMatchCandidate>()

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
                        val id = "live_audio_${groupIdx}_$trackIdx"
                        liveAudio.add(
                            PlayerAudioTrack(
                                id = id,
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
                        audioCandidates.add(
                            TrackMatchCandidate(
                                id = id,
                                languageCode = format.language,
                                label = format.label,
                                isDefault = (format.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0,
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
                        val id = "live_sub_${groupIdx}_$trackIdx"
                        liveSubs.add(
                            PlayerSubtitleTrack(
                                id = id,
                                label = display,
                                languageCode = lang,
                                isSelected = group.isTrackSelected(trackIdx),
                                isEmbedded = true,
                                isSyncedOffline = true,
                                groupIndex = groupIdx,
                                trackIndex = trackIdx,
                            )
                        )
                        subCandidates.add(
                            TrackMatchCandidate(
                                id = id,
                                languageCode = format.language,
                                label = format.label,
                                isDefault = (format.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0,
                            )
                        )
                    }
                }
            }
        }

        val offlineSubs = loadedSubtitleEntities.map { entity ->
            subCandidates.add(
                TrackMatchCandidate(
                    id = entity.id,
                    languageCode = entity.languageCode,
                    label = entity.label,
                    isDefault = false,
                )
            )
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

        val allSubs = liveSubs + offlineSubs
        _state.value = _state.value.copy(
            audioTracks = liveAudio,
            subtitleTracks = allSubs,
        )

        val video = _state.value.currentVideo ?: return

        // Apply preferred or manual audio track once real audio tracks are available
        if (autoAudioAppliedForVideoId != video.id && liveAudio.isNotEmpty()) {
            autoAudioAppliedForVideoId = video.id
            val manualAudio = video.preferredAudioLang.takeIf {
                it.isNotBlank() && video.id in currentSettings.manualAudioVideoIds
            }
            val chosen = TrackLanguageMatcher.chooseAudioTrack(
                tracks = audioCandidates,
                preferredLang = currentSettings.preferredAudioLanguage,
                autoSelectEnabled = currentSettings.autoSelectPreferredTracks,
                manualLangOverride = manualAudio,
            )
            if (chosen != null) {
                val targetTrack = liveAudio.firstOrNull { it.id == chosen.id }
                if (targetTrack != null && !targetTrack.isSelected) {
                    applyAudioTrackInternal(targetTrack)
                }
            }
        }

        // Apply preferred or manual subtitle track once tracks are loaded; never auto-enable unrelated languages
        if (autoSubAppliedForVideoId != video.id && (tracks.groups.isNotEmpty() || offlineSubs.isNotEmpty())) {
            autoSubAppliedForVideoId = video.id
            val manualSub = video.preferredSubtitleLang.takeIf {
                it.isNotBlank() && video.id in currentSettings.manualSubVideoIds
            }
            val chosen = TrackLanguageMatcher.chooseSubtitleTrack(
                tracks = subCandidates,
                preferredLang = currentSettings.preferredSubtitleLanguage,
                autoSelectEnabled = currentSettings.autoSelectPreferredTracks,
                manualLangOverride = manualSub,
            )
            selectSubtitleTrackInternal(chosen?.id)
        }
    }

    private fun applyAudioTrackInternal(track: PlayerAudioTrack) {
        if (track.isEmbedded && track.groupIndex >= 0 && track.trackIndex >= 0) {
            val player = exoPlayerInstance ?: return
            val groups = player.currentTracks.groups
            if (track.groupIndex < groups.size) {
                val mediaGroup = groups[track.groupIndex].mediaTrackGroup
                trackSelector.parameters = trackSelector.buildUponParameters()
                    .setPreferredAudioLanguage(track.languageCode)
                    .setAllowAudioMixedMimeTypeAdaptiveness(true)
                    .setAllowAudioMixedSampleRateAdaptiveness(true)
                    .setAllowAudioMixedChannelCountAdaptiveness(true)
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .setOverrideForType(TrackSelectionOverride(mediaGroup, track.trackIndex))
                    .build()
            }
        }
        val updated = _state.value.audioTracks.map { it.copy(isSelected = it.id == track.id) }
        _state.value = _state.value.copy(audioTracks = updated)
        updateBufferTelemetry()
    }

    fun selectAudioTrack(track: PlayerAudioTrack) {
        autoAudioAppliedForVideoId = _state.value.currentVideo?.id
        applyAudioTrackInternal(track)
    }

    fun selectSubtitleTrack(trackId: String?) {
        autoSubAppliedForVideoId = _state.value.currentVideo?.id
        selectSubtitleTrackInternal(trackId)
    }

    private fun selectSubtitleTrackInternal(trackId: String?) {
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

    fun toggleRepeatCurrentVideo(): Boolean {
        val next = !_state.value.repeatCurrentVideo
        exoPlayerInstance?.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        _state.value = _state.value.copy(repeatCurrentVideo = next)
        return next
    }

    fun setAudioBoostPercent(percent: Int) {
        val clamped = percent.coerceIn(100, 200)
        _state.value = _state.value.copy(audioBoostPercent = clamped)
        val sessionId = exoPlayerInstance?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
            attachLoudnessEnhancer(sessionId)
        }
        applyLoudnessGain(clamped)
    }

    private fun attachLoudnessEnhancer(sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return
        if (attachedAudioSessionId == sessionId && loudnessEnhancer != null) {
            applyLoudnessGain(_state.value.audioBoostPercent)
            return
        }
        releaseLoudnessEnhancer()
        if (_state.value.audioBoostPercent <= 100) {
            attachedAudioSessionId = sessionId
            return
        }
        runCatching {
            loudnessEnhancer = LoudnessEnhancer(sessionId).apply {
                setTargetGain((_state.value.audioBoostPercent - 100) * 12)
                enabled = true
            }
            attachedAudioSessionId = sessionId
        }
    }

    private fun applyLoudnessGain(percent: Int) {
        val enhancer = loudnessEnhancer
        if (percent <= 100) {
            runCatching {
                enhancer?.setTargetGain(0)
                enhancer?.enabled = false
            }
            return
        }
        if (enhancer == null) {
            val sessionId = exoPlayerInstance?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
            if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
                runCatching {
                    loudnessEnhancer = LoudnessEnhancer(sessionId).apply {
                        setTargetGain((percent - 100) * 12)
                        enabled = true
                    }
                    attachedAudioSessionId = sessionId
                }
            }
            return
        }
        runCatching {
            enhancer.setTargetGain((percent - 100) * 12)
            enhancer.enabled = true
        }
    }

    private fun releaseLoudnessEnhancer() {
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        attachedAudioSessionId = C.AUDIO_SESSION_ID_UNSET
    }

    fun setAbLoopPointA() {
        val pos = exoPlayerInstance?.currentPosition?.coerceAtLeast(0L) ?: return
        val prevEnd = _state.value.abLoopEndMs
        val validEnd = if (prevEnd != null && prevEnd > pos + 500L) prevEnd else null
        _state.value = _state.value.copy(abLoopStartMs = pos, abLoopEndMs = validEnd)
    }

    fun setAbLoopPointB() {
        val pos = exoPlayerInstance?.currentPosition?.coerceAtLeast(0L) ?: return
        val start = _state.value.abLoopStartMs ?: 0L
        if (pos <= start + 500L) return
        _state.value = _state.value.copy(abLoopStartMs = start, abLoopEndMs = pos)
    }

    fun clearAbLoop() {
        _state.value = _state.value.copy(abLoopStartMs = null, abLoopEndMs = null)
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
            startProgressPolling()
        }
    }

    fun clearSleepTimer() {
        sleepTimerDeadlineMs = null
        _state.value = _state.value.copy(
            sleepTimerOption = SleepTimerOption.OFF,
            sleepTimerRemainingMs = null,
        )
        stopProgressPollingIfIdle()
    }

    fun stopAndClear() {
        saveCurrentProgressNow()
        progressJob?.cancel()
        progressJob = null
        sleepTimerDeadlineMs = null
        exoPlayerInstance?.apply {
            stop()
            clearMediaItems()
        }
        activeCues = emptyList()
        releaseLoudnessEnhancer()
        val keepRepeat = _state.value.repeatCurrentVideo
        val keepBoost = _state.value.audioBoostPercent
        _state.value = ActivePlaybackState(
            bufferTelemetry = _state.value.bufferTelemetry,
            repeatCurrentVideo = keepRepeat,
            audioBoostPercent = keepBoost,
        )
        runCatching {
            context.stopService(Intent(context, PlaybackService::class.java))
        }
    }

    fun release() {
        stopAndClear()
        releaseLoudnessEnhancer()
        exoPlayerInstance?.let { player ->
            player.removeListener(playerListener)
            player.release()
        }
        exoPlayerInstance = null
        trackSelectorInstance = null
    }

    fun onAppBackgrounded() {
        if (!currentSettings.backgroundAudioEnabled) {
            exoPlayerInstance?.pause()
            stopProgressPollingIfIdle()
        } else if (exoPlayerInstance?.isPlaying == true) {
            startPlaybackService()
            _state.value = _state.value.copy(isBackgroundServiceActive = true)
        }
    }

    fun onAppForegrounded() {
        _state.value = _state.value.copy(isBackgroundServiceActive = false)
        if (exoPlayerInstance?.isPlaying == true || sleepTimerDeadlineMs != null) {
            startProgressPolling()
        }
    }

    private fun startPlaybackService() {
        runCatching {
            context.startService(Intent(context, PlaybackService::class.java))
        }
    }

    private fun saveCurrentProgressNow() {
        val video = _state.value.currentVideo ?: return
        val player = exoPlayerInstance ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val dur = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: video.durationMs
        onSaveProgress.value?.invoke(video.id, pos, dur)
    }

    private fun buildBufferTelemetry(pos: Long, buffered: Long, player: ExoPlayer): BufferTelemetry {
        val ahead = (buffered - pos).coerceAtLeast(0L)
        return BufferTelemetry(
            bufferedPositionMs = buffered,
            bufferedAheadMs = ahead,
            bufferedPercent = player.bufferedPercentage.coerceIn(0, 100),
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            activeProfile = currentSettings.bufferProfile,
            minBufferMs = currentSettings.minBufferMs,
            maxBufferMs = currentSettings.maxBufferMs,
            backBufferMs = currentSettings.backBufferMs,
            playbackBufferMs = currentSettings.bufferForPlaybackMs,
            cacheUsedBytes = 0L,
        )
    }

    private fun updateBufferTelemetry() {
        val player = exoPlayerInstance ?: return
        val pos = player.currentPosition.coerceAtLeast(0L)
        val buffered = player.bufferedPosition.coerceAtLeast(pos)
        val nextTelemetry = buildBufferTelemetry(pos, buffered, player)
        if (_state.value.bufferTelemetry != nextTelemetry) {
            _state.value = _state.value.copy(bufferTelemetry = nextTelemetry)
        }
    }

    private fun stopProgressPollingIfIdle() {
        val playing = exoPlayerInstance?.isPlaying == true
        if (!playing && sleepTimerDeadlineMs == null) {
            progressJob?.cancel()
            progressJob = null
        }
    }

    private fun startProgressPolling() {
        if (progressJob?.isActive == true) return
        progressJob = scope.launch {
            var tickCount = 0
            while (isActive) {
                val player = exoPlayerInstance
                val prev = _state.value
                val shouldRun = player != null && prev.currentVideo != null &&
                    (player.isPlaying || sleepTimerDeadlineMs != null)
                if (!shouldRun) {
                    progressJob = null
                    break
                }

                val pos = player.currentPosition.coerceAtLeast(0L)
                val loopStart = prev.abLoopStartMs
                val loopEnd = prev.abLoopEndMs
                if (loopStart != null && loopEnd != null && loopEnd > loopStart + 500L && pos >= loopEnd) {
                    player.seekTo(loopStart)
                }
                val dur = player.duration.takeIf { it > 0L && it != C.TIME_UNSET }
                    ?: prev.currentVideo.durationMs
                val cueText = if (activeCues.isNotEmpty()) {
                    SubtitleParser.findActiveCue(activeCues, pos, prev.subtitleOffsetMs)?.text
                } else null

                var remainingSleepMs = prev.sleepTimerRemainingMs
                val deadline = sleepTimerDeadlineMs
                if (deadline != null) {
                    val left = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
                    if (left <= 0L) {
                        player.pause()
                        sleepTimerDeadlineMs = null
                        onSleepTimerExpired.value?.invoke()
                        remainingSleepMs = null
                    } else {
                        remainingSleepMs = left
                    }
                }

                val buffered = player.bufferedPosition.coerceAtLeast(pos)
                val telemetry = buildBufferTelemetry(pos, buffered, player)

                val nextSleepOption = if (deadline != null && remainingSleepMs == null) {
                    SleepTimerOption.OFF
                } else prev.sleepTimerOption

                // Emit a single coalesced state update only when something actually changed
                if (prev.currentPositionMs != pos ||
                    prev.durationMs != dur ||
                    prev.activeSubtitleCue != cueText ||
                    prev.sleepTimerRemainingMs != remainingSleepMs ||
                    prev.sleepTimerOption != nextSleepOption ||
                    prev.bufferTelemetry != telemetry
                ) {
                    _state.value = prev.copy(
                        currentPositionMs = pos,
                        durationMs = dur,
                        activeSubtitleCue = cueText,
                        sleepTimerOption = nextSleepOption,
                        sleepTimerRemainingMs = remainingSleepMs,
                        bufferTelemetry = telemetry,
                    )
                }

                tickCount++
                if (tickCount % 20 == 0 && player.isPlaying) {
                    saveCurrentProgressNow()
                }
                delay(250L)
            }
        }
    }
}
