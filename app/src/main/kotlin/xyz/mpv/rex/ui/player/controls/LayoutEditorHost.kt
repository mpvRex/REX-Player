package xyz.mpv.rex.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.PlayerPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.player.PlaybackControlsPosition
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.controls.components.sheets.toSegment

/**
 * Full-screen layout editor.
 *
 * At this stage it is **only a replica**: it draws exactly what the player draws - the four corner
 * regions, the centre transport row and the seekbar with the real position and duration - with
 * every button inert. Editing controls are added later.
 */
@Composable
fun LayoutEditorHost(
  viewModel: PlayerViewModel,
  appearancePreferences: AppearancePreferences,
  playerPreferences: PlayerPreferences,
  snapshot: LayoutEditorSnapshot,
) {
  // Drafts: kept so a later step can edit them and save on demand.
  var draftLayout by remember { mutableStateOf(snapshot.layout) }
  var draftStyle by remember { mutableStateOf(appearancePreferences.currentControlStyle()) }
  val selection = null

  val precisePosition by viewModel.precisePosition.collectAsState()
  val preciseDuration by viewModel.preciseDuration.collectAsState()
  val paused = viewModel.paused ?: false
  val chapters by viewModel.chapters.collectAsState()
  val bookmarks by viewModel.bookmarks.collectAsState()

  val seekbarStyle by appearancePreferences.seekbarStyle.collectAsState()
  val invertDuration by playerPreferences.invertDuration.collectAsState()
  val speedAdjustedRemaining by playerPreferences.speedAdjustedRemainingTime.collectAsState()
  val playbackControlsPosition by playerPreferences.playbackControlsPosition.collectAsState()
  val invertPosition = false

  val duration = if (preciseDuration > 0f) preciseDuration else viewModel.duration?.toFloat() ?: 0f
  val speed = runCatching { `is`.xyz.mpv.MPVLib.getPropertyFloat("speed") }.getOrNull() ?: 1f

  val timeline =
    ReplicaTimeline(
      paused = paused,
      hasPrevious = viewModel.hasPrevious(),
      hasNext = viewModel.hasNext(),
      controlsAtBottom = playbackControlsPosition == PlaybackControlsPosition.Bottom,
      chapters = chapters,
      bookmarks = bookmarks.map { it.toSegment() },
      seekbarStyle = seekbarStyle,
      invertPosition = invertPosition,
      invertDuration = invertDuration,
      speed = speed,
      speedAdjustedRemaining = speedAdjustedRemaining,
    )

  BackHandler(onBack = viewModel::exitLayoutEditor)

  Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
    CompositionLocalProvider(LocalControlStyle provides draftStyle) {
      Box(modifier = Modifier.fillMaxSize()) {
        PlayerControlsReplica(
          layout = draftLayout,
          selection = selection,
          isPortrait = snapshot.isPortrait,
          mediaTitle = snapshot.mediaTitle,
          hasPlaylist = snapshot.viewModel.hasPlaylistSupport(),
          position = { precisePosition },
          duration = duration,
          timeline = timeline,
          onSelect = { /* nothing is selectable until the next step */ },
          modifier = Modifier.fillMaxSize(),
        )
      }
    }
  }
}
