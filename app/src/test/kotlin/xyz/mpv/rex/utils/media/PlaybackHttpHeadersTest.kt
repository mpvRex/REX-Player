package xyz.mpv.rex.utils.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackHttpHeadersTest {
  @Test
  fun `parses a single header as set from mpv conf`() {
    assertEquals(
      mapOf("Referer" to "https://correct.referer.url.example.com/"),
      PlaybackHttpHeaders.parseMpvHeaderFields("Referer: https://correct.referer.url.example.com/"),
    )
  }

  @Test
  fun `parses multiple headers splitting only on unescaped commas`() {
    assertEquals(
      mapOf(
        "Referer" to "https://example.com/a,b",
        "Cookie" to "session=abc",
      ),
      PlaybackHttpHeaders.parseMpvHeaderFields("Referer: https://example.com/a\\,b,Cookie: session=abc"),
    )
  }

  @Test
  fun `round trips through toMpvHeaderFields`() {
    val headers = mapOf(
      "Referer" to "https://example.com/a,b\\c",
      "X-Custom" to "plain",
    )

    assertEquals(
      headers,
      PlaybackHttpHeaders.parseMpvHeaderFields(PlaybackHttpHeaders.toMpvHeaderFields(headers)),
    )
  }

  @Test
  fun `later case-insensitive duplicate wins`() {
    assertEquals(
      mapOf("referer" to "https://second.example.com/"),
      PlaybackHttpHeaders.parseMpvHeaderFields("Referer: https://first.example.com/,referer: https://second.example.com/"),
    )
  }

  @Test
  fun `blank and malformed values parse to nothing usable`() {
    assertEquals(emptyMap<String, String>(), PlaybackHttpHeaders.parseMpvHeaderFields(null))
    assertEquals(emptyMap<String, String>(), PlaybackHttpHeaders.parseMpvHeaderFields(""))
    assertEquals(emptyMap<String, String>(), PlaybackHttpHeaders.parseMpvHeaderFields("null"))
    assertEquals(emptyMap<String, String>(), PlaybackHttpHeaders.parseMpvHeaderFields("no-colon-here"))
    assertNull(PlaybackHttpHeaders.value(PlaybackHttpHeaders.parseMpvHeaderFields(null), "Referer"))
  }

  @Test
  fun `strips surrounding quotes from a quoted value`() {
    assertEquals(
      mapOf("Referer" to "https://example.com/"),
      PlaybackHttpHeaders.parseMpvHeaderFields("Referer: \"https://example.com/\""),
    )
  }
}
