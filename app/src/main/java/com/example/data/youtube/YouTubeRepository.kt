package com.example.data.youtube

import com.example.data.db.YouTubeDao
import com.example.data.db.YouTubeItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.json.JSONObject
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
        val oEmbed = fetchOEmbed(parsed.normalizedUrl)
        val fallbackTitle = customTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.title?.takeIf { it.isNotBlank() && !it.startsWith("YouTube ") }
            ?: if (parsed.isPlaylist) {
                "YouTube Playlist (${parsed.playlistId?.take(8).orEmpty()})"
            } else {
                "YouTube Video (${parsed.videoId.orEmpty()})"
            }

        val item = YouTubeItemEntity(
            id = parsed.id,
            title = customTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: oEmbed?.title?.takeIf { it.isNotBlank() }
                ?: fallbackTitle,
            channelName = oEmbed?.authorName?.takeIf { it.isNotBlank() }
                ?: existing?.channelName
                ?: if (parsed.isPlaylist) "Playlist" else "Video",
            sourceUrl = parsed.normalizedUrl,
            videoId = parsed.videoId ?: existing?.videoId,
            playlistId = parsed.playlistId ?: existing?.playlistId,
            isPlaylist = parsed.isPlaylist,
            thumbnailUrl = oEmbed?.thumbnailUrl
                ?: YouTubeUrlParser.thumbnailUrlForVideo(parsed.videoId)
                ?: existing?.thumbnailUrl,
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
        if (cleaned.isNotEmpty() && (item.title.startsWith("YouTube Video (") || item.title.startsWith("YouTube Playlist ("))) {
            dao.updateMetadata(
                id = item.id,
                title = cleaned,
                channelName = item.channelName,
                thumbnailUrl = item.thumbnailUrl,
            )
        }
    }

    suspend fun deleteItem(id: String) = withContext(Dispatchers.IO) {
        dao.deleteItemById(id)
    }

    private fun fetchOEmbed(normalizedUrl: String): YouTubeOEmbedMeta? =
        fetchOEmbedMeta(normalizedUrl)

    companion object {
        fun fetchOEmbedMeta(normalizedUrl: String): YouTubeOEmbedMeta? {
            if (!normalizedUrl.startsWith("https://", ignoreCase = true)) return null
            return runCatching {
                val encoded = URLEncoder.encode(normalizedUrl, "UTF-8")
                val endpoint = URL("https://www.youtube.com/oembed?url=$encoded&format=json")
                val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    if (conn.responseCode in 200..299) {
                        val maxBytes = 64 * 1024
                        val buffer = ByteArray(4096)
                        val out = java.io.ByteArrayOutputStream()
                        conn.inputStream.use { input ->
                            var total = 0
                            while (total < maxBytes) {
                                val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                                total += read
                            }
                        }
                        val body = out.toString(Charsets.UTF_8.name())
                        val json = JSONObject(body)
                        val title = json.optString("title").trim()
                        val author = json.optString("author_name").trim()
                        val thumb = json.optString("thumbnail_url").trim().takeIf { it.startsWith("https://") }
                        if (title.isNotEmpty()) {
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
