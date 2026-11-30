/*
 * PROTOTYPE — right-side sheet replacing the bottom sheet for a single sheet (Playback Speed).
 * Landscape: square panel flush to the right edge, resizable via its side grip (280dp .. 85%),
 * so the video stays visible. Portrait: falls back to the existing bottom sheet.
 * No back-stack, no multi-sheet plumbing — this is just to review the look on device.
 */
package xyz.mpv.rex.ui.player.controls.components

import android.content.res.Configuration.ORIENTATION_PORTRAIT
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Vertical grip on the side sheet's inner edge. Drag sideways to resize, release past the minimum
 * to dismiss. Transparent so it reads as panel edge, not as a chrome element.
 */
@Composable
private fun ResizeHandle(
  onDrag: (Float) -> Unit,
  isAtMinimum: () -> Boolean,
  onDismissRequest: () -> Unit,
) {
  Box(
    modifier =
      Modifier
        .fillMaxHeight()
        .width(16.dp)
        .pointerInput(Unit) {
          // -1 = undecided, 1 = widening (left), 0 = starving for width (right)
          var direction = -1
          detectHorizontalDragGestures(
            onDragStart = { direction = -1 },
            onDragEnd = {
              // Flinged right while already at the minimum width => user wants it gone.
              if (direction == 0 && isAtMinimum()) onDismissRequest()
            },
          ) { change, dragAmount ->
            change.consume()
            if (dragAmount != 0f) direction = if (dragAmount < 0f) 1 else 0
            onDrag(dragAmount)
          }
        },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier =
        Modifier
          .size(width = 4.dp, height = 44.dp)
          .clip(RoundedCornerShape(2.dp))
          .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)),
    )
  }
}

@Composable
private fun SideSheetHeader(
  title: String,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    IconButton(onClick = onDismissRequest, modifier = Modifier.size(40.dp)) {
      Icon(
        imageVector = Icons.Default.Close,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

/**
 * Horizontal grip that sits above the portrait panel. Drag up to grow, down to shrink; release
 * while clamped at the minimum to dismiss. Mirrors [ResizeHandle] for the other axis.
 */
@Composable
private fun ResizeHandleVertical(
  onDrag: (Float) -> Unit,
  isAtMinimum: () -> Boolean,
  onDismissRequest: () -> Unit,
) {
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .height(20.dp)
        .pointerInput(Unit) {
          // -1 = undecided, 1 = growing (up), 0 = starving for height (down)
          var direction = -1
          detectVerticalDragGestures(
            onDragStart = { direction = -1 },
            onDragEnd = {
              if (direction == 0 && isAtMinimum()) onDismissRequest()
            },
          ) { change, dragAmount ->
            change.consume()
            if (dragAmount != 0f) direction = if (dragAmount < 0f) 1 else 0
            onDrag(dragAmount)
          }
        },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier =
        Modifier
          .size(width = 44.dp, height = 4.dp)
          .clip(RoundedCornerShape(2.dp))
          .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)),
    )
  }
}

/**
 * Landscape side sheet / portrait bottom sheet. Callers pass the same content; only the chrome differs.
 */
@Composable
fun PlayerSideSheet(
  title: String,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable (dismiss: () -> Unit) -> Unit,
) {
  if (LocalConfiguration.current.orientation == ORIENTATION_PORTRAIT) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenHeightDp = configuration.screenHeightDp.dp
    // Same bounds as landscape: free resize, flush to the edge, square.
    val maxSheetHeight = screenHeightDp * 0.92f
    val minSheetHeight = 240.dp.coerceAtMost(maxSheetHeight)

    var sheetHeightDp by remember(screenHeightDp) {
      mutableFloatStateOf((screenHeightDp * 0.55f).coerceIn(minSheetHeight, maxSheetHeight).value)
    }

    Dialog(
      onDismissRequest = onDismissRequest,
      properties =
        DialogProperties(
          usePlatformDefaultWidth = false,
          dismissOnBackPress = true,
          dismissOnClickOutside = true,
          decorFitsSystemWindows = false,
        ),
    ) {
      (LocalView.current.parent as? DialogWindowProvider)?.window?.let { window ->
        window.setDimAmount(0.35f)
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes.layoutInDisplayCutoutMode =
          android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        WindowInsetsControllerCompat(window, window.decorView).apply {
          hide(WindowInsetsCompat.Type.systemBars())
          systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
      }

      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical)),
        contentAlignment = Alignment.BottomCenter,
      ) {
        Box(
          modifier =
            Modifier
              .fillMaxSize()
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismissRequest,
              ),
        )

        Column(
          modifier = Modifier.fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          // Top grip lives outside the panel, exactly like the landscape side grip.
          ResizeHandleVertical(
            onDrag = { deltaY ->
              val next = sheetHeightDp - with(density) { deltaY.toDp().value }
              sheetHeightDp = next.coerceIn(minSheetHeight.value, maxSheetHeight.value)
            },
            isAtMinimum = { sheetHeightDp <= minSheetHeight.value + 1f },
            onDismissRequest = onDismissRequest,
          )

          Surface(
            modifier =
              modifier
                .fillMaxWidth()
                .height(sheetHeightDp.dp),
            // Square and flush to the bottom edge, matching the landscape panel.
            shape = RectangleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              SideSheetHeader(title = title, onDismissRequest = onDismissRequest)
              content(onDismissRequest)
            }
          }
        }
      }
    }
    return
  }

  Dialog(
    onDismissRequest = onDismissRequest,
    properties =
      DialogProperties(
        usePlatformDefaultWidth = false,
        dismissOnBackPress = true,
        dismissOnClickOutside = true,
        decorFitsSystemWindows = false,
      ),
  ) {
    (LocalView.current.parent as? DialogWindowProvider)?.window?.let { window ->
      window.setDimAmount(0.35f)
      window.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
      window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
      // The Dialog is a separate Window. Without this it inherits the *activity's* decor-fits
      // setting and shows its own status/nav bars, which is what made them pop back in.
      WindowCompat.setDecorFitsSystemWindows(window, false)
      window.attributes.layoutInDisplayCutoutMode =
        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
      WindowInsetsControllerCompat(window, window.decorView).apply {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      // Resizable: user drags the left edge between these bounds.
      val density = LocalDensity.current
      val maxSheetWidth = maxWidth * 0.85f
      val minSheetWidth = 280.dp.coerceAtMost(maxSheetWidth)
      val screenWidthPx = with(density) { maxWidth.toPx() }

      // Starts at the MX Player-ish proportion, clamped into the allowed range.
      var sheetWidthDp by remember(screenWidthPx) {
        mutableFloatStateOf((maxWidth * 0.42f).coerceIn(minSheetWidth, maxSheetWidth).value)
      }

      Box(
        modifier =
          Modifier
            .fillMaxSize()
            .windowInsetsPadding(
              WindowInsets.systemBars.only(WindowInsetsSides.Vertical + WindowInsetsSides.End),
            ),
        contentAlignment = Alignment.CenterEnd,
      ) {
        Box(
          modifier =
            Modifier
              .fillMaxSize()
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismissRequest,
              ),
        )

        Row(
          modifier = Modifier.fillMaxHeight(),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          // Sideways drag handle on the inner edge. Dragging left widens the sheet, right shrinks it.
          ResizeHandle(
            onDrag = { deltaX ->
              val next = sheetWidthDp - with(density) { deltaX.toDp().value }
              sheetWidthDp = next.coerceIn(minSheetWidth.value, maxSheetWidth.value)
            },
            isAtMinimum = { sheetWidthDp <= minSheetWidth.value + 1f },
            onDismissRequest = onDismissRequest,
          )

          Surface(
            modifier =
              modifier
                .width(sheetWidthDp.dp)
                .fillMaxHeight(),
            shape = RectangleShape,
            // Slightly translucent so the video still reads behind the panel.
            color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
          ) {
            Column(modifier = Modifier.fillMaxSize()) {
              SideSheetHeader(title = title, onDismissRequest = onDismissRequest)
              content(onDismissRequest)
            }
          }
        }
      }
    }
  }
}
