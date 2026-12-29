package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.youtube.YouTubeUrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `extractSupportedLink parses shared YouTube text and rejects lookalikes`() {
    val video = YouTubeUrlParser.extractSupportedLink("Watch this! https://youtu.be/dQw4w9WgXcQ.")
    assertNotNull(video)
    assertEquals("dQw4w9WgXcQ", video?.videoId)
    assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", video?.normalizedUrl)

    val playlist = YouTubeUrlParser.extractSupportedLink(
      "Playlist link: https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"
    )
    assertNotNull(playlist)
    assertTrue(playlist?.isPlaylist == true)

    assertNull(YouTubeUrlParser.extractSupportedLink("https://notyoutube.com/watch?v=dQw4w9WgXcQ"))
    assertNull(YouTubeUrlParser.extractSupportedLink("javascript:alert(1)"))
    assertNull(YouTubeUrlParser.extractSupportedLink("just plain text without a link"))
  }
}
