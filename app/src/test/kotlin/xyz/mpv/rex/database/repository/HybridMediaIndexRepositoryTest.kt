package xyz.mpv.rex.database.repository

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import xyz.mpv.rex.database.dao.HybridMediaDao
import xyz.mpv.rex.database.entities.HybridMediaEntity
import xyz.mpv.rex.database.entities.PlaybackStateEntity
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.preferences.FoldersPreferences

import xyz.mpv.rex.utils.media.MediaInfoOps

import io.mockk.every
import io.mockk.mockkStatic
import android.net.Uri

class HybridMediaIndexRepositoryTest {
  private val dao = mockk<HybridMediaDao>(relaxed = true)
  private val metadataCacheRepository = mockk<VideoMetadataCacheRepository>()
  private val browserPreferences = mockk<BrowserPreferences>(relaxed = true) {
    every { showAudioFiles.get() } returns false
    every { showHiddenFiles.get() } returns false
    every { flattenFolders.get() } returns true
  }
  private val foldersPreferences = mockk<FoldersPreferences>(relaxed = true) {
    every { blacklistedFolders.get() } returns emptySet()
  }
  private val repository = HybridMediaIndexRepository(
    context = mockk<Context>(relaxed = true),
    dao = dao,
    browserPreferences = browserPreferences,
    foldersPreferences = foldersPreferences,
    metadataCacheRepository = metadataCacheRepository,
  )

  @Test
  fun cachedMediaFiltersExcludedDescendantsBeforeRescan() = runTest {
    val regular = media("file:/storage/primary/Public/clip.mp4", "/storage/primary/Public/clip.mp4", "/storage/primary/Public")
    val excluded = media("file:/storage/primary/Big/Child/clip.mp4", "/storage/primary/Big/Child/clip.mp4", "/storage/primary/Big/Child")
    every { foldersPreferences.blacklistedFolders.get() } returns setOf("/storage/primary/Big")
    coEvery { dao.getAvailableMedia(true) } returns listOf(regular, excluded)
    assertEquals(listOf(regular.parentIdentity), repository.getFlatFolders(emptyList(), 7, 95, true).map { it.path })
    assertEquals(1, repository.getRecursiveFolder("/storage/primary", emptyList(), 7, 95, true)?.videoCount)
  }

  @Test
  fun cachedSearchHonorsParentExclusionBeforeRescan() = runTest {
    val child = media("file:/storage/primary/Big/Child/clip.mp4", "/storage/primary/Big/Child/clip.mp4", "/storage/primary/Big/Child")
    coEvery { dao.searchMedia("clip", true) } returns listOf(child)
    assertEquals(1, repository.searchMedia("clip", includeNoMedia = true).size)
    every { foldersPreferences.blacklistedFolders.get() } returns setOf("/storage/primary/Big")
    assertEquals(0, repository.searchMedia("clip", includeNoMedia = true).size)
  }

  @Test
  fun cachedMediaFiltersHiddenAncestorsBeforeRescan() = runTest {
    val regular = media("file:/storage/primary/Public/clip.mp4", "/storage/primary/Public/clip.mp4", "/storage/primary/Public")
    val hidden = media("file:/storage/primary/.hidden/Child/clip.mp4", "/storage/primary/.hidden/Child/clip.mp4", "/storage/primary/.hidden/Child")
    every { browserPreferences.showHiddenFiles.get() } returns false
    coEvery { dao.getAvailableMedia(true) } returns listOf(regular, hidden)

    assertEquals(listOf(regular.parentIdentity), repository.getFlatFolders(emptyList(), 7, 95, true).map { it.path })
    val root = repository.getRecursiveFolder("/storage/primary", emptyList(), 7, 95, true)
    assertEquals(1, root?.videoCount)

    every { browserPreferences.showHiddenFiles.get() } returns true
    assertEquals(2, repository.getFlatFolders(emptyList(), 7, 95, true).size)
    assertEquals(2, repository.getRecursiveFolder("/storage/primary", emptyList(), 7, 95, true)?.videoCount)
  }

  @Test
  fun cachedSearchHonorsHiddenVisibility() = runTest {
    val hidden = media("file:/storage/primary/.hidden/Child/clip.mp4", "/storage/primary/.hidden/Child/clip.mp4", "/storage/primary/.hidden/Child")
    every { browserPreferences.showHiddenFiles.get() } returns false
    coEvery { dao.searchMedia("clip", true) } returns listOf(hidden)
    assertEquals(0, repository.searchMedia("clip", includeNoMedia = true).size)
    every { browserPreferences.showHiddenFiles.get() } returns true
    assertEquals(1, repository.searchMedia("clip", includeNoMedia = true).size)
  }

  @Test
  fun flatFolders_keepDuplicateNamesSeparateAndMatchPlaybackByLocation() = runTest {
    val first = media(
      identity = "file:/storage/A/clip.mp4",
      location = "/storage/A/clip.mp4",
      parent = "/storage/A",
    )
    val second = media(
      identity = "file:/storage/B/clip.mp4",
      location = "/storage/B/clip.mp4",
      parent = "/storage/B",
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(first, second)

    val playbackState = PlaybackStateEntity(
      mediaTitle = first.location,
      lastPosition = 100,
      playbackSpeed = 1.0,
      sid = -1,
      subDelay = 0,
      subSpeed = 1.0,
      aid = -1,
      audioDelay = 0,
      hasBeenWatched = true,
    )

    val folders = repository.getFlatFolders(
      playbackStates = listOf(playbackState),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(2, folders.size)
    assertEquals(0, folders.first { it.path == "/storage/A" }.unwatchedVideoCount)
    assertEquals(1, folders.first { it.path == "/storage/B" }.unwatchedVideoCount)
  }

  @Test
  fun flatFolders_rewatchedVideoWithHasBeenWatchedFalse_countsAsUnwatched() = runTest {
    val clip = media(
      identity = "file:/storage/A/clip.mp4",
      location = "/storage/A/clip.mp4",
      parent = "/storage/A",
    ).copy(duration = 100_000L)
    coEvery { dao.getAvailableMedia(true) } returns listOf(clip)

    val rewatchedPlaybackState = PlaybackStateEntity(
      mediaTitle = clip.location,
      lastPosition = 20,
      timeRemaining = 80,
      playbackSpeed = 1.0,
      sid = -1,
      subDelay = 0,
      subSpeed = 1.0,
      aid = -1,
      audioDelay = 0,
      hasBeenWatched = false,
    )

    val folders = repository.getFlatFolders(
      playbackStates = listOf(rewatchedPlaybackState),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(1, folders.size)
    assertEquals(1, folders.first().unwatchedVideoCount)
  }

  @Test
  fun flatFolders_finishedVideoResetToZeroPosWithHasBeenWatchedTrue_countsAsWatched() = runTest {
    val clip = media(
      identity = "file:/storage/A/clip.mp4",
      location = "/storage/A/clip.mp4",
      parent = "/storage/A",
    ).copy(duration = 100_000L)
    coEvery { dao.getAvailableMedia(true) } returns listOf(clip)

    val finishedPlaybackState = PlaybackStateEntity(
      mediaTitle = clip.location,
      lastPosition = 0,
      timeRemaining = 0,
      playbackSpeed = 1.0,
      sid = -1,
      subDelay = 0,
      subSpeed = 1.0,
      aid = -1,
      audioDelay = 0,
      hasBeenWatched = true,
    )

    val folders = repository.getFlatFolders(
      playbackStates = listOf(finishedPlaybackState),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(1, folders.size)
    assertEquals(0, folders.first().unwatchedVideoCount)
  }

  @Test
  fun flatFolders_inProgressVideoBelowThreshold_countsAsUnwatched() = runTest {
    val clip = media(
      identity = "file:/storage/A/clip.mp4",
      location = "/storage/A/clip.mp4",
      parent = "/storage/A",
    ).copy(duration = 100_000L)
    coEvery { dao.getAvailableMedia(true) } returns listOf(clip)

    val inProgressState = PlaybackStateEntity(
      mediaTitle = clip.location,
      lastPosition = 94,
      timeRemaining = 6,
      playbackSpeed = 1.0,
      sid = -1,
      subDelay = 0,
      subSpeed = 1.0,
      aid = -1,
      audioDelay = 0,
      hasBeenWatched = false,
    )

    val folders = repository.getFlatFolders(
      playbackStates = listOf(inProgressState),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(1, folders.size)
    assertEquals(1, folders.first().unwatchedVideoCount)
  }

  @Test
  fun flatFolders_inProgressVideoAtThreshold_countsAsWatched() = runTest {
    val clip = media(
      identity = "file:/storage/A/clip.mp4",
      location = "/storage/A/clip.mp4",
      parent = "/storage/A",
    ).copy(duration = 100_000L)
    coEvery { dao.getAvailableMedia(true) } returns listOf(clip)

    val inProgressState = PlaybackStateEntity(
      mediaTitle = clip.location,
      lastPosition = 95,
      timeRemaining = 5,
      playbackSpeed = 1.0,
      sid = -1,
      subDelay = 0,
      subSpeed = 1.0,
      aid = -1,
      audioDelay = 0,
      hasBeenWatched = false,
    )

    val folders = repository.getFlatFolders(
      playbackStates = listOf(inProgressState),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(1, folders.size)
    assertEquals(0, folders.first().unwatchedVideoCount)
  }

  @Test
  fun noMediaPolicyIsAppliedWhenReadingPersistentIndex() = runTest {
    coEvery { dao.getAvailableMedia(false) } returns emptyList()

    repository.getFlatFolders(
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = false,
    )

    coVerify(exactly = 1) { dao.getAvailableMedia(false) }
  }

  @Test
  fun enrichFolderMetadata_updatesDaoWithIndexedStatus_whenExtractionSucceeds() = runTest {
    mockkStatic(Uri::class)
    val mockUri = mockk<Uri>(relaxed = true)
    every { Uri.fromFile(any()) } returns mockUri

    val pendingItem = media(
      identity = "file:/storage/A/pending.mp4",
      location = "/storage/A/pending.mp4",
      parent = "/storage/A",
    ).copy(metadataState = "PENDING")

    coEvery { dao.getAvailableMedia(true) } returns listOf(pendingItem)
    coEvery { metadataCacheRepository.getOrExtractMetadata(any(), any(), any()) } returns MediaInfoOps.VideoMetadata(
      sizeBytes = 100,
      durationMs = 12000,
      width = 1920,
      height = 1080,
      rotation = 0,
      fps = 30f,
      hasEmbeddedSubtitles = false,
    )

    repository.enrichFolderMetadata("/storage/A")

    coVerify(exactly = 1) {
      dao.updateMediaMetadata(
        identity = "file:/storage/A/pending.mp4",
        duration = 12000,
        width = 1920,
        height = 1080,
        rotation = 0,
        metadataState = "INDEXED",
      )
    }
  }

  @Test
  fun enrichFolderMetadata_updatesDaoWithFailedStatus_whenExtractionFails() = runTest {
    mockkStatic(Uri::class)
    val mockUri = mockk<Uri>(relaxed = true)
    every { Uri.fromFile(any()) } returns mockUri

    val corruptItem = media(
      identity = "file:/storage/A/corrupt.mp4",
      location = "/storage/A/corrupt.mp4",
      parent = "/storage/A",
    ).copy(metadataState = "PENDING")

    coEvery { dao.getAvailableMedia(true) } returns listOf(corruptItem)
    coEvery { metadataCacheRepository.getOrExtractMetadata(any(), any(), any()) } returns null

    repository.enrichFolderMetadata("/storage/A")

    coVerify(exactly = 1) {
      dao.updateMediaMetadata(
        identity = "file:/storage/A/corrupt.mp4",
        duration = 0,
        width = 0,
        height = 0,
        rotation = 0,
        metadataState = "FAILED",
      )
    }
  }

  @Test
  fun getFoldersInDirectory_flattensSingleChildIntermediateFolders() = runTest {
    val opClip1 = media(
      identity = "file:/storage/emulated/0/Downloads/Anime/OnePiece/S01/ep1.mp4",
      location = "/storage/emulated/0/Downloads/Anime/OnePiece/S01/ep1.mp4",
      parent = "/storage/emulated/0/Downloads/Anime/OnePiece/S01",
    )
    val opClip2 = media(
      identity = "file:/storage/emulated/0/Downloads/Anime/OnePiece/S02/ep1.mp4",
      location = "/storage/emulated/0/Downloads/Anime/OnePiece/S02/ep1.mp4",
      parent = "/storage/emulated/0/Downloads/Anime/OnePiece/S02",
    )
    val narutoClip1 = media(
      identity = "file:/storage/emulated/0/Downloads/Anime/Naruto/S01/ep1.mp4",
      location = "/storage/emulated/0/Downloads/Anime/Naruto/S01/ep1.mp4",
      parent = "/storage/emulated/0/Downloads/Anime/Naruto/S01",
    )
    val narutoClip2 = media(
      identity = "file:/storage/emulated/0/Downloads/Anime/Naruto/S02/ep1.mp4",
      location = "/storage/emulated/0/Downloads/Anime/Naruto/S02/ep1.mp4",
      parent = "/storage/emulated/0/Downloads/Anime/Naruto/S02",
    )

    coEvery { dao.getAvailableMedia(true) } returns listOf(opClip1, opClip2, narutoClip1, narutoClip2)

    val rootFolders = repository.getFoldersInDirectory(
      parentPath = "/storage/emulated/0",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    // Downloads has only 1 child branch with media (Anime), so Downloads is flattened and Anime is brought forward to root
    assertEquals(1, rootFolders.size)
    assertEquals("Anime", rootFolders[0].name)
    assertEquals("/storage/emulated/0/Downloads/Anime", rootFolders[0].path)
    assertEquals(4, rootFolders[0].videoCount)

    // Inside Anime, it branches into OnePiece and Naruto (2 branches), so both are preserved
    val animeFolders = repository.getFoldersInDirectory(
      parentPath = "/storage/emulated/0/Downloads/Anime",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )
    assertEquals(2, animeFolders.size)
    assertEquals("Naruto", animeFolders[0].name)
    assertEquals("OnePiece", animeFolders[1].name)
  }

  @Test
  fun getFoldersInDirectory_doesNotFlattenFolderWithDirectMedia() = runTest {
    val downloadClip = media(
      identity = "file:/storage/emulated/0/Downloads/movie.mp4",
      location = "/storage/emulated/0/Downloads/movie.mp4",
      parent = "/storage/emulated/0/Downloads",
    )
    val animeClip = media(
      identity = "file:/storage/emulated/0/Downloads/Anime/OnePiece/ep1.mp4",
      location = "/storage/emulated/0/Downloads/Anime/OnePiece/ep1.mp4",
      parent = "/storage/emulated/0/Downloads/Anime/OnePiece",
    )

    coEvery { dao.getAvailableMedia(true) } returns listOf(downloadClip, animeClip)

    val rootFolders = repository.getFoldersInDirectory(
      parentPath = "/storage/emulated/0",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    // Downloads contains direct media (movie.mp4), so it must NOT be flattened
    assertEquals(1, rootFolders.size)
    assertEquals("Downloads", rootFolders[0].name)
    assertEquals("/storage/emulated/0/Downloads", rootFolders[0].path)
    assertEquals(2, rootFolders[0].videoCount)
  }

  @Test
  fun getFoldersInDirectory_intermediateFlattening_respectsShowAudioFiles() = runTest {
    val clip = media(
      identity = "file:/storage/emulated/0/Downloads/Video/clip.mp4",
      location = "/storage/emulated/0/Downloads/Video/clip.mp4",
      parent = "/storage/emulated/0/Downloads/Video",
      isAudio = false,
    )
    val song = media(
      identity = "file:/storage/emulated/0/Downloads/Music/song.mp3",
      location = "/storage/emulated/0/Downloads/Music/song.mp3",
      parent = "/storage/emulated/0/Downloads/Music",
      isAudio = true,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(clip, song)

    every { browserPreferences.showAudioFiles.get() } returns false
    val foldersAudioFalse = repository.getFoldersInDirectory(
      parentPath = "/storage/emulated/0",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )
    assertEquals(setOf("Music", "Video"), foldersAudioFalse.map { it.name }.toSet())

    every { browserPreferences.showAudioFiles.get() } returns true
    val foldersAudioTrue = repository.getFoldersInDirectory(
      parentPath = "/storage/emulated/0",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )
    assertEquals(listOf("Downloads"), foldersAudioTrue.map { it.name })
  }

  @Test
  fun getFoldersInDirectory_intermediateFlattening_folderWithOnlyDirectAudioFlattenedWhenAudioDisabled() = runTest {
    val directAudio = media(
      identity = "file:/storage/emulated/0/Downloads/song.mp3",
      location = "/storage/emulated/0/Downloads/song.mp3",
      parent = "/storage/emulated/0/Downloads",
      isAudio = true,
    )
    val videoInSubfolder = media(
      identity = "file:/storage/emulated/0/Downloads/Video/clip.mp4",
      location = "/storage/emulated/0/Downloads/Video/clip.mp4",
      parent = "/storage/emulated/0/Downloads/Video",
      isAudio = false,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(directAudio, videoInSubfolder)

    every { browserPreferences.showAudioFiles.get() } returns false
    val foldersAudioFalse = repository.getFoldersInDirectory(
      parentPath = "/storage/emulated/0",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )
    assertEquals(listOf("Video"), foldersAudioFalse.map { it.name })

    every { browserPreferences.showAudioFiles.get() } returns true
    val foldersAudioTrue = repository.getFoldersInDirectory(
      parentPath = "/storage/emulated/0",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )
    assertEquals(listOf("Downloads"), foldersAudioTrue.map { it.name })
  }

  @Test
  fun flatFolders_whenShowAudioFilesFalse_excludesAudioFromNewAndUnwatchedCounts() = runTest {
    every { browserPreferences.showAudioFiles.get() } returns false

    val audioOnly = media(
      identity = "file:/storage/Music/song.mp3",
      location = "/storage/Music/song.mp3",
      parent = "/storage/Music",
      isAudio = true,
    )
    val mixedVideo = media(
      identity = "file:/storage/Mixed/clip.mp4",
      location = "/storage/Mixed/clip.mp4",
      parent = "/storage/Mixed",
      isAudio = false,
    )
    val mixedAudio = media(
      identity = "file:/storage/Mixed/track.mp3",
      location = "/storage/Mixed/track.mp3",
      parent = "/storage/Mixed",
      isAudio = true,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(audioOnly, mixedVideo, mixedAudio)

    val folders = repository.getFlatFolders(
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    val musicFolder = folders.first { it.path == "/storage/Music" }
    assertEquals(1, musicFolder.audioCount)
    assertEquals(0, musicFolder.videoCount)
    assertEquals(0, musicFolder.newCount)
    assertEquals(0, musicFolder.unwatchedVideoCount)

    val mixedFolder = folders.first { it.path == "/storage/Mixed" }
    assertEquals(1, mixedFolder.audioCount)
    assertEquals(1, mixedFolder.videoCount)
    assertEquals(1, mixedFolder.newCount)
    assertEquals(1, mixedFolder.unwatchedVideoCount)
  }

  @Test
  fun flatFolders_whenShowAudioFilesTrue_includesAudioInNewAndUnwatchedCounts() = runTest {
    every { browserPreferences.showAudioFiles.get() } returns true

    val audioOnly = media(
      identity = "file:/storage/Music/song.mp3",
      location = "/storage/Music/song.mp3",
      parent = "/storage/Music",
      isAudio = true,
    )
    val mixedVideo = media(
      identity = "file:/storage/Mixed/clip.mp4",
      location = "/storage/Mixed/clip.mp4",
      parent = "/storage/Mixed",
      isAudio = false,
    )
    val mixedAudio = media(
      identity = "file:/storage/Mixed/track.mp3",
      location = "/storage/Mixed/track.mp3",
      parent = "/storage/Mixed",
      isAudio = true,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(audioOnly, mixedVideo, mixedAudio)

    val folders = repository.getFlatFolders(
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    val musicFolder = folders.first { it.path == "/storage/Music" }
    assertEquals(1, musicFolder.audioCount)
    assertEquals(0, musicFolder.videoCount)
    assertEquals(1, musicFolder.newCount)
    assertEquals(1, musicFolder.unwatchedVideoCount)

    val mixedFolder = folders.first { it.path == "/storage/Mixed" }
    assertEquals(1, mixedFolder.audioCount)
    assertEquals(1, mixedFolder.videoCount)
    assertEquals(2, mixedFolder.newCount)
    assertEquals(2, mixedFolder.unwatchedVideoCount)
  }

  @Test
  fun foldersInDirectory_whenShowAudioFilesFalse_excludesAudioFromNewAndUnwatchedCounts() = runTest {
    every { browserPreferences.showAudioFiles.get() } returns false

    val audioItem = media(
      identity = "file:/storage/Music/song.mp3",
      location = "/storage/Music/song.mp3",
      parent = "/storage/Music",
      isAudio = true,
    )
    val mixedVideo = media(
      identity = "file:/storage/Mixed/clip.mp4",
      location = "/storage/Mixed/clip.mp4",
      parent = "/storage/Mixed",
      isAudio = false,
    )
    val mixedAudio = media(
      identity = "file:/storage/Mixed/track.mp3",
      location = "/storage/Mixed/track.mp3",
      parent = "/storage/Mixed",
      isAudio = true,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(audioItem, mixedVideo, mixedAudio)

    val folders = repository.getFoldersInDirectory(
      parentPath = "/storage",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    val musicFolder = folders.first { it.path == "/storage/Music" }
    assertEquals(1, musicFolder.audioCount)
    assertEquals(0, musicFolder.videoCount)
    assertEquals(0, musicFolder.newCount)
    assertEquals(0, musicFolder.unwatchedVideoCount)

    val mixedFolder = folders.first { it.path == "/storage/Mixed" }
    assertEquals(1, mixedFolder.audioCount)
    assertEquals(1, mixedFolder.videoCount)
    assertEquals(1, mixedFolder.newCount)
    assertEquals(1, mixedFolder.unwatchedVideoCount)
  }

  @Test
  fun foldersInDirectory_whenShowAudioFilesTrue_includesAudioInNewAndUnwatchedCounts() = runTest {
    every { browserPreferences.showAudioFiles.get() } returns true

    val audioItem = media(
      identity = "file:/storage/Music/song.mp3",
      location = "/storage/Music/song.mp3",
      parent = "/storage/Music",
      isAudio = true,
    )
    val mixedVideo = media(
      identity = "file:/storage/Mixed/clip.mp4",
      location = "/storage/Mixed/clip.mp4",
      parent = "/storage/Mixed",
      isAudio = false,
    )
    val mixedAudio = media(
      identity = "file:/storage/Mixed/track.mp3",
      location = "/storage/Mixed/track.mp3",
      parent = "/storage/Mixed",
      isAudio = true,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(audioItem, mixedVideo, mixedAudio)

    val folders = repository.getFoldersInDirectory(
      parentPath = "/storage",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    val musicFolder = folders.first { it.path == "/storage/Music" }
    assertEquals(1, musicFolder.audioCount)
    assertEquals(0, musicFolder.videoCount)
    assertEquals(1, musicFolder.newCount)
    assertEquals(1, musicFolder.unwatchedVideoCount)

    val mixedFolder = folders.first { it.path == "/storage/Mixed" }
    assertEquals(1, mixedFolder.audioCount)
    assertEquals(1, mixedFolder.videoCount)
    assertEquals(2, mixedFolder.newCount)
    assertEquals(2, mixedFolder.unwatchedVideoCount)
  }

  @Test
  fun recursiveFolder_whenShowAudioFilesFalse_excludesAudioFromNewAndUnwatchedCounts() = runTest {
    every { browserPreferences.showAudioFiles.get() } returns false

    val directVideo = media(
      identity = "file:/storage/Music/clip.mp4",
      location = "/storage/Music/clip.mp4",
      parent = "/storage/Music",
      isAudio = false,
    )
    val nestedAudio = media(
      identity = "file:/storage/Music/Sub/song.mp3",
      location = "/storage/Music/Sub/song.mp3",
      parent = "/storage/Music/Sub",
      isAudio = true,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(directVideo, nestedAudio)

    val musicFolder = repository.getRecursiveFolder(
      path = "/storage/Music",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertNotNull(musicFolder)
    assertEquals(1, musicFolder!!.audioCount)
    assertEquals(1, musicFolder.videoCount)
    assertEquals(1, musicFolder.newCount)
    assertEquals(1, musicFolder.unwatchedVideoCount)
  }

  @Test
  fun recursiveFolder_whenShowAudioFilesTrue_includesAudioInNewAndUnwatchedCounts() = runTest {
    every { browserPreferences.showAudioFiles.get() } returns true

    val directVideo = media(
      identity = "file:/storage/Music/clip.mp4",
      location = "/storage/Music/clip.mp4",
      parent = "/storage/Music",
      isAudio = false,
    )
    val nestedAudio = media(
      identity = "file:/storage/Music/Sub/song.mp3",
      location = "/storage/Music/Sub/song.mp3",
      parent = "/storage/Music/Sub",
      isAudio = true,
    )
    coEvery { dao.getAvailableMedia(true) } returns listOf(directVideo, nestedAudio)

    val musicFolder = repository.getRecursiveFolder(
      path = "/storage/Music",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertNotNull(musicFolder)
    assertEquals(1, musicFolder!!.audioCount)
    assertEquals(1, musicFolder.videoCount)
    assertEquals(100L, musicFolder.videoSize)
    assertEquals(100L, musicFolder.audioSize)
    assertEquals(200L, musicFolder.totalSize)
    assertEquals(100L, musicFolder.activeSize(showAudioFiles = false))
    assertEquals(200L, musicFolder.activeSize(showAudioFiles = true))
    assertEquals(1, musicFolder.activeCount(showAudioFiles = false))
    assertEquals(2, musicFolder.activeCount(showAudioFiles = true))
    assertEquals(2, musicFolder.newCount)
    assertEquals(2, musicFolder.unwatchedVideoCount)
  }

  @Test
  fun flatFolders_accumulatesVideoAndAudioStatsSeparately() = runTest {
    val video = media(
      identity = "file:/storage/Media/clip.mp4",
      location = "/storage/Media/clip.mp4",
      parent = "/storage/Media",
      isAudio = false,
    ).copy(size = 500L, duration = 30_000L)

    val audio = media(
      identity = "file:/storage/Media/song.mp3",
      location = "/storage/Media/song.mp3",
      parent = "/storage/Media",
      isAudio = true,
    ).copy(size = 200L, duration = 15_000L)

    coEvery { dao.getAvailableMedia(true) } returns listOf(video, audio)

    val folders = repository.getFlatFolders(
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(1, folders.size)
    val folder = folders.first()
    assertEquals(1, folder.videoCount)
    assertEquals(1, folder.audioCount)
    assertEquals(500L, folder.videoSize)
    assertEquals(200L, folder.audioSize)
    assertEquals(700L, folder.totalSize)
    assertEquals(30_000L, folder.videoDuration)
    assertEquals(15_000L, folder.audioDuration)
    assertEquals(45_000L, folder.totalDuration)
  }

  @Test
  fun foldersInDirectory_accumulatesVideoAndAudioStatsSeparately() = runTest {
    val video = media(
      identity = "file:/storage/Media/clip.mp4",
      location = "/storage/Media/clip.mp4",
      parent = "/storage/Media",
      isAudio = false,
    ).copy(size = 1000L, duration = 60_000L)

    val audio = media(
      identity = "file:/storage/Media/song.mp3",
      location = "/storage/Media/song.mp3",
      parent = "/storage/Media",
      isAudio = true,
    ).copy(size = 400L, duration = 20_000L)

    coEvery { dao.getAvailableMedia(true) } returns listOf(video, audio)

    val folders = repository.getFoldersInDirectory(
      parentPath = "/storage",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(1, folders.size)
    val folder = folders.first()
    assertEquals(1, folder.videoCount)
    assertEquals(1, folder.audioCount)
    assertEquals(1000L, folder.videoSize)
    assertEquals(400L, folder.audioSize)
    assertEquals(1400L, folder.totalSize)
    assertEquals(60_000L, folder.videoDuration)
    assertEquals(20_000L, folder.audioDuration)
    assertEquals(80_000L, folder.totalDuration)
  }

  @Test
  fun foldersInDirectory_withNestedSubfolders_accumulatesVideoAndAudioStatsRecursively() = runTest {
    val video = media(
      identity = "file:/storage/Media/clip.mp4",
      location = "/storage/Media/clip.mp4",
      parent = "/storage/Media",
      isAudio = false,
    ).copy(size = 1000L, duration = 60_000L)

    val nestedAudio = media(
      identity = "file:/storage/Media/Sub/song.mp3",
      location = "/storage/Media/Sub/song.mp3",
      parent = "/storage/Media/Sub",
      isAudio = true,
    ).copy(size = 400L, duration = 20_000L)

    coEvery { dao.getAvailableMedia(true) } returns listOf(video, nestedAudio)

    val folders = repository.getFoldersInDirectory(
      parentPath = "/storage",
      playbackStates = emptyList(),
      thresholdDays = 7,
      watchedThreshold = 95,
      includeNoMedia = true,
    )

    assertEquals(1, folders.size)
    val folder = folders.first()
    assertEquals(1, folder.videoCount)
    assertEquals(1, folder.audioCount)
    assertEquals(1000L, folder.videoSize)
    assertEquals(400L, folder.audioSize)
    assertEquals(1400L, folder.totalSize)
    assertEquals(60_000L, folder.videoDuration)
    assertEquals(20_000L, folder.audioDuration)
    assertEquals(80_000L, folder.totalDuration)
    assertEquals(1000L, folder.activeSize(showAudioFiles = false))
    assertEquals(1400L, folder.activeSize(showAudioFiles = true))
    assertEquals(1, folder.activeCount(showAudioFiles = false))
    assertEquals(2, folder.activeCount(showAudioFiles = true))
  }

  @Test
  fun folderStats_toMediaFolder_respectsRecursiveFlagForDirectAndAggregatedCounts() {
    val stats = HybridMediaIndexRepository.FolderStats(
      path = "/storage/Mixed",
      name = "Mixed",
      directVideoCount = 1,
      directAudioCount = 1,
      directVideoSize = 1000L,
      directAudioSize = 200L,
      directVideoDuration = 60_000L,
      directAudioDuration = 10_000L,
      directNewCount = 1,
      directUnwatchedCount = 1,
      videoCount = 5,
      audioCount = 3,
      videoSize = 5000L,
      audioSize = 1000L,
      videoDuration = 300_000L,
      audioDuration = 50_000L,
      totalSize = 6000L,
      totalDuration = 350_000L,
      lastModified = 12345L,
      hasSubfolders = true,
      newCount = 4,
      unwatchedCount = 3,
    )

    val nonRecursive = stats.toMediaFolder(recursive = false)
    assertEquals(1, nonRecursive.videoCount)
    assertEquals(1, nonRecursive.audioCount)
    assertEquals(1000L, nonRecursive.videoSize)
    assertEquals(200L, nonRecursive.audioSize)
    assertEquals(1200L, nonRecursive.totalSize)
    assertEquals(60_000L, nonRecursive.videoDuration)
    assertEquals(10_000L, nonRecursive.audioDuration)
    assertEquals(70_000L, nonRecursive.totalDuration)
    assertEquals(1, nonRecursive.newCount)
    assertEquals(1, nonRecursive.unwatchedVideoCount)
    assertEquals(false, nonRecursive.isRecursive)

    val recursive = stats.toMediaFolder(recursive = true)
    assertEquals(5, recursive.videoCount)
    assertEquals(3, recursive.audioCount)
    assertEquals(5000L, recursive.videoSize)
    assertEquals(1000L, recursive.audioSize)
    assertEquals(6000L, recursive.totalSize)
    assertEquals(300_000L, recursive.videoDuration)
    assertEquals(50_000L, recursive.audioDuration)
    assertEquals(350_000L, recursive.totalDuration)
    assertEquals(4, recursive.newCount)
    assertEquals(3, recursive.unwatchedVideoCount)
    assertEquals(true, recursive.isRecursive)
  }

  @Test
  fun getAllMediaFiltersAudioBlacklistHiddenAndDeduplicates() = runTest {
    mockkStatic(Uri::class)
    every { Uri.fromFile(any()) } returns mockk(relaxed = true)

    val vidA = media("file:/storage/a/b.mp4", "/storage/a/b.mp4", "/storage/a", isAudio = false, displayName = "b.mp4")
    val vidADup = media("ms:1", "/storage/a/b.mp4", "/storage/a", isAudio = false, displayName = "b.mp4")
    val vidB = media("file:/storage/b/a.mp4", "/storage/b/a.mp4", "/storage/b", isAudio = false, displayName = "a.mp4")
    val song = media("file:/storage/music/song.mp3", "/storage/music/song.mp3", "/storage/music", isAudio = true, displayName = "song.mp3")
    val excluded = media("file:/storage/blocked/x.mp4", "/storage/blocked/x.mp4", "/storage/blocked", isAudio = false, displayName = "x.mp4")
    val hidden = media("file:/storage/.secret/h.mp4", "/storage/.secret/h.mp4", "/storage/.secret", isAudio = false, displayName = "h.mp4")

    every { foldersPreferences.blacklistedFolders.get() } returns setOf("/storage/blocked")
    every { browserPreferences.showHiddenFiles.get() } returns false
    coEvery { dao.getAvailableMedia(true) } returns listOf(vidA, vidADup, vidB, song, excluded, hidden)

    val videoOnly = repository.getAllMedia(includeAudio = false, includeNoMedia = true)
    assertEquals(listOf("a.mp4", "b.mp4"), videoOnly.map { it.displayName })

    val withAudio = repository.getAllMedia(includeAudio = true, includeNoMedia = true)
    assertEquals(listOf("a.mp4", "b.mp4", "song.mp3"), withAudio.map { it.displayName })
  }

  @Test
  fun getVideosInFoldersQueriesSingleTableAndFiltersBuckets() = runTest {
    mockkStatic(Uri::class)
    every { Uri.fromFile(any()) } returns mockk(relaxed = true)

    val f1Vid = media("file:/storage/f1/clip1.mp4", "/storage/f1/clip1.mp4", "/storage/f1", isAudio = false, displayName = "clip1.mp4")
    val f2Audio = media("file:/storage/f2/track.mp3", "/storage/f2/track.mp3", "/storage/f2", isAudio = true, displayName = "track.mp3")
    val f3Other = media("file:/storage/f3/other.mp4", "/storage/f3/other.mp4", "/storage/f3", isAudio = false, displayName = "other.mp4")

    coEvery { dao.getAvailableMedia(true) } returns listOf(f1Vid, f2Audio, f3Other)

    val result = repository.getVideosInFolders(
      parentIdentities = setOf("/storage/f1", "/storage/f2"),
      includeAudio = true,
      includeNoMedia = true,
    )
    assertEquals(listOf("clip1.mp4", "track.mp3"), result.map { it.displayName })
    coVerify(exactly = 1) { dao.getAvailableMedia(true) }
  }

  private fun media(
    identity: String,
    location: String,
    parent: String,
    isAudio: Boolean = false,
    displayName: String = if (isAudio) "song.mp3" else "clip.mp4",
  ) = HybridMediaEntity(
    identity = identity,
    sourceType = "DIRECT_FILE",
    sourceRoot = "direct:/storage",
    location = location,
    parentIdentity = parent,
    parentDisplayName = parent.substringAfterLast('/'),
    displayName = displayName,
    mimeType = if (isAudio) "audio/mp3" else "video/mp4",
    size = 100,
    dateModified = System.currentTimeMillis() / 1000,
    isAudio = isAudio,
    isNoMedia = true,
    lastSeenGeneration = 1,
  )
}

