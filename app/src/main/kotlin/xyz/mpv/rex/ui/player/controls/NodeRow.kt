package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.ui.theme.spacing

/** Gap between two standalone controls that sit next to each other in the same region. */
val StandaloneGap: Dp = 2.dp

/**
 * Lays out a region's [nodes] in one row. The real player, the layout editor preview and the editor
 * canvas all use this, so standalone gaps match everywhere.
 *
 * Standalone buttons draw their own pill and already read as a set, so two of them sit [StandaloneGap]
 * apart. Every other pair keeps [groupGap], which is sized for capsule-to-capsule.
 */
@Composable
fun NodeRow(
  nodes: List<LayoutNode>,
  modifier: Modifier = Modifier,
  groupGap: Dp = MaterialTheme.spacing.small,
  horizontalAlignment: Alignment.Horizontal = Alignment.Start,
  content: @Composable RowScope.(node: LayoutNode) -> Unit,
) {
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement =
      when (horizontalAlignment) {
        Alignment.CenterHorizontally -> Arrangement.Center
        Alignment.End -> Arrangement.End
        else -> Arrangement.Start
      },
  ) {
    nodes.forEachIndexed { index, node ->
      if (index > 0) {
        val previous = nodes[index - 1]
        val gap = if (previous is LayoutNode.Button && node is LayoutNode.Button) StandaloneGap else groupGap
        Spacer(Modifier.width(gap))
      }
      content(node)
    }
  }
}
