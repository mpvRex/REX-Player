package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import xyz.mpv.rex.preferences.preference.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.surfaceColors
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.controls.components.ControlsButton
import xyz.mpv.rex.ui.player.controls.components.ControlsGroup
import xyz.mpv.rex.ui.theme.spacing

@Composable
fun TopLeftPlayerControlsLandscape(
  mediaTitle: String?,
  hideBackground: Boolean,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  viewModel: PlayerViewModel,
) {
  val appearancePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.AppearancePreferences>()
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val style = LocalControlStyle.current
  val playlistModeEnabled = viewModel.hasPlaylistSupport()
  val clickEvent = LocalPlayerButtonsClickEvent.current

  val contentColor = style.surfaceColors(inDock = true, useGlass = enableGlass, matchTheme = matchTheme).content

  ControlsGroup(
    modifier = Modifier.width(IntrinsicSize.Max).height(ControlStyle.CAPSULE_HEIGHT),
  ) {
    ControlsButton(
      icon = Icons.AutoMirrored.Default.ArrowBack,
      onClick = onBackPress,
      modifier = Modifier.size(38.dp),
    )

    if (!hideBackground) {
      Box(
        modifier = Modifier
          .width(1.dp)
          .height(16.dp)
          .background(
            if (enableGlass) Color.White.copy(alpha = 0.18f)
            else if (matchTheme) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
          )
      )
    }

    val titleInteractionSource = remember { MutableInteractionSource() }

    Box(
      modifier =
        Modifier
          .fillMaxHeight()
          .clip(RoundedCornerShape(ControlStyle.coerceRadius(style.cornerRadiusDp - 2f).dp))
          .clickable(
            interactionSource = titleInteractionSource,
            indication = ripple(bounded = true),
            enabled = playlistModeEnabled,
            onClick = {
              clickEvent()
              onOpenSheet(Sheets.Playlist)
            },
          )
          .padding(horizontal = 8.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          mediaTitle ?: "",
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.weight(1f, fill = false),
        )
        viewModel.getPlaylistInfo()?.let { playlistInfo ->
          Text(
            " • $playlistInfo",
            maxLines = 1,
            overflow = TextOverflow.Visible,
            style = MaterialTheme.typography.bodySmall,
            color = contentColor.copy(alpha = 0.75f),
          )
        }
      }
    }
  }
}

/**
 * Renders the landscape region [region] from its [LayoutNode] tree: explicit groups become capsules,
 * standalone nodes become bare buttons. An empty tree renders nothing.
 */
@Composable
fun LandscapeControlsRegion(
  region: LayoutRegion,
  nodes: List<LayoutNode>,
  context: PlayerButtonContext,
  buttonSize: Dp = 38.dp,
  horizontalAlignment: Alignment.Horizontal = Alignment.Start,
  isPortrait: Boolean = false,
) {
  RegionRenderer(
    region = region,
    nodes = nodes,
    isPortrait = isPortrait,
    horizontalAlignment = horizontalAlignment,
    isButtonVisible = context.rememberButtonVisibility(isPortrait),
    renderButton = { button, inDock ->
      context.Render(
        button,
        isPortrait = isPortrait,
        buttonSize = if (inDock) buttonSize else ControlStyle.CAPSULE_HEIGHT,
      )
    },
  )
}



