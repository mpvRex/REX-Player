package xyz.mpv.rex.ui.player.controls

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.ui.player.Decoder
import xyz.mpv.rex.ui.player.Panels
import xyz.mpv.rex.ui.player.PlayerActivity
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.VideoAspect
import dev.vivvvek.seeker.Segment

/**
 * Everything [RenderPlayerButton] needs that is not the button itself. Bundled so a region can pass it
 * straight through to [RegionRenderer] without repeating a dozen parameters per composable.
 */
data class PlayerButtonContext(
  val chapters: List<Segment>,
  val currentChapter: Int?,
  val isSpeedNonOne: Boolean,
  val currentZoom: Float,
  val aspect: VideoAspect,
  val mediaTitle: String?,
  val hideBackground: Boolean,
  val decoder: Decoder,
  val playbackSpeed: Float,
  val isSkippingSilence: Boolean = false,
  val onBackPress: () -> Unit,
  val onOpenSheet: (Sheets) -> Unit,
  val onOpenPanel: (Panels) -> Unit,
  val viewModel: PlayerViewModel,
  val activity: PlayerActivity,
  /** Centre transport renders smaller when the playback bar is docked at the bottom. */
  val isPlaybackControlsAtBottom: Boolean = false,
)

/**
 * Returns a visibility predicate matching the conditional guards inside [RenderPlayerButton], so
 * segmented button groups assign outer pill corners to the first and last *actually visible*
 * buttons instead of hidden/unavailable ones.
 */
@Composable
fun PlayerButtonContext.rememberButtonVisibility(isPortrait: Boolean): (PlayerButton) -> Boolean {
  val hasPlaylist = viewModel.hasPlaylistSupport()
  val hasActiveStop =
    if (!isPortrait) {
      viewModel.currentStopLineup.collectAsState().value.active != null
    } else {
      false
    }
  val hasVideoQualities = viewModel.availableVideoQualities.collectAsState().value.size > 1
  return remember(hasPlaylist, hasActiveStop, hasVideoQualities, isPortrait) {
    { button: PlayerButton ->
      when (button) {
        PlayerButton.NONE -> false
        PlayerButton.SHUFFLE,
        PlayerButton.PLAYLIST,
        -> hasPlaylist
        PlayerButton.CURRENT_CHAPTER -> !isPortrait && hasActiveStop
        PlayerButton.VIDEO_QUALITY -> hasVideoQualities
        else -> true
      }
    }
  }
}

/** Renders [button] through [RenderPlayerButton] with the region's shared [context]. */
@Composable
fun PlayerButtonContext.Render(
  button: PlayerButton,
  isPortrait: Boolean,
  buttonSize: Dp = 38.dp,
  interactive: Boolean = true,
) {
  RenderPlayerButton(
    button = button,
    chapters = chapters,
    currentChapter = currentChapter,
    isPortrait = isPortrait,
    isSpeedNonOne = isSpeedNonOne,
    currentZoom = currentZoom,
    aspect = aspect,
    mediaTitle = mediaTitle,
    hideBackground = hideBackground,
    decoder = decoder,
    playbackSpeed = playbackSpeed,
    isSkippingSilence = isSkippingSilence,
    onBackPress = onBackPress,
    onOpenSheet = onOpenSheet,
    onOpenPanel = onOpenPanel,
    viewModel = viewModel,
    activity = activity,
    buttonSize = buttonSize,
    interactive = interactive,
    isPlaybackControlsAtBottom = isPlaybackControlsAtBottom,
  )
}
