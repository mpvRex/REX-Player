package xyz.mpv.rex.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

  @Test
  fun `addButtonToRegion appends standalone outside existing group`() {
    val g = group(PlayerButton.SHUFFLE, PlayerButton.MIRROR)
    val l = layout(LayoutRegion.TOP_RIGHT to listOf(g))
    val (out, nodeId) = PlayerLayoutOps.addButtonToRegion(l, LayoutRegion.TOP_RIGHT, PlayerButton.SUBTITLES)
    val nodes = out[LayoutRegion.TOP_RIGHT].nodes
    assertEquals(2, nodes.size)
    assertEquals(listOf(PlayerButton.SHUFFLE, PlayerButton.MIRROR), (nodes[0] as LayoutNode.Group).buttons)
    val added = nodes[1] as LayoutNode.Button
    assertEquals(PlayerButton.SUBTITLES, added.button)
    assertEquals(nodeId, added.id)
  }

  @Test
  fun `dropEmptyGroups removes only empty capsules in the target region`() {
    // Adding a button to a region that only held an empty capsule used to leave the capsule behind,
    // and the player's `nodes.isEmpty` fallback then hid everything the user added.
    val (withGroup, _) = PlayerLayoutOps.addEmptyGroup(layout(), LayoutRegion.PORTRAIT_TOP_RIGHT)
    val (withButton, _) = PlayerLayoutOps.addButtonToRegion(withGroup, LayoutRegion.PORTRAIT_TOP_RIGHT, PlayerButton.SUBTITLES)
    val (otherGroup, _) = PlayerLayoutOps.addEmptyGroup(withButton, LayoutRegion.PORTRAIT_BOTTOM)

    val out = PlayerLayoutOps.dropEmptyGroups(otherGroup, LayoutRegion.PORTRAIT_TOP_RIGHT)

    assertEquals(listOf(PlayerButton.SUBTITLES), out[LayoutRegion.PORTRAIT_TOP_RIGHT].allButtons())
    assertEquals(1, out[LayoutRegion.PORTRAIT_TOP_RIGHT].nodes.size)
    // Other regions keep their empty capsule so the editor can still fill it.
    assertTrue(out[LayoutRegion.PORTRAIT_BOTTOM].nodes.single() is LayoutNode.Group)
  }

  @Test
  fun `addEmptyGroup appends empty capsule without wrapping existing buttons`() {
    val base = layout(LayoutRegion.TOP_RIGHT to listOf(LayoutNode.Button(button = PlayerButton.SHUFFLE)))
    val (withFirst, firstId) = PlayerLayoutOps.addEmptyGroup(base, LayoutRegion.TOP_RIGHT)
    val (withSecond, secondId) = PlayerLayoutOps.addEmptyGroup(withFirst, LayoutRegion.TOP_RIGHT)
    val nodes = withSecond[LayoutRegion.TOP_RIGHT].nodes
    assertEquals(3, nodes.size)
    assertTrue(nodes[0] is LayoutNode.Button)
    assertEquals(firstId, (nodes[1] as LayoutNode.Group).id)
    assertTrue((nodes[1] as LayoutNode.Group).buttons.isEmpty())
    assertEquals(secondId, (nodes[2] as LayoutNode.Group).id)
  }

  @Test
  fun `moveButtonInEditor crosses group boundaries both ways`() {
    val g = group(PlayerButton.SHUFFLE, PlayerButton.MIRROR, PlayerButton.AUDIO_TRACK, PlayerButton.SUBTITLES)
    val l = layout(LayoutRegion.TOP_RIGHT to listOf(g))

    // [a b c d] -> move c right twice -> [a b d] c
    val (step1, id1) = PlayerLayoutOps.moveButtonInEditor(l, LayoutRegion.TOP_RIGHT, PlayerButton.AUDIO_TRACK, 1)
    assertEquals(g.id, id1)
    assertEquals(
      listOf(PlayerButton.SHUFFLE, PlayerButton.MIRROR, PlayerButton.SUBTITLES, PlayerButton.AUDIO_TRACK),
      (step1[LayoutRegion.TOP_RIGHT].nodes.single() as LayoutNode.Group).buttons,
    )
    val (step2, id2) = PlayerLayoutOps.moveButtonInEditor(step1, LayoutRegion.TOP_RIGHT, PlayerButton.AUDIO_TRACK, 1)
    val nodes2 = step2[LayoutRegion.TOP_RIGHT].nodes
    assertEquals(2, nodes2.size)
    assertEquals(listOf(PlayerButton.SHUFFLE, PlayerButton.MIRROR, PlayerButton.SUBTITLES), (nodes2[0] as LayoutNode.Group).buttons)
    assertEquals(PlayerButton.AUDIO_TRACK, (nodes2[1] as LayoutNode.Button).button)
    assertEquals(nodes2[1].id, id2)

    // Move standalone back left into group -> [a b d c]
    val (step3, id3) = PlayerLayoutOps.moveButtonInEditor(step2, LayoutRegion.TOP_RIGHT, PlayerButton.AUDIO_TRACK, -1)
    assertEquals(g.id, id3)
    assertEquals(
      listOf(PlayerButton.SHUFFLE, PlayerButton.MIRROR, PlayerButton.SUBTITLES, PlayerButton.AUDIO_TRACK),
      (step3[LayoutRegion.TOP_RIGHT].nodes.single() as LayoutNode.Group).buttons,
    )
  }

  @Test
  fun `moveButtonInEditor enters an empty group and pops out preserving it`() {
    val l =
      layout(
        LayoutRegion.CENTER to listOf(LayoutNode.Button(button = PlayerButton.SHUFFLE), LayoutNode.Group()),
      )
    val (entered, groupId) = PlayerLayoutOps.moveButtonInEditor(l, LayoutRegion.CENTER, PlayerButton.SHUFFLE, 1)
    val g = entered[LayoutRegion.CENTER].nodes.single() as LayoutNode.Group
    assertEquals(groupId, g.id)
    assertEquals(listOf(PlayerButton.SHUFFLE), g.buttons)

    val (exited, standaloneId) = PlayerLayoutOps.moveButtonInEditor(entered, LayoutRegion.CENTER, PlayerButton.SHUFFLE, 1)
    val nodes = exited[LayoutRegion.CENTER].nodes
    assertEquals(2, nodes.size)
    assertTrue((nodes[0] as LayoutNode.Group).buttons.isEmpty())
    assertEquals(standaloneId, nodes[1].id)
  }

  @Test
  fun `dissolveGroup keeps buttons as standalone nodes in place`() {
    val g = group(PlayerButton.MEDIA_PREVIOUS, PlayerButton.MEDIA_PLAY_PAUSE, PlayerButton.MEDIA_NEXT)
    val l =
      layout(
        LayoutRegion.CENTER to
          listOf(
            LayoutNode.Button(button = PlayerButton.SHUFFLE),
            g,
            LayoutNode.Button(button = PlayerButton.REPEAT_MODE),
          ),
      )
    val (out, newNodeId) =
      PlayerLayoutOps.dissolveGroup(l, LayoutRegion.CENTER, g.id, PlayerButton.MEDIA_PLAY_PAUSE)
    val nodes = out[LayoutRegion.CENTER].nodes
    assertEquals(5, nodes.size)
    assertTrue(nodes.all { it is LayoutNode.Button })
    assertEquals(
      listOf(
        PlayerButton.SHUFFLE,
        PlayerButton.MEDIA_PREVIOUS,
        PlayerButton.MEDIA_PLAY_PAUSE,
        PlayerButton.MEDIA_NEXT,
        PlayerButton.REPEAT_MODE,
      ),
      out[LayoutRegion.CENTER].allButtons(),
    )
    assertEquals(nodes[2].id, newNodeId)
  }

  @Test
  fun `unusedButtonsForEditor exposes removed media transport buttons`() {
    val seeded = PlayerLayout(regions = mapOf(LayoutRegion.CENTER to PlayerLayoutOps.defaultCenterRegion()))
    assertTrue(PlayerButton.MEDIA_PLAY_PAUSE !in PlayerLayoutOps.unusedButtonsForEditor(seeded, isPortrait = false))
    val removed =
      PlayerLayoutOps.removeButtonInOrientation(seeded, LayoutRegion.CENTER, PlayerButton.MEDIA_PLAY_PAUSE)
    assertTrue(PlayerButton.MEDIA_PLAY_PAUSE in PlayerLayoutOps.unusedButtonsForEditor(removed, isPortrait = false))
  }

  // ---------------- per-orientation isolation ----------------

  @Test
  fun `saving a landscape centre transport row leaves the portrait centre untouched`() {
    val base =
      layout(
        LayoutRegion.CENTER to listOf(group(PlayerButton.MEDIA_PREVIOUS, PlayerButton.MEDIA_PLAY_PAUSE, PlayerButton.MEDIA_NEXT)),
        LayoutRegion.PORTRAIT_CENTER to
          listOf(group(PlayerButton.MEDIA_PREVIOUS, PlayerButton.MEDIA_PLAY_PAUSE, PlayerButton.MEDIA_NEXT)),
      )

    // Re-saving after the user rearranged the landscape centre must not touch portrait's centre.
    val saved = PlayerLayoutOps.settleAll(base)

    assertEquals(
      listOf(PlayerButton.MEDIA_PREVIOUS, PlayerButton.MEDIA_PLAY_PAUSE, PlayerButton.MEDIA_NEXT),
      saved[LayoutRegion.CENTER].allButtons(),
    )
    assertEquals(
      listOf(PlayerButton.MEDIA_PREVIOUS, PlayerButton.MEDIA_PLAY_PAUSE, PlayerButton.MEDIA_NEXT),
      saved[LayoutRegion.PORTRAIT_CENTER].allButtons(),
    )
  }

  @Test
  fun `removing a button from one orientation keeps it in the other`() {
    val base =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.SUBTITLES)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(group(PlayerButton.SUBTITLES)),
      )

    val landscapeOnly =
      PlayerLayoutOps.removeButtonInOrientation(base, LayoutRegion.TOP_RIGHT, PlayerButton.SUBTITLES)

    assertTrue(landscapeOnly[LayoutRegion.TOP_RIGHT].isEmpty)
    assertEquals(listOf(PlayerButton.SUBTITLES), landscapeOnly[LayoutRegion.PORTRAIT_BOTTOM].allButtons())
  }

  @Test
  fun `settleAll never strips a button reused by the other orientation`() {
    val base =
      layout(
        LayoutRegion.BOTTOM_LEFT to listOf(group(PlayerButton.SHUFFLE)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(group(PlayerButton.SHUFFLE, PlayerButton.LOCK_CONTROLS)),
      )

    val out = PlayerLayoutOps.settleAll(base)

    assertEquals(listOf(PlayerButton.SHUFFLE), out[LayoutRegion.BOTTOM_LEFT].allButtons())
    assertEquals(
      listOf(PlayerButton.SHUFFLE, PlayerButton.LOCK_CONTROLS),
      out[LayoutRegion.PORTRAIT_BOTTOM].allButtons(),
    )
  }

  @Test
  fun `unused buttons reflect only the edited orientation`() {
    val base = layout(LayoutRegion.CENTER to PlayerLayoutOps.defaultCenterRegion().nodes)

    // The landscape tree owns play/pause, so it is unavailable there...
    assertTrue(PlayerButton.MEDIA_PLAY_PAUSE !in PlayerLayoutOps.unusedButtonsForEditor(base, isPortrait = false))
    // ...but the portrait tree is empty, so the same button is still offered in portrait.
    assertTrue(PlayerButton.MEDIA_PLAY_PAUSE in PlayerLayoutOps.unusedButtonsForEditor(base, isPortrait = true))
  }

  @Test
  fun `landscape and portrait map onto separate regions`() {
    // Every landscape region has a portrait counterpart, and never the same key.
    for (region in LayoutRegion.landscape) {
      val mirror = region.inOrientation(isPortrait = true)
      assertNotNull("$region has no portrait twin", mirror)
      assertTrue("$region maps to itself", mirror != region)
    }
    // Portrait's top-left/right/centre are distinct from landscape's, so edits cannot leak.
    assertEquals(LayoutRegion.PORTRAIT_TOP_LEFT, LayoutRegion.TOP_LEFT.inOrientation(isPortrait = true))
    assertEquals(LayoutRegion.PORTRAIT_CENTER, LayoutRegion.CENTER.inOrientation(isPortrait = true))
    assertEquals(LayoutRegion.TOP_LEFT, LayoutRegion.PORTRAIT_TOP_LEFT.inOrientation(isPortrait = false))
    // Portrait has one bottom row instead of two corners.
    assertEquals(
      listOf(
        LayoutRegion.PORTRAIT_CENTER,
        LayoutRegion.PORTRAIT_TOP_LEFT,
        LayoutRegion.PORTRAIT_TOP_RIGHT,
        LayoutRegion.PORTRAIT_BOTTOM,
      ),
      LayoutRegion.portrait,
    )
    assertTrue(LayoutRegion.portrait.none { it in LayoutRegion.landscape })
  }
}
