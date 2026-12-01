package xyz.mpv.rex.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the ops the full-screen editor uses: in-place replacement and the settled save path. */
class PlayerLayoutOpsEditorTest {
  private fun group(vararg buttons: PlayerButton) = LayoutNode.Group(buttons = buttons.toList())

  private fun layout(vararg regions: Pair<LayoutRegion, List<LayoutNode>>) =
    PlayerLayout(regions = regions.toMap().mapValues { RegionLayout(it.value) })

  @Test
  fun `replaceButton swaps inside a group keeping order and id`() {
    val g = group(PlayerButton.SHUFFLE, PlayerButton.AUDIO_TRACK)
    val l = layout(LayoutRegion.TOP_RIGHT to listOf(g))
    val out = PlayerLayoutOps.replaceButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.AUDIO_TRACK, PlayerButton.SUBTITLES)
    val node = out[LayoutRegion.TOP_RIGHT].nodes.single() as LayoutNode.Group
    assertEquals(listOf(PlayerButton.SHUFFLE, PlayerButton.SUBTITLES), node.buttons)
    assertEquals(g.id, node.id)
  }

  @Test
  fun `replaceButton keeps a standalone node standalone`() {
    val l = layout(LayoutRegion.PORTRAIT_BOTTOM to listOf(LayoutNode.Button(button = PlayerButton.SHUFFLE)))
    val out =
      PlayerLayoutOps.replaceButton(l, LayoutRegion.PORTRAIT_BOTTOM, PlayerButton.SHUFFLE, PlayerButton.REPEAT_MODE)
    val node = out[LayoutRegion.PORTRAIT_BOTTOM].nodes.single()
    assertTrue(node is LayoutNode.Button)
    assertEquals(PlayerButton.REPEAT_MODE, (node as LayoutNode.Button).button)
  }

  @Test
  fun `replaceButton evicts a duplicate elsewhere in the same orientation`() {
    val l =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE)),
        LayoutRegion.BOTTOM_LEFT to listOf(group(PlayerButton.SUBTITLES)),
      )
    val out = PlayerLayoutOps.replaceButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE, PlayerButton.SUBTITLES)
    assertEquals(listOf(PlayerButton.SUBTITLES), out[LayoutRegion.TOP_RIGHT].allButtons())
    assertEquals(emptyList<PlayerButton>(), out[LayoutRegion.BOTTOM_LEFT].allButtons())
  }

  @Test
  fun `replaceButton leaves the portrait tree alone`() {
    // Regression: deduping the other orientation deleted the portrait copy of the new button.
    val l =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE, PlayerButton.MIRROR)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(group(PlayerButton.SHUFFLE, PlayerButton.SUBTITLES)),
      )
    val out = PlayerLayoutOps.replaceButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE, PlayerButton.SUBTITLES)
    assertEquals(listOf(PlayerButton.SUBTITLES, PlayerButton.MIRROR), out[LayoutRegion.TOP_RIGHT].allButtons())
    assertEquals(listOf(PlayerButton.SHUFFLE, PlayerButton.SUBTITLES), out[LayoutRegion.PORTRAIT_BOTTOM].allButtons())
  }

  @Test
  fun `replaceButton is a no-op for the same or an absent button`() {
    val l = layout(LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE)))
    assertEquals(l, PlayerLayoutOps.replaceButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE, PlayerButton.SHUFFLE))
    assertEquals(
      l,
      PlayerLayoutOps.replaceButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.AUDIO_TRACK, PlayerButton.SUBTITLES),
    )
  }

  @Test
  fun `settle keeps a freshly created empty group`() {
    val l = layout(LayoutRegion.BOTTOM_LEFT to listOf(LayoutNode.Group()))
    assertEquals(1, PlayerLayoutOps.settle(l, LayoutRegion.BOTTOM_LEFT)[LayoutRegion.BOTTOM_LEFT].nodes.size)
    assertEquals(1, PlayerLayoutOps.settleAll(l)[LayoutRegion.BOTTOM_LEFT].nodes.size)
  }

  @Test
  fun `settleAll dedupes each orientation independently`() {
    // SHUFFLE and SUBTITLES legitimately exist in both trees; only true duplicates within one tree go.
    val l =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE), LayoutNode.Button(button = PlayerButton.SHUFFLE)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(group(PlayerButton.SHUFFLE, PlayerButton.SUBTITLES)),
      )
    val out = PlayerLayoutOps.settleAll(l)
    assertEquals(listOf(PlayerButton.SHUFFLE), out[LayoutRegion.TOP_RIGHT].allButtons())
    assertEquals(listOf(PlayerButton.SHUFFLE, PlayerButton.SUBTITLES), out[LayoutRegion.PORTRAIT_BOTTOM].allButtons())
  }

  @Test
  fun `settleAll does not empty a group that had buttons`() {
    val l =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SHUFFLE)),
        LayoutRegion.BOTTOM_LEFT to listOf(group(PlayerButton.SHUFFLE, PlayerButton.MIRROR)),
      )
    val out = PlayerLayoutOps.settleAll(l)
    assertEquals(listOf(PlayerButton.SHUFFLE), out[LayoutRegion.TOP_RIGHT].allButtons())
    assertEquals(listOf(PlayerButton.MIRROR), out[LayoutRegion.BOTTOM_LEFT].allButtons())
  }
}
