package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.preferences.ControlStyle

/**
 * While the in-player layout editor is open, every renderable node is wrapped in a tap target that
 * selects it instead of running its normal action. Provided by [PlayerControls] (Phase 4).
 *
 * Outside of edit mode this stays [None], so there is zero overhead on the normal render path.
 */
data class LayoutEditorOverlay(
  val isEditing: Boolean = false,
  val selectedNodeId: String? = null,
  val selectedRegion: xyz.mpv.rex.preferences.LayoutRegion? = null,
  val onSelectNode: (nodeId: String, region: xyz.mpv.rex.preferences.LayoutRegion) -> Unit = { _, _ -> },
) {
  companion object {
    val None = LayoutEditorOverlay()
  }
}

val LocalLayoutEditor = compositionLocalOf { LayoutEditorOverlay.None }

/**
 * Wraps a renderable node so a tap selects it while editing. Selection is drawn as a dashed-ish ring;
 * the actual editor panel lives elsewhere and reads the selection from [LocalLayoutEditor].
 */
@Composable
fun Modifier.editSelectable(
  selected: Boolean,
  onClick: () -> Unit,
): Modifier {
  val interaction = remember { MutableInteractionSource() }
  return this
    .clip(RoundedCornerShape(ControlStyle.MAX_CORNER_RADIUS.dp))
    .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    .border(
      width = if (selected) 2.dp else 1.dp,
      color =
        if (selected) {
          MaterialTheme.colorScheme.primary
        } else {
          MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        },
      shape = RoundedCornerShape(ControlStyle.MAX_CORNER_RADIUS.dp),
    )
}

/** Small helper so selection taps inside a `ControlsGroup` (a Row scope) also get hit slop. */
@Composable
fun EditHitSlop(
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Box(modifier = modifier.padding(1.dp).size(40.dp), contentAlignment = Alignment.Center) {
    content()
  }
}
