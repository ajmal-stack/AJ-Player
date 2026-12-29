package com.example.data.subtitle

import com.example.data.model.SubtitleCue

object SubtitleParser {

    private val timecodeRegex = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})"""
    )
    private val blockSplitRegex = Regex("\n{2,}")
    private val htmlTagRegex = Regex("<[^>]+>")

    fun parse(content: String): List<SubtitleCue> {
        val normalized = content
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
        if (normalized.isEmpty()) return emptyList()

        val blocks = normalized.split(blockSplitRegex)
        val cues = mutableListOf<SubtitleCue>()

        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            if (lines.isEmpty()) continue
            if (lines.first().startsWith("WEBVTT") || lines.first().startsWith("NOTE")) continue

            val timeLineIndex = lines.indexOfFirst { timecodeRegex.containsMatchIn(it) }
            if (timeLineIndex == -1) continue

            val match = timecodeRegex.find(lines[timeLineIndex]) ?: continue
            val startMs = parseTimeToMs(
                hours = match.groupValues[1].removeSuffix(":").toLongOrNull() ?: 0L,
                minutes = match.groupValues[2].toLongOrNull() ?: 0L,
                seconds = match.groupValues[3].toLongOrNull() ?: 0L,
                millis = match.groupValues[4].toLongOrNull() ?: 0L,
            )
            val endMs = parseTimeToMs(
                hours = match.groupValues[5].removeSuffix(":").toLongOrNull() ?: 0L,
                minutes = match.groupValues[6].toLongOrNull() ?: 0L,
                seconds = match.groupValues[7].toLongOrNull() ?: 0L,
                millis = match.groupValues[8].toLongOrNull() ?: 0L,
            )
            val textLines = lines.drop(timeLineIndex + 1)
                .joinToString("\n")
                .replace(htmlTagRegex, "")
                .trim()

            if (textLines.isNotBlank() && endMs > startMs) {
                cues.add(SubtitleCue(startMs = startMs, endMs = endMs, text = textLines))
            }
        }
        return cues.sortedBy { it.startMs }
    }

    fun findActiveCue(cues: List<SubtitleCue>, positionMs: Long, offsetMs: Long): SubtitleCue? {
        if (cues.isEmpty()) return null
        val adjusted = positionMs - offsetMs
        var low = 0
        var high = cues.lastIndex
        var candidate = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val cue = cues[mid]
            if (cue.startMs <= adjusted) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (candidate < 0) return null
        val cue = cues[candidate]
        if (adjusted <= cue.endMs) return cue
        // Handle rare overlapping cues just before candidate
        var idx = candidate - 1
        while (idx >= 0 && candidate - idx <= 4) {
            val prev = cues[idx]
            if (adjusted in prev.startMs..prev.endMs) return prev
            idx--
        }
        return null
    }

    private fun parseTimeToMs(hours: Long, minutes: Long, seconds: Long, millis: Long): Long {
        return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + millis
    }

    /** Generates a clean multilingual WebVTT sample script for bundled demo videos so users
     *  can immediately experience multi-language subtitles & sync offset adjustment offline. */
    fun buildDemoWebVtt(videoId: String, languageCode: String): String {
        val lines: List<String> = when (languageCode.lowercase()) {
            "es" -> listOf(
                "Más allá del horizonte orbital, el silencio tiene peso.",
                "¿Escuchas la señal? Proviene del anillo exterior.",
                "Ajusta el búfer de audio antes de atravesar la niebla.",
                "Cada cuadro guarda un recuerdo que aún respira.",
                "Sincronización completa. Listo para reproducir sin conexión.",
                "Mantén el rumbo; la luz ámbar nos guía a casa.",
            )
            "fr" -> listOf(
                "Au-delà de l'horizon orbital, le silence a un poids.",
                "Tu entends le signal ? Il vient de l'anneau extérieur.",
                "Ajuste la mémoire tampon audio avant de traverser la brume.",
                "Chaque image conserve un souvenir qui respire encore.",
                "Synchronisation terminée. Prêt pour la lecture hors ligne.",
                "Gardez le cap : la lumière ambrée nous ramène à la maison.",
            )
            "de" -> listOf(
                "Jenseits des orbitalen Horizonts hat die Stille Gewicht.",
                "Hörst du das Signal? Es kommt vom äußeren Ring.",
                "Passe den Audiopuffer an, bevor wir den Nebel durchqueren.",
                "Jedes Bild bewahrt eine Erinnerung, die noch atmet.",
                "Synchronisierung abgeschlossen. Bereit für die Offline-Wiedergabe.",
                "Kurs halten; das warme Bernsteinlicht führt uns nach Hause.",
            )
            "ja" -> listOf(
                "軌道の地平線の彼方では、静寂にも重みがある。",
                "あの信号が聞こえるか？外側のリングから届いている。",
                "霧に入る前に、オーディオバッファを調整しよう。",
                "すべてのフレームが、まだ息づく記憶を宿している。",
                "同期完了。オフライン再生の準備が整いました。",
                "進路を保て。琥珀色の光が家へと導いてくれる。",
            )
            else -> listOf(
                "Beyond the orbital horizon, silence carries weight.",
                "Do you hear that signal? It echoes from the outer ring.",
                "Tune the audio buffer before we drift through the mist.",
                "Every frame holds a memory still softly breathing.",
                "Sync complete. Ready for uninterrupted offline playback.",
                "Hold steady — the amber glow will lead us back home.",
            )
        }
        val sb = StringBuilder("WEBVTT\n\n")
        val introNote = when (videoId) {
            "big_buck_bunny" -> 0L
            else -> 1_000L
        }
        lines.forEachIndexed { index, text ->
            val start = introNote + index * 7_000L
            val end = start + 5_500L
            sb.append(formatVttTime(start))
                .append(" --> ")
                .append(formatVttTime(end))
                .append('\n')
                .append(text)
                .append("\n\n")
        }
        // Repeat a second chapter loop from 48s–90s so skipping ahead still shows subtitles cleanly
        lines.forEachIndexed { index, text ->
            val start = 48_000L + index * 7_000L
            val end = start + 5_500L
            sb.append(formatVttTime(start))
                .append(" --> ")
                .append(formatVttTime(end))
                .append('\n')
                .append(text)
                .append("\n\n")
        }
        return sb.toString()
    }

    private fun formatVttTime(ms: Long): String {
        val h = ms / 3_600_000L
        val m = (ms % 3_600_000L) / 60_000L
        val s = (ms % 60_000L) / 1_000L
        val millis = ms % 1_000L
        return String.format("%02d:%02d:%02d.%03d", h, m, s, millis)
    }
}
