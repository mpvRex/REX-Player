package xyz.mpv.rex.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.PlayerLayoutOps
import xyz.mpv.rex.preferences.RegionLayout
import xyz.mpv.rex.preferences.getPlayerButtonLabel
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.PlayerViewModel.LayoutSelection
import xyz.mpv.rex.ui.theme.spacing

/**
 * Full-screen layout editor overlaying the paused video frame with an inert replica of the player
 * controls, an unused-button palette on the left, and move/remove controls on the right.
 */
@Composable
fun LayoutEditorHost(
  viewModel: PlayerViewModel,
  appearancePreferences: AppearancePreferences,
  snapshot: LayoutEditorSnapshot,
  gradientOpacity: Float = 1f,
) {
  // Seed TOP_LEFT if legacy layout had no nodes there so its buttons are selectable/movable.
  val initialLayout =
    remember(snapshot.layout) {
      if (snapshot.layout[LayoutRegion.TOP_LEFT].isEmpty) {
        val topLeftButtons = PlayerLayoutOps.parseCsv(appearancePreferences.topLeftControls.get())
        if (topLeftButtons.isEmpty()) {
          snapshot.layout
        } else {
          snapshot.layout.with(
            LayoutRegion.TOP_LEFT,
            RegionLayout(listOf(LayoutNode.Group(buttons = topLeftButtons))),
          )
        }
      } else {
        snapshot.layout
      }
    }
  var draftLayout by remember { mutableStateOf(initialLayout) }
  var draftStyle by remember { mutableStateOf(appearancePreferences.currentControlStyle()) }
  var selection by remember { mutableStateOf<LayoutSelection?>(null) }
  var pendingAddButton by remember { mutableStateOf<PlayerButton?>(null) }
  var isRemoveMode by remember { mutableStateOf(false) }
  val backdropInteraction = remember { MutableInteractionSource() }

  val unusedButtons =
    remember(draftLayout, snapshot.isPortrait) {
      PlayerLayoutOps.unusedButtonsForEditor(draftLayout, snapshot.isPortrait)
    }

  val selectedButton = selection?.button
  val canMoveLeft =
    selection != null &&
      selectedButton != null &&
      PlayerLayoutOps.canMoveButton(draftLayout, selection!!.region, selectedButton, -1)
  val canMoveRight =
    selection != null &&
      selectedButton != null &&
      PlayerLayoutOps.canMoveButton(draftLayout, selection!!.region, selectedButton, 1)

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
            )
            .clickable(
              interactionSource = backdropInteraction,
              indication = null,
              onClick = {
                selection = null
                pendingAddButton = null
                isRemoveMode = false
              },
            ),
      ) {
        PlayerControlsReplica(
          layout = draftLayout,
          selection = selection,
          isPortrait = snapshot.isPortrait,
          mediaTitle = snapshot.mediaTitle,
          buttonContext = snapshot.buttonContext,
          onSelect = { tapped ->
            pendingAddButton = null
            if (isRemoveMode) {
              val btn = tapped.button
              if (btn != null) {
                draftLayout =
                  PlayerLayoutOps.removeButtonInOrientation(draftLayout, tapped.region, btn)
              }
              selection = null
            } else {
              selection = tapped
            }
          },
          modifier = Modifier.fillMaxSize(),
        )

        Row(
          modifier =
            Modifier
              .align(Alignment.CenterStart)
              .padding(start = MaterialTheme.spacing.large),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          UnusedButtonsContainer(
            unusedButtons = unusedButtons,
            selectedButton = pendingAddButton,
            onButtonClick = { button ->
              isRemoveMode = false
              selection = null
              pendingAddButton = if (pendingAddButton == button) null else button
            },
          )

          pendingAddButton?.let { button ->
            RegionPickerCard(
              button = button,
              isPortrait = snapshot.isPortrait,
              onSelectRegion = { targetRegion ->
                val (nextLayout, groupId) =
                  PlayerLayoutOps.addButtonToRegion(draftLayout, targetRegion, button)
                draftLayout = nextLayout
                selection = LayoutSelection(targetRegion, groupId, button)
                pendingAddButton = null
              },
            )
          }
        }

        Column(
          modifier =
            Modifier
              .align(Alignment.CenterEnd)
              .padding(end = MaterialTheme.spacing.large),
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          RightSideMoverBar(
            canMoveLeft = canMoveLeft,
            canMoveRight = canMoveRight,
            onMoveLeft = {
              val sel = selection ?: return@RightSideMoverBar
              val btn = sel.button ?: return@RightSideMoverBar
              draftLayout = PlayerLayoutOps.moveButton(draftLayout, sel.region, btn, -1)
            },
            onMoveRight = {
              val sel = selection ?: return@RightSideMoverBar
              val btn = sel.button ?: return@RightSideMoverBar
              draftLayout = PlayerLayoutOps.moveButton(draftLayout, sel.region, btn, 1)
            },
          )

          RightSideRemoveButton(
            isActive = isRemoveMode,
            onClick = {
              isRemoveMode = !isRemoveMode
              if (isRemoveMode) {
                selection = null
                pendingAddButton = null
              }
            },
          )
        }
      }
    }
  }
}

@Composable
private fun UnusedButtonsContainer(
  unusedButtons: List<PlayerButton>,
  selectedButton: PlayerButton?,
  onButtonClick: (PlayerButton) -> Unit,
  modifier: Modifier = Modifier,
) {
  val containerInteraction = remember { MutableInteractionSource() }
  Surface(
    modifier =
      modifier
        .width(222.dp)
        .heightIn(max = 180.dp)
        .clickable(
          interactionSource = containerInteraction,
          indication = null,
          onClick = {},
        ),
    shape = RoundedCornerShape(16.dp),
    color = Color(0xFF1C1C1E).copy(alpha = 0.82f),
    contentColor = Color.White,
    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
  ) {
    if (unusedButtons.isEmpty()) {
      Box(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = stringResource(R.string.player_layout_editor_empty_region),
          style = MaterialTheme.typography.bodySmall,
          color = Color.White.copy(alpha = 0.65f),
        )
      }
    } else {
      LazyVerticalGrid(
        columns = GridCells.Fixed(5),
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        items(unusedButtons, key = { it.name }) { button ->
          UnusedButtonTile(
            button = button,
            selected = button == selectedButton,
            onClick = { onButtonClick(button) },
          )
        }
      }
    }
  }
}

@Composable
private fun UnusedButtonTile(
  button: PlayerButton,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val label = getPlayerButtonLabel(button)
  val shape = RoundedCornerShape(10.dp)
  val bg =
    if (selected) {
      MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    } else {
      Color.White.copy(alpha = 0.10f)
    }
  val border =
    if (selected) {
      BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
      BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
    }

  Surface(
    modifier = Modifier.size(38.dp).clip(shape),
    onClick = onClick,
    shape = shape,
    color = bg,
    contentColor = Color.White,
    border = border,
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
  ) {
    Box(contentAlignment = Alignment.Center) {
      when (button) {
        PlayerButton.AB_LOOP -> {
          Text(
            text = stringResource(R.string.ab_loop_short),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
          )
        }
        else -> {
          Icon(
            imageVector = button.icon,
            contentDescription = label,
            modifier =
              Modifier
                .size(20.dp)
                .then(if (button == PlayerButton.VERTICAL_FLIP) Modifier.rotate(90f) else Modifier),
          )
        }
      }
    }
  }
}

@Composable
private fun RegionPickerCard(
  button: PlayerButton,
  isPortrait: Boolean,
  onSelectRegion: (LayoutRegion) -> Unit,
  modifier: Modifier = Modifier,
) {
  val cardInteraction = remember { MutableInteractionSource() }
  val regions =
    if (isPortrait) {
      listOf(
        LayoutRegion.TOP_LEFT to R.string.player_layout_editor_region_top_left,
        LayoutRegion.PORTRAIT_BOTTOM to R.string.player_layout_editor_region_portrait_bottom,
      )
    } else {
      listOf(
        LayoutRegion.TOP_LEFT to R.string.player_layout_editor_region_top_left,
        LayoutRegion.TOP_RIGHT to R.string.player_layout_editor_region_top_right,
        LayoutRegion.BOTTOM_LEFT to R.string.player_layout_editor_region_bottom_left,
        LayoutRegion.BOTTOM_RIGHT to R.string.player_layout_editor_region_bottom_right,
      )
    }

  Surface(
    modifier =
      modifier
        .widthIn(min = 148.dp, max = 180.dp)
        .clickable(
          interactionSource = cardInteraction,
          indication = null,
          onClick = {},
        ),
    shape = RoundedCornerShape(16.dp),
    color = Color(0xFF1C1C1E).copy(alpha = 0.92f),
    contentColor = Color.White,
    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
  ) {
    Column(
      modifier = Modifier.padding(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = button.icon,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
          tint = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = getPlayerButtonLabel(button),
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      regions.forEach { (region, labelRes) ->
        val rowShape = RoundedCornerShape(10.dp)
        Surface(
          modifier = Modifier.fillMaxWidth().clip(rowShape),
          onClick = { onSelectRegion(region) },
          shape = rowShape,
          color = Color.White.copy(alpha = 0.10f),
          contentColor = Color.White,
          tonalElevation = 0.dp,
          shadowElevation = 0.dp,
        ) {
          Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun RightSideMoverBar(
  canMoveLeft: Boolean,
  canMoveRight: Boolean,
  onMoveLeft: () -> Unit,
  onMoveRight: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    modifier = modifier,
    shape = RoundedCornerShape(50),
    color = Color(0xFF1C1C1E).copy(alpha = 0.82f),
    contentColor = Color.White,
    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      IconButton(
        onClick = onMoveLeft,
        enabled = canMoveLeft,
        modifier = Modifier.size(40.dp),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
          contentDescription = stringResource(R.string.player_layout_editor_move_left),
          tint = Color.White.copy(alpha = if (canMoveLeft) 1f else 0.35f),
        )
      }
      IconButton(
        onClick = onMoveRight,
        enabled = canMoveRight,
        modifier = Modifier.size(40.dp),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
          contentDescription = stringResource(R.string.player_layout_editor_move_right),
          tint = Color.White.copy(alpha = if (canMoveRight) 1f else 0.35f),
        )
      }
    }
  }
}

@Composable
private fun RightSideRemoveButton(
  isActive: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(50)
  val bg =
    if (isActive) {
      MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
    } else {
      Color(0xFF1C1C1E).copy(alpha = 0.82f)
    }
  val border =
    if (isActive) {
      BorderStroke(1.5.dp, MaterialTheme.colorScheme.errorContainer)
    } else {
      BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
    }

  Surface(
    modifier = modifier.clip(shape),
    onClick = onClick,
    shape = shape,
    color = bg,
    contentColor = Color.White,
    border = border,
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.Delete,
        contentDescription = stringResource(R.string.player_layout_editor_remove),
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(0.dp))
      Text(
        text = stringResource(R.string.player_layout_editor_remove),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}
