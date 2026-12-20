package xyz.mpv.rex.database.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistDuplicateCheckTest {

  @Test
  fun `partition returns no duplicates when all candidates are new`() {
    val existing = setOf("/videos/ep1.mp4", "/videos/ep2.mp4")
    val check = PlaylistDuplicateCheck.partition(
      existingPaths = existing,
      candidates = listOf("/videos/ep3.mp4" to "Episode 3"),
    )

    assertFalse(check.hasDuplicates)
    assertFalse(check.allDuplicates)
    assertEquals(listOf("/videos/ep3.mp4" to "Episode 3"), check.newItems)
    assertTrue(check.duplicateItems.isEmpty())
  }

  @Test
  fun `partition flags allDuplicates when every candidate already exists`() {
    val existing = setOf("/videos/ep1.mp4", "/videos/ep2.mp4")
    val check = PlaylistDuplicateCheck.partition(
      existingPaths = existing,
      candidates = listOf(
        "/videos/ep1.mp4" to "Episode 1",
        "/videos/ep2.mp4" to "Episode 2",
      ),
    )

    assertTrue(check.hasDuplicates)
    assertTrue(check.allDuplicates)
    assertTrue(check.newItems.isEmpty())
    assertEquals(listOf("Episode 1", "Episode 2"), check.duplicateItems.map { it.second })
  }

  @Test
  fun `partition splits mixed selection and deduplicates repeated candidates in same batch`() {
    val existing = setOf("/videos/ep1.mp4", "/videos/ep2.mp4")
    val check = PlaylistDuplicateCheck.partition(
      existingPaths = existing,
      candidates = listOf(
        "/videos/ep2.mp4" to "Episode 2",
        "/videos/ep3.mp4" to "Episode 3",
        "/videos/ep3.mp4" to "Episode 3",
      ),
    )

    assertTrue(check.hasDuplicates)
    assertFalse(check.allDuplicates)
    assertEquals(listOf("Episode 3"), check.newItems.map { it.second })
    assertEquals(listOf("Episode 2", "Episode 3"), check.duplicateItems.map { it.second })
  }
}
