package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.data.model.AppThemeMode
import com.example.data.model.BufferProfile
import com.example.data.model.PlayerSettingsState
import com.example.data.model.SEEK_DURATION_OPTIONS
import com.example.data.model.SPEED_PRESETS
import com.example.data.model.SUPPORTED_LANGUAGES
import com.example.data.model.formatBytes
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: PlayerSettingsState,
    indexedVideoCount: Int,
    offlineSubtitleCount: Int,
    totalVideoBytes: Long,
    offlineSubtitleBytes: Long,
    cacheSizeBytes: Long,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onToggleYouTubeBackgroundAudio: (Boolean) -> Unit,
    onToggleAutoPlayNext: (Boolean) -> Unit,
    onToggleAutoSelectTracks: (Boolean) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectSeekDuration: (Int) -> Unit,
    onClearCache: () -> Unit,
    onSelectBufferProfile: (BufferProfile) -> Unit,
    onApplyCustomBuffer: (minMs: Int, maxMs: Int, playbackMs: Int, backMs: Int) -> Unit,
    onSelectAudioLang: (String) -> Unit,
    onSelectSubLang: (String) -> Unit,
    onSubtitleAppearanceChanged: (fontSizeSp: Float, bgOpacity: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var minBufSec by remember(settings.minBufferMs) { mutableFloatStateOf(settings.minBufferMs / 1000f) }
    var maxBufSec by remember(settings.maxBufferMs) { mutableFloatStateOf(settings.maxBufferMs / 1000f) }
    var startBufSec by remember(settings.bufferForPlaybackMs) { mutableFloatStateOf(settings.bufferForPlaybackMs / 1000f) }
    var backBufSec by remember(settings.backBufferMs) { mutableFloatStateOf(settings.backBufferMs / 1000f) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Column {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Preferences for AJ-Player",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 1. Appearance
            item {
                SettingsSectionCard(
                    title = "Appearance",
                    icon = Icons.Rounded.DarkMode,
                ) {
                    Text(
                        text = stringResource(R.string.label_theme_mode),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Choose system match, light, dark, or pure AMOLED black",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onSelectThemeMode(mode) },
                                label = { Text(mode.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}"),
                            )
                        }
                    }
                }
            }

            // 2. Playback
            item {
                SettingsSectionCard(
                    title = "Playback",
                    icon = Icons.Rounded.PlayCircleOutline,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Default Playback Speed",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${String.format("%.2fx", settings.defaultSpeed)} • Per-video speed remembered automatically",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SPEED_PRESETS.forEach { speed ->
                            val selected = abs(settings.defaultSpeed - speed) < 0.01f
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectSpeed(speed) },
                                label = { Text("${String.format("%.2g", speed)}x") },
                                modifier = Modifier.testTag("default_speed_$speed"),
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.FastForward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.label_seek_duration),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SEEK_DURATION_OPTIONS.forEach { seconds ->
                            FilterChip(
                                selected = settings.seekDurationSeconds == seconds,
                                onClick = { onSelectSeekDuration(seconds) },
                                label = { Text("${seconds}s") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ),
                                modifier = Modifier.testTag("seek_duration_$seconds"),
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    SettingsSwitchRow(
                        title = "Auto-Play Next in Folder",
                        subtitle = "Continue to the next local video when playback finishes",
                        icon = Icons.Rounded.SkipNext,
                        checked = settings.autoPlayNext,
                        onCheckedChange = onToggleAutoPlayNext,
                        testTag = "settings_autoplay_next_switch",
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    SettingsSwitchRow(
                        title = "Background Audio Playback",
                        subtitle = "Keep local video audio playing when minimized or locked",
                        icon = Icons.Rounded.Headphones,
                        checked = settings.backgroundAudioEnabled,
                        onCheckedChange = onToggleBackgroundAudio,
                        testTag = "settings_bg_audio_switch",
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                    SettingsSwitchRow(
                        title = "YouTube Background Audio",
                        subtitle = "Keep YouTube audio active with lock-screen controls where authorized",
                        icon = Icons.Rounded.OndemandVideo,
                        checked = settings.youtubeBackgroundEnabled,
                        onCheckedChange = onToggleYouTubeBackgroundAudio,
                        testTag = "settings_youtube_bg_audio_switch",
                    )
                }
            }

            // 3. Audio and Subtitles
            item {
                SettingsSectionCard(
                    title = "Audio and Subtitles",
                    icon = Icons.Rounded.Translate,
                ) {
                    SettingsSwitchRow(
                        title = "Auto-Select Preferred Tracks",
                        subtitle = "Applies to local videos opened for the first time (Hindi audio, English subtitles by default). Manual choices are remembered per video.",
                        icon = Icons.Rounded.AutoAwesome,
                        checked = settings.autoSelectPreferredTracks,
                        onCheckedChange = onToggleAutoSelectTracks,
                        testTag = "settings_auto_select_tracks_switch",
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Preferred Audio Language",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "Falls back to the video's default audio if unavailable",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SUPPORTED_LANGUAGES.forEach { lang ->
                            FilterChip(
                                selected = settings.preferredAudioLanguage == lang.code,
                                onClick = { onSelectAudioLang(lang.code) },
                                label = { Text(lang.displayName) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ),
                                modifier = Modifier.testTag("pref_audio_${lang.code}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.ClosedCaption,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Preferred Subtitle Language",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Text(
                        text = "Stays off when unavailable — other languages are never auto-enabled",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SUPPORTED_LANGUAGES.forEach { lang ->
                            FilterChip(
                                selected = settings.preferredSubtitleLanguage == lang.code,
                                onClick = { onSelectSubLang(lang.code) },
                                label = { Text(lang.displayName) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.testTag("pref_sub_${lang.code}"),
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    Text(
                        text = "Subtitle Appearance",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(68.dp)
                            .background(Color(0xFF0E131D), shape = RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = settings.subtitleBackgroundOpacity),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = "AJ-Player subtitle preview",
                                color = Color.White,
                                fontSize = settings.subtitleFontSizeSp.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    BufferSliderRow(
                        label = "Text Size",
                        valueText = "${settings.subtitleFontSizeSp.roundToInt()}sp",
                        value = settings.subtitleFontSizeSp,
                        valueRange = 13f..28f,
                        onValueChange = { onSubtitleAppearanceChanged(it, settings.subtitleBackgroundOpacity) },
                    )
                    BufferSliderRow(
                        label = "Backdrop Opacity",
                        valueText = "${(settings.subtitleBackgroundOpacity * 100).roundToInt()}%",
                        value = settings.subtitleBackgroundOpacity,
                        valueRange = 0f..0.95f,
                        onValueChange = { onSubtitleAppearanceChanged(settings.subtitleFontSizeSp, it) },
                    )
                }
            }

            // 4. Buffer and Performance
            item {
                SettingsSectionCard(
                    title = "Buffer and Performance",
                    icon = Icons.Rounded.Memory,
                ) {
                    Text(
                        text = "Tune ExoPlayer LoadControl thresholds for smooth local playback and instant rewind.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BufferProfile.entries.forEach { profile ->
                            FilterChip(
                                selected = settings.bufferProfile == profile,
                                onClick = { onSelectBufferProfile(profile) },
                                label = { Text(profile.label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ),
                                modifier = Modifier.testTag("buffer_profile_${profile.name.lowercase()}"),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    BufferSliderRow(
                        label = "Min Buffer Reserve",
                        valueText = "${minBufSec.roundToInt()}s",
                        value = minBufSec,
                        valueRange = 1f..120f,
                        onValueChange = {
                            minBufSec = it
                            if (maxBufSec < it) maxBufSec = it
                            if (startBufSec > it) startBufSec = it
                        },
                    )
                    BufferSliderRow(
                        label = "Max Buffer Cap",
                        valueText = "${maxBufSec.roundToInt()}s",
                        value = maxBufSec,
                        valueRange = 5f..240f,
                        onValueChange = { maxBufSec = it.coerceAtLeast(minBufSec) },
                    )
                    BufferSliderRow(
                        label = "Playback Start Buffer",
                        valueText = if (startBufSec < 1f) "${(startBufSec * 1000).roundToInt()}ms" else String.format("%.1fs", startBufSec),
                        value = startBufSec,
                        valueRange = 0.1f..10f,
                        onValueChange = { startBufSec = it.coerceAtMost(minBufSec) },
                    )
                    BufferSliderRow(
                        label = "Back Buffer (Instant Rewind)",
                        valueText = "${backBufSec.roundToInt()}s",
                        value = backBufSec,
                        valueRange = 0f..90f,
                        onValueChange = { backBufSec = it },
                    )

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = {
                            onApplyCustomBuffer(
                                (minBufSec * 1000).roundToInt(),
                                (maxBufSec * 1000).roundToInt(),
                                (startBufSec * 1000).roundToInt(),
                                (backBufSec * 1000).roundToInt(),
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("apply_buffer_button"),
                    ) {
                        Text("Apply Buffer Tuning")
                    }
                }
            }

            // 5. Storage and Cache
            item {
                SettingsSectionCard(
                    title = "Storage and Cache",
                    icon = Icons.Rounded.Storage,
                ) {
                    StorageMetricRow("Indexed Videos", "$indexedVideoCount files • ${formatBytes(totalVideoBytes)}")
                    Spacer(Modifier.height(6.dp))
                    StorageMetricRow("Saved Subtitles", "$offlineSubtitleCount files • ${formatBytes(offlineSubtitleBytes)}")
                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Temporary Cache",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "${formatBytes(cacheSizeBytes)} • Keeps videos, subtitles & history",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        OutlinedButton(
                            onClick = onClearCache,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("settings_clear_cache_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CleaningServices,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_clear_cache))
                        }
                    }
                }
            }

            // 6. About AJ-Player
            item {
                SettingsSectionCard(
                    title = "About AJ-Player",
                    icon = Icons.Rounded.Info,
                ) {
                    StorageMetricRow("App Version", BuildConfig.VERSION_NAME)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "AJ-Player is a lightweight, offline-first local video player powered by Media3. Network access is used only when you play embedded YouTube links.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item { Spacer(Modifier.height(108.dp)) }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun StorageMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun BufferSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
    }
}
