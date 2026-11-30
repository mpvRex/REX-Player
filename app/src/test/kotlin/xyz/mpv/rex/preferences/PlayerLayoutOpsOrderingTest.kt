package xyz.mpv.rex.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Complements [PlayerLayoutOpsTest] with the ordering / normalization edge cases editing the tree
 * from the in-player panel can actually hit.
 */
class PlayerLayoutOpsOrderingTest {
  private fun group(vararg buttons: PlayerButton) = LayoutNode.Group(buttons = buttons.toList())

  private fun layout(vararg regions: Pair<LayoutRegion, List<LayoutNode>>) =
    PlayerLayout(regions = regions.toMap().mapValues { RegionLayout(it.value) })

  @Test
  fun `normalize keeps explicit region order`() {
    val raw =
      layout(
        LayoutRegion.BOTTOM_RIGHT to listOf(LayoutNode.Button(button = PlayerButton.SHUFFLE)),
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.AUDIO_TRACK)),
      )
    val normalized = PlayerLayoutOps.normalize(raw)
    // Regions are emitted in canonical order regardless of map insertion order.
    assertEquals(
      listOf(LayoutRegion.TOP_RIGHT, LayoutRegion.BOTTOM_RIGHT),
      normalized.regions.keys.toList(),
    )
  }

  @Test
  fun `normalize drops NONE placeholders`() {
    val raw = layout(LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.NONE, PlayerButton.SHUFFLE)))
    val normalized = PlayerLayoutOps.normalize(raw)
    assertEquals(listOf(PlayerButton.SHUFFLE), normalized[LayoutRegion.TOP_RIGHT].allButtons())
  }

  @Test
  fun `addGroup keeps the empty group so it can be filled`() {
    val (withGroup, id) = PlayerLayoutOps.addGroup(PlayerLayout.Empty, LayoutRegion.BOTTOM_LEFT)
    val group = withGroup[LayoutRegion.BOTTOM_LEFT].nodes.single()
    assertTrue(group is LayoutNode.Group)
    assertEquals(id, group.id)

    // ...and adding a button to it works.
    val filled = PlayerLayoutOps.addToGroup(withGroup, LayoutRegion.BOTTOM_LEFT, id, PlayerButton.SHUFFLE)
    assertEquals(listOf(PlayerButton.SHUFFLE), filled[LayoutRegion.BOTTOM_LEFT].allButtons())
  }

  @Test
  fun `self move keeps the button when it lives in a later-deduped region`() {
    // Regression: moving a button within BOTTOM_LEFT used to re-run normalize, which visits
    // BOTTOM_LEFT after the landscape regions that also hold the button and dropped it.
    val g = group(PlayerButton.SHUFFLE)
    val base =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE, PlayerButton.AUDIO_TRACK)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(g),
      )
    val moved = PlayerLayoutOps.moveButton(base, LayoutRegion.PORTRAIT_BOTTOM, PlayerButton.SHUFFLE, 1)
    assertEquals(listOf(PlayerButton.SHUFFLE), moved[LayoutRegion.PORTRAIT_BOTTOM].allButtons())
    // The landscape copy is untouched.
    assertEquals(
      listOf(PlayerButton.SHUFFLE, PlayerButton.AUDIO_TRACK),
      moved[LayoutRegion.TOP_RIGHT].allButtons(),
    )
  }

  @Test
  fun `moveButtonIntoGroup works for a button that also exists in another orientation`() {
    val target = group(PlayerButton.REPEAT_MODE, PlayerButton.AUDIO_TRACK)
    val base =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(target, LayoutNode.Button(button = PlayerButton.SHUFFLE)),
      )
    val moved =
      PlayerLayoutOps.moveButtonIntoGroup(base, LayoutRegion.PORTRAIT_BOTTOM, PlayerButton.SHUFFLE, target.id)
    // The standalone node is consumed and the button merges into its target group.
    assertEquals(
      listOf(PlayerButton.REPEAT_MODE, PlayerButton.AUDIO_TRACK, PlayerButton.SHUFFLE),
      moved[LayoutRegion.PORTRAIT_BOTTOM].allButtons(),
    )
    assertEquals(1, moved[LayoutRegion.PORTRAIT_BOTTOM].nodes.size)
  }

  @Test
  fun `moveButtonToRegion appends when the target does not already own the button`() {
    val base =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.AUDIO_TRACK, PlayerButton.SHUFFLE)),
        LayoutRegion.BOTTOM_LEFT to listOf(group(PlayerButton.SUBTITLES)),
      )
    val moved =
      PlayerLayoutOps.moveButtonToRegion(base, LayoutRegion.TOP_RIGHT, LayoutRegion.BOTTOM_LEFT, PlayerButton.AUDIO_TRACK)
    assertEquals(listOf(PlayerButton.SHUFFLE), moved[LayoutRegion.TOP_RIGHT].allButtons())
    assertEquals(
      listOf(PlayerButton.SUBTITLES, PlayerButton.AUDIO_TRACK),
      moved[LayoutRegion.BOTTOM_LEFT].allButtons(),
    )
  }

  @Test
  fun `addBareButton appears alongside the existing group`() {
    val start = layout(LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE)))
    val updated = PlayerLayoutOps.addBareButton(start, LayoutRegion.TOP_RIGHT, PlayerButton.AUDIO_TRACK)
    assertEquals(
      listOf(PlayerButton.SHUFFLE, PlayerButton.AUDIO_TRACK),
      updated[LayoutRegion.TOP_RIGHT].allButtons(),
    )
    // ...and a group holding the same button is not duplicated.
    val dup = PlayerLayoutOps.addBareButton(start, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE)
    assertEquals(listOf(PlayerButton.SHUFFLE), dup[LayoutRegion.TOP_RIGHT].allButtons())
  }

  @Test
  fun `moveNode reorders within a region and clamps`() {
    val a = LayoutNode.Button(button = PlayerButton.SHUFFLE)
    val b = LayoutNode.Button(button = PlayerButton.AUDIO_TRACK)
    val start = PlayerLayout(regions = mapOf(LayoutRegion.TOP_RIGHT to RegionLayout(listOf(a, b))))

    val moved = PlayerLayoutOps.moveNode(start, LayoutRegion.TOP_RIGHT, b.id, 0)
    assertEquals(
      listOf(PlayerButton.AUDIO_TRACK, PlayerButton.SHUFFLE),
      moved[LayoutRegion.TOP_RIGHT].allButtons(),
    )

    val clamped = PlayerLayoutOps.moveNode(start, LayoutRegion.TOP_RIGHT, a.id, 99)
    assertEquals(
      listOf(PlayerButton.AUDIO_TRACK, PlayerButton.SHUFFLE),
      clamped[LayoutRegion.TOP_RIGHT].allButtons(),
    )
  }

  @Test
  fun `regionCsv round-trips through migrateFromCsv`() {
    val original = PlayerLayoutOps.migrateFromCsv("BACK_ARROW,VIDEO_TITLE", "SHUFFLE,AUDIO_TRACK", "", "", "LOCK_CONTROLS")
    val csv = PlayerLayoutOps.regionCsv(original, LayoutRegion.TOP_RIGHT)
    assertEquals("SHUFFLE,AUDIO_TRACK", csv)

    val again = PlayerLayoutOps.migrateFromCsv("", csv, "", "", "")
    assertEquals(original[LayoutRegion.TOP_RIGHT].allButtons(), again[LayoutRegion.TOP_RIGHT].allButtons())
  }

  @Test
  fun `buttons survive encode decode with groups intact`() {
    val source =
      PlayerLayout(
        regions =
          mapOf(
            LayoutRegion.BOTTOM_LEFT to
              RegionLayout(
                listOf(
                  group(PlayerButton.SHUFFLE, PlayerButton.REPEAT_MODE),
                  LayoutNode.Button(button = PlayerButton.LOCK_CONTROLS),
                ),
              ),
          ),
      )
    val decoded = PlayerLayoutJson.decode(PlayerLayoutJson.encode(source))
    assertEquals(source, decoded)
  }
}
