package xyz.mpv.rex.preferences

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Which region of the player a layout tree belongs to.
 *
 * Landscape and portrait keep independent trees (decision: per-orientation layout) so the narrow
 * portrait row can differ from the wide landscape top/bottom bars.
 */
enum class LayoutRegion {
  TOP_LEFT,
  TOP_RIGHT,
  CENTER,
  BOTTOM_LEFT,
  BOTTOM_RIGHT,
  PORTRAIT_BOTTOM,
  ;

  val isPortrait: Boolean
    get() = this == PORTRAIT_BOTTOM

  /** Regions rendered in landscape orientation only. */
  val isLandscape: Boolean
    get() = !isPortrait
}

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
