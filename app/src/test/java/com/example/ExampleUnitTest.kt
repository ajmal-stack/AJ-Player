package com.example

import com.example.data.model.SubtitleCue
import com.example.data.subtitle.SubtitleParser
import com.example.player.TrackLanguageMatcher
import com.example.player.TrackMatchCandidate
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
}
