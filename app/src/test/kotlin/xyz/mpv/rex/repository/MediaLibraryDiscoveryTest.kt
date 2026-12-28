package xyz.mpv.rex.repository

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.utils.media.MetadataRetrieval
import java.io.File

class MediaLibraryDiscoveryTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  private fun prefsWithChipsEnabled(): BrowserPreferences =
    mockk(relaxed = true) {
      every { showResolutionChip.get() } returns true
      every { showFramerateInResolution.get() } returns true
      every { showSubtitleIndicator.get() } returns true
    }

  private fun makeMedia(
    path: String,
    isAudio: Boolean = false,
    duration: Long = 120_000L,
    width: Int = 0,
    height: Int = 0,
    fps: Float = 0f,
    subtitleCodec: String = "",
  ): Video =
    Video(
      id = path.hashCode().toLong(),
      title = File(path).nameWithoutExtension,
      displayName = File(path).name,
      path = path,
      uri = mockk<Uri>(relaxed = true),
      duration = duration,
      durationFormatted = "02:00",
      size = 1024L,
      sizeFormatted = "1 KB",
      dateModified = 1L,
      dateAdded = 1L,
      mimeType = if (isAudio) "audio/mpeg" else "video/mp4",
      bucketId = File(path).parent.orEmpty(),
      bucketDisplayName = File(path).parentFile?.name.orEmpty(),
      width = width,
      height = height,
      fps = fps,
      resolution = if (width > 0 && height > 0) "${width}x${height}" else "",
      subtitleCodec = subtitleCodec,
      isAudio = isAudio,
    )

  @Test
  fun needsMetadataSkipsAudioWithValidDurationEvenWhenVideoChipsEnabled() {
    val prefs = prefsWithChipsEnabled()
    val audioWithDuration = makeMedia("/storage/music/song.mp3", isAudio = true, duration = 180_000L)
    val audioMissingDuration = makeMedia("/storage/music/unknown.mp3", isAudio = true, duration = 0L)
    val videoMissingFps = makeMedia("/storage/movies/clip.mp4", isAudio = false, duration = 60_000L, width = 1920, height = 1080, fps = 0f)
    val videoComplete = makeMedia("/storage/movies/full.mp4", isAudio = false, duration = 60_000L, width = 1920, height = 1080, fps = 24f, subtitleCodec = "subrip")

    assertFalse(MetadataRetrieval.needsMetadata(audioWithDuration, prefs))
    assertTrue(MetadataRetrieval.needsMetadata(audioMissingDuration, prefs))
    assertTrue(MetadataRetrieval.needsMetadata(videoMissingFps, prefs))
    assertFalse(MetadataRetrieval.needsMetadata(videoComplete, prefs))
  }

  @Test
  fun attachExternalSubtitlesMatchesVideoBasenamesAndIgnoresAudio() {
    val dir = tempFolder.newFolder("Movies")
    val movieFile = File(dir, "Episode01.mkv").apply { writeText("v") }
    File(dir, "Episode01.srt").apply { writeText("1") }
    File(dir, "episode01.ass").apply { writeText("2") }
    val audioFile = File(dir, "Episode01.mp3").apply { writeText("a") }
    val otherVideo = File(dir, "Other.mp4").apply { writeText("v2") }

    val input = listOf(
      makeMedia(movieFile.absolutePath, isAudio = false),
      makeMedia(audioFile.absolutePath, isAudio = true),
      makeMedia(otherVideo.absolutePath, isAudio = false),
    )

    val result = MediaFileRepository.attachExternalSubtitles(input)

    assertEquals(listOf("ASS", "SRT"), result[0].matchingExternalSubtitleFormats)
    assertEquals(emptyList<String>(), result[1].matchingExternalSubtitleFormats)
    assertEquals(emptyList<String>(), result[2].matchingExternalSubtitleFormats)
  }
}
