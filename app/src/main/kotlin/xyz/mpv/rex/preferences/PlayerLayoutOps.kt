package xyz.mpv.rex.preferences

/**
 * Pure transformations over [PlayerLayout]. Kept free of Compose/Android so it is unit-testable and
 * safe to call from the editor, the migration and the CSV back-migration.
 */
object PlayerLayoutOps {
  /** Order regions are de-duplicated in: landscape regions first, then portrait. */
  private val dedupeOrder = LayoutRegion.all

  /**
   * Buttons that belong to the top-left chrome both orientations share. They are always present
   * unless the user deletes them, and are the only ones copied into the legacy top-left CSV.
   */
  val sharedChromeButtons: Set<PlayerButton> = setOf(PlayerButton.BACK_ARROW, PlayerButton.VIDEO_TITLE)

  /**
   * The [sharedChromeButtons] placed in [region], in layout order. Used when folding the portrait
   * top row back into the shared legacy CSV and when seeding portrait from it.
   */
  fun chromeButtons(
    layout: PlayerLayout,
    region: LayoutRegion,
  ): List<PlayerButton> = layout[region].allButtons().filter { it in sharedChromeButtons }

  /** Default transport buttons shown in [LayoutRegion.CENTER] when unconfigured. */
  fun defaultCenterRegion(): RegionLayout =
    RegionLayout(
      listOf(
        LayoutNode.Group(
          buttons =
            listOf(
              PlayerButton.MEDIA_PREVIOUS,
              PlayerButton.MEDIA_PLAY_PAUSE,
              PlayerButton.MEDIA_NEXT,
            ),
        ),
      ),
    )

  /**
   * Default portrait rows for a fresh install: the transport row is flanked by the buttons that the
   * landscape layout puts in its bottom corners, and the bottom dock keeps the rest.
   */
  fun defaultPortraitCenterRegion(): RegionLayout =
    RegionLayout(
      listOf(
        LayoutNode.Group(buttons = listOf(PlayerButton.LOCK_CONTROLS, PlayerButton.SCREEN_ROTATION)),
        LayoutNode.Group(
          buttons = listOf(PlayerButton.MEDIA_PREVIOUS, PlayerButton.MEDIA_PLAY_PAUSE, PlayerButton.MEDIA_NEXT),
        ),
        LayoutNode.Group(buttons = listOf(PlayerButton.PICTURE_IN_PICTURE, PlayerButton.ASPECT_RATIO)),
      ),
    )

  /**
   * Default [LayoutRegion.PORTRAIT_TOP_RIGHT]. Video quality sits outside the capsule, next to the
   * decoder and More buttons that are the only way back into the More sheet.
   */
  fun defaultPortraitTopRightRegion(): RegionLayout =
    RegionLayout(
      listOf(
        LayoutNode.Button(button = PlayerButton.VIDEO_QUALITY),
        LayoutNode.Group(buttons = listOf(PlayerButton.DECODER, PlayerButton.MORE_OPTIONS)),
      ),
    )

  /**
   * The portrait rows a fresh install starts with, keyed by region. Used both by [migrateFromCsv]
   * (seeding a first run) and by the player as its fallback when a region is empty, so an install
   * that has never been edited and one that was reset look the same.
   */
  fun defaultPortraitRegions(): Map<LayoutRegion, RegionLayout> =
    mapOf(
      LayoutRegion.PORTRAIT_CENTER to defaultPortraitCenterRegion(),
      LayoutRegion.PORTRAIT_TOP_RIGHT to defaultPortraitTopRightRegion(),
      // The bottom dock is two capsules; the flat CSV default cannot express that split.
      LayoutRegion.PORTRAIT_BOTTOM to defaultPortraitBottomRegion(),
    )

  /** Default [LayoutRegion.PORTRAIT_BOTTOM]: playback options, then the track pickers. */
  fun defaultPortraitBottomRegion(): RegionLayout =
    RegionLayout(
      listOf(
        LayoutNode.Group(
          buttons =
            listOf(
              PlayerButton.SHUFFLE,
              PlayerButton.REPEAT_MODE,
              PlayerButton.PLAYBACK_SPEED,
              PlayerButton.BOOKMARKS_CHAPTERS,
            ),
        ),
        LayoutNode.Group(
          buttons =
            listOf(
              PlayerButton.BACKGROUND_PLAYBACK,
              PlayerButton.AUDIO_TRACK,
              PlayerButton.SUBTITLES,
            ),
        ),
      ),
    )

  /**
   * Removes [PlayerButton.NONE], drops empty groups, and ensures each button appears at most once
   * across all regions (first occurrence wins, regions visited in [dedupeOrder]). This is the same
   * invariant the old CSV `parseButtons(usedButtons)` enforced.
   */
  fun normalize(layout: PlayerLayout): PlayerLayout {
    val seen = mutableSetOf<PlayerButton>()
    val regions = LinkedHashMap<LayoutRegion, RegionLayout>()
    for (region in dedupeOrder) {
      val source = layout[region]
      val nodes =
        source.nodes.mapNotNull { node ->
          when (node) {
            is LayoutNode.Group -> {
              val buttons = node.buttons.filter { it != PlayerButton.NONE && seen.add(it) }
              if (buttons.isEmpty()) null else node.copy(buttons = buttons)
            }
            is LayoutNode.Button ->
              if (node.button == PlayerButton.NONE || !seen.add(node.button)) null else node
          }
        }
      if (nodes.isNotEmpty()) regions[region] = RegionLayout(nodes)
    }
    return layout.copy(regions = regions)
  }

  /** Buttons present in [region]. */
  fun buttonsIn(layout: PlayerLayout, region: LayoutRegion): List<PlayerButton> = layout[region].allButtons()

  /**
   * Buttons still available to add to [region]: every customizable button that is not already in the
   * landscape tree (when editing landscape) or the portrait tree (when editing portrait), and not in
   * [region] itself. Constant buttons (back, title) and `NONE` are never offered.
   */
  fun unusedButtons(layout: PlayerLayout, region: LayoutRegion): List<PlayerButton> =
    unusedButtonsIncludingUsedIn(layout, region, emptySet())

  /**
   * All buttons not currently placed in the active orientation, including [PlayerButton.BACK_ARROW]
   * and [PlayerButton.VIDEO_TITLE] if they were removed from [LayoutRegion.TOP_LEFT].
   */
  fun unusedButtonsForEditor(layout: PlayerLayout, isPortrait: Boolean): List<PlayerButton> {
    // Only the edited orientation's own tree counts; the other mode's buttons stay available.
    val used = LayoutRegion.of(isPortrait).flatMap { layout[it].allButtons() }.toSet()
    return (
      allPlayerButtons +
        listOf(
          PlayerButton.BACK_ARROW,
          PlayerButton.VIDEO_TITLE,
          PlayerButton.MEDIA_PREVIOUS,
          PlayerButton.MEDIA_PLAY_PAUSE,
          PlayerButton.MEDIA_NEXT,
        )
    ).filter { it !in used }
  }

  /**
   * Adds [button] to [region] inside the editor as a standalone [LayoutNode.Button] outside any
   * existing group, without touching the other orientation.
   */
  fun addButtonToRegion(
    layout: PlayerLayout,
    region: LayoutRegion,
    button: PlayerButton,
  ): Pair<PlayerLayout, String> {
    val rl = layout[region]
    val node = LayoutNode.Button(button = button)
    val updatedRegion = rl.copy(nodes = rl.nodes + node)
    return settle(layout.with(region, updatedRegion), region) to node.id
  }

  /**
   * Appends a new empty [LayoutNode.Group] to [region] without wrapping existing buttons or
   * dropping other empty groups.
   */
  fun addEmptyGroup(layout: PlayerLayout, region: LayoutRegion): Pair<PlayerLayout, String> {
    val group = LayoutNode.Group()
    val rl = layout[region]
    return layout.with(region, rl.copy(nodes = rl.nodes + group)) to group.id
  }

  /** Removes [button] from [region] without touching the other orientation's layout. */
  fun removeButtonInOrientation(
    layout: PlayerLayout,
    region: LayoutRegion,
    button: PlayerButton,
  ): PlayerLayout {
    val rl = layout[region]
    val nodes =
      rl.nodes.mapNotNull { node ->
        when (node) {
          is LayoutNode.Button -> if (node.button == button) null else node
          is LayoutNode.Group -> {
            val buttons = node.buttons.filter { it != button }
            if (node.buttons.contains(button) && buttons.isEmpty()) null else node.copy(buttons = buttons)
          }
        }
      }
    return settle(layout.with(region, rl.copy(nodes = nodes)), region)
  }

  /** Removes a node (such as an empty group) from [region] without touching the other orientation. */
  fun removeNodeInOrientation(
    layout: PlayerLayout,
    region: LayoutRegion,
    nodeId: String,
  ): PlayerLayout {
    val rl = layout[region]
    val nodes = rl.nodes.filterNot { it.id == nodeId }
    return layout.with(region, rl.copy(nodes = nodes))
  }

  /** Returns the owning [LayoutNode.Group.id] if [button] is inside a group in [region], else null. */
  fun findGroupIdForButton(
    layout: PlayerLayout,
    region: LayoutRegion,
    button: PlayerButton,
  ): String? =
    layout[region].nodes
      .firstOrNull { it is LayoutNode.Group && button in it.buttons }
      ?.id

  /**
   * Dissolves [groupId] in [region], replacing it in-place with standalone [LayoutNode.Button]s
   * for all its members (or deleting it if empty). Returns the updated layout and the new node id
   * for [keepSelectedButton] when present.
   */
  fun dissolveGroup(
    layout: PlayerLayout,
    region: LayoutRegion,
    groupId: String,
    keepSelectedButton: PlayerButton? = null,
  ): Pair<PlayerLayout, String?> {
    val rl = layout[region]
    if (rl.nodes.none { it is LayoutNode.Group && it.id == groupId }) return layout to null
    var newSelectedNodeId: String? = null
    val out = mutableListOf<LayoutNode>()
    for (node in rl.nodes) {
      if (node is LayoutNode.Group && node.id == groupId) {
        for (btn in node.buttons) {
          val standalone = LayoutNode.Button(button = btn)
          if (btn == keepSelectedButton) newSelectedNodeId = standalone.id
          out += standalone
        }
      } else {
        out += node
      }
    }
    return layout.with(region, rl.copy(nodes = out)) to newSelectedNodeId
  }

  /**
   * Like [unusedButtons], but treats [ignore] as not-yet-placed. Used by the editor to fill an existing
   * group with buttons that live in the same region.
   */
  fun unusedButtonsIncludingUsedIn(
    layout: PlayerLayout,
    region: LayoutRegion,
    ignore: Set<PlayerButton>,
  ): List<PlayerButton> {
    val used = LayoutRegion.of(region.isPortrait).flatMap { layout[it].allButtons() }.toSet()
    return allPlayerButtons.filter { button -> button !in used || button in ignore }
  }

  private fun updateRegion(layout: PlayerLayout, region: LayoutRegion, block: (RegionLayout) -> RegionLayout): PlayerLayout =
    normalize(layout.with(region, block(layout[region])))

  /**
   * Appends a new empty group at the end of [region].
   *
   * Stored without `normalize`: `normalize` drops empty groups (so an emptied region disappears),
   * but a freshly created group is exactly what the editor needs to then fill with buttons.
   */
  fun addGroup(layout: PlayerLayout, region: LayoutRegion): Pair<PlayerLayout, String> {
    val group = LayoutNode.Group()
    val kept = dropEmptyGroups(layout[region])
    return layout.with(region, kept.copy(nodes = kept.nodes + group)) to group.id
  }

  /** Appends a standalone [button] to [region] if it is still unused. */
  fun addBareButton(layout: PlayerLayout, region: LayoutRegion, button: PlayerButton): PlayerLayout =
    updateRegion(layout, region) { it.copy(nodes = it.nodes + LayoutNode.Button(button = button)) }

  /** Appends [button] to an existing group. */
  fun addToGroup(layout: PlayerLayout, region: LayoutRegion, groupId: String, button: PlayerButton): PlayerLayout =
    updateRegion(layout, region) { rl ->
      rl.copy(
        nodes =
          rl.nodes.map { node ->
            if (node is LayoutNode.Group && node.id == groupId) node.copy(buttons = node.buttons + button) else node
          },
      )
    }

  /** Removes any node / button with [id] (a group id removes the whole group). */
  fun removeNode(layout: PlayerLayout, region: LayoutRegion, id: String): PlayerLayout =
    updateRegion(layout, region) { rl ->
      rl.copy(
        nodes =
          rl.nodes.mapNotNull { node ->
            when (node) {
              is LayoutNode.Button -> if (node.id == id) null else node
              is LayoutNode.Group ->
                when {
                  node.id == id -> null
                  else -> node.copy(buttons = node.buttons)
                }
            }
          },
      )
    }

  /** Removes a single [button] from wherever it sits in [region]. */
  fun removeButton(layout: PlayerLayout, region: LayoutRegion, button: PlayerButton): PlayerLayout =
    updateRegion(layout, region) { rl ->
      rl.copy(
        nodes =
          rl.nodes.mapNotNull { node ->
            when (node) {
              is LayoutNode.Button -> if (node.button == button) null else node
              is LayoutNode.Group -> {
                val buttons = node.buttons.filter { it != button }
                if (node.buttons.contains(button) && buttons.isEmpty()) null else node.copy(buttons = buttons)
              }
            }
          }.let { nodes ->
            nodes
          },
      )
    }

  /**
   * Swaps [oldButton] for [newButton] where it sits, keeping its position and its node's id. Any other
   * copy of [newButton] in the same orientation is evicted first so the per-orientation "at most once"
   * invariant holds. The other orientation is never touched. No-op if [oldButton] is absent.
   */
  fun replaceButton(
    layout: PlayerLayout,
    region: LayoutRegion,
    oldButton: PlayerButton,
    newButton: PlayerButton,
  ): PlayerLayout {
    if (oldButton == newButton) return layout
    val rl = layout[region]
    val present =
      rl.nodes.any { node ->
        when (node) {
          is LayoutNode.Button -> node.button == oldButton
          is LayoutNode.Group -> node.buttons.contains(oldButton)
        }
      }
    if (!present) return layout

    // Remove only the incoming button; the outgoing one must stay until it is overwritten below.
    val orientation = LayoutRegion.of(region.isPortrait)
    val withoutNew =
      PlayerLayout(
        regions =
          layout.regions.mapValues { (r, value) ->
            if (r in orientation) stripButton(value, newButton, includeGroups = true) else value
          },
      )
    val swapped =
      withoutNew.with(
        region,
        withoutNew[region].copy(
          nodes =
            withoutNew[region].nodes.map { node ->
              when (node) {
                is LayoutNode.Button -> if (node.button == oldButton) node.copy(button = newButton) else node
                is LayoutNode.Group ->
                  if (node.buttons.contains(oldButton)) {
                    node.copy(buttons = node.buttons.map { if (it == oldButton) newButton else it })
                  } else {
                    node
                  }
              }
            },
        ),
      )
    // Only this orientation is deduped; the portrait tree may legitimately reuse landscape buttons.
    return swapped
  }

  /**
   * Re-establishes the per-orientation invariant for [edited] without dropping freshly created empty
   * groups, which the editor needs to exist before they can be filled. Regions of the other
   * orientation are copied through untouched.
   */
  fun settle(layout: PlayerLayout, edited: LayoutRegion): PlayerLayout {
    val seen = mutableSetOf<PlayerButton>()
    val sameOrientation = LayoutRegion.of(edited.isPortrait)
    val order = listOf(edited) + sameOrientation.filter { it != edited }
    val regions = LinkedHashMap<LayoutRegion, RegionLayout>()
    fun settleRegion(region: LayoutRegion) {
      val source = layout[region]
      if (source.nodes.isEmpty()) return
      val nodes =
        source.nodes.mapNotNull { node ->
          when (node) {
            is LayoutNode.Group -> {
              val buttons = node.buttons.filter { it != PlayerButton.NONE && seen.add(it) }
              // Keep an empty group unless this pass is what emptied it.
              if (buttons.isEmpty() && node.buttons.isNotEmpty()) null else node.copy(buttons = buttons)
            }
            is LayoutNode.Button ->
              if (node.button == PlayerButton.NONE || !seen.add(node.button)) null else node
          }
        }
      if (nodes.isNotEmpty()) regions[region] = RegionLayout(nodes)
    }
    order.forEach(::settleRegion)
    // The other orientation has its own tree; copy it through and dedupe it with its own `seen`.
    for (region in LayoutRegion.of(!edited.isPortrait)) {
      val source = layout[region]
      if (source.nodes.isEmpty()) continue
      val kept = LinkedHashSet<PlayerButton>()
      val nodes =
        source.nodes.mapNotNull { node ->
          when (node) {
            is LayoutNode.Group ->
              node.copy(buttons = node.buttons.filter { it != PlayerButton.NONE && kept.add(it) })
            is LayoutNode.Button ->
              if (node.button != PlayerButton.NONE && kept.add(node.button)) node else null
          }
        }
      if (nodes.isNotEmpty()) regions[region] = RegionLayout(nodes)
    }
    return PlayerLayout(regions = regions)
  }

  /**
   * Settles both orientations for a full-tree save, each with its own dedupe scope. Unlike
   * [normalize] this keeps groups the user has just created but not yet filled.
   */
  fun settleAll(layout: PlayerLayout): PlayerLayout {
    val seen = LinkedHashSet<PlayerButton>()
    val portraitSeen = LinkedHashSet<PlayerButton>()
    val regions = LinkedHashMap<LayoutRegion, RegionLayout>()
    for (region in LayoutRegion.all) {
      val source = layout[region]
      if (source.nodes.isEmpty()) continue
      // One `seen` for the whole landscape tree, a fresh one for the whole portrait tree, so the two
      // orientations can never strip each other's buttons.
      val scope = if (region.isPortrait) portraitSeen else seen
      val nodes =
        source.nodes.mapNotNull { node ->
          when (node) {
            is LayoutNode.Group -> {
              val buttons = node.buttons.filter { it != PlayerButton.NONE && scope.add(it) }
              if (buttons.isEmpty() && node.buttons.isNotEmpty()) null else node.copy(buttons = buttons)
            }
            is LayoutNode.Button ->
              if (node.button == PlayerButton.NONE || !scope.add(node.button)) null else node
          }
        }
      if (nodes.isNotEmpty()) regions[region] = RegionLayout(nodes)
    }
    return PlayerLayout(regions = regions)
  }

  /**
   * Moves a standalone button into group [groupId] at [index] (default: end of the group).
   * No-op if the button is already inside that group.
   */
  fun moveButtonIntoGroup(
    layout: PlayerLayout,
    region: LayoutRegion,
    button: PlayerButton,
    groupId: String,
    index: Int = -1,
  ): PlayerLayout {
    val current = layout[region]
    val target = current.nodes.firstOrNull { it is LayoutNode.Group && it.id == groupId } as? LayoutNode.Group
      ?: return layout
    if (target.buttons.contains(button)) return layout
    // Drop the standalone copy but leave group membership alone for the source group (we re-add it to
    // the target below and then drop empties).
    val without = stripButton(current, button, includeGroups = true)
    val updated =
      without.copy(
        nodes =
          without.nodes.map { node ->
            if (node is LayoutNode.Group && node.id == groupId) {
              val at = if (index in 0..node.buttons.size) index else node.buttons.size
              node.copy(buttons = node.buttons.toMutableList().apply { add(at, button) })
            } else {
              node
            }
          },
      )
    // The button moved *within* this region, so it must not be re-deduped: `normalize` visits this
    // region after the landscape regions that already own the button, and would drop it. Only clear
    // stale empty groups instead.
    return layout.with(region, dropEmptyGroups(updated))
  }

  /** Pulls a button out of a group into a standalone node placed right after that group. */
  fun ungroupButton(layout: PlayerLayout, region: LayoutRegion, button: PlayerButton): PlayerLayout =
    updateRegion(layout, region) { rl ->
      val out = mutableListOf<LayoutNode>()
      for (node in rl.nodes) {
        when (node) {
          is LayoutNode.Button -> out += node
          is LayoutNode.Group -> {
            if (!node.buttons.contains(button)) {
              out += node
              continue
            }
            val remaining = node.buttons.filter { it != button }
            if (remaining.isNotEmpty()) out += node.copy(buttons = remaining)
            out += LayoutNode.Button(button = button)
          }
        }
      }
      rl.copy(nodes = out)
    }

  /** Reorders a node within [region], moving it to [targetIndex] of the node list. */
  fun moveNode(layout: PlayerLayout, region: LayoutRegion, nodeId: String, targetIndex: Int): PlayerLayout {
    val rl = layout[region]
    val from = rl.nodes.indexOfFirst { it.id == nodeId }
    if (from < 0) return layout
    val list = rl.nodes.toMutableList()
    val node = list.removeAt(from)
    list.add(targetIndex.coerceIn(0, list.size), node)
    // Pure in-region reorder: skip `normalize`, which would re-dedupe against other regions.
    return layout.with(region, rl.copy(nodes = list))
  }

  /** Returns true if [button] inside [region] can move by [delta] (-1 left, +1 right). */
  fun canMoveButton(layout: PlayerLayout, region: LayoutRegion, button: PlayerButton, delta: Int): Boolean {
    if (delta == 0) return false
    val rl = layout[region]
    val standaloneIndex = rl.nodes.indexOfFirst { it is LayoutNode.Button && it.button == button }
    if (standaloneIndex >= 0) {
      return (standaloneIndex + delta) in rl.nodes.indices
    }
    for (node in rl.nodes) {
      if (node is LayoutNode.Group) {
        val index = node.buttons.indexOf(button)
        if (index >= 0) {
          return (index + delta) in node.buttons.indices
        }
      }
    }
    return false
  }

  /** Reorders [button] inside its group (or as a standalone node) by [delta]. */
  fun moveButton(layout: PlayerLayout, region: LayoutRegion, button: PlayerButton, delta: Int): PlayerLayout {
    val rl = layout[region]
    val standaloneIndex = rl.nodes.indexOfFirst { it is LayoutNode.Button && it.button == button }
    if (standaloneIndex >= 0) {
      return layout.with(region, rl.copy(nodes = reorder(rl.nodes, standaloneIndex, standaloneIndex + delta)))
    }
    val nodes =
      rl.nodes.map { node ->
        when (node) {
          is LayoutNode.Button -> node
          is LayoutNode.Group -> {
            val index = node.buttons.indexOf(button)
            if (index < 0) {
              node
            } else {
              node.copy(buttons = reorder(node.buttons, index, index + delta))
            }
          }
        }
      }
    // Pure in-region reorder: skip `normalize` (see [moveNode]).
    return layout.with(region, rl.copy(nodes = nodes))
  }

  /**
   * Returns true if [button] in [region] can step by [delta] (-1 left, +1 right) in the editor,
   * including stepping out of a group edge or stepping from standalone into an adjacent group.
   */
  fun canMoveButtonInEditor(
    layout: PlayerLayout,
    region: LayoutRegion,
    button: PlayerButton,
    delta: Int,
  ): Boolean {
    if (delta == 0) return false
    val nodes = layout[region].nodes
    val standaloneIndex = nodes.indexOfFirst { it is LayoutNode.Button && it.button == button }
    if (standaloneIndex >= 0) {
      return (standaloneIndex + delta) in nodes.indices
    }
    val groupIndex = nodes.indexOfFirst { it is LayoutNode.Group && button in it.buttons }
    return groupIndex >= 0
  }

  /**
   * Steps [button] in [region] by [delta] (-1 left, +1 right), crossing group boundaries:
   * - Inside a group: moves internally, or pops out as standalone when stepping past an edge
   *   (preserving the group capsule even if it becomes empty).
   * - Standalone: swaps with an adjacent standalone button, or enters an adjacent group at its
   *   near edge (end when moving left, start when moving right).
   *
   * Returns the updated layout and the node id now holding [button].
   */
  fun moveButtonInEditor(
    layout: PlayerLayout,
    region: LayoutRegion,
    button: PlayerButton,
    delta: Int,
  ): Pair<PlayerLayout, String?> {
    if (delta == 0) return layout to null
    val step = if (delta < 0) -1 else 1
    val rl = layout[region]
    val nodes = rl.nodes

    val standaloneIdx = nodes.indexOfFirst { it is LayoutNode.Button && it.button == button }
    if (standaloneIdx >= 0) {
      val neighborIdx = standaloneIdx + step
      if (neighborIdx !in nodes.indices) return layout to nodes[standaloneIdx].id
      val current = nodes[standaloneIdx] as LayoutNode.Button
      val neighbor = nodes[neighborIdx]
      return when (neighbor) {
        is LayoutNode.Button -> {
          val updated = reorder(nodes, standaloneIdx, neighborIdx)
          layout.with(region, rl.copy(nodes = updated)) to current.id
        }
        is LayoutNode.Group -> {
          val nextButtons =
            if (step < 0) neighbor.buttons + button else listOf(button) + neighbor.buttons
          val updated =
            nodes.mapIndexedNotNull { index, node ->
              when (index) {
                standaloneIdx -> null
                neighborIdx -> neighbor.copy(buttons = nextButtons)
                else -> node
              }
            }
          layout.with(region, rl.copy(nodes = updated)) to neighbor.id
        }
      }
    }

    val groupIdx = nodes.indexOfFirst { it is LayoutNode.Group && button in it.buttons }
    if (groupIdx < 0) return layout to null
    val group = nodes[groupIdx] as LayoutNode.Group
    val btnIdx = group.buttons.indexOf(button)
    val nextBtnIdx = btnIdx + step
    if (nextBtnIdx in group.buttons.indices) {
      val updatedGroup = group.copy(buttons = reorder(group.buttons, btnIdx, nextBtnIdx))
      val updated = nodes.toMutableList().apply { set(groupIdx, updatedGroup) }
      return layout.with(region, rl.copy(nodes = updated)) to group.id
    }

    // Edge of group: pull button out as a standalone node before (step < 0) or after (step > 0).
    val remaining = group.buttons.filter { it != button }
    val standalone = LayoutNode.Button(button = button)
    val updated = nodes.toMutableList()
    updated[groupIdx] = group.copy(buttons = remaining)
    val insertAt = if (step < 0) groupIdx else groupIdx + 1
    updated.add(insertAt, standalone)
    return layout.with(region, rl.copy(nodes = updated)) to standalone.id
  }

  /** Returns true if a top-level node (e.g. an empty group) can move by [delta] inside [region]. */
  fun canMoveNodeInEditor(
    layout: PlayerLayout,
    region: LayoutRegion,
    nodeId: String,
    delta: Int,
  ): Boolean {
    if (delta == 0) return false
    val nodes = layout[region].nodes
    val idx = nodes.indexOfFirst { it.id == nodeId }
    return idx >= 0 && (idx + delta) in nodes.indices
  }

  /** Moves a button (and, if needed, its whole standalone node) to another region. */
  fun moveButtonToRegion(
    layout: PlayerLayout,
    from: LayoutRegion,
    to: LayoutRegion,
    button: PlayerButton,
  ): PlayerLayout {
    if (from == to) return layout
    val stripped = updateRegion(layout, from) { stripButton(it, button, includeGroups = true) }
    // Dedupe before appending, otherwise `normalize` (which visits target regions last in landscape)
    // would keep the newcomer and silently drop the region's existing copy instead.
    val deduped = normalize(stripped)
    val target = deduped[to]
    return deduped.with(to, target.copy(nodes = target.nodes + LayoutNode.Button(button = button)))
  }

  /** Removes groups that have no buttons left; does not touch cross-region duplicates. */
  private fun dropEmptyGroups(rl: RegionLayout): RegionLayout =
    rl.copy(nodes = rl.nodes.filterNot { it is LayoutNode.Group && it.buttons.isEmpty() })

  /**
   * Drops empty capsules in [region] only. The player's portrait regions fall back to a default
   * layout when `[region].nodes.isEmpty`; a region holding just an empty group is not empty, so a
   * newly added button would be hidden behind that fallback. The editor keeps empty groups until it
   * saves, so callers that care about "what the player will render" prune them explicitly.
   */
  fun dropEmptyGroups(layout: PlayerLayout, region: LayoutRegion): PlayerLayout =
    layout.with(region, dropEmptyGroups(layout[region]))

  /** Moves the element at [from] to [to] (clamped), leaving other elements' relative order intact. */
  private fun <T> reorder(list: List<T>, from: Int, to: Int): List<T> {
    if (from !in list.indices) return list
    val out = list.toMutableList()
    val item = out.removeAt(from)
    out.add(to.coerceIn(0, out.size), item)
    return out
  }

  private fun stripButton(rl: RegionLayout, button: PlayerButton, includeGroups: Boolean): RegionLayout =
    rl.copy(
      nodes =
        rl.nodes.mapNotNull { node ->
          when (node) {
            is LayoutNode.Button -> if (node.button == button && includeGroups) null else node
            is LayoutNode.Group -> {
              val buttons = node.buttons.filter { it != button }
              if (buttons.isEmpty()) null else node.copy(buttons = buttons)
            }
          }
        },
    )

  // ---------------- CSV migration (back-compat with the 6 legacy prefs) ----------------

  /** Parses a legacy CSV of button names, ignoring unknown names and `NONE`. */
  fun parseCsv(csv: String): List<PlayerButton> =
    csv.splitToSequence(',')
      .map { it.trim().uppercase() }
      .mapNotNull { name -> name.toPlayerButtonOrNull() }
      .filter { it != PlayerButton.NONE }
      .toList()

  /**
   * Builds a [PlayerLayout] from the legacy CSV prefs. Every non-empty region becomes a single
   * [LayoutNode.Group] so existing users see no visual regression. Landscape regions are deduped
   * together (top-left/right, bottom-left/right), the portrait row is deduped on its own.
   */
  fun migrateFromCsv(
    topLeft: String,
    topRight: String,
    bottomLeft: String,
    bottomRight: String,
    portraitBottom: String,
  ): PlayerLayout {
    val landscapeUsed = LinkedHashSet<PlayerButton>()
    fun landscape(csv: String): RegionLayout {
      val buttons = parseCsv(csv).filter { landscapeUsed.add(it) }
      return if (buttons.isEmpty()) RegionLayout() else RegionLayout(listOf(LayoutNode.Group(buttons = buttons)))
    }
    val topLeftLayout = landscape(topLeft)
    val topRightLayout = landscape(topRight)
    val bottomLeftLayout = landscape(bottomLeft)
    val bottomRightLayout = landscape(bottomRight)

    // Both orientations share one top-left chrome, but the legacy CSV only ever described it once.
    // Mirror only that chrome (back + title) into PORTRAIT_TOP_LEFT so a fresh install shows it in
    // portrait too; without this the portrait top row renders empty. Other landscape buttons are not
    // copied, and a chrome button the user deleted in portrait must not come back here.
    val portraitTopLeftButtons = topLeftLayout.allButtons().filter { it in sharedChromeButtons }
    val portraitTopLeftLayout =
      if (portraitTopLeftButtons.isEmpty()) {
        RegionLayout()
      } else {
        RegionLayout(listOf(LayoutNode.Group(buttons = portraitTopLeftButtons)))
      }

    val portraitButtons = parseCsv(portraitBottom).distinct()
    val portraitLayout =
      if (portraitButtons.isEmpty()) {
        // Nothing stored yet: use the two-capsule dock the flat CSV cannot express.
        defaultPortraitBottomRegion()
      } else {
        RegionLayout(listOf(LayoutNode.Group(buttons = portraitButtons)))
      }

    // Portrait centre/transport and its top rows have no legacy CSV, so a fresh install had to
    // synthesize them at render time. Seed them here instead: the editor then shows the rows it is
    // actually displaying instead of empty regions.
    val portraitDefaults = defaultPortraitRegions()

    // Each orientation is deduped above (landscape regions share one `used` set, portrait its own).
    // Do NOT run `normalize` here: it dedupes globally and would strip buttons the portrait tree is
    // allowed to reuse, silently breaking existing users' portrait rows.
    return PlayerLayout(
      regions =
        buildMap {
          if (!topLeftLayout.isEmpty) put(LayoutRegion.TOP_LEFT, topLeftLayout)
          if (!portraitTopLeftLayout.isEmpty) put(LayoutRegion.PORTRAIT_TOP_LEFT, portraitTopLeftLayout)
          if (!topRightLayout.isEmpty) put(LayoutRegion.TOP_RIGHT, topRightLayout)
          if (!bottomLeftLayout.isEmpty) put(LayoutRegion.BOTTOM_LEFT, bottomLeftLayout)
          if (!bottomRightLayout.isEmpty) put(LayoutRegion.BOTTOM_RIGHT, bottomRightLayout)
          portraitDefaults[LayoutRegion.PORTRAIT_CENTER]?.let { put(LayoutRegion.PORTRAIT_CENTER, it) }
          portraitDefaults[LayoutRegion.PORTRAIT_TOP_RIGHT]?.let { put(LayoutRegion.PORTRAIT_TOP_RIGHT, it) }
          if (!portraitLayout.isEmpty) put(LayoutRegion.PORTRAIT_BOTTOM, portraitLayout)
        },
    )
  }

  /**
   * Writes [layout] back to the legacy CSV format (one group per region is flattened). Used to keep
   * the Settings screen and More sheet correct until they read the tree directly (Phase 5).
   */
  fun regionCsv(layout: PlayerLayout, region: LayoutRegion): String =
    layout[region].allButtons().joinToString(",") { it.name }

  private fun String.toPlayerButtonOrNull(): PlayerButton? =
    try {
      PlayerButton.valueOf(this)
    } catch (_: IllegalArgumentException) {
      null
    }
}
