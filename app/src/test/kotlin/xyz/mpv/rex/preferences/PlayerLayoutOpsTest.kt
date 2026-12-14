package xyz.mpv.rex.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLayoutOpsTest {
  private fun group(vararg buttons: PlayerButton) = LayoutNode.Group(buttons = buttons.toList())

  private fun layout(vararg regions: Pair<LayoutRegion, List<LayoutNode>>) =
    PlayerLayout(regions = regions.toMap().mapValues { RegionLayout(it.value) })

  @Test
  fun `migrateFromCsv dedupes within portrait too`() {
    val layout =
      PlayerLayoutOps.migrateFromCsv(
        topLeft = "BACK_ARROW,VIDEO_TITLE",
        topRight = "AUDIO_TRACK,SUBTITLES",
        bottomLeft = "LOCK_CONTROLS",
        bottomRight = "PICTURE_IN_PICTURE",
        portraitBottom = "AUDIO_TRACK,LOCK_CONTROLS,AUDIO_TRACK",
      )

    val topLeft = layout[LayoutRegion.TOP_LEFT]
    assertEquals(1, topLeft.nodes.size)
    assertTrue(topLeft.nodes.single() is LayoutNode.Group)
    assertEquals(listOf(PlayerButton.BACK_ARROW, PlayerButton.VIDEO_TITLE), topLeft.allButtons())
    assertEquals(listOf(PlayerButton.LOCK_CONTROLS), layout[LayoutRegion.BOTTOM_LEFT].allButtons())
    // The portrait row is a separate tree, deduped on its own (no cross-orientation removal).
    assertEquals(
      listOf(PlayerButton.AUDIO_TRACK, PlayerButton.LOCK_CONTROLS),
      layout[LayoutRegion.PORTRAIT_BOTTOM].allButtons(),
    )
  }

  @Test
  fun `migrateFromCsv dedupes across landscape regions`() {
    val layout =
      PlayerLayoutOps.migrateFromCsv(
        topLeft = "",
        topRight = "AUDIO_TRACK,SUBTITLES",
        bottomLeft = "AUDIO_TRACK,LOCK_CONTROLS",
        bottomRight = "SUBTITLES",
        portraitBottom = "",
      )

    assertEquals(listOf(PlayerButton.AUDIO_TRACK, PlayerButton.SUBTITLES), layout[LayoutRegion.TOP_RIGHT].allButtons())
    assertEquals(listOf(PlayerButton.LOCK_CONTROLS), layout[LayoutRegion.BOTTOM_LEFT].allButtons())
    assertTrue(layout[LayoutRegion.BOTTOM_RIGHT].isEmpty)
    // An empty CSV still seeds the two-capsule default dock rather than an empty portrait row.
    assertEquals(
      listOf(
        PlayerButton.SHUFFLE,
        PlayerButton.REPEAT_MODE,
        PlayerButton.PLAYBACK_SPEED,
        PlayerButton.BOOKMARKS_CHAPTERS,
        PlayerButton.BACKGROUND_PLAYBACK,
        PlayerButton.AUDIO_TRACK,
        PlayerButton.SUBTITLES,
      ),
      layout[LayoutRegion.PORTRAIT_BOTTOM].allButtons(),
    )
  }

  @Test
  fun `migrateFromCsv seeds portrait top-left with the shared chrome`() {
    val layout =
      PlayerLayoutOps.migrateFromCsv(
        topLeft = "BACK_ARROW,VIDEO_TITLE",
        topRight = "",
        bottomLeft = "",
        bottomRight = "",
        portraitBottom = "",
      )

    // A fresh install must show the back arrow and title in portrait too.
    assertEquals(
      listOf(PlayerButton.BACK_ARROW, PlayerButton.VIDEO_TITLE),
      layout[LayoutRegion.PORTRAIT_TOP_LEFT].allButtons(),
    )
  }

  @Test
  fun `migrateFromCsv only mirrors chrome into portrait top-left`() {
    val layout =
      PlayerLayoutOps.migrateFromCsv(
        topLeft = "BACK_ARROW,VIDEO_TITLE,SUBTITLES",
        topRight = "",
        bottomLeft = "",
        bottomRight = "",
        portraitBottom = "",
      )

    assertEquals(
      listOf(PlayerButton.BACK_ARROW, PlayerButton.VIDEO_TITLE),
      layout[LayoutRegion.PORTRAIT_TOP_LEFT].allButtons(),
    )
  }

  @Test
  fun `migrateFromCsv ignores unknown names and NONE`() {
    val layout = PlayerLayoutOps.migrateFromCsv("NOT_A_BUTTON,NONE,SHUFFLE", "", "", "", "")
    assertEquals(listOf(PlayerButton.SHUFFLE), layout[LayoutRegion.TOP_LEFT].allButtons())
  }

  @Test
  fun `migrateFromCsv seeds the portrait centre, top-right and dock`() {
    // A fresh install draws these rows without ever saving a layout, so migration must contain them
    // or the editor would open on empty regions.
    val layout = PlayerLayoutOps.migrateFromCsv("", "", "", "", "")

    assertEquals(
      listOf(
        PlayerButton.LOCK_CONTROLS,
        PlayerButton.SCREEN_ROTATION,
        PlayerButton.MEDIA_PREVIOUS,
        PlayerButton.MEDIA_PLAY_PAUSE,
        PlayerButton.MEDIA_NEXT,
        PlayerButton.PICTURE_IN_PICTURE,
        PlayerButton.ASPECT_RATIO,
      ),
      layout[LayoutRegion.PORTRAIT_CENTER].allButtons(),
    )
    assertEquals(
      listOf(PlayerButton.VIDEO_QUALITY, PlayerButton.DECODER, PlayerButton.MORE_OPTIONS),
      layout[LayoutRegion.PORTRAIT_TOP_RIGHT].allButtons(),
    )
  }

  @Test
  fun `default portrait centre groups play pause with its neighbours`() {
    val nodes = PlayerLayoutOps.defaultPortraitCenterRegion().nodes
    val transport =
      nodes.filterIsInstance<LayoutNode.Group>().single { PlayerButton.MEDIA_PLAY_PAUSE in it.buttons }
    assertEquals(
      listOf(PlayerButton.MEDIA_PREVIOUS, PlayerButton.MEDIA_PLAY_PAUSE, PlayerButton.MEDIA_NEXT),
      transport.buttons,
    )
    // Nothing in the centre row is standalone: every button shares a capsule.
    assertTrue(nodes.none { it is LayoutNode.Button })
  }

  @Test
  fun `default portrait dock is two capsules`() {
    val nodes = PlayerLayoutOps.defaultPortraitBottomRegion().nodes
    assertEquals(2, nodes.size)
    assertTrue(nodes.all { it is LayoutNode.Group })
  }

  @Test
  fun `normalize drops empty groups and cross-region duplicates`() {
    val raw =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.AUDIO_TRACK), group()),
        LayoutRegion.BOTTOM_RIGHT to listOf(LayoutNode.Button(button = PlayerButton.AUDIO_TRACK), LayoutNode.Button(button = PlayerButton.SHUFFLE)),
      )

    val normalized = PlayerLayoutOps.normalize(raw)
    assertEquals(listOf(PlayerButton.AUDIO_TRACK), normalized[LayoutRegion.TOP_RIGHT].allButtons())
    // Top-right is visited before bottom-right, so the duplicate there is dropped.
    assertEquals(listOf(PlayerButton.SHUFFLE), normalized[LayoutRegion.BOTTOM_RIGHT].allButtons())
  }

  @Test
  fun `unusedButtons excludes everything placed in the same orientation`() {
    val l =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(LayoutNode.Button(button = PlayerButton.AUDIO_TRACK)),
        LayoutRegion.BOTTOM_LEFT to listOf(group(PlayerButton.SHUFFLE)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(group(PlayerButton.LOCK_CONTROLS)),
      )

    val landscapeUnused = PlayerLayoutOps.unusedButtons(l, LayoutRegion.BOTTOM_RIGHT)
    assertFalse(landscapeUnused.contains(PlayerButton.AUDIO_TRACK))
    assertFalse(landscapeUnused.contains(PlayerButton.SHUFFLE))
    // Portrait placement does not block the landscape picker.
    assertTrue(landscapeUnused.contains(PlayerButton.LOCK_CONTROLS))
    // Constants are never offered.
    assertFalse(landscapeUnused.contains(PlayerButton.BACK_ARROW))
    assertFalse(landscapeUnused.contains(PlayerButton.VIDEO_TITLE))

    val portraitUnused = PlayerLayoutOps.unusedButtons(l, LayoutRegion.PORTRAIT_BOTTOM)
    assertFalse(portraitUnused.contains(PlayerButton.LOCK_CONTROLS))
    assertTrue(portraitUnused.contains(PlayerButton.AUDIO_TRACK))
  }

  @Test
  fun `moveButtonIntoGroup keeps relative order and removes the standalone node`() {
    val g = group(PlayerButton.SHUFFLE, PlayerButton.REPEAT_MODE)
    val l =
      PlayerLayout(
        regions =
          mapOf(
            LayoutRegion.TOP_RIGHT to
              RegionLayout(listOf(g, LayoutNode.Button(button = PlayerButton.AUDIO_TRACK))),
          ),
      )

    val moved = PlayerLayoutOps.moveButtonIntoGroup(l, LayoutRegion.TOP_RIGHT, PlayerButton.AUDIO_TRACK, g.id, 1)
    val nodes = moved[LayoutRegion.TOP_RIGHT].nodes
    assertEquals(1, nodes.size)
    val group = nodes.single() as LayoutNode.Group
    assertEquals(
      listOf(PlayerButton.SHUFFLE, PlayerButton.AUDIO_TRACK, PlayerButton.REPEAT_MODE),
      group.buttons,
    )
  }

  @Test
  fun `removeButton drops a now-empty group`() {
    val g = group(PlayerButton.SHUFFLE)
    val l = PlayerLayout(regions = mapOf(LayoutRegion.TOP_RIGHT to RegionLayout(listOf(g))))
    val removed = PlayerLayoutOps.removeButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE)
    assertTrue(removed[LayoutRegion.TOP_RIGHT].isEmpty)
  }

  @Test
  fun `ungroupButton places a standalone node after its group`() {
    val g = group(PlayerButton.SHUFFLE, PlayerButton.REPEAT_MODE)
    val l = PlayerLayout(regions = mapOf(LayoutRegion.TOP_RIGHT to RegionLayout(listOf(g))))
    val ungrouped = PlayerLayoutOps.ungroupButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE)
    val nodes = ungrouped[LayoutRegion.TOP_RIGHT].nodes
    assertEquals(2, nodes.size)
    assertEquals(PlayerButton.REPEAT_MODE, (nodes[0] as LayoutNode.Group).buttons.single())
    assertEquals(PlayerButton.SHUFFLE, (nodes[1] as LayoutNode.Button).button)
  }

  @Test
  fun `moveButton clamps at the ends instead of wrapping`() {
    val g = group(PlayerButton.SHUFFLE, PlayerButton.REPEAT_MODE)
    val l = PlayerLayout(regions = mapOf(LayoutRegion.TOP_RIGHT to RegionLayout(listOf(g))))
    val moved = PlayerLayoutOps.moveButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE, -1)
    val buttons = (moved[LayoutRegion.TOP_RIGHT].nodes.single() as LayoutNode.Group).buttons
    assertEquals(listOf(PlayerButton.SHUFFLE, PlayerButton.REPEAT_MODE), buttons)
  }

  @Test
  fun `moveButton reorders inside a group`() {
    val g = group(PlayerButton.SHUFFLE, PlayerButton.REPEAT_MODE)
    val l = PlayerLayout(regions = mapOf(LayoutRegion.TOP_RIGHT to RegionLayout(listOf(g))))
    val moved = PlayerLayoutOps.moveButton(l, LayoutRegion.TOP_RIGHT, PlayerButton.SHUFFLE, 1)
    val buttons = (moved[LayoutRegion.TOP_RIGHT].nodes.single() as LayoutNode.Group).buttons
    assertEquals(listOf(PlayerButton.REPEAT_MODE, PlayerButton.SHUFFLE), buttons)
  }

  @Test
  fun `moveButtonToRegion appends as standalone and dedupes`() {
    val l =
      layout(
        LayoutRegion.TOP_RIGHT to listOf(group(PlayerButton.AUDIO_TRACK, PlayerButton.SUBTITLES)),
        LayoutRegion.PORTRAIT_BOTTOM to listOf(group(PlayerButton.LOCK_CONTROLS)),
      )

    val moved =
      PlayerLayoutOps.moveButtonToRegion(l, LayoutRegion.TOP_RIGHT, LayoutRegion.PORTRAIT_BOTTOM, PlayerButton.SUBTITLES)
    assertEquals(listOf(PlayerButton.AUDIO_TRACK), moved[LayoutRegion.TOP_RIGHT].allButtons())
    assertEquals(
      listOf(PlayerButton.LOCK_CONTROLS, PlayerButton.SUBTITLES),
      moved[LayoutRegion.PORTRAIT_BOTTOM].allButtons(),
    )
  }

  @Test
  fun `layout survives a JSON round trip`() {
    val l = PlayerLayoutOps.migrateFromCsv("", "AUDIO_TRACK,SUBTITLES", "SHUFFLE", "", "LOCK_CONTROLS")
    val round = PlayerLayoutJson.decode(PlayerLayoutJson.encode(l))
    assertEquals(l, round)
  }

  @Test
  fun `corrupt layout JSON falls back to the CSV migration`() {
    // `null` makes AppearancePreferences.playerLayout() re-migrate instead of showing no controls.
    assertNull(PlayerLayoutJson.decode("{not json"))
  }
}
