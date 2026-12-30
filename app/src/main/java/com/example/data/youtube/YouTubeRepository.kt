package com.example.data.youtube

import com.example.data.db.YouTubeDao
import com.example.data.db.YouTubeItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class YouTubeOEmbedMeta(
    val title: String,
    val authorName: String,
    val thumbnailUrl: String?,
)

class YouTubeRepository(private val dao: YouTubeDao) {

    val allItems: Flow<List<YouTubeItemEntity>> = dao.observeAllItems()

    suspend fun addOrUpdateFromUrl(
        rawInput: String,
        customTitle: String? = null,
    ): Result<YouTubeItemEntity> = withContext(Dispatchers.IO) {
        val parsed = YouTubeUrlParser.parse(rawInput)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Enter a valid YouTube video or playlist link")
            )

        val existing = dao.getItemById(parsed.id)
        val playlistMeta = if (parsed.isPlaylist && parsed.playlistId != null) {
            fetchPlaylistMeta(parsed.playlistId)
        } else {
            null
        }
        val videoOEmbed = when {
            !parsed.isPlaylist -> fetchOEmbed(parsed.normalizedUrl)
            parsed.videoId != null && (
                playlistMeta?.title.isNullOrBlank() ||
                    playlistMeta?.authorName.isNullOrBlank() ||
                    playlistMeta?.thumbnailUrl.isNullOrBlank()
                ) -> fetchOEmbed("https://www.youtube.com/watch?v=${parsed.videoId}")
            else -> null
        }

        val cleanedCustomTitle = customTitle?.trim()?.takeIf { it.isNotEmpty() }
        val existingRealTitle = existing?.title?.takeIf { !isPlaceholderTitle(it) }
        val existingRealChannel = existing?.channelName?.takeIf { !isPlaceholderChannel(it) }
        val existingRealThumb = existing?.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }

        val resolvedTitle = cleanedCustomTitle
            ?: playlistMeta?.title?.takeIf { it.isNotBlank() && !isPlaceholderTitle(it) }
            ?: existingRealTitle
            ?: videoOEmbed?.title?.takeIf { it.isNotBlank() && !isPlaceholderTitle(it) }
            ?: if (parsed.isPlaylist) {
                "YouTube Playlist (${parsed.playlistId?.take(8).orEmpty()})"
            } else {
                "YouTube Video (${parsed.videoId.orEmpty()})"
            }

        val resolvedChannel = playlistMeta?.authorName?.takeIf { !isPlaceholderChannel(it) }
            ?: videoOEmbed?.authorName?.takeIf { !isPlaceholderChannel(it) }
            ?: existingRealChannel
            ?: if (parsed.isPlaylist) "Playlist" else "Video"

        val resolvedThumb = playlistMeta?.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }
            ?: videoOEmbed?.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }
            ?: YouTubeUrlParser.thumbnailUrlForVideo(parsed.videoId)
            ?: existingRealThumb

        val item = YouTubeItemEntity(
            id = parsed.id,
            title = resolvedTitle,
            channelName = resolvedChannel,
            sourceUrl = parsed.normalizedUrl,
            videoId = parsed.videoId ?: existing?.videoId,
            playlistId = parsed.playlistId ?: existing?.playlistId,
            isPlaylist = parsed.isPlaylist,
            thumbnailUrl = resolvedThumb,
            startIndex = parsed.startIndex,
            addedAtMs = existing?.addedAtMs ?: System.currentTimeMillis(),
            lastPlayedAtMs = System.currentTimeMillis(),
        )
        dao.upsertItem(item)
        Result.success(item)
    }

    suspend fun markPlayed(id: String) = withContext(Dispatchers.IO) {
        dao.updateLastPlayed(id, System.currentTimeMillis())
    }

    suspend fun updateTitleIfMissing(item: YouTubeItemEntity, newTitle: String) = withContext(Dispatchers.IO) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return@withContext
        val current = dao.getItemById(item.id) ?: item
        if (isPlaceholderTitle(current.title)) {
            dao.updateMetadata(
                id = current.id,
                title = cleaned,
                channelName = current.channelName,
                thumbnailUrl = current.thumbnailUrl,
            )
        }
    }

    suspend fun updatePlaylistMetadataIfMissing(
        item: YouTubeItemEntity,
        fallbackThumbnailUrl: String?,
        fallbackChannelName: String?,
    ) = withContext(Dispatchers.IO) {
        val current = dao.getItemById(item.id) ?: item
        val newThumb = if (!isUsableThumbnailUrl(current.thumbnailUrl)) {
            fallbackThumbnailUrl?.trim()?.takeIf { isUsableThumbnailUrl(it) }
        } else {
            null
        }
        val newChannel = if (isPlaceholderChannel(current.channelName)) {
            fallbackChannelName?.trim()?.takeIf { !isPlaceholderChannel(it) } ?: current.channelName
        } else {
            current.channelName
        }
        if (newThumb != null || newChannel != current.channelName) {
            dao.updateMetadata(
                id = current.id,
                title = current.title,
                channelName = newChannel,
                thumbnailUrl = newThumb ?: current.thumbnailUrl,
            )
        }
    }

    suspend fun backfillMissingMetadata(items: List<YouTubeItemEntity>): Int = withContext(Dispatchers.IO) {
        val candidates = items.filter { item ->
            isPlaceholderTitle(item.title) ||
                !isUsableThumbnailUrl(item.thumbnailUrl) ||
                (item.isPlaylist && isPlaceholderChannel(item.channelName))
        }
        var updatedCount = 0
        for (item in candidates) {
            if (!currentCoroutineContext().isActive) break
            if (item.isPlaylist && YouTubeUrlParser.isSafePlaylistId(item.playlistId)) {
                val pid = item.playlistId ?: continue
                val playlistMeta = fetchPlaylistMeta(pid)
                val videoOEmbed = if (
                    item.videoId != null && (
                        (isPlaceholderTitle(item.title) && playlistMeta?.title.isNullOrBlank()) ||
                            (!isUsableThumbnailUrl(item.thumbnailUrl) && playlistMeta?.thumbnailUrl.isNullOrBlank()) ||
                            (isPlaceholderChannel(item.channelName) && playlistMeta?.authorName.isNullOrBlank())
                        )
                ) {
                    fetchOEmbed("https://www.youtube.com/watch?v=${item.videoId}")
                } else {
                    null
                }
                val current = dao.getItemById(item.id) ?: item
                val nextTitle = if (isPlaceholderTitle(current.title)) {
                    playlistMeta?.title?.takeIf { !isPlaceholderTitle(it) }
                        ?: videoOEmbed?.title?.takeIf { !isPlaceholderTitle(it) }
                        ?: current.title
                } else {
                    current.title
                }
                val nextChannel = if (isPlaceholderChannel(current.channelName)) {
                    playlistMeta?.authorName?.takeIf { !isPlaceholderChannel(it) }
                        ?: videoOEmbed?.authorName?.takeIf { !isPlaceholderChannel(it) }
                        ?: current.channelName
                } else {
                    current.channelName
                }
                val nextThumb = if (!isUsableThumbnailUrl(current.thumbnailUrl)) {
                    playlistMeta?.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }
                        ?: videoOEmbed?.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }
                        ?: YouTubeUrlParser.thumbnailUrlForVideo(current.videoId)
                        ?: current.thumbnailUrl
                } else {
                    current.thumbnailUrl
                }
                if (nextTitle != current.title || nextChannel != current.channelName || nextThumb != current.thumbnailUrl) {
                    dao.updateMetadata(
                        id = current.id,
                        title = nextTitle,
                        channelName = nextChannel,
                        thumbnailUrl = nextThumb,
                    )
                    updatedCount++
                }
            } else if (!item.isPlaylist && item.videoId != null) {
                val meta = fetchOEmbed(item.sourceUrl) ?: continue
                val current = dao.getItemById(item.id) ?: item
                val nextTitle = if (isPlaceholderTitle(current.title) && meta.title.isNotBlank()) meta.title else current.title
                val nextChannel = if (isPlaceholderChannel(current.channelName) && meta.authorName.isNotBlank()) meta.authorName else current.channelName
                val nextThumb = if (!isUsableThumbnailUrl(current.thumbnailUrl)) {
                    meta.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }
                        ?: YouTubeUrlParser.thumbnailUrlForVideo(current.videoId)
                        ?: current.thumbnailUrl
                } else {
                    current.thumbnailUrl
                }
                if (nextTitle != current.title || nextChannel != current.channelName || nextThumb != current.thumbnailUrl) {
                    dao.updateMetadata(
                        id = current.id,
                        title = nextTitle,
                        channelName = nextChannel,
                        thumbnailUrl = nextThumb,
                    )
                    updatedCount++
                }
            }
        }
        updatedCount
    }

    suspend fun deleteItem(id: String) = withContext(Dispatchers.IO) {
        dao.deleteItemById(id)
    }

    suspend fun restoreItem(item: YouTubeItemEntity) = withContext(Dispatchers.IO) {
        dao.upsertItem(item)
    }

    private fun fetchOEmbed(normalizedUrl: String): YouTubeOEmbedMeta? =
        fetchOEmbedMeta(normalizedUrl)

    companion object {
        private const val MAX_OEMBED_BYTES = 64 * 1024
        private const val MAX_PLAYLIST_HEAD_BYTES = 512 * 1024
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 5_000

        private val META_TAG_REGEX = Regex("""<meta\s+[^>]*>""", RegexOption.IGNORE_CASE)
        private val ATTR_REGEX = Regex("""([a-zA-Z_:][\w:.-]*)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        private val TITLE_TAG_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val HTML_ENTITY_REGEX = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos);""")
        private val YOUTUBE_SUFFIX_REGEX = Regex("""\s*[-–|]\s*YouTube\s*$""", RegexOption.IGNORE_CASE)

        internal fun isPlaceholderTitle(title: String?): Boolean {
            val trimmed = title?.trim().orEmpty()
            return trimmed.isEmpty() ||
                trimmed.equals("YouTube", ignoreCase = true) ||
                trimmed.startsWith("YouTube Video (") ||
                trimmed.startsWith("YouTube Playlist (")
        }

        internal fun isPlaceholderChannel(channel: String?): Boolean {
            val trimmed = channel?.trim().orEmpty()
            return trimmed.isEmpty() ||
                trimmed.equals("Playlist", ignoreCase = true) ||
                trimmed.equals("Video", ignoreCase = true) ||
                trimmed.equals("YouTube", ignoreCase = true)
        }

        internal fun isUsableThumbnailUrl(url: String?): Boolean {
            val trimmed = url?.trim().orEmpty()
            if (!trimmed.startsWith("https://", ignoreCase = true)) return false
            val lower = trimmed.lowercase()
            if (lower.contains("youtube.com/img/") || lower.contains("s.ytimg.com/yts/")) return false
            return true
        }

        internal fun decodeHtmlEntities(raw: String): String {
            return HTML_ENTITY_REGEX.replace(raw) { match ->
                val token = match.groupValues[1]
                when {
                    token == "amp" -> "&"
                    token == "lt" -> "<"
                    token == "gt" -> ">"
                    token == "quot" -> "\""
                    token == "apos" -> "'"
                    token.startsWith("#x", ignoreCase = true) -> {
                        token.substring(2).toIntOrNull(16)?.let { code ->
                            if (code in 0..0x10FFFF) String(Character.toChars(code)) else match.value
                        } ?: match.value
                    }
                    token.startsWith("#") -> {
                        token.substring(1).toIntOrNull(10)?.let { code ->
                            if (code in 0..0x10FFFF) String(Character.toChars(code)) else match.value
                        } ?: match.value
                    }
                    else -> match.value
                }
            }
        }

        internal fun parsePlaylistHtmlMeta(html: String): YouTubeOEmbedMeta? {
            if (html.isBlank()) return null
            var ogTitle: String? = null
            var twitterTitle: String? = null
            var metaTitle: String? = null
            var ogImage: String? = null
            var twitterImage: String? = null
            var author: String? = null

            for (tagMatch in META_TAG_REGEX.findAll(html)) {
                val attrs = mutableMapOf<String, String>()
                for (attrMatch in ATTR_REGEX.findAll(tagMatch.value)) {
                    val key = attrMatch.groupValues[1].lowercase()
                    val value = attrMatch.groupValues[2].ifEmpty { attrMatch.groupValues[3] }
                    attrs[key] = value
                }
                val rawContent = attrs["content"]?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val key = (attrs["property"] ?: attrs["name"] ?: attrs["itemprop"])?.lowercase() ?: continue
                when (key) {
                    "og:title" -> if (ogTitle == null) ogTitle = rawContent
                    "twitter:title" -> if (twitterTitle == null) twitterTitle = rawContent
                    "title" -> if (metaTitle == null) metaTitle = rawContent
                    "og:image" -> if (ogImage == null) ogImage = rawContent
                    "twitter:image" -> if (twitterImage == null) twitterImage = rawContent
                    "author" -> if (author == null) author = rawContent
                }
            }

            val htmlTitleFallback = TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()
            val cleanedTitle = listOfNotNull(ogTitle, twitterTitle, metaTitle, htmlTitleFallback)
                .map { decodeHtmlEntities(it).replace(YOUTUBE_SUFFIX_REGEX, "").trim() }
                .firstOrNull { !isPlaceholderTitle(it) }
                .orEmpty()

            val cleanedAuthor = author?.let { decodeHtmlEntities(it).trim() }
                ?.takeIf { !isPlaceholderChannel(it) }
                .orEmpty()

            val cleanedThumb = listOfNotNull(ogImage, twitterImage)
                .map { decodeHtmlEntities(it).trim() }
                .firstOrNull { isUsableThumbnailUrl(it) }

            return if (cleanedTitle.isNotEmpty() || cleanedThumb != null || cleanedAuthor.isNotEmpty()) {
                YouTubeOEmbedMeta(
                    title = cleanedTitle,
                    authorName = cleanedAuthor,
                    thumbnailUrl = cleanedThumb,
                )
            } else {
                null
            }
        }

        fun fetchPlaylistMeta(playlistId: String): YouTubeOEmbedMeta? {
            if (!YouTubeUrlParser.isSafePlaylistId(playlistId)) return null
            val playlistUrl = "https://www.youtube.com/playlist?list=$playlistId"
            val oEmbed = fetchOEmbedMeta(playlistUrl)
            val needsPageScrape = oEmbed == null ||
                isPlaceholderTitle(oEmbed.title) ||
                !isUsableThumbnailUrl(oEmbed.thumbnailUrl)
            val pageMeta = if (needsPageScrape) fetchPlaylistPageHeadMeta(playlistUrl) else null
            if (oEmbed == null) return pageMeta
            if (pageMeta == null) return oEmbed

            val title = oEmbed.title.takeIf { !isPlaceholderTitle(it) }
                ?: pageMeta.title.takeIf { !isPlaceholderTitle(it) }
                ?: oEmbed.title
            val author = oEmbed.authorName.takeIf { !isPlaceholderChannel(it) }
                ?: pageMeta.authorName.takeIf { !isPlaceholderChannel(it) }
                ?: oEmbed.authorName
            val thumb = oEmbed.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }
                ?: pageMeta.thumbnailUrl?.takeIf { isUsableThumbnailUrl(it) }
            return YouTubeOEmbedMeta(title = title, authorName = author, thumbnailUrl = thumb)
        }

        private fun fetchPlaylistPageHeadMeta(playlistUrl: String): YouTubeOEmbedMeta? {
            if (!playlistUrl.startsWith("https://www.youtube.com/playlist?list=", ignoreCase = true)) return null
            return runCatching {
                val conn = (URL(playlistUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "text/html,application/xhtml+xml")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
                    )
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching null
                    val buffer = ByteArray(4096)
                    val out = ByteArrayOutputStream()
                    var prevTail = ""
                    conn.inputStream.use { input ->
                        var total = 0
                        while (total < MAX_PLAYLIST_HEAD_BYTES) {
                            val read = input.read(buffer, 0, minOf(buffer.size, MAX_PLAYLIST_HEAD_BYTES - total))
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                            total += read
                            val chunk = String(buffer, 0, read, Charsets.UTF_8)
                            val window = prevTail + chunk
                            if (window.contains("</head>", ignoreCase = true)) break
                            prevTail = if (chunk.length > 16) chunk.substring(chunk.length - 16) else chunk
                        }
                    }
                    val html = out.toString(Charsets.UTF_8.name())
                    val headEnd = html.indexOf("</head>", ignoreCase = true)
                    val slice = if (headEnd > 0) html.substring(0, headEnd + 7) else html
                    parsePlaylistHtmlMeta(slice)
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }

        fun fetchOEmbedMeta(normalizedUrl: String): YouTubeOEmbedMeta? {
            if (!normalizedUrl.startsWith("https://", ignoreCase = true)) return null
            return runCatching {
                val encoded = URLEncoder.encode(normalizedUrl, "UTF-8")
                val endpoint = URL("https://www.youtube.com/oembed?url=$encoded&format=json")
                val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode in 200..299) {
                        val buffer = ByteArray(4096)
                        val out = ByteArrayOutputStream()
                        conn.inputStream.use { input ->
                            var total = 0
                            while (total < MAX_OEMBED_BYTES) {
                                val read = input.read(buffer, 0, minOf(buffer.size, MAX_OEMBED_BYTES - total))
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                                total += read
                            }
                        }
                        val body = out.toString(Charsets.UTF_8.name())
                        val json = JSONObject(body)
                        val title = json.optString("title").trim()
                        val author = json.optString("author_name").trim()
                        val thumb = json.optString("thumbnail_url").trim().takeIf { isUsableThumbnailUrl(it) }
                        if (title.isNotEmpty() || thumb != null) {
                            YouTubeOEmbedMeta(title = title, authorName = author, thumbnailUrl = thumb)
                        } else null
                    } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
    }
}

