package xyz.mpv.rex.ui.player.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.preferences.preference.collectAsState

/**
 * Collects the persisted [ControlStyle] and folds in the legacy `hidePlayerButtonsBackground` flag so
 * screens that still toggle only the flag (More sheet, Settings) stay in sync with the style object.
 */
@Composable
fun rememberControlStyle(appearancePreferences: AppearancePreferences): ControlStyle {
  val stored by appearancePreferences.controlStyle.collectAsState()
  val hideBackground by appearancePreferences.hidePlayerButtonsBackground.collectAsState()
  return remember(stored, hideBackground) {
    if (stored.showBackground == !hideBackground) stored else stored.copy(showBackground = !hideBackground)
  }
}
