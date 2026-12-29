package com.example.data.model

enum class AppTab(val label: String) {
    LIBRARY("Videos"),
    YOUTUBE("YouTube"),
    DOWNLOADS("Offline"),
    SETTINGS("Settings"),
}

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    AMOLED("AMOLED"),
}

enum class DownloadStatus {
    NOT_DOWNLOADED,
    QUEUED,
    DOWNLOADING,
    DOWNLOADED,
    FAILED,
}

enum class SyncStatus {
    SYNCED,
    PENDING,
    OFFLINE_ONLY,
    SYNCING,
}

enum class BufferProfile(
    val label: String,
    val description: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val backBufferMs: Int,
) {
    REALTIME(
        label = "Realtime",
        description = "Instant startup and zero-lag audio language switching for local videos.",
        minBufferMs = 2_000,
        maxBufferMs = 10_000,
        bufferForPlaybackMs = 100,
        bufferForPlaybackAfterRebufferMs = 200,
        backBufferMs = 5_000,
    ),
    LOW_LATENCY(
        label = "Instant Seek",
        description = "Fast startup and snappy seeking with light rewind reserve.",
        minBufferMs = 5_000,
        maxBufferMs = 18_000,
        bufferForPlaybackMs = 200,
        bufferForPlaybackAfterRebufferMs = 350,
        backBufferMs = 10_000,
    ),
    BALANCED(
        label = "Balanced",
        description = "Steady everyday local playback with smooth audio pre-buffering.",
        minBufferMs = 10_000,
        maxBufferMs = 30_000,
        bufferForPlaybackMs = 300,
        bufferForPlaybackAfterRebufferMs = 500,
        backBufferMs = 20_000,
    ),
    COMMUTE_SAFE(
        label = "Deep Audio",
        description = "Larger rewind reserve for long background listening sessions.",
        minBufferMs = 20_000,
        maxBufferMs = 60_000,
        bufferForPlaybackMs = 500,
        bufferForPlaybackAfterRebufferMs = 800,
        backBufferMs = 45_000,
    ),
    CUSTOM(
        label = "Custom",
        description = "Fine-tuned manual buffer thresholds.",
        minBufferMs = 2_000,
        maxBufferMs = 10_000,
        bufferForPlaybackMs = 100,
        bufferForPlaybackAfterRebufferMs = 200,
        backBufferMs = 5_000,
    ),
}

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

data class PlayerAudioTrack(
    val id: String,
    val label: String,
    val languageCode: String,
    val channels: String,
    val bitrateKbps: Int,
    val isSelected: Boolean,
    val isEmbedded: Boolean,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
)

data class PlayerSubtitleTrack(
    val id: String,
    val label: String,
    val languageCode: String,
    val isSelected: Boolean,
    val isEmbedded: Boolean,
    val isSyncedOffline: Boolean = false,
    val localPath: String? = null,
    val remoteUrl: String? = null,
    val rawResName: String? = null,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
)

data class BufferTelemetry(
    val bufferedPositionMs: Long = 0L,
    val bufferedAheadMs: Long = 0L,
    val bufferedPercent: Int = 0,
    val isBuffering: Boolean = false,
    val activeProfile: BufferProfile = BufferProfile.REALTIME,
    val minBufferMs: Int = BufferProfile.REALTIME.minBufferMs,
    val maxBufferMs: Int = BufferProfile.REALTIME.maxBufferMs,
    val backBufferMs: Int = BufferProfile.REALTIME.backBufferMs,
    val playbackBufferMs: Int = BufferProfile.REALTIME.bufferForPlaybackMs,
    val cacheUsedBytes: Long = 0L,
)

enum class VideoAspectMode(val label: String) {
    FIT("Fit"),
    FILL("Stretch"),
    ZOOM("Crop"),
}

enum class SleepTimerOption(val label: String, val minutes: Int) {
    OFF("Off", 0),
    MIN_15("15 min", 15),
    MIN_30("30 min", 30),
    MIN_45("45 min", 45),
    MIN_60("60 min", 60),
    END_OF_VIDEO("End of video", -1),
}

data class PlayerSettingsState(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val darkMode: Boolean = true,
    val defaultSpeed: Float = 1.0f,
    val seekDurationSeconds: Int = 10,
    val backgroundAudioEnabled: Boolean = true,
    val youtubeBackgroundEnabled: Boolean = true,
    val autoSyncOnWifi: Boolean = true,
    val autoPlayNext: Boolean = true,
    val bufferProfile: BufferProfile = BufferProfile.REALTIME,
    val minBufferMs: Int = BufferProfile.REALTIME.minBufferMs,
    val maxBufferMs: Int = BufferProfile.REALTIME.maxBufferMs,
    val bufferForPlaybackMs: Int = BufferProfile.REALTIME.bufferForPlaybackMs,
    val backBufferMs: Int = BufferProfile.REALTIME.backBufferMs,
    val preferredAudioLanguage: String = "hi",
    val preferredSubtitleLanguage: String = "en",
    val autoSelectPreferredTracks: Boolean = true,
    val subtitleFontSizeSp: Float = 18f,
    val subtitleBackgroundOpacity: Float = 0.72f,
    val lastSyncTimestampMs: Long = 0L,
    val hiddenVideoIds: Set<String> = emptySet(),
    val manualAudioVideoIds: Set<String> = emptySet(),
    val manualSubVideoIds: Set<String> = emptySet(),
)

data class LanguageOption(
    val code: String,
    val displayName: String,
    val nativeName: String,
)

val SUPPORTED_LANGUAGES = listOf(
    LanguageOption("hi", "Hindi", "हिन्दी"),
    LanguageOption("en", "English", "English"),
    LanguageOption("es", "Spanish", "Español"),
    LanguageOption("fr", "French", "Français"),
    LanguageOption("de", "German", "Deutsch"),
    LanguageOption("ja", "Japanese", "日本語"),
    LanguageOption("ko", "Korean", "한국어"),
    LanguageOption("pt", "Portuguese", "Português"),
    LanguageOption("zh", "Chinese", "中文"),
)

val SPEED_PRESETS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)

val SEEK_DURATION_OPTIONS = listOf(5, 10, 15, 30)

fun formatDuration(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L)) / 1000L
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format("%.2f GB", gb)
        mb >= 1.0 -> String.format("%.1f MB", mb)
        else -> String.format("%.0f KB", kb)
    }
}

fun languageDisplayName(code: String): String {
    val canonical = com.example.player.TrackLanguageMatcher.normalizeCanonicalCode(code, null) ?: code
    return SUPPORTED_LANGUAGES.firstOrNull { it.code.equals(canonical, ignoreCase = true) }?.displayName
        ?: code.uppercase().ifBlank { "Default" }
}
