package xyz.mpv.rex.ui.player.controls

import androidx.compose.runtime.compositionLocalOf
import xyz.mpv.rex.preferences.PlayerLayout
import xyz.mpv.rex.ui.player.PlayerViewModel

/**
 * Entry into the full-screen layout editor, provided by [PlayerControls] so the More sheet can open it
 * without knowing about the editor itself.
 */
val LocalLayoutEditorLauncher = compositionLocalOf<() -> Unit> { {} }

/**
 * Everything the editor's player replica needs to draw itself: the paused player, its layout, and the
 * shared [PlayerButtonContext] so every button renders identically to the real player.
 */
data class LayoutEditorSnapshot(
  val layout: PlayerLayout,
  val isPortrait: Boolean,
  val viewModel: PlayerViewModel? = null,
  val mediaTitle: String? = null,
  val buttonContext: PlayerButtonContext? = null,
)
