package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.provider.Settings as AndroidSettings
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Forward5
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Replay30
import androidx.compose.material.icons.rounded.Replay5
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.db.VideoEntity
import com.example.data.model.BufferProfile
import com.example.data.model.PlayerAudioTrack
import com.example.data.model.PlayerSettingsState
import com.example.data.model.SleepTimerOption
import com.example.data.model.VideoAspectMode
import com.example.data.model.formatDuration
import com.example.player.ActivePlaybackState
import com.example.ui.components.VideoThumbnailImage
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class DragAxis { NONE, HORIZONTAL, VERTICAL_LEFT, VERTICAL_RIGHT }

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    exoPlayer: ExoPlayer,
    state: ActivePlaybackState,
    settings: PlayerSettingsState,
    onBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSetSpeed: (Float) -> Unit,
    onSelectAudioTrack: (PlayerAudioTrack) -> Unit,
    onSelectSubtitleTrack: (String?) -> Unit,
    onAdjustSubtitleOffset: (Long) -> Unit,
    onResetSubtitleOffset: () -> Unit,
    onImportSubtitle: () -> Unit,
    onToggleAudioOnly: (Boolean) -> Unit,
    onToggleRepeat: () -> Unit,
    onCycleAspectMode: () -> Unit,
    onSelectSleepTimer: (SleepTimerOption) -> Unit,
    onSelectBufferProfile: (BufferProfile) -> Unit,
    onSelectAudioBoost: (Int) -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onClearLoop: () -> Unit,
    onSelectQueueVideo: (VideoEntity) -> Unit,
    onEnterPip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val configuration = LocalConfiguration.current
    val isCurrentlyLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVolume = remember(audioManager) {
        audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    }

    var controlsVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showAudioSheet by remember { mutableStateOf(false) }
    var showSubSheet by remember { mutableStateOf(false) }
    var showBufferSheet by remember { mutableStateOf(false) }
    var showSleepSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubValue by remember { mutableFloatStateOf(0f) }
    var seekFlashText by remember { mutableStateOf<String?>(null) }

    // MX Player-style gestures: left vertical = brightness, right vertical = volume, horizontal = seek
    var brightnessLevel by remember {
        val sys = runCatching {
            AndroidSettings.System.getInt(context.contentResolver, AndroidSettings.System.SCREEN_BRIGHTNESS) / 255f
        }.getOrDefault(0.5f)
        val win = activity?.window?.attributes?.screenBrightness ?: -1f
        mutableFloatStateOf((if (win >= 0f) win else sys).coerceIn(0.02f, 1f))
    }
    var volumeLevel by remember {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        mutableFloatStateOf((cur.toFloat() / maxVolume.toFloat()).coerceIn(0f, 1f))
    }
    var showBrightnessHud by remember { mutableStateOf(false) }
    var showVolumeHud by remember { mutableStateOf(false) }
    var showHorizontalSeekHud by remember { mutableStateOf(false) }
    var horizontalSeekTargetMs by remember { mutableLongStateOf(0L) }
    var horizontalSeekDeltaMs by remember { mutableLongStateOf(0L) }
    val originalWindowBrightness = remember(activity) {
        activity?.window?.attributes?.screenBrightness ?: -1f
    }

    // True immersive fullscreen while player is visible; restore system bars, brightness, and auto-rotation on exit
    DisposableEffect(activity) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            window?.let { win ->
                val attrs = win.attributes
                attrs.screenBrightness = originalWindowBrightness
                win.attributes = attrs
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    LaunchedEffect(showBrightnessHud, brightnessLevel) {
        if (showBrightnessHud) {
            delay(850L)
            showBrightnessHud = false
        }
    }

    LaunchedEffect(showVolumeHud, volumeLevel) {
        if (showVolumeHud) {
            delay(850L)
            showVolumeHud = false
        }
    }

    val exitPlayer: () -> Unit = {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onBack()
    }

    BackHandler {
        exitPlayer()
    }

    val anySheetOpen = showSpeedSheet || showAudioSheet || showSubSheet || showBufferSheet || showSleepSheet || showQueueSheet
    LaunchedEffect(controlsVisible, state.isPlaying, anySheetOpen, isScrubbing) {
        if (controlsVisible && state.isPlaying && !anySheetOpen && !isScrubbing) {
            delay(4_000L)
            controlsVisible = false
        }
    }

    LaunchedEffect(seekFlashText) {
        if (seekFlashText != null) {
            delay(750L)
            seekFlashText = null
        }
    }

    val video = state.currentVideo ?: return
    val duration = state.durationMs.coerceAtLeast(1L)
    val seekSec = settings.seekDurationSeconds
    val currentSeekSec by rememberUpdatedState(seekSec)
    val currentOnSeekBy by rememberUpdatedState(onSeekBy)
    val currentOnTogglePlayPause by rememberUpdatedState(onTogglePlayPause)
    val currentIsPlaying by rememberUpdatedState(state.isPlaying)
    val displayPos = if (isScrubbing) (scrubValue * duration).toLong() else state.currentPositionMs
    val bufferedFraction = (state.bufferTelemetry.bufferedPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val selectedAudio = state.audioTracks.firstOrNull { it.isSelected }
    val resizeMode = when (state.aspectMode) {
        VideoAspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        VideoAspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        VideoAspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }

    val sleepBadgeLabel = when {
        state.sleepTimerOption == SleepTimerOption.END_OF_VIDEO -> "End"
        state.sleepTimerRemainingMs != null && state.sleepTimerRemainingMs > 0L -> {
            val mins = ((state.sleepTimerRemainingMs + 59_999L) / 60_000L)
            "${mins}m"
        }
        else -> null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(isLocked) {
                detectTapGestures(
                    onTap = { controlsVisible = !controlsVisible },
                    onDoubleTap = { offset ->
                        if (!isLocked) {
                            val sec = currentSeekSec
                            val deltaMs = sec * 1000L
                            val leftEdge = size.width / 3f
                            val rightEdge = size.width * 2f / 3f
                            when {
                                offset.x < leftEdge -> {
                                    currentOnSeekBy(-deltaMs)
                                    seekFlashText = "−${sec}s"
                                }
                                offset.x > rightEdge -> {
                                    currentOnSeekBy(deltaMs)
                                    seekFlashText = "+${sec}s"
                                }
                                else -> {
                                    val wasPlaying = currentIsPlaying
                                    currentOnTogglePlayPause()
                                    seekFlashText = if (wasPlaying) "Paused" else "Playing"
                                }
                            }
                        }
                    },
                )
            }
            .pointerInput(isLocked, maxVolume, duration) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (isLocked) return@awaitEachGesture

                    var axis = DragAxis.NONE
                    var totalDx = 0f
                    var totalDy = 0f
                    val startPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    var volFraction = (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat()).coerceIn(0f, 1f)
                    var brightFraction = brightnessLevel
                    val isLeftStart = down.position.x < size.width / 2f

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (axis == DragAxis.HORIZONTAL) {
                                onSeekTo(horizontalSeekTargetMs)
                                showHorizontalSeekHud = false
                            }
                            break
                        }

                        val delta = change.positionChange()
                        if (axis == DragAxis.NONE) {
                            totalDx += delta.x
                            totalDy += delta.y
                            if (abs(totalDx) > slop || abs(totalDy) > slop) {
                                axis = if (abs(totalDx) > abs(totalDy)) {
                                    DragAxis.HORIZONTAL
                                } else if (isLeftStart) {
                                    DragAxis.VERTICAL_LEFT
                                } else {
                                    volumeLevel = volFraction
                                    DragAxis.VERTICAL_RIGHT
                                }
                            }
                        } else {
                            change.consume()
                            when (axis) {
                                DragAxis.HORIZONTAL -> {
                                    totalDx += delta.x
                                    // Full screen width swipe maps to ~90s (scaled modestly for long videos)
                                    val seekWindowMs = (duration.coerceAtMost(180_000L) * 0.65f).toLong().coerceAtLeast(30_000L)
                                    val deltaMs = ((totalDx / size.width.coerceAtLeast(1)) * seekWindowMs).toLong()
                                    val target = (startPosMs + deltaMs).coerceIn(0L, duration)
                                    horizontalSeekDeltaMs = target - startPosMs
                                    horizontalSeekTargetMs = target
                                    showHorizontalSeekHud = true
                                }
                                DragAxis.VERTICAL_LEFT -> {
                                    val step = -delta.y / (size.height.coerceAtLeast(1) * 0.72f)
                                    brightFraction = (brightFraction + step).coerceIn(0.02f, 1f)
                                    brightnessLevel = brightFraction
                                    activity?.window?.let { win ->
                                        val attrs = win.attributes
                                        attrs.screenBrightness = brightFraction
                                        win.attributes = attrs
                                    }
                                    showBrightnessHud = true
                                    showVolumeHud = false
                                }
                                DragAxis.VERTICAL_RIGHT -> {
                                    val step = -delta.y / (size.height.coerceAtLeast(1) * 0.72f)
                                    volFraction = (volFraction + step).coerceIn(0f, 1f)
                                    volumeLevel = volFraction
                                    val targetStep = (volFraction * maxVolume).roundToInt().coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                                    showVolumeHud = true
                                    showBrightnessHud = false
                                }
                                DragAxis.NONE -> Unit
                            }
                        }
                    }
                }
            },
    ) {
        // Real ExoPlayer Surface with synchronized embedded subtitle styling & dynamic aspect mode
        if (!state.isAudioOnlyMode) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        this.resizeMode = resizeMode
                        keepScreenOn = true
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                    if (view.resizeMode != resizeMode) {
                        view.resizeMode = resizeMode
                    }
                    // Apply user's custom subtitle appearance only when values change
                    val styleKey = "${settings.subtitleFontSizeSp}_${settings.subtitleBackgroundOpacity}"
                    if (view.tag != styleKey) {
                        view.tag = styleKey
                        view.subtitleView?.apply {
                            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, settings.subtitleFontSizeSp)
                            val bgAlpha = (settings.subtitleBackgroundOpacity * 255).roundToInt().coerceIn(0, 255)
                            val bgColor = android.graphics.Color.argb(bgAlpha, 0, 0, 0)
                            setStyle(
                                CaptionStyleCompat(
                                    android.graphics.Color.WHITE,
                                    bgColor,
                                    android.graphics.Color.TRANSPARENT,
                                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                                    android.graphics.Color.BLACK,
                                    null,
                                )
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.surfaceContainerLowest,
                                MaterialTheme.colorScheme.surfaceContainer,
                                MaterialTheme.colorScheme.surfaceContainerLowest,
                            )
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 32.dp),
                ) {
                    VideoThumbnailImage(
                        videoUri = video.localFilePath ?: video.streamUrl,
                        fallbackResName = video.posterResName,
                        contentDescription = video.title,
                        modifier = Modifier
                            .size(220.dp)
                            .clip(RoundedCornerShape(28.dp)),
                    )
                    Spacer(Modifier.height(20.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "BACKGROUND AUDIO MODE",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = video.title,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${selectedAudio?.label ?: "Audio"} • Buffer +${String.format("%.1fs", state.bufferTelemetry.bufferedAheadMs / 1000f)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }

        // Left-side Brightness Vertical HUD (MX Player style)
        AnimatedVisibility(
            visible = showBrightnessHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 24.dp),
        ) {
            VerticalGestureHud(
                level = brightnessLevel,
                accentColor = MaterialTheme.colorScheme.primary,
                icon = if (brightnessLevel < 0.3f) Icons.Rounded.BrightnessLow else Icons.Rounded.BrightnessHigh,
                percentText = "${(brightnessLevel * 100).roundToInt()}%",
                testTag = "brightness_hud",
            )
        }

        // Right-side Volume Vertical HUD (MX Player style)
        AnimatedVisibility(
            visible = showVolumeHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 24.dp),
        ) {
            VerticalGestureHud(
                level = volumeLevel,
                accentColor = MaterialTheme.colorScheme.secondary,
                icon = if (volumeLevel <= 0.01f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                percentText = "${(volumeLevel * 100).roundToInt()}%",
                testTag = "volume_hud",
            )
        }

        // Horizontal Swipe-to-Seek HUD
        AnimatedVisibility(
            visible = showHorizontalSeekHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.testTag("horizontal_seek_hud"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (horizontalSeekDeltaMs >= 0L) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                    Column {
                        Text(
                            text = "${formatDuration(horizontalSeekTargetMs)} / ${formatDuration(duration)}",
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                        )
                        Text(
                            text = String.format("%+ds", horizontalSeekDeltaMs / 1000L),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        // Custom Subtitle Overlay (for external .srt / .vtt tracks)
        if (!state.activeSubtitleCue.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 24.dp, vertical = if (controlsVisible) 144.dp else 28.dp),
            ) {
                Surface(
                    color = Color.Black.copy(alpha = settings.subtitleBackgroundOpacity),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = state.activeSubtitleCue,
                        color = Color.White,
                        fontSize = settings.subtitleFontSizeSp.sp,
                        lineHeight = (settings.subtitleFontSizeSp * 1.32f).sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .testTag("subtitle_overlay_text"),
                    )
                }
            }
        }

        // Double-tap Seek Feedback
        AnimatedVisibility(
            visible = seekFlashText != null && !showHorizontalSeekHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Surface(
                color = Color.Black.copy(alpha = 0.72f),
                shape = RoundedCornerShape(18.dp),
            ) {
                Text(
                    text = seekFlashText.orEmpty(),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
        }

        if (!state.errorMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(top = 72.dp, start = 20.dp, end = 20.dp),
            ) {
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (isLocked) {
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp),
            ) {
                Surface(
                    onClick = { isLocked = false },
                    color = Color.Black.copy(alpha = 0.65f),
                    shape = CircleShape,
                    modifier = Modifier.testTag("player_unlock_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = stringResource(R.string.cd_unlock_controls), tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Unlock", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        // Main Player HUD Controls
        AnimatedVisibility(
            visible = controlsVisible && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.72f),
                            0.28f to Color.Black.copy(alpha = 0.22f),
                            0.65f to Color.Black.copy(alpha = 0.22f),
                            1f to Color.Black.copy(alpha = 0.85f),
                        )
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                // Top Bar (2 clean rows in portrait so title/metadata never squeeze; single row in landscape)
                val topActionIcons: @Composable () -> Unit = {
                    IconButton(
                        onClick = onToggleRepeat,
                        modifier = Modifier.testTag("player_repeat_button"),
                    ) {
                        Icon(
                            imageVector = if (state.repeatCurrentVideo) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            contentDescription = stringResource(R.string.cd_repeat_video),
                            tint = if (state.repeatCurrentVideo) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }

                    IconButton(
                        onClick = { showSleepSheet = true },
                        modifier = Modifier.testTag("player_sleep_timer_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bedtime,
                            contentDescription = stringResource(R.string.cd_sleep_timer),
                            tint = if (state.sleepTimerOption != SleepTimerOption.OFF) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }

                    IconButton(
                        onClick = { isLocked = true },
                        modifier = Modifier.testTag("player_lock_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = stringResource(R.string.cd_lock_controls),
                            tint = Color.White,
                        )
                    }

                    IconButton(
                        onClick = onEnterPip,
                        modifier = Modifier.testTag("player_pip_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PictureInPictureAlt,
                            contentDescription = stringResource(R.string.cd_pip),
                            tint = Color.White,
                        )
                    }

                    IconButton(
                        onClick = {
                            if (activity != null) {
                                activity.requestedOrientation = if (isCurrentlyLandscape) {
                                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                }
                            }
                        },
                        modifier = Modifier.testTag("player_orientation_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ScreenRotation,
                            contentDescription = stringResource(R.string.cd_fullscreen),
                            tint = Color.White,
                        )
                    }
                }

                val titleMetadataBlock: @Composable (Modifier) -> Unit = { blockModifier ->
                    Column(
                        modifier = blockModifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = state.queue.size > 1) { showQueueSheet = true }
                            .padding(vertical = 2.dp),
                    ) {
                        Text(
                            text = video.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = video.category.ifBlank { "OFFLINE" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Text(
                                text = "• Buf +${String.format("%.1fs", state.bufferTelemetry.bufferedAheadMs / 1000f)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.75f),
                                maxLines = 1,
                                softWrap = false,
                            )
                            if (state.repeatCurrentVideo) {
                                Text(
                                    text = "• Repeat",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (state.abLoopStartMs != null && state.abLoopEndMs != null) {
                                Text(
                                    text = "• A-B",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            if (sleepBadgeLabel != null) {
                                Text(
                                    text = "• Sleep $sleepBadgeLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                if (isCurrentlyLandscape) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = exitPlayer,
                            modifier = Modifier.testTag("player_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = Color.White,
                            )
                        }
                        titleMetadataBlock(Modifier.weight(1f))
                        topActionIcons()
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = exitPlayer,
                                modifier = Modifier.testTag("player_back_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(R.string.cd_back),
                                    tint = Color.White,
                                )
                            }
                            titleMetadataBlock(
                                Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            topActionIcons()
                        }
                    }
                }

                // Center Transport Controls with Previous / Rewind / Play / Forward / Next
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IconButton(
                        onClick = onPrevious,
                        enabled = state.hasPrevious,
                        modifier = Modifier.testTag("player_previous_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipPrevious,
                            contentDescription = stringResource(R.string.cd_prev_video),
                            tint = if (state.hasPrevious) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(30.dp),
                        )
                    }

                    IconButton(
                        onClick = { onSeekBy(-(seekSec * 1000L)) },
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .testTag("player_rewind_10"),
                    ) {
                        Icon(
                            imageVector = seekBackIcon(seekSec),
                            contentDescription = stringResource(R.string.cd_seek_back_dynamic, seekSec),
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    Surface(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(72.dp)
                            .testTag("player_play_pause_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (state.isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(30.dp),
                                    strokeWidth = 3.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = stringResource(R.string.cd_play_pause),
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(40.dp),
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = { onSeekBy(seekSec * 1000L) },
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .testTag("player_forward_10"),
                    ) {
                        Icon(
                            imageVector = seekForwardIcon(seekSec),
                            contentDescription = stringResource(R.string.cd_seek_forward_dynamic, seekSec),
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    IconButton(
                        onClick = onNext,
                        enabled = state.hasNext,
                        modifier = Modifier.testTag("player_next_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SkipNext,
                            contentDescription = stringResource(R.string.cd_next_video),
                            tint = if (state.hasNext) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                // Bottom Timeline & Control Chips
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        val trackColor = Color.White.copy(alpha = 0.22f)
                        val bufColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .padding(horizontal = 10.dp),
                        ) {
                            drawLine(
                                color = trackColor,
                                start = Offset(0f, size.height / 2f),
                                end = Offset(size.width, size.height / 2f),
                                strokeWidth = size.height,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = bufColor,
                                start = Offset(0f, size.height / 2f),
                                end = Offset(size.width * bufferedFraction, size.height / 2f),
                                strokeWidth = size.height,
                                cap = StrokeCap.Round,
                            )
                        }

                        Slider(
                            value = if (isScrubbing) scrubValue else (displayPos.toFloat() / duration.toFloat()).coerceIn(0f, 1f),
                            onValueChange = {
                                isScrubbing = true
                                scrubValue = it
                            },
                            onValueChangeFinished = {
                                onSeekTo((scrubValue * duration).toLong())
                                isScrubbing = false
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.Transparent,
                            ),
                            modifier = Modifier.testTag("player_seek_slider"),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatDuration(displayPos),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                        )
                        Text(
                            text = formatDuration(duration),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.78f),
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerHudChip(
                            icon = Icons.Rounded.Speed,
                            label = "${String.format("%.2g", state.playbackSpeed)}x",
                            active = abs(state.playbackSpeed - 1f) > 0.02f,
                            onClick = { showSpeedSheet = true },
                            testTag = "player_speed_chip",
                        )
                        PlayerHudChip(
                            icon = Icons.Rounded.GraphicEq,
                            label = selectedAudio?.languageCode?.uppercase()?.takeIf { it != "UND" } ?: "AUD",
                            active = state.audioTracks.size > 1,
                            onClick = { showAudioSheet = true },
                            testTag = "player_audio_chip",
                        )
                        PlayerHudChip(
                            icon = Icons.Rounded.ClosedCaption,
                            label = if (state.activeSubtitleTrackId != null) "CC" else "Off",
                            active = state.activeSubtitleTrackId != null,
                            onClick = { showSubSheet = true },
                            testTag = "player_subtitle_chip",
                        )
                        PlayerHudChip(
                            icon = Icons.Rounded.AspectRatio,
                            label = state.aspectMode.label,
                            active = state.aspectMode != VideoAspectMode.FIT,
                            onClick = onCycleAspectMode,
                            testTag = "player_aspect_chip",
                        )
                        PlayerHudChip(
                            icon = Icons.Rounded.Memory,
                            label = "${state.bufferTelemetry.bufferedPercent}%",
                            active = false,
                            onClick = { showBufferSheet = true },
                            testTag = "player_buffer_chip",
                        )
                        PlayerHudChip(
                            icon = if (state.isAudioOnlyMode) Icons.Rounded.Videocam else Icons.Rounded.Headphones,
                            label = if (state.isAudioOnlyMode) "Vid" else "Aud",
                            active = state.isAudioOnlyMode,
                            onClick = { onToggleAudioOnly(!state.isAudioOnlyMode) },
                            testTag = "player_audio_only_chip",
                        )
                    }
                }
            }
        }
    }

    if (showSpeedSheet) {
        SpeedSelectorSheet(
            currentSpeed = state.playbackSpeed,
            onSelectSpeed = onSetSpeed,
            onDismiss = { showSpeedSheet = false },
        )
    }
    if (showAudioSheet) {
        AudioTrackSheet(
            tracks = state.audioTracks,
            audioBoostPercent = state.audioBoostPercent,
            onSelectAudioBoost = onSelectAudioBoost,
            onSelectTrack = onSelectAudioTrack,
            onDismiss = { showAudioSheet = false },
        )
    }
    if (showSubSheet) {
        SubtitleSelectorSheet(
            tracks = state.subtitleTracks,
            activeTrackId = state.activeSubtitleTrackId,
            offsetMs = state.subtitleOffsetMs,
            onSelectTrack = onSelectSubtitleTrack,
            onAdjustOffset = onAdjustSubtitleOffset,
            onResetOffset = onResetSubtitleOffset,
            onImportSubtitle = onImportSubtitle,
            onDismiss = { showSubSheet = false },
        )
    }
    if (showBufferSheet) {
        BufferInspectorSheet(
            telemetry = state.bufferTelemetry,
            onSelectProfile = onSelectBufferProfile,
            onDismiss = { showBufferSheet = false },
        )
    }
    if (showSleepSheet) {
        SleepTimerSheet(
            activeOption = state.sleepTimerOption,
            remainingMs = state.sleepTimerRemainingMs,
            abLoopStartMs = state.abLoopStartMs,
            abLoopEndMs = state.abLoopEndMs,
            onSetLoopA = onSetLoopA,
            onSetLoopB = onSetLoopB,
            onClearLoop = onClearLoop,
            onSelectOption = onSelectSleepTimer,
            onDismiss = { showSleepSheet = false },
        )
    }
    if (showQueueSheet) {
        UpNextQueueSheet(
            queue = state.queue,
            currentVideoId = state.currentVideo?.id,
            onSelectVideo = onSelectQueueVideo,
            onDismiss = { showQueueSheet = false },
        )
    }
}

@Composable
private fun VerticalGestureHud(
    level: Float,
    accentColor: Color,
    icon: ImageVector,
    percentText: String,
    testTag: String,
) {
    Surface(
        color = Color.Black.copy(alpha = 0.68f),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.testTag(testTag),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(20.dp),
            )
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(112.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color.White.copy(alpha = 0.2f)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(level.coerceIn(0f, 1f))
                        .clip(RoundedCornerShape(3.dp))
                        .background(accentColor),
                )
            }
            Text(
                text = percentText,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun PlayerHudChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        onClick = onClick,
        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.14f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .height(48.dp)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) MaterialTheme.colorScheme.primary else Color.White,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) MaterialTheme.colorScheme.primary else Color.White,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

internal fun seekBackIcon(seconds: Int): ImageVector = when (seconds) {
    5 -> Icons.Rounded.Replay5
    30 -> Icons.Rounded.Replay30
    15 -> Icons.Rounded.FastRewind
    else -> Icons.Rounded.Replay10
}

internal fun seekForwardIcon(seconds: Int): ImageVector = when (seconds) {
    5 -> Icons.Rounded.Forward5
    30 -> Icons.Rounded.Forward30
    15 -> Icons.Rounded.FastForward
    else -> Icons.Rounded.Forward10
}
