package xyz.mpv.rex.ui.player.controls

import androidx.compose.runtime.compositionLocalOf
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.PlayerLayout
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.controls.components.ControlsButton

/**
 * Entry into the full-screen layout editor, provided by [PlayerControls] so the More sheet can open it
 * without knowing about the editor itself.
 */
val LocalLayoutEditorLauncher = compositionLocalOf<() -> Unit> { {} }

/**
 * Everything the editor's player replica needs to draw itself: the paused player and its layout.
 * Collected once when the editor opens so the replica is a faithful snapshot of what the user sees.
 */
data class LayoutEditorSnapshot(
  val layout: PlayerLayout,
  val isPortrait: Boolean,
  val viewModel: PlayerViewModel,
  val mediaTitle: String?,
)

/**
 * Draws one button of the replica. This is intentionally NOT [PlayerButtonContext.Render]: a few
 * real bullets (playback speed, video zoom, current chapter) own their gesture handling inside their
 * composable, so rendering them would make them live. The replica draws the same icon on a
 * [ControlsButton] whose click only selects, which keeps the look and guarantees nothing triggers.
 */
@androidx.compose.runtime.Composable
fun ReplicaButton(
  button: PlayerButton,
  isActive: Boolean,
  onClick: () -> Unit,
) {
  ControlsButton(
    icon = button.icon,
    onClick = onClick,
    isActive = isActive,
  )
}
