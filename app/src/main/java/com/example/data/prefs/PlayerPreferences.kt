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
import com.example.data.model.BufferProfile
import com.example.data.model.PlayerSettingsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "kinoplay_prefs")

class PlayerPreferences(private val context: Context) {

    private object Keys {
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val DEFAULT_SPEED = floatPreferencesKey("default_speed")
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
        val SUBTITLE_FONT_SIZE = floatPreferencesKey("subtitle_font_size")
        val SUBTITLE_BG_OPACITY = floatPreferencesKey("subtitle_bg_opacity")
        val LAST_SYNC_MS = longPreferencesKey("last_sync_ms")
        val HIDDEN_VIDEO_IDS = stringSetPreferencesKey("hidden_video_ids")
    }

    val settingsFlow: Flow<PlayerSettingsState> = context.dataStore.data.map { prefs ->
        val profileName = prefs[Keys.BUFFER_PROFILE] ?: BufferProfile.BALANCED.name
        val profile = runCatching { BufferProfile.valueOf(profileName) }.getOrDefault(BufferProfile.BALANCED)
        PlayerSettingsState(
            darkMode = prefs[Keys.DARK_MODE] ?: true,
            defaultSpeed = prefs[Keys.DEFAULT_SPEED] ?: 1.0f,
            backgroundAudioEnabled = prefs[Keys.BACKGROUND_AUDIO] ?: true,
            youtubeBackgroundEnabled = prefs[Keys.YOUTUBE_BACKGROUND_AUDIO] ?: true,
            autoSyncOnWifi = prefs[Keys.AUTO_SYNC_WIFI] ?: true,
            autoPlayNext = prefs[Keys.AUTO_PLAY_NEXT] ?: true,
            bufferProfile = profile,
            minBufferMs = prefs[Keys.MIN_BUFFER_MS] ?: profile.minBufferMs,
            maxBufferMs = prefs[Keys.MAX_BUFFER_MS] ?: profile.maxBufferMs,
            bufferForPlaybackMs = prefs[Keys.PLAYBACK_BUFFER_MS] ?: profile.bufferForPlaybackMs,
            backBufferMs = prefs[Keys.BACK_BUFFER_MS] ?: profile.backBufferMs,
            preferredAudioLanguage = prefs[Keys.PREFERRED_AUDIO_LANG] ?: "en",
            preferredSubtitleLanguage = prefs[Keys.PREFERRED_SUB_LANG] ?: "en",
            subtitleFontSizeSp = prefs[Keys.SUBTITLE_FONT_SIZE] ?: 18f,
            subtitleBackgroundOpacity = prefs[Keys.SUBTITLE_BG_OPACITY] ?: 0.72f,
            lastSyncTimestampMs = prefs[Keys.LAST_SYNC_MS] ?: 0L,
            hiddenVideoIds = prefs[Keys.HIDDEN_VIDEO_IDS] ?: emptySet(),
        )
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DARK_MODE] = enabled }
    }

    suspend fun setDefaultSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.DEFAULT_SPEED] = speed.coerceIn(0.25f, 3.0f) }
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
        val safeMin = minBufferMs.coerceIn(5_000, 120_000)
        val safeMax = maxBufferMs.coerceIn(safeMin, 240_000)
        val safePlayback = playbackBufferMs.coerceIn(500, safeMin)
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
