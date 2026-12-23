package xyz.mpv.rex.preferences

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.ui.theme.controlColor
import kotlinx.serialization.Serializable

/**
 * Visual style shared by every player control surface: capsules ([xyz.mpv.rex.ui.player.controls.components.ControlsGroup]),
 * standalone buttons, the current-chapter pill and the hand-built top-left region.
 *
 * Consumed through [LocalControlStyle]. The local is intentionally non-static so slider drags only
 * recompose the style's consumers instead of the whole player tree.
 */
@Serializable
data class ControlStyle(
  /** Corner radius in dp. [MAX_CORNER_RADIUS] on a [CAPSULE_HEIGHT] surface yields a full pill. */
  val cornerRadiusDp: Float = DEFAULT_CORNER_RADIUS_DP,
  /** Master switch for the control surface background (former `hidePlayerButtonsBackground`, inverted). */
  val showBackground: Boolean = true,
  /** Multiplier applied to every background mode's base alpha (standard, match-theme and glass). */
  val backgroundOpacity: Float = DEFAULT_BACKGROUND_OPACITY,
  /** Master switch for borders. */
  val showBorder: Boolean = true,
  /** Multiplier applied to the border alpha. */
  val borderOpacity: Float = DEFAULT_BORDER_OPACITY,
  /** When true, grouped buttons render as connected segmented pills instead of inside a single capsule. */
  val segmentedGroups: Boolean = false,
) {
  /** Corner radius as a Compose shape, recomputed only when the radius changes. */
  val shape: RoundedCornerShape
    get() = RoundedCornerShape(cornerRadiusDp.dp)

  /** True pill: a 50% rounded rect, i.e. the capsule form of a 42dp-height control. */
  val capsuleShape: RoundedCornerShape
    get() = RoundedCornerShape(percent = 50)

  companion object {
    /** Height of a capsule / standalone control. Half of it is a full pill. */
    val CAPSULE_HEIGHT = 42.dp
    const val MAX_CORNER_RADIUS = 21f
    const val DEFAULT_CORNER_RADIUS_DP = 21f
    const val DEFAULT_BACKGROUND_OPACITY = 0.55f
    const val DEFAULT_BORDER_OPACITY = 0.4f

    val Default = ControlStyle()

    fun coerceRadius(value: Float): Float = value.coerceIn(0f, MAX_CORNER_RADIUS)

    fun coerceOpacity(value: Float): Float = value.coerceIn(0f, 1f)
  }
}

/**
 * Non-static so a slider drag recomposes only the controls that read it.
 * Callers that need a scoped override (e.g. the More sheet) wrap their content in `CompositionLocalProvider`.
 */
val LocalControlStyle = compositionLocalOf { ControlStyle.Default }

/**
 * Resolved colors for a control surface. Derived from [ControlStyle] plus the user's Glass /
 * Match-theme preferences so [ControlsButton], [ControlsGroup], [CurrentChapter], the top-left
 * region and [RenderPlayerButton] can share a single source of truth.
 */
data class ControlSurfaceColors(
  val surface: Color,
  val content: Color,
  val border: androidx.compose.foundation.BorderStroke?,
  val useGlass: Boolean,
  /** Surface fill drawn by `glassSurface` instead of a Material `Surface`. */
  val glassBackground: Color,
  val glassBorder: Color,
)

/**
 * Computes the resolved surface colors for a control that is not in an "active"/pressed state.
 *
 * @param inDock controls that live inside a capsule draw no surface of their own.
 * @param forceBackground when true the background is drawn even if [ControlStyle.showBackground] is
 *   off (used by the More sheet chips, which sit on an opaque sheet surface).
 * @param useGlass whether Glass player controls are enabled.
 * @param matchTheme whether controls follow the app theme instead of the neutral player surface.
 */
@Composable
fun ControlStyle.surfaceColors(
  inDock: Boolean = false,
  forceBackground: Boolean = false,
  useGlass: Boolean = false,
  matchTheme: Boolean = false,
): ControlSurfaceColors {
  val showBg = (showBackground || forceBackground) && !inDock
  val hideBackground = !showBackground

  if (!showBg) {
    // Transparent surface: content must stay readable over the video.
    val content =
      when {
        matchTheme -> MaterialTheme.colorScheme.primary
        inDock -> if (hideBackground) controlColor else MaterialTheme.colorScheme.onSurface
        else -> controlColor
      }
    return ControlSurfaceColors(
      surface = Color.Transparent,
      content = content,
      border = null,
      useGlass = false,
      glassBackground = Color.Transparent,
      glassBorder = Color.Transparent,
    )
  }

  val alpha = ControlStyle.coerceOpacity(backgroundOpacity)
  val borderAlpha = if (showBorder) ControlStyle.coerceOpacity(borderOpacity) else 0f

  if (useGlass) {
    return ControlSurfaceColors(
      surface = Color.Transparent,
      content = Color.White,
      border = null,
      useGlass = true,
      glassBackground = Color.White.copy(alpha = 0.05f * alpha),
      glassBorder = Color.White.copy(alpha = 0.15f * borderAlpha),
    )
  }

  val surface =
    if (matchTheme) {
      MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f * alpha)
    } else {
      MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f * alpha)
    }
  val content =
    if (matchTheme) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
  val border =
    if (borderAlpha <= 0f) {
      null
    } else {
      androidx.compose.foundation.BorderStroke(
        1.dp,
        if (matchTheme) {
          MaterialTheme.colorScheme.primary.copy(alpha = 0.2f * borderAlpha)
        } else {
          MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f * borderAlpha)
        },
      )
    }

  return ControlSurfaceColors(
    surface = surface,
    content = content,
    border = border,
    useGlass = false,
    glassBackground = Color.Transparent,
    glassBorder = Color.Transparent,
  )
}

/** Convenience: the border width used by control surfaces. */
val controlBorderWidth: Dp = 1.dp
