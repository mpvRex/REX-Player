/*
 * Public entry point for player panels.
 *
 * Landscape docks right, portrait docks bottom — that chrome lives in PlayerSheet, which is the
 * single implementation. This type stays as the player-facing name so call sites do not depend on
 * the presentation-layer type directly.
 */
package xyz.mpv.rex.ui.player.controls.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

@Composable
fun PlayerSideSheet(
  title: String,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  content: @Composable (dismiss: () -> Unit) -> Unit,
) {
  xyz.mpv.rex.presentation.components.PlayerSheet(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
    headerTitle = title,
    headerIcon = icon,
  ) { dismiss ->
    content(dismiss)
  }
}
