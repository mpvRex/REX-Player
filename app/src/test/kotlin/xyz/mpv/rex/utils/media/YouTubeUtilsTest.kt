package xyz.mpv.rex.utils.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeUtilsTest {

  @Test
  fun `isYoutubePlaylistUrl accepts valid playlist, watch-with-list, music, and channel URLs`() {
    val valid = listOf(
      "https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
      "https://youtube.com/watch?v=dQw4w9WgXcQ&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
      "https://youtu.be/dQw4w9WgXcQ?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
      "https://music.youtube.com/playlist?list=OLAK5uy_n0123456789",
      "https://m.youtube.com/watch?v=dQw4w9WgXcQ&list=RDdQw4w9WgXcQ",
      "https://www.youtube-nocookie.com/playlist?list=PL12345",
      "https://www.youtube.com/@mkbhd/videos",
      "https://www.youtube.com/channel/UCBJycsmduvYEL83R_U4JriQ",
      "http://youtube.com/playlist?list=PL123",
    )
    for (url in valid) {
      assertTrue("Expected valid YouTube playlist URL: $url", YouTubeUtils.isYoutubePlaylistUrl(url))
    }
  }

  @Test
  fun `isYoutubePlaylistUrl rejects bare videos, homepages, non-http, and spoofed hosts`() {
    val invalid = listOf(
      "",
      "   ",
      "https://www.youtube.com/",
      "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
      "https://youtu.be/dQw4w9WgXcQ",
      "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=",
      "ftp://www.youtube.com/playlist?list=PL123",
      "https://notyoutube.com/playlist?list=PL123",
      "https://youtube.com.evil.example/playlist?list=PL123",
      "https://vimeo.com/album/12345",
      "not a url",
    )
    for (url in invalid) {
      assertFalse("Expected invalid YouTube playlist URL: $url", YouTubeUtils.isYoutubePlaylistUrl(url))
    }
  }

  @Test
  fun `videoIdFromUrl extracts 11-char ID across watch, short, embed, live, youtu-be, and ytimg`() {
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL123"))
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://youtu.be/dQw4w9WgXcQ?t=42"))
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://www.youtube.com/embed/dQw4w9WgXcQ"))
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://www.youtube.com/live/dQw4w9WgXcQ"))
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"))
    assertEquals("dQw4w9WgXcQ", YouTubeUtils.videoIdFromUrl("https://img.youtube.com/vi/dQw4w9WgXcQ/maxresdefault.jpg"))

    assertNull(YouTubeUtils.videoIdFromUrl("https://www.youtube.com/playlist?list=PL12345"))
    assertNull(YouTubeUtils.videoIdFromUrl("https://www.youtube.com/watch?v=tooShort"))
    assertNull(YouTubeUtils.videoIdFromUrl("https://example.com/watch?v=dQw4w9WgXcQ"))
  }

  @Test
  fun `thumbnailUrlCandidates orders candidates according to preferHighRes`() {
    val coverCandidates = YouTubeUtils.thumbnailUrlCandidates("dQw4w9WgXcQ", preferHighRes = true)
    assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", coverCandidates.first())
    assertTrue(coverCandidates.contains("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg"))

    val thumbCandidates = YouTubeUtils.thumbnailUrlCandidates("dQw4w9WgXcQ", preferHighRes = false)
    assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", thumbCandidates.first())
    assertEquals(2, thumbCandidates.size)

    assertTrue(YouTubeUtils.thumbnailUrlCandidates("bad", preferHighRes = true).isEmpty())
  }

  @Test
  fun `isMobileUserAgent detects Android and iOS UAs while allowing desktop UAs`() {
    assertTrue(
      YouTubeUtils.isMobileUserAgent(
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/152.0.0.0 Mobile Safari/537.36",
      ),
    )
    assertTrue(YouTubeUtils.isMobileUserAgent("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X)"))
    assertFalse(
      YouTubeUtils.isMobileUserAgent(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36",
      ),
    )
    assertFalse(YouTubeUtils.isMobileUserAgent(null))
    assertFalse(YouTubeUtils.isMobileUserAgent(""))
  }

  @Test
  fun `playlistIdFromUrl and canonicalPlaylistUrl handle playlist and watch-with-list URLs`() {
    assertEquals(
      "PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
      YouTubeUtils.playlistIdFromUrl("https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"),
    )
    assertEquals(
      "PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
      YouTubeUtils.playlistIdFromUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf&index=3"),
    )
    assertEquals(
      "PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
      YouTubeUtils.playlistIdFromUrl("https://youtu.be/dQw4w9WgXcQ?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"),
    )
    assertNull(YouTubeUtils.playlistIdFromUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    assertNull(YouTubeUtils.playlistIdFromUrl("https://example.com/playlist?list=PL123"))

    assertEquals(
      "https://www.youtube.com/playlist?list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf",
      YouTubeUtils.canonicalPlaylistUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PLrAXtmErZgOeiKm4sgNOknGvNjby9efdf"),
    )
    assertEquals(
      "https://www.youtube.com/@mkbhd/videos",
      YouTubeUtils.canonicalPlaylistUrl("  https://www.youtube.com/@mkbhd/videos  "),
    )
  }
}
