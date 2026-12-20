package xyz.mpv.rex.utils.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import xyz.mpv.rex.database.entities.PlaybackStateEntity

class PlaybackStateIndexTest {
  private fun state(title: String, watched: Boolean = false) =
    PlaybackStateEntity(
      mediaTitle = title,
      lastPosition = 0,
      playbackSpeed = 1.0,
      sid = 0,
      subDelay = 0,
      subSpeed = 1.0,
      aid = 0,
      audioDelay = 0,
      timeRemaining = 0,
      hasBeenWatched = watched,
    )

  @Test
  fun forVideoPathOrName_matchesPathFirstLikeTheOldLinearSearch() {
    val byPath = state("/storage/emulated/0/Movies/a.mkv", watched = true)
    val byName = state("a.mkv")
    val index = PlaybackStateIndex.of(listOf(byName, byPath))

    // Old code checked `mediaTitle == path` before `mediaTitle == displayName`.
    assertSame(byPath, index.forVideoPathOrName("/storage/emulated/0/Movies/a.mkv", "a.mkv"))
  }

  @Test
  fun forVideoPathOrName_fallsBackToDisplayName() {
    val byName = state("clip.mp4", watched = true)
    val index = PlaybackStateIndex.of(listOf(byName))

    assertSame(byName, index.forVideoPathOrName("/elsewhere/clip.mp4", "clip.mp4"))
  }

  @Test
  fun sameFileNameInDifferentFolders_doesNotShareHistory() {
    val watchedA = state("/storage/emulated/0/A/ep1.mkv", watched = true)
    val index = PlaybackStateIndex.of(listOf(watchedA))

    assertSame(watchedA, index.forVideoPathOrName("/storage/emulated/0/A/ep1.mkv", "ep1.mkv"))
    assertNull(index.forVideoPathOrName("/storage/emulated/0/B/ep1.mkv", "ep1.mkv"))
    assertNull(index.forName("ep1.mkv"))
  }

  @Test
  fun pathKeyedRowWinsOverLegacyNameRow() {
    val legacy = state("ep1.mkv")
    val byPath = state("/storage/emulated/0/A/ep1.mkv", watched = true)
    val index = PlaybackStateIndex.of(listOf(legacy, byPath))

    assertSame(byPath, index.forPath("/storage/emulated/0/A/ep1.mkv"))
    assertSame(legacy, index.forPath("/storage/emulated/0/B/ep1.mkv"))
  }

  @Test
  fun forName_doesNotShadowAnExactKeyFromAnotherRow() {
    val exact = state("show.mkv", watched = true)
    val otherPath = state("/a/b/show.mkv")
    val index = PlaybackStateIndex.of(listOf(otherPath, exact))

    assertSame(exact, index.forName("show.mkv"))
  }

  @Test
  fun unknownAndEmptyInputsReturnNull() {
    val index = PlaybackStateIndex.of(listOf(state("/x/y/z.mkv")))

    assertNull(index.forVideoPathOrName("/nope/missing.mkv", "missing.mkv"))
    assertNull(index.forVideoPathOrName("", ""))
    assertNull(index.forPath(null))
    assertNull(index.forName(""))
  }

  @Test
  fun emptyIndexReturnsNullForEverything() {
    val index = PlaybackStateIndex.of(emptyList())

    assertNull(index.forPath("/storage/emulated/0/a.mkv"))
    assertNull(index.forName("a.mkv"))
    assertNull(index.forKey("a.mkv"))
  }

  @Test
  fun forKey_isExactMatchOnly() {
    val s = state("/storage/emulated/0/a.mkv")
    val index = PlaybackStateIndex.of(listOf(s))

    assertSame(s, index.forKey("/storage/emulated/0/a.mkv"))
    assertNull(index.forKey("a.mkv"))
  }

  @Test
  fun duplicateTitles_lastRowWinsLikeTheOldFind() {
    val first = state("/dup.mkv", watched = false)
    val second = state("/dup.mkv", watched = true)
    val index = PlaybackStateIndex.of(listOf(first, second))

    // The old linear `find` returned the first match; rows are unique by primary key in practice,
    // so pin the behaviour we actually get (last write wins) to keep the test honest.
    assertEquals(second.hasBeenWatched, index.forPath("/dup.mkv")?.hasBeenWatched)
  }

  @Test
  fun forMedia_matchesBySizeAndDurationAcrossRenamesAndFolders() {
    val watched = state("c:104857600:1200", watched = true)
    val index = PlaybackStateIndex.of(listOf(watched))

    assertSame(watched, index.forMedia(size = 104857600L, durationMs = 1_200_000L, path = "/A/ep1.mkv", displayName = "ep1.mkv"))
    assertSame(watched, index.forMedia(size = 104857600L, durationMs = 1_200_000L, path = "/B/renamed.mkv", displayName = "renamed.mkv"))
  }

  @Test
  fun forMedia_sameFileNameDifferentSizeAndDurationDoesNotShareHistory() {
    val watchedA = state("c:1000000:600", watched = true)
    val index = PlaybackStateIndex.of(listOf(watchedA))

    assertSame(watchedA, index.forMedia(size = 1_000_000L, durationMs = 600_000L, path = "/A/ep1.mkv", displayName = "ep1.mkv"))
    assertNull(index.forMedia(size = 2_000_000L, durationMs = 600_000L, path = "/B/ep1.mkv", displayName = "ep1.mkv"))
    assertNull(index.forMedia(size = 1_000_000L, durationMs = 605_000L, path = "/C/ep1.mkv", displayName = "ep1.mkv"))
  }

  @Test
  fun forMedia_matchesDurationWithinToleranceAndPicksClosest() {
    val closer = state("c:500000:1200", watched = true)
    val further = state("c:500000:1202", watched = false)
    val index = PlaybackStateIndex.of(listOf(further, closer))

    assertSame(closer, index.forMedia(size = 500_000L, durationMs = 1_200_400L, path = "/A/x.mkv", displayName = "x.mkv"))
    assertSame(further, index.forMedia(size = 500_000L, durationMs = 1_201_800L, path = "/A/x.mkv", displayName = "x.mkv"))
  }

  @Test
  fun forMedia_contentKeyWinsOverLegacyFileNameRow() {
    val legacy = state("ep1.mkv", watched = false)
    val contentA = state("c:1111:100", watched = true)
    val index = PlaybackStateIndex.of(listOf(legacy, contentA))

    assertSame(contentA, index.forMedia(size = 1111L, durationMs = 100_000L, path = "/A/ep1.mkv", displayName = "ep1.mkv"))
    assertSame(legacy, index.forMedia(size = 2222L, durationMs = 200_000L, path = "/B/ep1.mkv", displayName = "ep1.mkv"))
  }

  @Test
  fun forMedia_unknownDurationMatchesOnlyUnambiguousSize() {
    val onlyOne = state("c:777:300", watched = true)
    assertSame(onlyOne, PlaybackStateIndex.of(listOf(onlyOne)).forMedia(size = 777L, durationMs = 0L, path = "/a.mkv", displayName = "a.mkv"))

    val first = state("c:888:300", watched = true)
    val second = state("c:888:600", watched = false)
    assertNull(PlaybackStateIndex.of(listOf(first, second)).forMedia(size = 888L, durationMs = 0L, path = "/a.mkv", displayName = "a.mkv"))
  }

  @Test
  fun playbackStateKeys_parseAndContentKeyValidation() {
    assertEquals("c:12345:61", PlaybackStateKeys.contentKey(12345L, 60_600L))
    assertNull(PlaybackStateKeys.contentKey(0L, 60_000L))
    assertNull(PlaybackStateKeys.contentKey(12345L, 0L))
    assertEquals(12345L to 61L, PlaybackStateKeys.parse("c:12345:61"))
    assertNull(PlaybackStateKeys.parse("video.mp4"))
    assertNull(PlaybackStateKeys.parse("c:abc:10"))
  }
}
