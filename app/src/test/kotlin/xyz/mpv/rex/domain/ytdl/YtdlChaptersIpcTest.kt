package xyz.mpv.rex.domain.ytdl

import android.os.Bundle
import android.util.Log
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.mpv.rex.domain.ytdl.ipc.YtdlIpcConverter

/**
 * Verifies the host side of the yt-dlp chapters pipeline (issue #477):
 * the add-on's `chapters_json` payload must surface as [xyz.mpv.rex.domain.ytdl.model.ResolvedStream.chapters]
 * in the shape mpv's `chapter-list` expects (`time` + `title`).
 */
class YtdlChaptersIpcTest {

  @Before
  fun setUp() {
    // The plain JVM test runtime has no real Bundle implementation, so back it with a map.
    mockkStatic(Log::class)
    every { Log.i(any(), any()) } returns 0
    every { Log.w(any(), any<String>()) } returns 0
    every { Log.d(any(), any()) } returns 0
  }

  @After
  fun tearDown() {
    unmockkStatic(Log::class)
  }

  private fun fakeBundle(values: Map<String, Any?>): Bundle {
    val bundle = mockk<Bundle>(relaxed = false)
    every { bundle.getString(any()) } answers { values[firstArg()] as String? }
    every { bundle.getBoolean(any(), any()) } answers {
      (values[firstArg()] as? Boolean) ?: secondArg()
    }
    every { bundle.getInt(any(), any()) } answers {
      (values[firstArg()] as? Int) ?: secondArg()
    }
    every { bundle.getBundle(any()) } answers { values[firstArg()] as? Bundle }
    return bundle
  }

  private fun chaptersJson(vararg chapters: Pair<Double?, String?>): String {
    val array = JSONArray()
    for ((start, title) in chapters) {
      val obj = JSONObject()
      if (start != null) obj.put("start_time", start)
      if (title != null) obj.put("title", title)
      array.put(obj)
    }
    return array.toString()
  }

  @Test
  fun `chapters_json is parsed into ordered StreamChapter entries`() {
    val bundle = fakeBundle(
      mapOf(
        "is_success" to true,
        "video_url" to "https://example.com/v.mp4",
        "chapters_json" to chaptersJson(
          0.0 to "Intro",
          62.5 to "Main part",
          125.0 to "Outro",
        ),
      ),
    )

    val stream = YtdlIpcConverter.parseResolvedStream(bundle)

    assertTrue(stream.isSuccess)
    assertEquals("https://example.com/v.mp4", stream.videoUrl)
    assertEquals(listOf("Intro", "Main part", "Outro"), stream.chapters.map { it.title })
    assertEquals(listOf(0.0, 62.5, 125.0), stream.chapters.map { it.startTimeSeconds })
  }

  @Test
  fun `invalid chapters are skipped and blank titles get a numbered fallback`() {
    val bundle = fakeBundle(
      mapOf(
        "is_success" to true,
        "chapters_json" to chaptersJson(
          -5.0 to "Negative start",
          null to "Missing start",
          10.0 to "",
          20.0 to null,
        ),
      ),
    )

    val stream = YtdlIpcConverter.parseResolvedStream(bundle)

    assertEquals(listOf("Chapter 1", "Chapter 2"), stream.chapters.map { it.title })
    assertEquals(listOf(10.0, 20.0), stream.chapters.map { it.startTimeSeconds })
  }

  @Test
  fun `missing chapters_json yields empty chapters for older addons`() {
    val bundle = fakeBundle(mapOf("is_success" to true))

    val stream = YtdlIpcConverter.parseResolvedStream(bundle)

    assertTrue(stream.chapters.isEmpty())
  }
}
