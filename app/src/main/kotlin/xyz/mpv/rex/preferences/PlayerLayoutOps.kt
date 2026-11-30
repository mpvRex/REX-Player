package xyz.mpv.rex.preferences

/**
 * Pure transformations over [PlayerLayout]. Kept free of Compose/Android so it is unit-testable and
 * safe to call from the editor, the migration and the CSV back-migration.
 */
object PlayerLayoutOps {
  /** Order regions are de-duplicated in: landscape regions first, then portrait. */
  private val dedupeOrder =
    listOf(
      LayoutRegion.TOP_LEFT,
      LayoutRegion.TOP_RIGHT,
      LayoutRegion.BOTTOM_LEFT,
      LayoutRegion.BOTTOM_RIGHT,
      LayoutRegion.PORTRAIT_BOTTOM,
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
   * Like [unusedButtons], but treats [ignore] as not-yet-placed. Used by the editor to fill an existing
   * group with buttons that live in the same region.
   */
  fun unusedButtonsIncludingUsedIn(
    layout: PlayerLayout,
    region: LayoutRegion,
    ignore: Set<PlayerButton>,
  ): List<PlayerButton> {
    val used =
      if (region.isPortrait) {
        layout[LayoutRegion.PORTRAIT_BOTTOM].allButtons().toSet()
      } else {
        dedupeOrder.filter { it.isLandscape }.flatMap { layout[it].allButtons() }.toSet()
      }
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

  /** Reorders [button] inside its group (or as a standalone node) by [delta]. */
  fun moveButton(layout: PlayerLayout, region: LayoutRegion, button: PlayerButton, delta: Int): PlayerLayout {
    val rl = layout[region]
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

    val portraitButtons = parseCsv(portraitBottom).distinct()
    val portraitLayout =
      if (portraitButtons.isEmpty()) RegionLayout() else RegionLayout(listOf(LayoutNode.Group(buttons = portraitButtons)))

    // Each orientation is deduped above (landscape regions share one `used` set, portrait its own).
    // Do NOT run `normalize` here: it dedupes globally and would strip buttons the portrait tree is
    // allowed to reuse, silently breaking existing users' portrait rows.
    return PlayerLayout(
      regions =
        buildMap {
          if (!topLeftLayout.isEmpty) put(LayoutRegion.TOP_LEFT, topLeftLayout)
          if (!topRightLayout.isEmpty) put(LayoutRegion.TOP_RIGHT, topRightLayout)
          if (!bottomLeftLayout.isEmpty) put(LayoutRegion.BOTTOM_LEFT, bottomLeftLayout)
          if (!bottomRightLayout.isEmpty) put(LayoutRegion.BOTTOM_RIGHT, bottomRightLayout)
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
