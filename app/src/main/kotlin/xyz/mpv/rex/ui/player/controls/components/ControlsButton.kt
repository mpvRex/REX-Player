package xyz.mpv.rex.ui.player.controls.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CatchingPokemon
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.surfaceColors
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.player.controls.LocalPlayerButtonsClickEvent
import xyz.mpv.rex.ui.motion.RexPress
import xyz.mpv.rex.ui.theme.spacing
import org.koin.compose.koinInject

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

val LocalInControlsDock = staticCompositionLocalOf { false }

/**
 * Optional shape override supplied by a segmented group so each button inside the group
 * draws its own connected corners (full outer corners, tighter inner corners).
 */
val LocalControlsButtonShape = staticCompositionLocalOf<RoundedCornerShape?> { null }

/** Corner radius applied to facing edges of adjacent buttons inside a segmented group. */
val SegmentedInnerCornerRadius: Dp = 6.dp

/** Gap between adjacent buttons inside a segmented group. */
val SegmentedItemGap: Dp = 2.dp

/**
 * Computes the connected-group corner shape for an item at [index] in a group of [count] items.
 * Outer edges follow [outerRadius]; edges facing a sibling flatten to [innerRadius].
 */
fun segmentedButtonShape(
  index: Int,
  count: Int,
  outerRadius: Dp,
  innerRadius: Dp = minOf(outerRadius, SegmentedInnerCornerRadius),
): RoundedCornerShape {
  val start = if (index == 0) outerRadius else innerRadius
  val end = if (index == count - 1) outerRadius else innerRadius
  return RoundedCornerShape(
    topStart = start,
    bottomStart = start,
    topEnd = end,
    bottomEnd = end,
  )
}

/**
 * Connected button group with no outer container background and no extra padding.
 * Each child renders its own surface with a position-aware shape via [LocalControlsButtonShape].
 */
@Composable
fun SegmentedControlsGroup(
  modifier: Modifier = Modifier,
  content: @Composable RowScope.() -> Unit,
) {
  CompositionLocalProvider(LocalInControlsDock provides false) {
    Row(
      modifier = modifier.heightIn(min = ControlStyle.CAPSULE_HEIGHT),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(SegmentedItemGap),
      content = content,
    )
  }
}

@Suppress("ModifierClickableOrder")
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ControlsButton(
  icon: ImageVector,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onDoubleClick: (() -> Unit)? = null,
  onLongClick: (() -> Unit)? = null,
  title: String? = null,
  color: Color? = null,
  isActive: Boolean = false,
  enabled: Boolean = true,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val appearancePreferences = koinInject<AppearancePreferences>()
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val style = LocalControlStyle.current
  val inDock = LocalInControlsDock.current
  val clickEvent = LocalPlayerButtonsClickEvent.current

  // Standalone buttons use the same radius as capsules: they are the same 42dp height, so only that
  // makes the "maximum radius" setting render a true pill everywhere. Inset by 4dp they looked
  // visibly less rounded next to a grouped capsule.
  val buttonShape = LocalControlsButtonShape.current ?: style.shape

  val colors = style.surfaceColors(inDock = inDock, useGlass = enableGlass, matchTheme = matchTheme)
  val hideBackground = !style.showBackground

  val activeSurfaceColor = when {
    hideBackground -> Color.Transparent
    enableGlass -> Color.White.copy(alpha = 0.20f * style.backgroundOpacity)
    matchTheme -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f * style.backgroundOpacity)
    else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.90f * style.backgroundOpacity)
  }

  val activeContentColor = when {
    enableGlass -> Color.White
    matchTheme -> {
      if (hideBackground) MaterialTheme.colorScheme.secondary
      else MaterialTheme.colorScheme.onSecondaryContainer
    }
    else -> MaterialTheme.colorScheme.primary
  }

  val activeBorderAlpha = if (style.showBorder) style.borderOpacity else 0f
  val activeBorderColor = when {
    hideBackground || activeBorderAlpha <= 0f -> null
    enableGlass -> BorderStroke(1.dp, Color.White.copy(alpha = 0.35f * activeBorderAlpha))
    matchTheme -> BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f * activeBorderAlpha))
    else -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f * activeBorderAlpha))
  }

  val normalSurfaceColor = colors.surface

  val normalContentColor = color ?: colors.content

  val normalBorderColor = colors.border

  val surfaceColor = if (isActive) activeSurfaceColor else normalSurfaceColor
  val contentColor = if (isActive) activeContentColor else normalContentColor
  val border = if (isActive) activeBorderColor else normalBorderColor

  val glassModifier = if (colors.useGlass) {
    Modifier.glassSurface(
      shape = buttonShape,
      backgroundColor = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else colors.glassBackground,
      borderColor = if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else colors.glassBorder,
      borderWidth = 1.dp,
      outerShadowColor = Color.Black.copy(alpha = 0.00f),
      outerShadowBlur = 0.dp,
      outerShadowOffsetX = 0.dp,
      outerShadowOffsetY = 0.dp,
      innerHighlightColor = Color.White.copy(alpha = 0.35f),
      innerHighlightBlur = 5.dp,
      innerHighlightOffsetX = (-2).dp,
      innerHighlightOffsetY = (-2).dp,
      innerShadowColor = Color.Black.copy(alpha = 0.35f),
      innerShadowBlur = 5.dp,
      innerShadowOffsetX = 2.dp,
      innerShadowOffsetY = 2.dp
    )
  } else {
    Modifier
  }

  Surface(
    modifier =
      modifier
        .then(glassModifier)
        .clip(buttonShape)
        .then(
          if (enabled) {
            Modifier
              .combinedClickable(
                onClick = {
                  clickEvent()
                  onClick()
                },
                onDoubleClick = onDoubleClick?.let {
                  {
                    clickEvent()
                    it()
                  }
                },
                onLongClick = onLongClick,
                interactionSource = interactionSource,
                indication = ripple(),
              )
              .then(RexPress.pressScaleModifier(interactionSource, RexPress.SCALE_SMALL_TARGET))
          } else {
            Modifier
          }
        ),
    shape = buttonShape,
    color = surfaceColor,
    contentColor = contentColor,
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
    border = border,
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      Icon(
        imageVector = icon,
        contentDescription = title,
        tint = if (hideBackground && isActive) normalContentColor else contentColor,
        modifier =
          Modifier
            .padding(MaterialTheme.spacing.smaller)
            .size(24.dp)
            .align(Alignment.Center),
      )

      if (hideBackground && isActive) {
        androidx.compose.foundation.layout.Box(
          modifier =
            Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 3.dp)
              .size(width = 12.dp, height = 2.dp)
              .clip(CircleShape)
              .background(normalContentColor),
        )
      }
    }
  }
}

@Composable
fun ControlsGroup(
  modifier: Modifier = Modifier,
  shape: RoundedCornerShape = LocalControlStyle.current.shape,
  content: @Composable RowScope.() -> Unit,
) {
  val appearancePreferences = koinInject<AppearancePreferences>()
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val style = LocalControlStyle.current

  val colors = style.surfaceColors(useGlass = enableGlass, matchTheme = matchTheme)
  val hideBackground = !style.showBackground

  val surfaceColor = colors.surface
  val contentColor = colors.content
  val borderColor = colors.border

  val glassModifier = if (colors.useGlass) {
    Modifier.glassSurface(
      shape = shape,
      backgroundColor = colors.glassBackground,
      borderColor = colors.glassBorder,
      borderWidth = 1.dp,
      outerShadowColor = Color.Black.copy(alpha = 0.00f),
      outerShadowBlur = 0.dp,
      outerShadowOffsetX = 0.dp,
      outerShadowOffsetY = 0.dp,
      innerHighlightColor = Color.White.copy(alpha = 0.35f),
      innerHighlightBlur = 5.dp,
      innerHighlightOffsetX = (-2).dp,
      innerHighlightOffsetY = (-2).dp,
      innerShadowColor = Color.Black.copy(alpha = 0.35f),
      innerShadowBlur = 5.dp,
      innerShadowOffsetX = 2.dp,
      innerShadowOffsetY = 2.dp
    )
  } else {
    Modifier
  }

  // One visual treatment for both backgrounds. With a background we always draw the Surface wrapper
  // so an empty group (one whose children draw their own active pills) still shows a single capsule
  // instead of each child painting its own. Without a background, children render bare.
  val glassSurfaceModifier =
    if (colors.useGlass) {
      Modifier.glassSurface(
        shape = shape,
        backgroundColor = colors.glassBackground,
        borderColor = colors.glassBorder,
        borderWidth = 1.dp,
        outerShadowColor = Color.Black.copy(alpha = 0.00f),
        outerShadowBlur = 0.dp,
        outerShadowOffsetX = 0.dp,
        outerShadowOffsetY = 0.dp,
        innerHighlightColor = Color.White.copy(alpha = 0.35f),
        innerHighlightBlur = 5.dp,
        innerHighlightOffsetX = (-2).dp,
        innerHighlightOffsetY = (-2).dp,
        innerShadowColor = Color.Black.copy(alpha = 0.35f),
        innerShadowBlur = 5.dp,
        innerShadowOffsetX = 2.dp,
        innerShadowOffsetY = 2.dp,
      )
    } else {
      Modifier
    }

  CompositionLocalProvider(LocalInControlsDock provides true) {
    if (hideBackground) {
      Row(
        modifier = modifier.height(ControlStyle.CAPSULE_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
        content = content,
      )
    } else {
      Surface(
        modifier = modifier
          .height(ControlStyle.CAPSULE_HEIGHT)
          .then(glassSurfaceModifier),
        shape = shape,
        color = surfaceColor,
        contentColor = contentColor,
        border = borderColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
          content = content,
        )
      }
    }
  }
}

@Preview
@Composable
private fun PreviewControlsButton() {
  ControlsButton(
    Icons.Default.CatchingPokemon,
    onClick = {},
  )
}

