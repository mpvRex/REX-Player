package xyz.mpv.rex.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.preference.collectAsState as collectPreferenceAsState
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.theme.spacing

/**
 * Owns the draft while the in-player editor is open.
 *
 * - Layout edits are applied and persisted immediately so the regions under the panel re-render as a
 *   live preview.
 * - Style edits are also applied live; the pre-edit style is snapshotted so "Cancel" restores it.
 * - "Done" keeps everything, exits edit mode and resumes playback if it was playing on entry.
 */
@Composable
fun LayoutEditorHost(
  viewModel: PlayerViewModel,
  appearancePreferences: AppearancePreferences,
  isPortrait: Boolean,
) {
  val selection by viewModel.layoutEditorSelection.collectAsState()
  val initialStyle = remember { appearancePreferences.currentControlStyle() }
  // Layout edits are persisted immediately, so re-reading the live tree keeps the panel in sync with
  // both its own commits and any change from elsewhere.
  val layoutState by appearancePreferences.playerLayoutJson.collectPreferenceAsState()
  val draftLayout = remember(layoutState) { appearancePreferences.playerLayout() }

  // Back while editing cancels (same as the panel's Cancel button) instead of leaving the player.
  BackHandler {
    appearancePreferences.setControlStyle(initialStyle)
    viewModel.exitLayoutEditor()
  }

  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
    LayoutEditorPanel(
      modifier = Modifier.padding(bottom = MaterialTheme.spacing.medium),
      layout = draftLayout,
      selected = selection,
      style = appearancePreferences.currentControlStyle(),
      isPortrait = isPortrait,
      onSelectionChange = { selected ->
        viewModel.selectLayoutNode(
          region = selected?.first ?: LayoutRegion.TOP_RIGHT,
          nodeId = selected?.second,
        )
      },
      onLayoutCommit = { appearancePreferences.setPlayerLayout(it) },
      onStylePreview = { appearancePreferences.setControlStyle(it) },
      onStyleCommit = { appearancePreferences.setControlStyle(it) },
      onDone = { viewModel.exitLayoutEditor() },
      onCancel = {
        appearancePreferences.setControlStyle(initialStyle)
        viewModel.exitLayoutEditor()
      },
    )
  }
}
