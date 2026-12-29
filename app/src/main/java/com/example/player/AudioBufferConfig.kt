package com.example.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import com.example.data.model.BufferProfile
import com.example.data.model.PlayerSettingsState

@OptIn(UnstableApi::class)
object AudioBufferConfig {

    fun buildLoadControl(settings: PlayerSettingsState): DefaultLoadControl {
        val safeMin = settings.minBufferMs.coerceIn(1_000, 120_000)
        val safeMax = settings.maxBufferMs.coerceIn(safeMin, 240_000)
        val isCustom = settings.bufferProfile == BufferProfile.CUSTOM
        val safePlayback = if (isCustom) {
            settings.bufferForPlaybackMs.coerceIn(100, safeMin)
        } else {
            settings.bufferForPlaybackMs.coerceIn(100, 500)
        }
        val safeAfterRebuffer = if (isCustom) {
            (safePlayback * 2).coerceIn(150, minOf(safeMin, 2_000))
        } else {
            settings.bufferProfile.bufferForPlaybackAfterRebufferMs.coerceIn(150, 800)
        }
        val safeBackBuffer = settings.backBufferMs.coerceIn(0, 120_000)

        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                safeMin,
                safeMax,
                safePlayback,
                safeAfterRebuffer,
            )
            .setBackBuffer(safeBackBuffer, true)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setTargetBufferBytes(C.LENGTH_UNSET)
            .build()
    }

    /** Pure offline local data source (reads content:// and file:// URIs only, no network access). */
    fun buildLocalDataSourceFactory(context: Context): DefaultDataSource.Factory {
        return DefaultDataSource.Factory(context.applicationContext)
    }
}
