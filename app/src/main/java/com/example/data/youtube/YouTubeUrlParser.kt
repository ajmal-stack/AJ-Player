package com.example.data.youtube

import android.net.Uri

data class ParsedYouTubeLink(
    val id: String,
    val videoId: String?,
    val playlistId: String?,
    val isPlaylist: Boolean,
    val startIndex: Int,
    val normalizedUrl: String,
)

object YouTubeUrlParser {
    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val PLAYLIST_ID_REGEX = Regex("^[A-Za-z0-9_-]{10,80}$")
    private val PLAYLIST_PREFIX_REGEX = Regex("^(PL|OLAK|UU|FL|RD|LL|WL)[A-Za-z0-9_-]{8,76}$")

    fun parse(rawInput: String): ParsedYouTubeLink? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        // Direct 11-character video ID
        if (VIDEO_ID_REGEX.matches(trimmed)) {
            return ParsedYouTubeLink(
                id = "yt_v_$trimmed",
                videoId = trimmed,
                playlistId = null,
                isPlaylist = false,
                startIndex = 0,
                normalizedUrl = "https://www.youtube.com/watch?v=$trimmed",
            )
        }

        // Direct playlist ID
        if (PLAYLIST_PREFIX_REGEX.matches(trimmed)) {
            return ParsedYouTubeLink(
                id = "yt_p_$trimmed",
                videoId = null,
                playlistId = trimmed,
                isPlaylist = true,
                startIndex = 0,
                normalizedUrl = "https://www.youtube.com/playlist?list=$trimmed",
            )
        }

        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }

        val uri = runCatching { Uri.parse(withScheme) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val isYouTubeHost = host == "youtube.com" ||
            host == "youtu.be" ||
            host == "music.youtube.com" ||
            host == "youtube-nocookie.com"
        if (!isYouTubeHost) return null

        val listParam = uri.getQueryParameter("list")?.takeIf { PLAYLIST_ID_REGEX.matches(it) }
        val indexParam = uri.getQueryParameter("index")?.toIntOrNull()?.minus(1)?.coerceAtLeast(0) ?: 0
        val pathSegments = uri.pathSegments.orEmpty()

        val extractedVideoId: String? = when {
            host == "youtu.be" -> pathSegments.firstOrNull()
            pathSegments.firstOrNull() == "watch" -> uri.getQueryParameter("v")
            pathSegments.firstOrNull() == "shorts" -> pathSegments.getOrNull(1)
            pathSegments.firstOrNull() == "live" -> pathSegments.getOrNull(1)
            pathSegments.firstOrNull() == "embed" -> {
                val seg = pathSegments.getOrNull(1)
                if (seg == "videoseries") null else seg
            }
            pathSegments.firstOrNull() == "v" -> pathSegments.getOrNull(1)
            else -> uri.getQueryParameter("v")
        }?.takeIf { VIDEO_ID_REGEX.matches(it) }

        if (extractedVideoId == null && listParam == null) return null

        val isPlaylist = listParam != null
        val stableId = if (isPlaylist) "yt_p_$listParam" else "yt_v_$extractedVideoId"
        val normalizedUrl = when {
            extractedVideoId != null && listParam != null ->
                "https://www.youtube.com/watch?v=$extractedVideoId&list=$listParam"
            listParam != null ->
                "https://www.youtube.com/playlist?list=$listParam"
            else ->
                "https://www.youtube.com/watch?v=$extractedVideoId"
        }

        return ParsedYouTubeLink(
            id = stableId,
            videoId = extractedVideoId,
            playlistId = listParam,
            isPlaylist = isPlaylist,
            startIndex = indexParam,
            normalizedUrl = normalizedUrl,
        )
    }

    private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    /** Extracts the first supported YouTube video or playlist link from shared text. */
    fun extractSupportedLink(rawText: String?): ParsedYouTubeLink? {
        if (rawText.isNullOrBlank()) return null
        parse(rawText)?.let { return it }
        for (match in URL_REGEX.findAll(rawText)) {
            val cleaned = match.value.trimEnd('.', ',', ';', '!', '?', ':', ')', ']', '>')
            parse(cleaned)?.let { return it }
        }
        return null
    }

    fun isSafeVideoId(value: String?): Boolean = !value.isNullOrBlank() && VIDEO_ID_REGEX.matches(value)

    fun isSafePlaylistId(value: String?): Boolean = !value.isNullOrBlank() && PLAYLIST_ID_REGEX.matches(value)

    fun thumbnailUrlForVideo(videoId: String?): String? {
        if (!isSafeVideoId(videoId)) return null
        return "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    }
}
