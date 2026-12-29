package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AppThemeMode
import com.example.data.model.BufferProfile
import com.example.data.model.PlayerSettingsState
import com.example.data.model.SEEK_DURATION_OPTIONS
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "kinoplay_prefs")

class PlayerPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val DEFAULT_SPEED = floatPreferencesKey("default_speed")
        val SEEK_DURATION_SEC = intPreferencesKey("seek_duration_sec")
        val BACKGROUND_AUDIO = booleanPreferencesKey("background_audio")
        val YOUTUBE_BACKGROUND_AUDIO = booleanPreferencesKey("youtube_background_audio")
        val AUTO_SYNC_WIFI = booleanPreferencesKey("auto_sync_wifi")
        val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val BUFFER_PROFILE = stringPreferencesKey("buffer_profile")
        val MIN_BUFFER_MS = intPreferencesKey("min_buffer_ms")
        val MAX_BUFFER_MS = intPreferencesKey("max_buffer_ms")
        val PLAYBACK_BUFFER_MS = intPreferencesKey("playback_buffer_ms")
        val BACK_BUFFER_MS = intPreferencesKey("back_buffer_ms")
        val PREFERRED_AUDIO_LANG = stringPreferencesKey("preferred_audio_lang")
        val PREFERRED_SUB_LANG = stringPreferencesKey("preferred_sub_lang")
        val AUTO_SELECT_PREFERRED_TRACKS = booleanPreferencesKey("auto_select_preferred_tracks")
        val MANUAL_AUDIO_VIDEO_IDS = stringSetPreferencesKey("manual_audio_video_ids")
        val MANUAL_SUB_VIDEO_IDS = stringSetPreferencesKey("manual_sub_video_ids")
        val SUBTITLE_FONT_SIZE = floatPreferencesKey("subtitle_font_size")
        val SUBTITLE_BG_OPACITY = floatPreferencesKey("subtitle_bg_opacity")
        val LAST_SYNC_MS = longPreferencesKey("last_sync_ms")
        val HIDDEN_VIDEO_IDS = stringSetPreferencesKey("hidden_video_ids")
    }

    val settingsFlow: Flow<PlayerSettingsState> = context.dataStore.data.map { prefs ->
        val profileName = prefs[Keys.BUFFER_PROFILE] ?: BufferProfile.REALTIME.name
        val profile = runCatching { BufferProfile.valueOf(profileName) }.getOrDefault(BufferProfile.REALTIME)
        val useCustomValues = profile == BufferProfile.CUSTOM
        val legacyDarkMode = prefs[Keys.DARK_MODE] ?: true
        val rawThemeMode = prefs[Keys.THEME_MODE]
        val themeMode = if (rawThemeMode != null) {
            runCatching { AppThemeMode.valueOf(rawThemeMode) }.getOrDefault(
                if (legacyDarkMode) AppThemeMode.DARK else AppThemeMode.LIGHT
            )
        } else {
            if (legacyDarkMode) AppThemeMode.DARK else AppThemeMode.LIGHT
        }
        val rawSeekSec = prefs[Keys.SEEK_DURATION_SEC] ?: 10
        val seekSec = if (rawSeekSec in SEEK_DURATION_OPTIONS) rawSeekSec else 10
        PlayerSettingsState(
            themeMode = themeMode,
            darkMode = themeMode != AppThemeMode.LIGHT,
            defaultSpeed = prefs[Keys.DEFAULT_SPEED] ?: 1.0f,
            seekDurationSeconds = seekSec,
            backgroundAudioEnabled = prefs[Keys.BACKGROUND_AUDIO] ?: true,
            youtubeBackgroundEnabled = prefs[Keys.YOUTUBE_BACKGROUND_AUDIO] ?: true,
            autoSyncOnWifi = prefs[Keys.AUTO_SYNC_WIFI] ?: true,
            autoPlayNext = prefs[Keys.AUTO_PLAY_NEXT] ?: true,
            bufferProfile = profile,
            minBufferMs = if (useCustomValues) prefs[Keys.MIN_BUFFER_MS] ?: profile.minBufferMs else profile.minBufferMs,
            maxBufferMs = if (useCustomValues) prefs[Keys.MAX_BUFFER_MS] ?: profile.maxBufferMs else profile.maxBufferMs,
            bufferForPlaybackMs = if (useCustomValues) prefs[Keys.PLAYBACK_BUFFER_MS] ?: profile.bufferForPlaybackMs else profile.bufferForPlaybackMs,
            backBufferMs = if (useCustomValues) prefs[Keys.BACK_BUFFER_MS] ?: profile.backBufferMs else profile.backBufferMs,
            preferredAudioLanguage = prefs[Keys.PREFERRED_AUDIO_LANG] ?: "hi",
            preferredSubtitleLanguage = prefs[Keys.PREFERRED_SUB_LANG] ?: "en",
            autoSelectPreferredTracks = prefs[Keys.AUTO_SELECT_PREFERRED_TRACKS] ?: true,
            subtitleFontSizeSp = prefs[Keys.SUBTITLE_FONT_SIZE] ?: 18f,
            subtitleBackgroundOpacity = prefs[Keys.SUBTITLE_BG_OPACITY] ?: 0.72f,
            lastSyncTimestampMs = prefs[Keys.LAST_SYNC_MS] ?: 0L,
            hiddenVideoIds = prefs[Keys.HIDDEN_VIDEO_IDS] ?: emptySet(),
            manualAudioVideoIds = prefs[Keys.MANUAL_AUDIO_VIDEO_IDS] ?: emptySet(),
            manualSubVideoIds = prefs[Keys.MANUAL_SUB_VIDEO_IDS] ?: emptySet(),
        )
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.dataStore.edit {
            it[Keys.THEME_MODE] = mode.name
            it[Keys.DARK_MODE] = mode != AppThemeMode.LIGHT
        }
    }

    suspend fun setDarkMode(enabled: Boolean) {
        setThemeMode(if (enabled) AppThemeMode.DARK else AppThemeMode.LIGHT)
    }

    suspend fun setDefaultSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.DEFAULT_SPEED] = speed.coerceIn(0.25f, 3.0f) }
    }

    suspend fun setSeekDurationSeconds(seconds: Int) {
        val safe = if (seconds in SEEK_DURATION_OPTIONS) seconds else 10
        context.dataStore.edit { it[Keys.SEEK_DURATION_SEC] = safe }
    }

    suspend fun setBackgroundAudio(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BACKGROUND_AUDIO] = enabled }
    }

    suspend fun setYouTubeBackgroundAudio(enabled: Boolean) {
        context.dataStore.edit { it[Keys.YOUTUBE_BACKGROUND_AUDIO] = enabled }
    }

    suspend fun setAutoSyncOnWifi(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SYNC_WIFI] = enabled }
    }

    suspend fun setAutoPlayNext(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_PLAY_NEXT] = enabled }
    }

    suspend fun hideVideoId(id: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.HIDDEN_VIDEO_IDS] ?: emptySet()
            prefs[Keys.HIDDEN_VIDEO_IDS] = current + id
        }
    }

    suspend fun clearHiddenVideoIds() {
        context.dataStore.edit { it[Keys.HIDDEN_VIDEO_IDS] = emptySet() }
    }

    suspend fun setBufferProfile(profile: BufferProfile) {
        context.dataStore.edit {
            it[Keys.BUFFER_PROFILE] = profile.name
            if (profile != BufferProfile.CUSTOM) {
                it[Keys.MIN_BUFFER_MS] = profile.minBufferMs
                it[Keys.MAX_BUFFER_MS] = profile.maxBufferMs
                it[Keys.PLAYBACK_BUFFER_MS] = profile.bufferForPlaybackMs
                it[Keys.BACK_BUFFER_MS] = profile.backBufferMs
            }
        }
    }

    suspend fun setCustomBuffer(
        minBufferMs: Int,
        maxBufferMs: Int,
        playbackBufferMs: Int,
        backBufferMs: Int,
    ) {
        val safeMin = minBufferMs.coerceIn(1_000, 120_000)
        val safeMax = maxBufferMs.coerceIn(safeMin, 240_000)
        val safePlayback = playbackBufferMs.coerceIn(100, safeMin)
        val safeBack = backBufferMs.coerceIn(0, 120_000)
        context.dataStore.edit {
            it[Keys.BUFFER_PROFILE] = BufferProfile.CUSTOM.name
            it[Keys.MIN_BUFFER_MS] = safeMin
            it[Keys.MAX_BUFFER_MS] = safeMax
            it[Keys.PLAYBACK_BUFFER_MS] = safePlayback
            it[Keys.BACK_BUFFER_MS] = safeBack
        }
    }

    suspend fun setPreferredAudioLanguage(code: String) {
        context.dataStore.edit { it[Keys.PREFERRED_AUDIO_LANG] = code }
    }

    suspend fun setPreferredSubtitleLanguage(code: String) {
        context.dataStore.edit { it[Keys.PREFERRED_SUB_LANG] = code }
    }

    suspend fun setAutoSelectPreferredTracks(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SELECT_PREFERRED_TRACKS] = enabled }
    }

    suspend fun markManualAudioSelection(videoId: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.MANUAL_AUDIO_VIDEO_IDS] ?: emptySet()
            if (videoId !in current) {
                prefs[Keys.MANUAL_AUDIO_VIDEO_IDS] = current + videoId
            }
        }
    }

    suspend fun markManualSubtitleSelection(videoId: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.MANUAL_SUB_VIDEO_IDS] ?: emptySet()
            if (videoId !in current) {
                prefs[Keys.MANUAL_SUB_VIDEO_IDS] = current + videoId
            }
        }
    }

    suspend fun setSubtitleAppearance(fontSizeSp: Float, bgOpacity: Float) {
        context.dataStore.edit {
            it[Keys.SUBTITLE_FONT_SIZE] = fontSizeSp.coerceIn(13f, 28f)
            it[Keys.SUBTITLE_BG_OPACITY] = bgOpacity.coerceIn(0f, 0.95f)
        }
    }

    suspend fun setLastSyncTimestamp(timestampMs: Long) {
        context.dataStore.edit { it[Keys.LAST_SYNC_MS] = timestampMs }
    }
}
