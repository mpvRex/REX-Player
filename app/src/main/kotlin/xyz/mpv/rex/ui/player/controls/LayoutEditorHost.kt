package xyz.mpv.rex.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.ui.player.PlayerViewModel

/**
 * Full-screen layout editor.
 *
 * At this stage it is **only a replica**: it draws the four corner control regions identically to
 * the player, with every button inert. Editing controls are added later.
 */
@Composable
fun LayoutEditorHost(
  viewModel: PlayerViewModel,
  appearancePreferences: AppearancePreferences,
  snapshot: LayoutEditorSnapshot,
  gradientOpacity: Float = 1f,
) {
  // Drafts: kept so a later step can edit them and save on demand.
  var draftLayout by remember { mutableStateOf(snapshot.layout) }
  var draftStyle by remember { mutableStateOf(appearancePreferences.currentControlStyle()) }
  val selection = null

  BackHandler(onBack = viewModel::exitLayoutEditor)

  Surface(
    modifier = Modifier.fillMaxSize(),
    color = Color.Transparent,
    contentColor = Color.White,
  ) {
    CompositionLocalProvider(LocalControlStyle provides draftStyle) {
      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .background(
              Brush.verticalGradient(
                Pair(0f, Color.Black),
                Pair(.2f, Color.Transparent),
                Pair(.7f, Color.Transparent),
                Pair(1f, Color.Black),
              ),
              alpha = 0.8f * gradientOpacity,
            ),
      ) {
        PlayerControlsReplica(
          layout = draftLayout,
          selection = selection,
          isPortrait = snapshot.isPortrait,
          mediaTitle = snapshot.mediaTitle,
          buttonContext = snapshot.buttonContext,
          onSelect = { /* nothing is selectable until the next step */ },
          modifier = Modifier.fillMaxSize(),
        )
      }
    }
  }
}
