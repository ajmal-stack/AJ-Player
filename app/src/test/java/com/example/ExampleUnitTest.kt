package com.example

import com.example.data.db.VideoEntity
import com.example.data.model.SubtitleCue
import com.example.data.subtitle.SubtitleParser
import com.example.data.youtube.YouTubeRepository
import com.example.player.TrackLanguageMatcher
import com.example.player.TrackMatchCandidate
import com.example.player.YouTubePlaybackGuards
import org.junit.Assert.*
import org.junit.Test

/**
 * Local unit tests running on the host JVM.
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun subtitleParser_findActiveCue_binarySearch() {
    val cues = listOf(
      SubtitleCue(1_000L, 3_000L, "First"),
      SubtitleCue(5_000L, 8_000L, "Second"),
      SubtitleCue(10_000L, 12_000L, "Third"),
    )
    assertNull(SubtitleParser.findActiveCue(emptyList(), 2_000L, 0L))
    assertNull(SubtitleParser.findActiveCue(cues, 500L, 0L))
    assertEquals("First", SubtitleParser.findActiveCue(cues, 2_000L, 0L)?.text)
    assertNull(SubtitleParser.findActiveCue(cues, 4_000L, 0L))
    assertEquals("Second", SubtitleParser.findActiveCue(cues, 5_000L, 0L)?.text)
    assertEquals("Second", SubtitleParser.findActiveCue(cues, 8_000L, 0L)?.text)
    assertEquals("Third", SubtitleParser.findActiveCue(cues, 11_000L, 0L)?.text)
    // With positive offset, position - offset looks earlier
    assertEquals("First", SubtitleParser.findActiveCue(cues, 5_500L, 3_000L)?.text)
  }

  @Test
  fun audioSelection_prefersHindiAcrossIdentifiers() {
    val aliases = listOf(
      "hi" to null,
      "hin" to null,
      "hi-IN" to null,
      "und" to "Hindi Stereo",
    )
    aliases.forEachIndexed { idx, (code, label) ->
      val tracks = listOf(
        TrackMatchCandidate(id = "en", languageCode = "en", label = "English", isDefault = true),
        TrackMatchCandidate(id = "hi_$idx", languageCode = code, label = label, isDefault = false),
      )
      val chosen = TrackLanguageMatcher.chooseAudioTrack(
        tracks = tracks,
        preferredLang = "hi",
        autoSelectEnabled = true,
        manualLangOverride = null,
      )
      assertEquals("hi_$idx", chosen?.id)
    }
  }

  @Test
  fun audioSelection_fallsBackToDefaultWhenHindiUnavailable() {
    val tracks = listOf(
      TrackMatchCandidate(id = "en", languageCode = "en", label = "English", isDefault = true),
      TrackMatchCandidate(id = "es", languageCode = "es", label = "Spanish", isDefault = false),
    )
    val chosen = TrackLanguageMatcher.chooseAudioTrack(
      tracks = tracks,
      preferredLang = "hi",
      autoSelectEnabled = true,
      manualLangOverride = null,
    )
    assertEquals("en", chosen?.id)
  }

  @Test
  fun subtitleSelection_prefersEnglishAcrossIdentifiers() {
    val aliases = listOf(
      "en" to null,
      "eng" to null,
      "en-US" to null,
      "en-GB" to null,
      null to "English (CC)",
    )
    aliases.forEachIndexed { idx, (code, label) ->
      val tracks = listOf(
        TrackMatchCandidate(id = "hi", languageCode = "hi", label = "Hindi", isDefault = true),
        TrackMatchCandidate(id = "en_$idx", languageCode = code, label = label, isDefault = false),
      )
      val chosen = TrackLanguageMatcher.chooseSubtitleTrack(
        tracks = tracks,
        preferredLang = "en",
        autoSelectEnabled = true,
        manualLangOverride = null,
      )
      assertEquals("en_$idx", chosen?.id)
    }
  }

  @Test
  fun subtitleSelection_staysDisabledWhenEnglishUnavailableOrEmpty() {
    val hindiOnly = listOf(
      TrackMatchCandidate(id = "hi", languageCode = "hi", label = "Hindi", isDefault = true),
      TrackMatchCandidate(id = "es", languageCode = "es", label = "Spanish", isDefault = false),
    )
    assertNull(
      TrackLanguageMatcher.chooseSubtitleTrack(
        tracks = hindiOnly,
        preferredLang = "en",
        autoSelectEnabled = true,
        manualLangOverride = null,
      )
    )
    assertNull(
      TrackLanguageMatcher.chooseSubtitleTrack(
        tracks = emptyList(),
        preferredLang = "en",
        autoSelectEnabled = true,
        manualLangOverride = null,
      )
    )
  }

  @Test
  fun trackSelection_handlesUnknownMetadataSafely() {
    val unknownAudio = listOf(
      TrackMatchCandidate(id = "a1", languageCode = "und", label = null, isDefault = true),
      TrackMatchCandidate(id = "a2", languageCode = "", label = null, isDefault = false),
    )
    assertEquals(
      "a1",
      TrackLanguageMatcher.chooseAudioTrack(
        tracks = unknownAudio,
        preferredLang = "hi",
        autoSelectEnabled = true,
        manualLangOverride = null,
      )?.id,
    )

    val unknownSubs = listOf(
      TrackMatchCandidate(id = "s1", languageCode = "und", label = null, isDefault = true),
      TrackMatchCandidate(id = "s2", languageCode = "", label = "", isDefault = false),
    )
    assertNull(
      TrackLanguageMatcher.chooseSubtitleTrack(
        tracks = unknownSubs,
        preferredLang = "en",
        autoSelectEnabled = true,
        manualLangOverride = null,
      )
    )
  }

  @Test
  fun trackSelection_honorsManualOverridesAndAutoSelectToggle() {
    val audioTracks = listOf(
      TrackMatchCandidate(id = "en", languageCode = "en", label = "English", isDefault = true),
      TrackMatchCandidate(id = "hi", languageCode = "hi", label = "Hindi", isDefault = false),
    )
    val subTracks = listOf(
      TrackMatchCandidate(id = "en_sub", languageCode = "en", label = "English", isDefault = false),
      TrackMatchCandidate(id = "hi_sub", languageCode = "hi", label = "Hindi", isDefault = false),
    )

    // Manual override beats preferred Hindi/English even if auto-select is enabled
    assertEquals(
      "en",
      TrackLanguageMatcher.chooseAudioTrack(audioTracks, preferredLang = "hi", autoSelectEnabled = true, manualLangOverride = "en")?.id,
    )
    assertNull(
      TrackLanguageMatcher.chooseSubtitleTrack(subTracks, preferredLang = "en", autoSelectEnabled = true, manualLangOverride = "off"),
    )
    assertEquals(
      "hi_sub",
      TrackLanguageMatcher.chooseSubtitleTrack(subTracks, preferredLang = "en", autoSelectEnabled = true, manualLangOverride = "hi")?.id,
    )

    // Auto-select disabled leaves tracks untouched when no manual override exists
    assertNull(
      TrackLanguageMatcher.chooseAudioTrack(audioTracks, preferredLang = "hi", autoSelectEnabled = false, manualLangOverride = null),
    )
    assertNull(
      TrackLanguageMatcher.chooseSubtitleTrack(subTracks, preferredLang = "en", autoSelectEnabled = false, manualLangOverride = null),
    )
  }

  @Test
  fun playlistHtmlMeta_extractsTitleEntitiesAuthorAndHttpsThumb() {
    val html = """
      <!doctype html><html><head>
      <meta property="og:title" content="Rock &amp; Roll&#39;s Best - YouTube">
      <meta property="og:image" content="https://i.ytimg.com/vi/abc123DEF45/hqdefault.jpg?sqp=1&amp;rs=2">
      <meta name="author" content="Classic Hits">
      </head><body></body></html>
    """.trimIndent()
    val meta = YouTubeRepository.parsePlaylistHtmlMeta(html)
    assertNotNull(meta)
    assertEquals("Rock & Roll's Best", meta?.title)
    assertEquals("https://i.ytimg.com/vi/abc123DEF45/hqdefault.jpg?sqp=1&rs=2", meta?.thumbnailUrl)
    assertEquals("Classic Hits", meta?.authorName)
  }

  @Test
  fun playlistHtmlMeta_handlesReversedAttributesAndTitleFallback() {
    val html = """
      <html><head>
      <title>Study Beats &#x2013; YouTube</title>
      <meta content="https://i.ytimg.com/vi/xyz987ABC12/hqdefault.jpg" property="og:image">
      </head></html>
    """.trimIndent()
    val meta = YouTubeRepository.parsePlaylistHtmlMeta(html)
    assertNotNull(meta)
    assertEquals("Study Beats", meta?.title)
    assertEquals("https://i.ytimg.com/vi/xyz987ABC12/hqdefault.jpg", meta?.thumbnailUrl)
  }

  @Test
  fun playlistHtmlMeta_rejectsGenericYouTubePlaceholdersAndInsecureThumbs() {
    val html = """
      <html><head>
      <meta property="og:title" content="YouTube">
      <meta property="og:image" content="http://i.ytimg.com/vi/abc123DEF45/hqdefault.jpg">
      <meta name="twitter:image" content="https://www.youtube.com/img/desktop/yt_1200.png">
      <meta name="author" content="Playlist">
      </head></html>
    """.trimIndent()
    assertNull(YouTubeRepository.parsePlaylistHtmlMeta(html))
  }

  @Test
  fun playlistHtmlMeta_ignoresDoubleDecodingEntities() {
    assertEquals("&quot;hello&quot;", YouTubeRepository.decodeHtmlEntities("&amp;quot;hello&amp;quot;"))
    assertEquals("A & B 'C' \"D\"", YouTubeRepository.decodeHtmlEntities("A &amp; B &#39;C&#39; &quot;D&quot;"))
  }

  @Test
  fun youtubeGuards_keepAliveDuringPlaylistTransitionInBackground() {
    assertTrue(
      YouTubePlaybackGuards.shouldKeepAliveInBackground(
        backgroundAudioAllowed = true,
        hasActiveItem = true,
        isPlaying = false,
        isBuffering = false,
        isTransitioning = true,
        isInBackground = true,
      )
    )
    assertFalse(
      YouTubePlaybackGuards.shouldKeepAliveInBackground(
        backgroundAudioAllowed = true,
        hasActiveItem = true,
        isPlaying = false,
        isBuffering = false,
        isTransitioning = false,
        isInBackground = true,
      )
    )
    assertFalse(
      YouTubePlaybackGuards.shouldKeepAliveInBackground(
        backgroundAudioAllowed = false,
        hasActiveItem = true,
        isPlaying = true,
        isBuffering = true,
        isTransitioning = true,
        isInBackground = true,
      )
    )
  }

  @Test
  fun youtubeGuards_restoreSeekOnlyForSameVideoReload() {
    assertTrue(
      YouTubePlaybackGuards.shouldRestoreSeekPosition(
        allowRestore = true,
        lastKnownVideoId = "abc123DEF45",
        lastKnownSeconds = 45f,
        currentVideoId = "abc123DEF45",
      )
    )
    // Never seek onto a different video in a playlist
    assertFalse(
      YouTubePlaybackGuards.shouldRestoreSeekPosition(
        allowRestore = true,
        lastKnownVideoId = "abc123DEF45",
        lastKnownSeconds = 45f,
        currentVideoId = "xyz987UVW12",
      )
    )
    // Never seek unless explicitly allowed
    assertFalse(
      YouTubePlaybackGuards.shouldRestoreSeekPosition(
        allowRestore = false,
        lastKnownVideoId = "abc123DEF45",
        lastKnownSeconds = 45f,
        currentVideoId = "abc123DEF45",
      )
    )
  }

  @Test
  fun youtubeGuards_autoSkipPlaylistErrorsWithSafetyCap() {
    assertTrue(
      YouTubePlaybackGuards.shouldAutoSkipPlaylistError(
        errorCode = 100,
        isPlaylistActive = true,
        playlistIndex = 0,
        playlistSize = 5,
        consecutiveErrors = 0,
      )
    )
    assertTrue(
      YouTubePlaybackGuards.shouldAutoSkipPlaylistError(
        errorCode = 150,
        isPlaylistActive = true,
        playlistIndex = 3,
        playlistSize = 5,
        consecutiveErrors = 2,
      )
    )
    // Cap reached
    assertFalse(
      YouTubePlaybackGuards.shouldAutoSkipPlaylistError(
        errorCode = 150,
        isPlaylistActive = true,
        playlistIndex = 3,
        playlistSize = 5,
        consecutiveErrors = YouTubePlaybackGuards.MAX_CONSECUTIVE_PLAYLIST_SKIPS,
      )
    )
    // Last song in playlist or invalid ID
    assertFalse(
      YouTubePlaybackGuards.shouldAutoSkipPlaylistError(
        errorCode = 100,
        isPlaylistActive = true,
        playlistIndex = 4,
        playlistSize = 5,
        consecutiveErrors = 0,
      )
    )
    assertFalse(
      YouTubePlaybackGuards.shouldAutoSkipPlaylistError(
        errorCode = 2,
        isPlaylistActive = true,
        playlistIndex = 0,
        playlistSize = 5,
        consecutiveErrors = 0,
      )
    )
  }

  @Test
  fun youtubeGuards_blockSubframeAndUnclickedExternalRedirects() {
    assertFalse(
      YouTubePlaybackGuards.shouldOpenExternalNavigation(
        isForMainFrame = false,
        hasGesture = false,
        isAllowedEmbed = false,
        path = "/ad",
        host = "example.com",
      )
    )
    assertFalse(
      YouTubePlaybackGuards.shouldOpenExternalNavigation(
        isForMainFrame = true,
        hasGesture = false,
        isAllowedEmbed = false,
        path = "/watch",
        host = "www.youtube.com",
      )
    )
    assertTrue(
      YouTubePlaybackGuards.shouldOpenExternalNavigation(
        isForMainFrame = true,
        hasGesture = true,
        isAllowedEmbed = true,
        path = "/watch",
        host = "www.youtube.com",
      )
    )
  }

  @Test
  fun youtubeGuards_detectTrackChangeByVideoIdOrPlaylistIndex() {
    assertTrue(
      YouTubePlaybackGuards.hasTrackChanged(
        previousVideoId = "vidA",
        newVideoId = "vidB",
        isPlaylistActive = true,
        previousPlaylistIndex = 0,
        newPlaylistIndex = 0,
      )
    )
    assertFalse(
      YouTubePlaybackGuards.hasTrackChanged(
        previousVideoId = "vidA",
        newVideoId = "vidA",
        isPlaylistActive = true,
        previousPlaylistIndex = 0,
        newPlaylistIndex = 1,
      )
    )
    assertTrue(
      YouTubePlaybackGuards.hasTrackChanged(
        previousVideoId = "vidA",
        newVideoId = null,
        isPlaylistActive = true,
        previousPlaylistIndex = 0,
        newPlaylistIndex = 1,
      )
    )
  }

  @Test
  fun videoEntity_isNewVideo_checksAgeAndPlayedState() {
    val nowMs = 1_700_000_000_000L
    fun makeVideo(addedAtMs: Long, lastPlayedAtMs: Long = 0L, lastPositionMs: Long = 0L) = VideoEntity(
      id = "ms_1",
      title = "Clip",
      subtitle = "Download • MP4",
      description = "",
      category = "Download",
      streamUrl = "content://media/1",
      downloadUrl = "content://media/1",
      addedAtMs = addedAtMs,
      lastPlayedAtMs = lastPlayedAtMs,
      lastPositionMs = lastPositionMs,
    )

    // Newly downloaded or recorded video (unplayed) -> NEW
    assertTrue(makeVideo(addedAtMs = nowMs - 60_000L).isNewVideo(nowMs))
    assertTrue(makeVideo(addedAtMs = nowMs - VideoEntity.NEW_VIDEO_WINDOW_MS).isNewVideo(nowMs))
    // Slight future clock skew tolerance
    assertTrue(makeVideo(addedAtMs = nowMs + 10 * 60_000L).isNewVideo(nowMs))

    // Older than 7 days -> not NEW
    assertFalse(makeVideo(addedAtMs = nowMs - VideoEntity.NEW_VIDEO_WINDOW_MS - 1_000L).isNewVideo(nowMs))
    // Played or marked watched -> not NEW
    assertFalse(makeVideo(addedAtMs = nowMs - 60_000L, lastPlayedAtMs = nowMs).isNewVideo(nowMs))
    assertFalse(makeVideo(addedAtMs = nowMs - 60_000L, lastPositionMs = 5_000L).isNewVideo(nowMs))
  }
}
