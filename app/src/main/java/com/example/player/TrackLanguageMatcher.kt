package com.example.player

import java.util.Locale

data class TrackMatchCandidate(
    val id: String,
    val languageCode: String?,
    val label: String?,
    val isDefault: Boolean = false,
)

/**
 * Pure, testable language matching and automatic track selection logic for local video playback.
 * Never interrupts playback or falls back to an unrelated subtitle language.
 */
object TrackLanguageMatcher {

    private val aliasesByCanonical: Map<String, Set<String>> = mapOf(
        "hi" to setOf("hi", "hin", "hindi", "हिन्दी", "हिंदी"),
        "en" to setOf("en", "eng", "english"),
        "es" to setOf("es", "spa", "spanish", "español", "espanol"),
        "fr" to setOf("fr", "fra", "fre", "french", "français", "francais"),
        "de" to setOf("de", "deu", "ger", "german", "deutsch"),
        "ja" to setOf("ja", "jpn", "japanese", "日本語"),
        "ko" to setOf("ko", "kor", "korean", "한국어"),
        "pt" to setOf("pt", "por", "portuguese", "português", "portugues"),
        "zh" to setOf("zh", "zho", "chi", "chinese", "中文"),
    )

    private val reverseAliasLookup: Map<String, String> = buildMap {
        aliasesByCanonical.forEach { (canonical, aliases) ->
            aliases.forEach { put(it, canonical) }
        }
    }

    private val tokenSplitRegex = Regex("[^\\p{L}\\p{N}]+")

    fun normalizeCanonicalCode(rawCode: String?, rawLabel: String? = null): String? {
        val codeToken = rawCode?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (codeToken.isNotEmpty() && codeToken != "und" && codeToken != "unknown" && codeToken != "none") {
            reverseAliasLookup[codeToken]?.let { return it }
            val primarySubtag = codeToken.substringBefore('-').substringBefore('_')
            reverseAliasLookup[primarySubtag]?.let { return it }
            if (primarySubtag.length in 2..3 && primarySubtag.all { it in 'a'..'z' }) {
                return primarySubtag
            }
        }
        val label = rawLabel?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (label.isNotEmpty()) {
            val words = label.split(tokenSplitRegex).filter { it.isNotBlank() }
            for (word in words) {
                reverseAliasLookup[word]?.let { return it }
            }
        }
        return null
    }

    fun matchesLanguage(
        targetLanguageCode: String,
        trackLanguageCode: String?,
        trackLabel: String?,
    ): Boolean {
        val target = normalizeCanonicalCode(targetLanguageCode, null) ?: return false
        val targetAliases = aliasesByCanonical[target] ?: setOf(target)

        val cleanedCode = trackLanguageCode?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (cleanedCode.isNotEmpty() && cleanedCode != "und" && cleanedCode != "unknown") {
            if (cleanedCode in targetAliases) return true
            val primary = cleanedCode.substringBefore('-').substringBefore('_')
            if (primary in targetAliases) return true
            if (normalizeCanonicalCode(cleanedCode, null) == target) return true
        }

        val cleanedLabel = trackLabel?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (cleanedLabel.isNotEmpty()) {
            val words = cleanedLabel.split(tokenSplitRegex).filter { it.isNotBlank() }
            if (words.any { it in targetAliases }) return true
        }
        return false
    }

    /**
     * Selects the preferred audio track index, or returns null to keep the container's default track.
     * - Manual per-video selection always wins when present.
     * - Otherwise, when autoSelectEnabled is true, selects the first track matching preferredLang (default Hindi).
     * - If unavailable or metadata is missing, returns null so the video's default track keeps playing.
     */
    fun chooseAudioTrack(
        tracks: List<TrackMatchCandidate>,
        preferredLang: String,
        autoSelectEnabled: Boolean,
        manualLangOverride: String?,
    ): TrackMatchCandidate? {
        if (tracks.isEmpty()) return null
        if (!manualLangOverride.isNullOrBlank()) {
            return tracks.firstOrNull { matchesLanguage(manualLangOverride, it.languageCode, it.label) }
                ?: tracks.firstOrNull { it.isDefault }
        }
        if (!autoSelectEnabled) return null
        if (preferredLang.isBlank() || preferredLang.equals("off", ignoreCase = true)) return null
        return tracks.firstOrNull { matchesLanguage(preferredLang, it.languageCode, it.label) }
            ?: tracks.firstOrNull { it.isDefault }
    }

    /**
     * Selects the preferred subtitle track, or returns null to leave subtitles DISABLED.
     * - Manual per-video selection ("off" or a specific language/track) always wins when present.
     * - Otherwise, when autoSelectEnabled is true, enables the first track matching preferredLang (default English).
     * - If preferredLang is unavailable, strictly returns null — NEVER enables another language automatically.
     */
    fun chooseSubtitleTrack(
        tracks: List<TrackMatchCandidate>,
        preferredLang: String,
        autoSelectEnabled: Boolean,
        manualLangOverride: String?,
    ): TrackMatchCandidate? {
        if (tracks.isEmpty()) return null
        if (!manualLangOverride.isNullOrBlank()) {
            if (manualLangOverride.equals("off", ignoreCase = true)) return null
            return tracks.firstOrNull { it.id == manualLangOverride }
                ?: tracks.firstOrNull { matchesLanguage(manualLangOverride, it.languageCode, it.label) }
        }
        if (!autoSelectEnabled) return null
        if (preferredLang.isBlank() || preferredLang.equals("off", ignoreCase = true)) return null
        return tracks.firstOrNull { matchesLanguage(preferredLang, it.languageCode, it.label) }
    }
}
