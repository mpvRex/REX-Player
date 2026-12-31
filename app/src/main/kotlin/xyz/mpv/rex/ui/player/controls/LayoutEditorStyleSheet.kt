package xyz.mpv.rex.ui.player.controls

import android.content.res.Configuration.ORIENTATION_PORTRAIT
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.ui.theme.spacing

/** Same fill as every other player panel, so this reads as part of the same system. */
private const val STYLE_SHEET_FILL_ALPHA = 0.85f

/**
 * Floating Style sheet for the in-player layout editor.
 *
 * Unlike the other player sheets, this one deliberately does NOT draw a full-screen scrim and does
 * NOT cover the replica: the whole point of editing style here is to see the live buttons change
 * behind it. It floats as a rounded card docked to the bottom (portrait) or the right edge
 * (landscape), matching the More sheet's opaque fill, header and close affordance.
 */
@Composable
fun LayoutEditorStyleSheet(
  style: ControlStyle,
  onStyleChange: (ControlStyle) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
  enableGlass: Boolean? = null,
  onEnableGlassChange: ((Boolean) -> Unit)? = null,
) {
  val isPortrait = LocalConfiguration.current.orientation == ORIENTATION_PORTRAIT

  // Gentle entrance fade; no scrim fade because there is no scrim.
  var alpha by remember { mutableFloatStateOf(0f) }
  val contentAlpha by animateFloatAsState(alpha, animationSpec = tween(220), label = "styleSheetAlpha")

  val cardShape = RoundedCornerShape(20.dp)

  Box(modifier = modifier.fillMaxSize()) {
    // Tap outside the card only. The rest of the editor stays visible and interactive beneath it,
    // so the replica buttons remain on screen while the sheet is open.
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onDismiss,
          ),
    )

    LaunchedEffect(Unit) { alpha = 1f }

    Surface(
      modifier =
        Modifier
          .align(if (isPortrait) Alignment.BottomCenter else Alignment.CenterEnd)
          .padding(MaterialTheme.spacing.medium)
          .widthIn(max = 360.dp)
          .heightIn(max = 320.dp)
          .alpha(contentAlpha),
      shape = cardShape,
      color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = STYLE_SHEET_FILL_ALPHA),
      contentColor = MaterialTheme.colorScheme.onSurface,
      tonalElevation = 6.dp,
      shadowElevation = 12.dp,
    ) {
      // Swallow taps on the card so they don't reach the dismiss layer beneath and close it.
      Column(
        modifier =
          Modifier
            .clickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              onClick = {},
            )
            .padding(bottom = MaterialTheme.spacing.small),
      ) {
        StyleSheetHeader(onDismiss)
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = MaterialTheme.spacing.medium),
        ) {
          StyleControls(
            style = style,
            onStyleChange = onStyleChange,
            enableGlass = enableGlass,
            onEnableGlassChange = onEnableGlassChange,
          )
        }
      }
    }
  }
}

/** Mirrors [xyz.mpv.rex.presentation.components.PlayerSheet]'s header for a consistent look. */
@Composable
private fun StyleSheetHeader(onDismiss: () -> Unit) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = Icons.Filled.Palette,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(20.dp).padding(end = 8.dp),
    )
    Text(
      text = stringResource(R.string.player_layout_editor_tab_style),
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.weight(1f),
    )
    IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
      Icon(
        imageVector = Icons.Default.Close,
        contentDescription = stringResource(R.string.player_layout_editor_close),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}
