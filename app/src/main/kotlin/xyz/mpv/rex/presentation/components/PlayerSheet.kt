@file:Suppress("DEPRECATION")

package xyz.mpv.rex.presentation.components

import android.annotation.SuppressLint
import android.content.res.Configuration.ORIENTATION_PORTRAIT
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koin.compose.koinInject
import xyz.mpv.rex.preferences.PlayerPreferences

private val sheetAnimationSpec = tween<Float>(350)

/** Fill shared by every player panel so all surfaces read as one system. */
private const val SHEET_FILL_ALPHA = 0.85f

/**
 * The standard player panel.
 *
 * Landscape docks it to the right edge; portrait docks it to the bottom edge. Both are square,
 * flush to the screen edge, 85% opaque, and resizable by an exterior grip (side grip in
 * landscape, top grip in portrait) so the video stays visible while adjusting.
 *
 * [headerTitle] is optional: sheets that draw their own heading pass null and keep the chrome bare.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@SuppressLint("ConfigurationScreenWidthHeight")
@Composable
fun PlayerSheet(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  tonalElevation: Dp = 2.dp,
  customMaxWidth: Dp? = null,
  customMaxHeight: Dp? = null,
  surfaceColor: Color? = null,
  headerTitle: String? = null,
  headerIcon: ImageVector? = null,
  content: @Composable (() -> Unit) -> Unit,
) {
  val sheetColor = surfaceColor ?: MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = SHEET_FILL_ALPHA)
  val isPortrait = LocalConfiguration.current.orientation == ORIENTATION_PORTRAIT

  var backdropAlpha by remember { mutableFloatStateOf(0f) }
  val scrimAlpha by animateFloatAsState(backdropAlpha, animationSpec = sheetAnimationSpec, label = "scrim")

  val dismiss: () -> Unit = onDismissRequest

  // Scrim and tap-to-dismiss are siblings, not nested. As children of a clickable Box they would
  // be drawn above its pointer input, so taps inside the panel reach the background and dismiss it.
  Box(
    modifier = Modifier.fillMaxSize(),
    contentAlignment = if (isPortrait) Alignment.BottomCenter else Alignment.CenterEnd,
  ) {
    Box(
      modifier =
        Modifier
          .matchParentSize()
          .background(Color.Black.copy(scrimAlpha * 0.5f))
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = dismiss,
          ),
    )
    LaunchedEffect(Unit) { backdropAlpha = 1f }

    if (isPortrait) {
      PortraitPanel(
        onDismissRequest = dismiss,
        modifier = modifier,
        tonalElevation = tonalElevation,
        color = sheetColor,
        maxHeight = customMaxHeight,
        headerTitle = headerTitle,
        headerIcon = headerIcon,
        content = content,
      )
    } else {
      LandscapePanel(
        onDismissRequest = dismiss,
        modifier = modifier,
        tonalElevation = tonalElevation,
        color = sheetColor,
        customMaxWidth = customMaxWidth,
        headerTitle = headerTitle,
        headerIcon = headerIcon,
        content = content,
      )
    }
  }
}

@Composable
private fun LandscapePanel(
  onDismissRequest: () -> Unit,
  modifier: Modifier,
  tonalElevation: Dp,
  color: Color,
  customMaxWidth: Dp?,
  headerTitle: String?,
  headerIcon: ImageVector?,
  content: @Composable (() -> Unit) -> Unit,
) {
  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val maxSheetWidth = customMaxWidth ?: (maxWidth * 0.85f).coerceAtMost(720.dp)
    val minSheetWidth = 280.dp.coerceAtMost(maxSheetWidth)
    val screenWidthPx = with(density) { maxWidth.toPx() }
    val screenWidth = maxWidth

    val playerPreferences = koinInject<PlayerPreferences>()

    var sheetWidthDp by remember(screenWidthPx) {
      // Restore the remembered width as a fraction of the screen so a resolution change cannot
      // pin the panel at a stale pixel size.
      val savedFraction = playerPreferences.playerSheetWidthFraction.get()
      val initial =
        if (savedFraction > 0f) {
          screenWidth * savedFraction
        } else {
          screenWidth * 0.42f
        }
      mutableFloatStateOf(initial.coerceIn(minSheetWidth, maxSheetWidth).value)
    }

    // Persist once the drag settles instead of on every frame.
    LaunchedEffect(sheetWidthDp) {
      if (screenWidth.value > 0f) {
        playerPreferences.playerSheetWidthFraction.set(sheetWidthDp / screenWidth.value)
      }
    }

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
      modifier =
        Modifier
          .align(Alignment.CenterEnd)
          .fillMaxHeight()
          .windowInsetsPadding(
            WindowInsets.systemBars.only(WindowInsetsSides.Vertical + WindowInsetsSides.End),
          ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ResizeGrip(
        horizontal = true,
        onDrag = { delta ->
          val next = sheetWidthDp - with(density) { delta.toDp().value }
          sheetWidthDp = next.coerceIn(minSheetWidth.value, maxSheetWidth.value)
        },
        isAtMinimum = { sheetWidthDp <= minSheetWidth.value + 1f },
        onDismissRequest = onDismissRequest,
      )

      Surface(
        modifier =
          modifier
            .width(sheetWidthDp.dp)
            .fillMaxHeight()
            .consumeTaps(),
        shape = RectangleShape,
        color = color,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = tonalElevation,
      ) {

        BackHandler(enabled = true, onBack = onDismissRequest)
        Column(modifier = Modifier.fillMaxSize()) {
          PlayerSheetHeader(headerIcon, headerTitle, onDismissRequest)
          content(onDismissRequest)
        }
      }
    }
  }
}

@Composable
private fun PortraitPanel(
  onDismissRequest: () -> Unit,
  modifier: Modifier,
  tonalElevation: Dp,
  color: Color,
  maxHeight: Dp?,
  headerTitle: String?,
  headerIcon: ImageVector?,
  content: @Composable (() -> Unit) -> Unit,
) {
  val density = LocalDensity.current
  val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
  val maxSheetHeight = maxHeight ?: (screenHeightDp * 0.92f)
  val minSheetHeight = 240.dp.coerceAtMost(maxSheetHeight)

  val playerPreferences = koinInject<PlayerPreferences>()

  var sheetHeightDp by remember(screenHeightDp) {
    // Independent of the landscape width: rotating does not carry one size into the other.
    val savedFraction = playerPreferences.playerSheetHeightFraction.get()
    val initial =
      if (savedFraction > 0f) {
        screenHeightDp * savedFraction
      } else {
        screenHeightDp * 0.55f
      }
    mutableFloatStateOf(initial.coerceIn(minSheetHeight, maxSheetHeight).value)
  }

  LaunchedEffect(sheetHeightDp) {
    if (screenHeightDp.value > 0f) {
      playerPreferences.playerSheetHeightFraction.set(sheetHeightDp / screenHeightDp.value)
    }
  }

  Box(
    modifier =
      Modifier
        .fillMaxSize()
        .clickable(
          interactionSource = remember { MutableInteractionSource() },
          indication = null,
          onClick = onDismissRequest,
        ),
    contentAlignment = Alignment.BottomCenter,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Vertical))
          .imePadding(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // Exterior grip, mirroring the landscape side grip.
      ResizeGrip(
        horizontal = false,
        onDrag = { delta ->
          val next = sheetHeightDp - with(density) { delta.toDp().value }
          sheetHeightDp = next.coerceIn(minSheetHeight.value, maxSheetHeight.value)
        },
        isAtMinimum = { sheetHeightDp <= minSheetHeight.value + 1f },
        onDismissRequest = onDismissRequest,
      )

      Surface(
        modifier =
          modifier
            .fillMaxWidth()
            .height(sheetHeightDp.dp)
            .consumeTaps(),
        shape = RectangleShape,
        color = color,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = tonalElevation,
      ) {

        BackHandler(enabled = true, onBack = onDismissRequest)
        Column(modifier = Modifier.fillMaxWidth()) {
          PlayerSheetHeader(headerIcon, headerTitle, onDismissRequest)
          content(onDismissRequest)
        }
      }
    }
  }
}

/** Optional title row. Sheets that draw their own heading pass null. */
@Composable
private fun PlayerSheetHeader(
  icon: ImageVector?,
  title: String?,
  onDismissRequest: () -> Unit,
) {
  if (title == null && icon == null) return
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(20.dp).padding(end = 8.dp),
      )
    }
    Text(
      text = title.orEmpty(),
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
 * Swallow taps on a panel surface so only the area around it dismisses. Without this the tap lands
 * on the scrim behind and closes the panel.
 */
private fun Modifier.consumeTaps(): Modifier =
  clickable(interactionSource = MutableInteractionSource(), indication = null, onClick = {})

/**
 * Outside-the-panel resize grip. [horizontal] = a vertical bar on the left edge (landscape);
 * otherwise a horizontal bar above the panel (portrait).
 */
@Composable
private fun ResizeGrip(
  horizontal: Boolean,
  onDrag: (Float) -> Unit,
  isAtMinimum: () -> Boolean,
  onDismissRequest: () -> Unit,
) {
  // Same bar in both themes: the grip floats over the video on a dim scrim, which stays dark
  // regardless of theme, so a light bar reads the same way in light mode as it does in dark.
  val gripColor = Color.White.copy(alpha = 0.6f)

  val gripModifier =
    if (horizontal) {
      Modifier
        .fillMaxHeight()
        .width(16.dp)
        .pointerInput(Unit) {
          var direction = -1
          detectHorizontalDragGestures(
            onDragStart = { direction = -1 },
            onDragEnd = { if (direction == 0 && isAtMinimum()) onDismissRequest() },
          ) { change, dragAmount ->
            change.consume()
            if (dragAmount != 0f) direction = if (dragAmount < 0f) 1 else 0
            onDrag(dragAmount)
          }
        }
    } else {
      Modifier
        .fillMaxWidth()
        .height(20.dp)
        .pointerInput(Unit) {
          var direction = -1
          detectVerticalDragGestures(
            onDragStart = { direction = -1 },
            onDragEnd = { if (direction == 0 && isAtMinimum()) onDismissRequest() },
          ) { change, dragAmount ->
            change.consume()
            if (dragAmount != 0f) direction = if (dragAmount < 0f) 1 else 0
            onDrag(dragAmount)
          }
        }
    }

  Box(modifier = gripModifier, contentAlignment = Alignment.Center) {
    Box(
      modifier =
        Modifier
          .then(
            if (horizontal) Modifier.size(width = 4.dp, height = 44.dp)
            else Modifier.size(width = 44.dp, height = 4.dp),
          )
          .clip(RoundedCornerShape(2.dp))
          .background(gripColor),
    )
  }
}
