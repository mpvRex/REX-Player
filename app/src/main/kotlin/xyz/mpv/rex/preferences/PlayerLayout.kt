package xyz.mpv.rex.preferences

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Which rendering position a family of [LayoutRegion]s occupies in a given orientation. */
enum class RegionSlot {
  TOP_LEFT,
  TOP_RIGHT,
  CENTER,
  BOTTOM_LEFT,
  BOTTOM_RIGHT,
  /** The single bottom row shown in portrait. */
  BOTTOM,
}

/**
 * The key a layout tree is stored under: a [RegionSlot] *and* the orientation it belongs to.
 *
 * Landscape and portrait keep fully independent trees so an edit in one mode can never change the
 * other (a landscape centre transport row is not the portrait centre transport row). The enum names
 * are persisted in `player_layout`, so existing names keep their meaning: `TOP_LEFT`, `TOP_RIGHT`,
 * `CENTER`, `BOTTOM_LEFT` and `BOTTOM_RIGHT` are the landscape regions, `PORTRAIT_BOTTOM` is
 * portrait's bottom row.
 */
@Serializable
enum class LayoutRegion(
  val slot: RegionSlot,
  val isPortrait: Boolean,
) {
  TOP_LEFT(RegionSlot.TOP_LEFT, isPortrait = false),
  TOP_RIGHT(RegionSlot.TOP_RIGHT, isPortrait = false),
  CENTER(RegionSlot.CENTER, isPortrait = false),
  BOTTOM_LEFT(RegionSlot.BOTTOM_LEFT, isPortrait = false),
  BOTTOM_RIGHT(RegionSlot.BOTTOM_RIGHT, isPortrait = false),
  @SerialName("PORTRAIT_BOTTOM")
  PORTRAIT_BOTTOM(RegionSlot.BOTTOM, isPortrait = true),
  @SerialName("PORTRAIT_TOP_LEFT")
  PORTRAIT_TOP_LEFT(RegionSlot.TOP_LEFT, isPortrait = true),
  @SerialName("PORTRAIT_TOP_RIGHT")
  PORTRAIT_TOP_RIGHT(RegionSlot.TOP_RIGHT, isPortrait = true),
  @SerialName("PORTRAIT_CENTER")
  PORTRAIT_CENTER(RegionSlot.CENTER, isPortrait = true),
  ;

  /** Regions rendered in landscape orientation only. */
  val isLandscape: Boolean
    get() = !isPortrait

  companion object {
    /** Landscape regions in de-duplication order (first occurrence of a button wins). */
    val landscape: List<LayoutRegion> =
      listOf(TOP_LEFT, TOP_RIGHT, CENTER, BOTTOM_LEFT, BOTTOM_RIGHT)

    /**
     * Portrait regions, deepest first so the centre transport row claims its buttons before the
     * top row and bottom dock do.
     */
    val portrait: List<LayoutRegion> =
      listOf(PORTRAIT_CENTER, PORTRAIT_TOP_LEFT, PORTRAIT_TOP_RIGHT, PORTRAIT_BOTTOM)

    /** All regions, landscape first. */
    val all: List<LayoutRegion> = landscape + portrait

    fun of(isPortrait: Boolean): List<LayoutRegion> = if (isPortrait) portrait else landscape
  }
}

/**
 * The region in [isPortrait] that occupies the same [LayoutRegion.slot] as this one.
 *
 * Landscape has two bottom corners while portrait has a single bottom row, so the bottom corners map
 * onto `PORTRAIT_BOTTOM`.
 */
fun LayoutRegion.inOrientation(isPortrait: Boolean): LayoutRegion? =
  if (isPortrait && this in PORTRAIT_SHARED_BOTTOM) {
    LayoutRegion.PORTRAIT_BOTTOM
  } else {
    LayoutRegion.all.firstOrNull { it.slot == this.slot && it.isPortrait == isPortrait }
  }

private val PORTRAIT_SHARED_BOTTOM = setOf(LayoutRegion.BOTTOM_LEFT, LayoutRegion.BOTTOM_RIGHT)

/**
 * One entry in a region's layout tree.
 *
 * A [Group] renders inside a single `ControlsGroup` capsule; a [Button] renders standalone using the
 * [ControlStyle] surface directly. Region-level ordering is the list order of nodes.
 */
@Serializable
sealed interface LayoutNode {
  /** Stable identity used by the editor for selection and reordering. Generated when absent. */
  val id: String

  @Serializable
  @SerialName("group")
  data class Group(
    override val id: String = newId(),
    val buttons: List<PlayerButton> = emptyList(),
  ) : LayoutNode

  @Serializable
  @SerialName("button")
  data class Button(
    override val id: String = newId(),
    val button: PlayerButton,
  ) : LayoutNode
}

/** A region's full layout: an ordered list of nodes. */
@Serializable
data class RegionLayout(
  val nodes: List<LayoutNode> = emptyList(),
) {
  /** All buttons in this region, in visual order, ignoring grouping. */
  fun allButtons(): List<PlayerButton> =
    nodes.flatMap { node ->
      when (node) {
        is LayoutNode.Group -> node.buttons
        is LayoutNode.Button -> listOf(node.button)
      }
    }

  val isEmpty: Boolean
    get() = allButtons().isEmpty()
}

/**
 * The complete editable layout: one [RegionLayout] per [LayoutRegion]. Missing regions are empty.
 * Persisted as one JSON object so a region can never half-apply.
 */
@Serializable
data class PlayerLayout(
  val regions: Map<LayoutRegion, RegionLayout> = emptyMap(),
) {
  operator fun get(region: LayoutRegion): RegionLayout = regions[region] ?: RegionLayout()

  fun with(region: LayoutRegion, layout: RegionLayout): PlayerLayout =
    copy(regions = regions + (region to layout))

  companion object {
    val Empty = PlayerLayout()
  }
}

private var idCounter = 0L

/** Short, collision-resistant id local to the session; persisted ids survive reloads. */
fun newId(): String = "n${System.nanoTime().toString(36)}${(idCounter++).toString(36)}"
