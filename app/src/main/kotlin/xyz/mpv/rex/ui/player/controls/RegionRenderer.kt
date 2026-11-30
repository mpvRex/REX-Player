package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.ui.player.controls.components.ControlsGroup
import xyz.mpv.rex.ui.theme.spacing

/**
 * Renders a region's [LayoutNode] list: [LayoutNode.Group]s become ready-made `ControlsGroup` capsules,
 * [LayoutNode.Button]s render standalone via [renderButton], separated by a small gap so the caps read
 * as distinct pills.
 *
 * All nodes in one region share a single [Row], so a region with several capsules (e.g. a long bottom
 * bar split into groups) lays out horizontally just like before.
 */
@Composable
fun RegionRenderer(
  region: LayoutRegion,
  nodes: List<LayoutNode>,
  isPortrait: Boolean,
  renderButton: @Composable (button: PlayerButton, inDock: Boolean) -> Unit,
  modifier: Modifier = Modifier,
  buttonSpacing: Dp = MaterialTheme.spacing.small,
) {
  if (nodes.isEmpty()) return

  val editor = LocalLayoutEditor.current
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(buttonSpacing),
  ) {
    nodes.forEach { node ->
      when (node) {
        is LayoutNode.Group -> {
          if (node.buttons.isNotEmpty()) {
            val selected = editor.isEditing && editor.selectedNodeId == node.id
            ControlsGroup(
              modifier = if (editor.isEditing) Modifier.editSelectable(selected) { editor.onSelectNode(node.id, region) } else Modifier,
            ) {
              node.buttons.forEach { button ->
                renderButton(button, true)
              }
            }
          }
        }
        is LayoutNode.Button -> {
          val selected = editor.isEditing && editor.selectedNodeId == node.id
          Box(
            modifier =
              if (editor.isEditing) {
                Modifier.editSelectable(selected) { editor.onSelectNode(node.id, region) }
              } else {
                Modifier
              },
          ) {
            renderButton(node.button, false)
          }
        }
      }
    }
  }
}
