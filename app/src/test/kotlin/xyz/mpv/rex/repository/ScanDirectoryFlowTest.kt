package xyz.mpv.rex.repository

import android.content.Context
import android.net.Uri
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import io.mockk.coVerify
import xyz.mpv.rex.database.repository.HybridMediaIndexRepository
import xyz.mpv.rex.domain.media.model.MediaFolder
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.domain.playbackstate.repository.PlaybackStateRepository
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.preferences.FoldersPreferences
import xyz.mpv.rex.utils.storage.CoreMediaScanner
import xyz.mpv.rex.utils.storage.VideoScanUtils

class ScanDirectoryFlowTest {
  private lateinit var tempDir: File
  private val context = mockk<Context>(relaxed = true)
  private val browserPreferences = mockk<BrowserPreferences>(relaxed = true)
  private val appearancePreferences = mockk<AppearancePreferences>(relaxed = true)
  private val playbackStateRepository = mockk<PlaybackStateRepository>(relaxed = true)
  private val foldersPreferences = mockk<FoldersPreferences>(relaxed = true)
  private val hybridMediaIndexRepository = mockk<HybridMediaIndexRepository>(relaxed = true)

  @Before
  fun setUp() {
    tempDir = Files.createTempDirectory("scan-directory-flow-test").toFile()
    every { browserPreferences.showAudioFiles.get() } returns false
    every { browserPreferences.includeNoMediaContent.get() } returns false
    every { browserPreferences.showHiddenFiles.get() } returns false
    every { browserPreferences.watchedThreshold.get() } returns 95
    every { appearancePreferences.unplayedOldVideoDays.get() } returns 7
    every { foldersPreferences.blacklistedFolders.get() } returns emptySet()
    coEvery { playbackStateRepository.getAllPlaybackStates() } returns emptyList()

    mockkObject(CoreMediaScanner)
    mockkObject(VideoScanUtils)

    stopKoin()
    startKoin {
      modules(
        module {
          single { browserPreferences }
          single { appearancePreferences }
          single { playbackStateRepository }
          single { foldersPreferences }
          single { hybridMediaIndexRepository }
        },
      )
    }
  }

  @After
  fun tearDown() {
    stopKoin()
    unmockkObject(CoreMediaScanner)
    unmockkObject(VideoScanUtils)
    tempDir.deleteRecursively()
  }

  @Test
  fun emitsFoldersImmediatelyWithoutWaitingForVideosThenCompletesWithFastAndFinalVideoPasses() = runTest {
    val subDir = File(tempDir, "Movies").apply { mkdirs() }
    val folderGate = CompletableDeferred<Unit>()
    val firstEmitSeen = CompletableDeferred<Unit>()
    val fastVideoGate = CompletableDeferred<Unit>()
    val finalVideoGate = CompletableDeferred<Unit>()

    val indexedVideo = sampleVideo(File(tempDir, "indexed.mkv").absolutePath, "indexed.mkv")
    val reconciledVideo = sampleVideo(
      File(tempDir, "torrent_new.mkv").absolutePath,
      "torrent_new.mkv",
      subtitles = listOf("SRT"),
    )

    coEvery {
      CoreMediaScanner.getFoldersInDirectory(
        context = any(),
        parentPath = any(),
        playbackStates = any(),
        thresholdDays = any(),
        blacklistedFolders = any(),
        policy = any(),
      )
    } coAnswers {
      folderGate.await()
      listOf(
        MediaFolder(
          id = subDir.absolutePath,
          name = "Movies",
          path = subDir.absolutePath,
          videoCount = 2,
          lastModified = 100L,
        ),
      )
    }

    coEvery {
      VideoScanUtils.scanFolder(
        context = any(),
        folderPath = any(),
        policy = any(),
        includeAudio = false,
        onFastPass = any(),
      )
    } coAnswers {
      val onFastPass = arg<(suspend (List<Video>) -> Unit)?>(4)
      fastVideoGate.await()
      onFastPass?.invoke(listOf(indexedVideo))
      finalVideoGate.await()
      VideoScanUtils.FolderScanResult(
        videos = listOf(indexedVideo, reconciledVideo),
        access = VideoScanUtils.FolderAccess.READABLE,
      )
    }

    val emissions = mutableListOf<MediaFileRepository.DirectoryScanUpdate>()
    val collector = launch {
      MediaFileRepository.scanDirectoryFlow(context, tempDir.absolutePath).collect { res ->
        val update = res.getOrThrow()
        emissions += update
        if (emissions.size == 1) firstEmitSeen.complete(Unit)
      }
    }

    // Release folders while video scan is still blocked -> must emit folders immediately
    folderGate.complete(Unit)
    firstEmitSeen.await()

    assertEquals(1, emissions.size)
    assertEquals(listOf("Movies"), emissions[0].folders?.map { it.name })
    assertNull(emissions[0].videos)
    assertFalse(emissions[0].isFinal)

    // Release fast MediaStore video pass, then full disk-reconciled pass
    fastVideoGate.complete(Unit)
    finalVideoGate.complete(Unit)
    collector.join()

    assertEquals(3, emissions.size)
    // Emission 2: folders preserved + fast-pass MediaStore video
    assertEquals(listOf("Movies"), emissions[1].folders?.map { it.name })
    assertEquals(listOf("indexed.mkv"), emissions[1].videos?.map { it.name })
    assertFalse(emissions[1].isFinal)

    // Emission 3: final authoritative list with disk-reconciled video + external subtitles
    assertEquals(listOf("Movies"), emissions[2].folders?.map { it.name })
    assertEquals(listOf("indexed.mkv", "torrent_new.mkv"), emissions[2].videos?.map { it.name })
    assertEquals(listOf("SRT"), emissions[2].videos?.last()?.video?.matchingExternalSubtitleFormats)
    assertTrue(emissions[2].isFinal)
  }

  @Test
  fun getVideosInFolderFlowEmitsIndexedThenFastPassThenFinalWithoutBlockingEnrichment() = runTest {
    val cachedVideo = sampleVideo(File(tempDir, "cached.mkv").absolutePath, "cached.mkv")
    val fastVideo = sampleVideo(File(tempDir, "fast.mkv").absolutePath, "fast.mkv")
    val finalVideo = sampleVideo(
      File(tempDir, "final.mkv").absolutePath,
      "final.mkv",
      subtitles = listOf("ASS"),
    )

    coEvery { hybridMediaIndexRepository.getVideosInFolder(tempDir.absolutePath, any()) } returns listOf(cachedVideo)
    coEvery {
      VideoScanUtils.scanFolder(
        context = any(),
        folderPath = tempDir.absolutePath,
        policy = any(),
        includeAudio = false,
        onFastPass = any(),
      )
    } coAnswers {
      val onFastPass = arg<(suspend (List<Video>) -> Unit)?>(4)
      onFastPass?.invoke(listOf(fastVideo))
      VideoScanUtils.FolderScanResult(
        videos = listOf(fastVideo, finalVideo),
        access = VideoScanUtils.FolderAccess.READABLE,
      )
    }

    val updates = MediaFileRepository.getVideosInFolderFlow(context, tempDir.absolutePath).toList()

    assertEquals(3, updates.size)
    assertFalse(updates[0].isFinal)
    assertEquals(listOf("cached.mkv"), updates[0].videos.map { it.displayName })

    assertFalse(updates[1].isFinal)
    assertEquals(listOf("cached.mkv", "fast.mkv"), updates[1].videos.map { it.displayName })

    assertTrue(updates[2].isFinal)
    assertEquals(listOf("cached.mkv", "fast.mkv", "final.mkv"), updates[2].videos.map { it.displayName })
    assertEquals(listOf("ASS"), updates[2].videos.last().matchingExternalSubtitleFormats)
    coVerify(exactly = 0) { hybridMediaIndexRepository.enrichFolderMetadata(any()) }
  }

  @Test
  fun emitsFailureWhenDirectoryIsInaccessible() = runTest {
    val results = MediaFileRepository.scanDirectoryFlow(context, File(tempDir, "missing").absolutePath).toList()
    assertEquals(1, results.size)
    assertTrue(results.single().isFailure)
  }

  private fun sampleVideo(
    path: String,
    name: String,
    subtitles: List<String> = emptyList(),
  ): Video = Video(
    id = path.hashCode().toLong(),
    title = name.substringBeforeLast('.'),
    displayName = name,
    path = path,
    uri = mockk<Uri>(relaxed = true),
    duration = 60_000L,
    durationFormatted = "01:00",
    size = 1024L,
    sizeFormatted = "1 KB",
    dateModified = 100L,
    dateAdded = 100L,
    mimeType = "video/x-matroska",
    bucketId = tempDir.absolutePath,
    bucketDisplayName = tempDir.name,
    width = 1920,
    height = 1080,
    fps = 24f,
    resolution = "1920x1080",
    hasEmbeddedSubtitles = false,
    subtitleCodec = "",
    matchingExternalSubtitleFormats = subtitles,
  )
}
