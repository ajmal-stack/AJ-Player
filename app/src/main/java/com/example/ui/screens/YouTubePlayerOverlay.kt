package com.example.ui.screens

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.R
import com.example.data.db.YouTubeItemEntity
import com.example.data.model.formatDuration
import com.example.player.YouTubePlaybackState
import com.example.player.YouTubePlayerController
import com.example.player.YouTubePlaylistEntry

private val YOUTUBE_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/**
 * Hosts a SINGLE persistent WebView instance for YouTube playback so minimizing
 * between Expanded Player, In-App Live Mini-Player, and System PiP NEVER drops
 * or restarts the playing video.
 */
@Composable
fun YouTubePlayerOverlay(
    controller: YouTubePlayerController,
    state: YouTubePlaybackState,
    savedItems: List<YouTubeItemEntity>,
    isInPipMode: Boolean,
    seekDurationSeconds: Int = 10,
    bottomNavClearanceDp: androidx.compose.ui.unit.Dp,
    onEnterPip: () -> Unit,
    onPlayItem: (YouTubeItemEntity) -> Unit,
    onToggleBackgroundAudio: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeItem = state.activeItem ?: return
    val context = LocalContext.current
    val activity = context as? Activity
    val density = LocalDensity.current

    // Back button minimizes the expanded YouTube player so playback keeps going!
    BackHandler(enabled = state.isExpanded && !isInPipMode) {
        if (activity?.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            controller.minimize()
        }
    }

    val statusBarTopDp = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navBarBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    val controlsListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isLandscape = maxWidth > maxHeight
        var landscapeControlsVisible by remember { mutableStateOf(true) }

        LaunchedEffect(isLandscape, state.isExpanded, landscapeControlsVisible) {
            if (isLandscape && state.isExpanded && !isInPipMode && landscapeControlsVisible) {
                delay(3_000L)
                landscapeControlsVisible = false
            } else if (!isLandscape) {
                landscapeControlsVisible = true
            }
        }

        // Item offset where playlistItems begin inside the expanded LazyColumn
        val playlistHeaderOffset = (if (!state.errorMessage.isNullOrBlank()) 1 else 0) + 5
        val isCurrentTrackVisible by remember(state.playlistIndex, state.playlistItems.size, playlistHeaderOffset) {
            derivedStateOf {
                if (state.playlistItems.isEmpty()) return@derivedStateOf true
                val targetKey = "pl_${state.playlistIndex}_"
                controlsListState.layoutInfo.visibleItemsInfo.any { info ->
                    (info.key as? String)?.startsWith(targetKey) == true
                }
            }
        }

        // Auto-scroll playlist smoothly when advancing to another track
        LaunchedEffect(state.playlistIndex, state.playlistItems.size, state.isExpanded, isLandscape) {
            if (state.isExpanded && !isLandscape && state.isPlaylistActive && state.playlistItems.isNotEmpty()) {
                val targetIndex = (playlistHeaderOffset + state.playlistIndex)
                    .coerceIn(0, (playlistHeaderOffset + state.playlistItems.lastIndex).coerceAtLeast(0))
                if (!isCurrentTrackVisible && state.playlistIndex > 0) {
                    runCatching { controlsListState.animateScrollToItem(targetIndex) }
                }
            }
        }
        val fullWidth = maxWidth
        val fullHeight = maxHeight

        val topBarHeight = 56.dp
        val expandedTopOffset = when {
            isInPipMode -> 0.dp
            isLandscape -> 0.dp
            else -> statusBarTopDp + topBarHeight
        }
        val expandedVideoHeight = when {
            isInPipMode -> fullHeight
            isLandscape -> fullHeight
            else -> (fullWidth * 9f / 16f).coerceAtMost(fullHeight * 0.42f)
        }

        // Docked live mini-player card geometry right above the bottom NavigationBar
        val miniMarginH = 12.dp
        val miniCardHeight = 82.dp
        val miniVideoWidth = 146.dp
        val miniVideoHeight = miniCardHeight
        val miniTopOffset = (fullHeight - navBarBottomDp - bottomNavClearanceDp - miniCardHeight - 8.dp)
            .coerceAtLeast(statusBarTopDp + 16.dp)

        val targetLeft by animateDpAsState(
            targetValue = if (state.isExpanded || isInPipMode) 0.dp else miniMarginH,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "yt_left",
        )
        val targetTop by animateDpAsState(
            targetValue = if (state.isExpanded || isInPipMode) expandedTopOffset else miniTopOffset,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "yt_top",
        )
        val targetVideoWidth by animateDpAsState(
            targetValue = if (state.isExpanded || isInPipMode) fullWidth else miniVideoWidth,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "yt_width",
        )
        val targetVideoHeight by animateDpAsState(
            targetValue = if (state.isExpanded || isInPipMode) expandedVideoHeight else miniVideoHeight,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "yt_height",
        )
        val targetCorner by animateDpAsState(
            targetValue = if (state.isExpanded || isInPipMode) 0.dp else 14.dp,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "yt_corner",
        )

        // Expanded Background + Controls Chrome (never covers WebView directly)
        AnimatedVisibility(
            visible = state.isExpanded && !isInPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .clickable(enabled = true, onClick = { /* consume background taps */ }),
            ) {
                if (!isLandscape) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing),
                    ) {
                        // Top Bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(topBarHeight)
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { controller.minimize() },
                                modifier = Modifier.testTag("youtube_minimize_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.cd_minimize_youtube),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(30.dp),
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.currentVideoTitle ?: activeItem.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        val channel = state.currentChannelName
                                        if (state.isPlaylistActive) {
                                            append(activeItem.title)
                                            if (state.playlistSize > 0) {
                                                append(" • ${state.playlistIndex + 1}/${state.playlistSize}")
                                            }
                                        } else {
                                            append(channel ?: "YouTube Video")
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            IconButton(
                                onClick = onEnterPip,
                                modifier = Modifier.testTag("youtube_pip_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PictureInPictureAlt,
                                    contentDescription = stringResource(R.string.cd_pip),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }

                            IconButton(
                                onClick = {
                                    activity?.let { act ->
                                        act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    }
                                },
                                modifier = Modifier.testTag("youtube_fullscreen_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ScreenRotation,
                                    contentDescription = stringResource(R.string.cd_fullscreen),
                                    tint = MaterialTheme.colorScheme.onBackground,
                                )
                            }

                            IconButton(
                                onClick = { controller.closeAndStop() },
                                modifier = Modifier.testTag("youtube_close_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cd_close_youtube),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        // Reserved slot matching the persistent WebView position below
                        Spacer(modifier = Modifier.height(expandedVideoHeight))

                        // Player Controls + Speed + Queue below the live video
                        LazyColumn(
                            state = controlsListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!state.errorMessage.isNullOrBlank()) {
                                item {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ErrorOutline,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = state.errorMessage,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                )
                                            }
                                            Spacer(Modifier.height(10.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = { controller.reload() },
                                                    modifier = Modifier.height(48.dp),
                                                ) {
                                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text(stringResource(R.string.youtube_retry))
                                                }
                                                state.openExternallyUrl?.let { url ->
                                                    Button(
                                                        onClick = { controller.openExternalUrl(url) },
                                                        modifier = Modifier.height(48.dp),
                                                    ) {
                                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                                        Spacer(Modifier.width(6.dp))
                                                        Text(stringResource(R.string.youtube_open_in_youtube))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Seek Slider + Timing
                            item {
                                val durationSec = state.durationSeconds.coerceAtLeast(1f)
                                val shownSec = if (isScrubbing) scrubFraction * durationSec else state.currentSeconds
                                Column {
                                    Slider(
                                        value = if (isScrubbing) scrubFraction else state.progressFraction,
                                        onValueChange = {
                                            isScrubbing = true
                                            scrubFraction = it
                                        },
                                        onValueChangeFinished = {
                                            controller.seekTo(scrubFraction * durationSec)
                                            isScrubbing = false
                                        },
                                        colors = SliderDefaults.colors(
                                            thumbColor = MaterialTheme.colorScheme.primary,
                                            activeTrackColor = MaterialTheme.colorScheme.primary,
                                        ),
                                        modifier = Modifier.testTag("youtube_seek_slider"),
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = formatDuration((shownSec * 1000f).toLong()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            text = formatDuration((state.durationSeconds * 1000f).toLong()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            // Transport Buttons
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(
                                        onClick = { controller.previousVideo() },
                                        enabled = state.isPlaylistActive,
                                        modifier = Modifier.testTag("youtube_prev_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SkipPrevious,
                                            contentDescription = stringResource(R.string.cd_prev_video),
                                            tint = if (state.isPlaylistActive) {
                                                MaterialTheme.colorScheme.onBackground
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                            },
                                            modifier = Modifier.size(30.dp),
                                        )
                                    }

                                    IconButton(
                                        onClick = { controller.seekBy(-seekDurationSeconds.toFloat()) },
                                        modifier = Modifier.testTag("youtube_rewind_button"),
                                    ) {
                                        Icon(
                                            imageVector = seekBackIcon(seekDurationSeconds),
                                            contentDescription = stringResource(R.string.cd_seek_back_dynamic, seekDurationSeconds),
                                            tint = MaterialTheme.colorScheme.onBackground,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }

                                    Surface(
                                        onClick = { controller.togglePlayPause() },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .testTag("youtube_play_pause_button"),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (state.isBuffering || state.isTransitioning) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(28.dp),
                                                    strokeWidth = 3.dp,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                    contentDescription = stringResource(R.string.cd_play_pause),
                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(36.dp),
                                                )
                                            }
                                        }
                                    }

                                    IconButton(
                                        onClick = { controller.seekBy(seekDurationSeconds.toFloat()) },
                                        modifier = Modifier.testTag("youtube_forward_button"),
                                    ) {
                                        Icon(
                                            imageVector = seekForwardIcon(seekDurationSeconds),
                                            contentDescription = stringResource(R.string.cd_seek_forward_dynamic, seekDurationSeconds),
                                            tint = MaterialTheme.colorScheme.onBackground,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }

                                    IconButton(
                                        onClick = { controller.nextVideo() },
                                        enabled = state.isPlaylistActive,
                                        modifier = Modifier.testTag("youtube_next_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SkipNext,
                                            contentDescription = stringResource(R.string.cd_next_video),
                                            tint = if (state.isPlaylistActive) {
                                                MaterialTheme.colorScheme.onBackground
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                            },
                                            modifier = Modifier.size(30.dp),
                                        )
                                    }
                                }
                            }

                            // Quick Utility Row (Background Audio, Shuffle, Repeat, Mute, Reload, Share, Open)
                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    IconButton(
                                        onClick = onToggleBackgroundAudio,
                                        modifier = Modifier.testTag("youtube_bg_audio_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Headphones,
                                            contentDescription = stringResource(R.string.cd_youtube_bg_audio),
                                            tint = if (state.backgroundAudioAllowed) {
                                                MaterialTheme.colorScheme.secondary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            },
                                        )
                                    }

                                    if (state.isPlaylistActive) {
                                        IconButton(
                                            onClick = { controller.toggleShufflePlaylist() },
                                            modifier = Modifier.testTag("youtube_shuffle_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Shuffle,
                                                contentDescription = stringResource(R.string.youtube_cd_shuffle),
                                                tint = if (state.isShuffleEnabled) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        }
                                    }

                                    IconButton(
                                        onClick = { controller.toggleRepeatTrack() },
                                        modifier = Modifier.testTag("youtube_repeat_button"),
                                    ) {
                                        Icon(
                                            imageVector = if (state.isRepeatEnabled) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                            contentDescription = stringResource(R.string.youtube_cd_repeat_track),
                                            tint = if (state.isRepeatEnabled) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }

                                    IconButton(
                                        onClick = { controller.toggleMute() },
                                        modifier = Modifier.testTag("youtube_mute_button"),
                                    ) {
                                        Icon(
                                            imageVector = if (state.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                            contentDescription = stringResource(R.string.cd_mute_toggle),
                                            tint = if (state.isMuted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,
                                        )
                                    }

                                    IconButton(
                                        onClick = { controller.reload() },
                                        modifier = Modifier.testTag("youtube_reload_button"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = stringResource(R.string.youtube_cd_reload),
                                            tint = MaterialTheme.colorScheme.onBackground,
                                        )
                                    }

                                    state.openExternallyUrl?.let { url ->
                                        IconButton(
                                            onClick = {
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, url)
                                                }
                                                runCatching {
                                                    context.startActivity(Intent.createChooser(shareIntent, null))
                                                }
                                            },
                                            modifier = Modifier.testTag("youtube_share_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Share,
                                                contentDescription = stringResource(R.string.youtube_cd_share),
                                                tint = MaterialTheme.colorScheme.onBackground,
                                            )
                                        }

                                        IconButton(
                                            onClick = { controller.openExternalUrl(url) },
                                            modifier = Modifier.testTag("youtube_open_external_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                                contentDescription = stringResource(R.string.cd_open_in_youtube),
                                                tint = MaterialTheme.colorScheme.secondary,
                                            )
                                        }
                                    }
                                }
                            }

                            // Playback Speed Chips
                            item {
                                Text(
                                    text = stringResource(R.string.youtube_playback_speed),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Spacer(Modifier.height(6.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(YOUTUBE_SPEEDS) { spd ->
                                        FilterChip(
                                            selected = kotlin.math.abs(state.playbackSpeed - spd) < 0.02f,
                                            onClick = { controller.setPlaybackSpeed(spd) },
                                            label = { Text("${String.format("%.2g", spd)}x") },
                                            modifier = Modifier.testTag("youtube_speed_${spd}"),
                                        )
                                    }
                                }
                            }

                            // Playlist Videos List (all videos in the active playlist shown below the player)
                            if (state.isPlaylistActive) {
                                item {
                                    Spacer(Modifier.height(4.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(22.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(R.string.youtube_playlist_videos_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onBackground,
                                            )
                                        }
                                        if (state.playlistItems.isNotEmpty()) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (!isCurrentTrackVisible) {
                                                    Surface(
                                                        onClick = {
                                                            coroutineScope.launch {
                                                                val targetIndex = (playlistHeaderOffset + state.playlistIndex)
                                                                    .coerceIn(0, (playlistHeaderOffset + state.playlistItems.lastIndex).coerceAtLeast(0))
                                                                runCatching { controlsListState.animateScrollToItem(targetIndex) }
                                                            }
                                                        },
                                                        color = MaterialTheme.colorScheme.primaryContainer,
                                                        shape = RoundedCornerShape(999.dp),
                                                        modifier = Modifier.testTag("youtube_jump_current_track"),
                                                    ) {
                                                        Text(
                                                            text = stringResource(R.string.youtube_jump_to_current),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            fontWeight = FontWeight.SemiBold,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                        )
                                                    }
                                                }
                                                Surface(
                                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                                    shape = RoundedCornerShape(999.dp),
                                                ) {
                                                    Text(
                                                        text = "${state.playlistIndex + 1} / ${state.playlistItems.size}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (state.playlistItems.isEmpty() && state.errorMessage.isNullOrBlank()) {
                                    item {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(16.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(20.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.secondary,
                                                )
                                                Text(
                                                    text = stringResource(R.string.youtube_playlist_loading),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    items(
                                        items = state.playlistItems,
                                        key = { "pl_${it.index}_${it.videoId}" },
                                    ) { entry ->
                                        PlaylistVideoRow(
                                            entry = entry,
                                            isCurrent = entry.index == state.playlistIndex,
                                            isPlaying = state.isPlaying && entry.index == state.playlistIndex,
                                            onClick = { controller.playPlaylistIndex(entry.index) },
                                        )
                                    }
                                }
                            }

                            // Saved YouTube Queue for quick switching
                            if (savedItems.size > 1) {
                                item {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(R.string.youtube_saved_queue_header),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                }
                                items(savedItems.filter { it.id != activeItem.id }, key = { "q_${it.id}" }) { qItem ->
                                    Surface(
                                        onClick = { onPlayItem(qItem) },
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = if (qItem.isPlaylist) {
                                                    Icons.AutoMirrored.Rounded.PlaylistPlay
                                                } else {
                                                    Icons.Rounded.OndemandVideo
                                                },
                                                contentDescription = null,
                                                tint = if (qItem.isPlaylist) {
                                                    MaterialTheme.colorScheme.secondary
                                                } else {
                                                    MaterialTheme.colorScheme.tertiary
                                                },
                                                modifier = Modifier.size(22.dp),
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = qItem.title,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = if (qItem.isPlaylist) "Playlist" else qItem.channelName.ifBlank { "Video" },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = stringResource(R.string.action_play),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Minimized Live Mini-Player Card Chrome (sits behind the right half & border of the live WebView)
        if (!state.isExpanded && !isInPipMode) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                tonalElevation = 8.dp,
                shadowElevation = 10.dp,
                modifier = Modifier
                    .offset(x = miniMarginH, y = miniTopOffset)
                    .width(fullWidth - miniMarginH * 2)
                    .height(miniCardHeight)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { controller.expand() }
                    .testTag("youtube_mini_player_bar"),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = miniVideoWidth + 10.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.currentVideoTitle ?: activeItem.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = buildString {
                                    append(if (state.isPlaying) "Playing" else if (state.isBuffering || state.isTransitioning) "Loading…" else "Paused")
                                    if (state.isPlaylistActive && state.playlistSize > 0) {
                                        append(" • ${state.playlistIndex + 1}/${state.playlistSize}")
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }

                        if (state.isPlaylistActive) {
                            IconButton(
                                onClick = { controller.nextVideo() },
                                modifier = Modifier.testTag("youtube_mini_next"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SkipNext,
                                    contentDescription = stringResource(R.string.cd_next_video),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }

                        IconButton(
                            onClick = { controller.togglePlayPause() },
                            modifier = Modifier.testTag("youtube_mini_play_pause"),
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                        }

                        IconButton(
                            onClick = { controller.closeAndStop() },
                            modifier = Modifier.testTag("youtube_mini_close"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_close_youtube),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { state.progressFraction },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }

        // SINGLE PERSISTENT WebView — stays mounted in this exact parent slot at all times!
        Box(
            modifier = Modifier
                .offset(x = targetLeft, y = targetTop)
                .width(targetVideoWidth)
                .height(targetVideoHeight)
                .clip(RoundedCornerShape(topStart = targetCorner, bottomStart = targetCorner, topEnd = 0.dp, bottomEnd = 0.dp))
                .background(Color.Black),
        ) {
            AndroidView(
                factory = { ctx -> controller.getOrCreateWebView(ctx) },
                update = { /* Intentionally kept alive with no reload */ },
                modifier = Modifier.fillMaxSize(),
            )

            // In minimized mode, intercept taps on the small video rectangle to expand cleanly
            if (!state.isExpanded && !isInPipMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { controller.expand() }
                        .testTag("youtube_mini_video_tap"),
                )
            }

            // Auto-hiding minimal corner buttons while in landscape fullscreen (outside PiP)
            if (state.isExpanded && isLandscape && !isInPipMode) {
                if (landscapeControlsVisible) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            onClick = {
                                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                controller.minimize()
                            },
                            color = Color.Black.copy(alpha = 0.58f),
                            shape = CircleShape,
                            modifier = Modifier.testTag("youtube_landscape_minimize"),
                        ) {
                            Box(
                                modifier = Modifier.size(48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.cd_minimize_youtube),
                                    tint = Color.White,
                                )
                            }
                        }
                        Surface(
                            onClick = {
                                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            },
                            color = Color.Black.copy(alpha = 0.58f),
                            shape = CircleShape,
                            modifier = Modifier.testTag("youtube_landscape_exit_fs"),
                        ) {
                            Box(
                                modifier = Modifier.size(48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ScreenRotation,
                                    contentDescription = stringResource(R.string.cd_fullscreen),
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                } else {
                    // Subtle top-left tap target to bring landscape controls back without blocking player gestures
                    Surface(
                        onClick = { landscapeControlsVisible = true },
                        color = Color.Black.copy(alpha = 0.28f),
                        shape = CircleShape,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .testTag("youtube_landscape_reveal_controls"),
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = stringResource(R.string.youtube_cd_show_controls),
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistVideoRow(
    entry: YouTubePlaylistEntry,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (isCurrent) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        shape = RoundedCornerShape(14.dp),
        border = if (isCurrent) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("youtube_playlist_video_${entry.index}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.width(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isCurrent) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.cd_now_playing),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Text(
                        text = "${entry.index + 1}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.width(6.dp))

            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.OndemandVideo,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(20.dp),
                )
                if (!entry.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = entry.thumbnailUrl,
                        contentDescription = entry.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        isCurrent && entry.channelName.isNotBlank() -> "Now playing • ${entry.channelName}"
                        isCurrent -> "Now playing"
                        entry.channelName.isNotBlank() -> entry.channelName
                        entry.isMetadataLoaded -> "YouTube"
                        else -> "Loading title…"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
