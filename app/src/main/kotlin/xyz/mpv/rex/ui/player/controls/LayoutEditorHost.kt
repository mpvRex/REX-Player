package xyz.mpv.rex.ui.player.controls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LinkOff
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
  // Seed TOP_LEFT and CENTER if legacy layout had no nodes there so their buttons are editable.
  val initialLayout =
    remember(snapshot.layout, snapshot.isPortrait) {
      var seeded = snapshot.layout
      if (seeded[LayoutRegion.TOP_LEFT].nodes.isEmpty()) {
        val topLeftButtons = PlayerLayoutOps.parseCsv(appearancePreferences.topLeftControls.get())
        if (topLeftButtons.isNotEmpty()) {
          seeded =
            seeded.with(
              LayoutRegion.TOP_LEFT,
              RegionLayout(listOf(LayoutNode.Group(buttons = topLeftButtons))),
            )
        }
      }
      val mediaButtons =
        setOf(
          PlayerButton.MEDIA_PREVIOUS,
          PlayerButton.MEDIA_PLAY_PAUSE,
          PlayerButton.MEDIA_NEXT,
        )
      val placedInOrientation =
        if (snapshot.isPortrait) {
          seeded[LayoutRegion.TOP_LEFT].allButtons() +
            seeded[LayoutRegion.CENTER].allButtons() +
            seeded[LayoutRegion.PORTRAIT_BOTTOM].allButtons()
        } else {
          listOf(
            LayoutRegion.TOP_LEFT,
            LayoutRegion.TOP_RIGHT,
            LayoutRegion.CENTER,
            LayoutRegion.BOTTOM_LEFT,
            LayoutRegion.BOTTOM_RIGHT,
          ).flatMap { seeded[it].allButtons() }
        }
      if (seeded[LayoutRegion.CENTER].nodes.isEmpty() && placedInOrientation.none { it in mediaButtons }) {
        seeded = seeded.with(LayoutRegion.CENTER, PlayerLayoutOps.defaultCenterRegion())
      }
      seeded
    }
  val initialStyle = remember { appearancePreferences.currentControlStyle() }
  var draftLayout by remember { mutableStateOf(initialLayout) }
  var draftStyle by remember { mutableStateOf(initialStyle) }
  var selection by remember { mutableStateOf<LayoutSelection?>(null) }
  var pendingAddItem by remember { mutableStateOf<PendingPaletteItem?>(null) }
  var isRemoveMode by remember { mutableStateOf(false) }
  var showStyleSheet by remember { mutableStateOf(false) }
  val backdropInteraction = remember { MutableInteractionSource() }

  val unusedButtons =
    remember(draftLayout, snapshot.isPortrait) {
      PlayerLayoutOps.unusedButtonsForEditor(draftLayout, snapshot.isPortrait)
    }

  val activeSelection = selection
  val selectedButton = activeSelection?.button
  val canMoveLeft =
    when {
      activeSelection == null -> false
      selectedButton != null ->
        PlayerLayoutOps.canMoveButtonInEditor(draftLayout, activeSelection.region, selectedButton, -1)
      else ->
        PlayerLayoutOps.canMoveNodeInEditor(draftLayout, activeSelection.region, activeSelection.nodeId, -1)
    }
  val canMoveRight =
    when {
      activeSelection == null -> false
      selectedButton != null ->
        PlayerLayoutOps.canMoveButtonInEditor(draftLayout, activeSelection.region, selectedButton, 1)
      else ->
        PlayerLayoutOps.canMoveNodeInEditor(draftLayout, activeSelection.region, activeSelection.nodeId, 1)
    }
  val selectedGroupId: String? =
    when {
      activeSelection == null -> null
      selectedButton != null ->
        PlayerLayoutOps.findGroupIdForButton(draftLayout, activeSelection.region, selectedButton)
      else ->
        draftLayout[activeSelection.region].nodes
          .firstOrNull { it is LayoutNode.Group && it.id == activeSelection.nodeId }
          ?.id
    }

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
                pendingAddItem = null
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
            pendingAddItem = null
            if (isRemoveMode) {
              val btn = tapped.button
              draftLayout =
                if (btn != null) {
                  PlayerLayoutOps.removeButtonInOrientation(draftLayout, tapped.region, btn)
                } else {
                  PlayerLayoutOps.removeNodeInOrientation(draftLayout, tapped.region, tapped.nodeId)
                }
              selection = null
            } else {
              selection = tapped
            }
          },
          modifier = Modifier.fillMaxSize(),
        )

        val leftPanelModifier =
          if (snapshot.isPortrait) {
            Modifier
              .align(Alignment.BottomStart)
              .padding(start = MaterialTheme.spacing.medium, bottom = 84.dp)
          } else {
            Modifier
              .align(Alignment.CenterStart)
              .padding(start = MaterialTheme.spacing.large)
          }
        val rightPanelModifier =
          if (snapshot.isPortrait) {
            Modifier
              .align(Alignment.BottomEnd)
              .padding(end = MaterialTheme.spacing.medium, bottom = 84.dp)
          } else {
            Modifier
              .align(Alignment.CenterEnd)
              .padding(end = MaterialTheme.spacing.large)
          }

        Row(
          modifier = leftPanelModifier,
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          UnusedButtonsContainer(
            unusedButtons = unusedButtons,
            selectedItem = pendingAddItem,
            isPortrait = snapshot.isPortrait,
            onItemClick = { item ->
              isRemoveMode = false
              selection = null
              pendingAddItem = if (pendingAddItem == item) null else item
            },
          )

          pendingAddItem?.let { item ->
            RegionPickerCard(
              item = item,
              isPortrait = snapshot.isPortrait,
              onSelectRegion = { targetRegion ->
                when (item) {
                  PendingPaletteItem.Group -> {
                    val (nextLayout, groupId) =
                      PlayerLayoutOps.addEmptyGroup(draftLayout, targetRegion)
                    draftLayout = nextLayout
                    selection = LayoutSelection(targetRegion, groupId, null)
                  }
                  is PendingPaletteItem.Button -> {
                    val (nextLayout, nodeId) =
                      PlayerLayoutOps.addButtonToRegion(draftLayout, targetRegion, item.button)
                    draftLayout = nextLayout
                    selection = LayoutSelection(targetRegion, nodeId, item.button)
                  }
                }
                pendingAddItem = null
              },
            )
          }
        }

        Column(
          modifier = rightPanelModifier,
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          RightSideStyleButton(
            isActive = showStyleSheet,
            onClick = { showStyleSheet = !showStyleSheet },
          )

          RightSideMoverBar(
            canMoveLeft = canMoveLeft,
            canMoveRight = canMoveRight,
            onMoveLeft = {
              val sel = selection ?: return@RightSideMoverBar
              val btn = sel.button
              if (btn != null) {
                val (nextLayout, nextNodeId) =
                  PlayerLayoutOps.moveButtonInEditor(draftLayout, sel.region, btn, -1)
                draftLayout = nextLayout
                if (nextNodeId != null) selection = sel.copy(nodeId = nextNodeId)
              } else {
                val idx = draftLayout[sel.region].nodes.indexOfFirst { it.id == sel.nodeId }
                if (idx > 0) {
                  draftLayout = PlayerLayoutOps.moveNode(draftLayout, sel.region, sel.nodeId, idx - 1)
                }
              }
            },
            onMoveRight = {
              val sel = selection ?: return@RightSideMoverBar
              val btn = sel.button
              if (btn != null) {
                val (nextLayout, nextNodeId) =
                  PlayerLayoutOps.moveButtonInEditor(draftLayout, sel.region, btn, 1)
                draftLayout = nextLayout
                if (nextNodeId != null) selection = sel.copy(nodeId = nextNodeId)
              } else {
                val nodes = draftLayout[sel.region].nodes
                val idx = nodes.indexOfFirst { it.id == sel.nodeId }
                if (idx >= 0 && idx < nodes.lastIndex) {
                  draftLayout = PlayerLayoutOps.moveNode(draftLayout, sel.region, sel.nodeId, idx + 1)
                }
              }
            },
          )

          RightSideRemoveGroupButton(
            enabled = selectedGroupId != null,
            onClick = {
              val sel = selection ?: return@RightSideRemoveGroupButton
              val gid = selectedGroupId ?: return@RightSideRemoveGroupButton
              val (nextLayout, newNodeId) =
                PlayerLayoutOps.dissolveGroup(draftLayout, sel.region, gid, sel.button)
              draftLayout = nextLayout
              selection =
                if (sel.button != null && newNodeId != null) {
                  LayoutSelection(sel.region, newNodeId, sel.button)
                } else {
                  null
                }
            },
          )

          RightSideRemoveButton(
            isActive = isRemoveMode,
            onClick = {
              isRemoveMode = !isRemoveMode
              if (isRemoveMode) {
                selection = null
                pendingAddItem = null
              }
            },
          )

          RightSideSaveCancelActions(
            isPortrait = snapshot.isPortrait,
            onCancel = viewModel::exitLayoutEditor,
            onSave = {
              appearancePreferences.setPlayerLayoutFromEditor(draftLayout)
              if (draftStyle != initialStyle) {
                appearancePreferences.setControlStyle(draftStyle)
              }
              viewModel.exitLayoutEditor()
            },
          )
        }

        if (showStyleSheet) {
          LayoutEditorStyleSheet(
            style = draftStyle,
            onStyleChange = { draftStyle = it },
            onDismiss = { showStyleSheet = false },
          )
        }
      }
    }
  }
}

private sealed interface PendingPaletteItem {
  data object Group : PendingPaletteItem
  data class Button(val button: PlayerButton) : PendingPaletteItem
}

@Composable
private fun UnusedButtonsContainer(
  unusedButtons: List<PlayerButton>,
  selectedItem: PendingPaletteItem?,
  isPortrait: Boolean,
  onItemClick: (PendingPaletteItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  val containerInteraction = remember { MutableInteractionSource() }
  val containerWidth = if (isPortrait) 196.dp else 222.dp
  val tileSize = if (isPortrait) 34.dp else 38.dp
  Surface(
    modifier =
      modifier
        .width(containerWidth)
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
    LazyVerticalGrid(
      columns = GridCells.Fixed(5),
      contentPadding = PaddingValues(if (isPortrait) 6.dp else 8.dp),
      horizontalArrangement = Arrangement.spacedBy(if (isPortrait) 3.dp else 4.dp),
      verticalArrangement = Arrangement.spacedBy(if (isPortrait) 3.dp else 4.dp),
    ) {
      item(key = "__GROUP__") {
        PersistentGroupTile(
          selected = selectedItem == PendingPaletteItem.Group,
          tileSize = tileSize,
          onClick = { onItemClick(PendingPaletteItem.Group) },
        )
      }
      items(unusedButtons, key = { it.name }) { button ->
        val item = PendingPaletteItem.Button(button)
        UnusedButtonTile(
          button = button,
          selected = selectedItem == item,
          tileSize = tileSize,
          onClick = { onItemClick(item) },
        )
      }
    }
  }
}

@Composable
private fun PersistentGroupTile(
  selected: Boolean,
  tileSize: androidx.compose.ui.unit.Dp,
  onClick: () -> Unit,
) {
  val shape = RoundedCornerShape(10.dp)
  val bg =
    if (selected) {
      MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    } else {
      MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    }
  val border =
    if (selected) {
      BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
      BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
    }

  Surface(
    modifier = Modifier.size(tileSize).clip(shape),
    onClick = onClick,
    shape = shape,
    color = bg,
    contentColor = Color.White,
    border = border,
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
  ) {
    Box(contentAlignment = Alignment.Center) {
      GroupCapsuleIcon(tint = Color.White)
    }
  }
}

@Composable
private fun GroupCapsuleIcon(
  tint: Color,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .width(24.dp)
        .height(15.dp)
        .border(1.5.dp, tint, RoundedCornerShape(50)),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = Icons.Filled.Add,
      contentDescription = stringResource(R.string.player_layout_editor_group),
      tint = tint,
      modifier = Modifier.size(11.dp),
    )
  }
}

@Composable
private fun UnusedButtonTile(
  button: PlayerButton,
  selected: Boolean,
  tileSize: androidx.compose.ui.unit.Dp,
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
    modifier = Modifier.size(tileSize).clip(shape),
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
  item: PendingPaletteItem,
  isPortrait: Boolean,
  onSelectRegion: (LayoutRegion) -> Unit,
  modifier: Modifier = Modifier,
) {
  val cardInteraction = remember { MutableInteractionSource() }
  val regions =
    if (isPortrait) {
      listOf(
        LayoutRegion.TOP_LEFT to R.string.player_layout_editor_region_top_left,
        LayoutRegion.CENTER to R.string.player_layout_editor_region_center,
        LayoutRegion.PORTRAIT_BOTTOM to R.string.player_layout_editor_region_portrait_bottom,
      )
    } else {
      listOf(
        LayoutRegion.TOP_LEFT to R.string.player_layout_editor_region_top_left,
        LayoutRegion.TOP_RIGHT to R.string.player_layout_editor_region_top_right,
        LayoutRegion.CENTER to R.string.player_layout_editor_region_center,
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
        when (item) {
          PendingPaletteItem.Group -> {
            GroupCapsuleIcon(tint = MaterialTheme.colorScheme.primary)
            Text(
              text = stringResource(R.string.player_layout_editor_add_group),
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          is PendingPaletteItem.Button -> {
            Icon(
              imageVector = item.button.icon,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
              tint = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = getPlayerButtonLabel(item.button),
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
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
private fun RightSideStyleButton(
  isActive: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(50)
  val bg =
    if (isActive) {
      MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
    } else {
      Color(0xFF1C1C1E).copy(alpha = 0.82f)
    }
  val border =
    if (isActive) {
      BorderStroke(1.5.dp, MaterialTheme.colorScheme.primaryContainer)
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
        imageVector = Icons.Filled.Palette,
        contentDescription = stringResource(R.string.player_layout_editor_tab_style),
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = stringResource(R.string.player_layout_editor_tab_style),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
      )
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
private fun RightSideRemoveGroupButton(
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(50)
  val alpha = if (enabled) 1f else 0.38f
  Surface(
    modifier = modifier.clip(shape),
    onClick = onClick,
    enabled = enabled,
    shape = shape,
    color = Color(0xFF1C1C1E).copy(alpha = if (enabled) 0.82f else 0.50f),
    contentColor = Color.White.copy(alpha = alpha),
    border = BorderStroke(1.dp, Color.White.copy(alpha = if (enabled) 0.22f else 0.10f)),
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Outlined.LinkOff,
        contentDescription = stringResource(R.string.player_layout_editor_remove_group),
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = stringResource(R.string.player_layout_editor_remove_group),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
      )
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

@Composable
private fun RightSideSaveCancelActions(
  isPortrait: Boolean,
  onCancel: () -> Unit,
  onSave: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val cancelButton: @Composable () -> Unit = {
    val shape = RoundedCornerShape(50)
    Surface(
      modifier = Modifier.clip(shape),
      onClick = onCancel,
      shape = shape,
      color = Color(0xFF1C1C1E).copy(alpha = 0.82f),
      contentColor = Color.White,
      border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
      tonalElevation = 0.dp,
      shadowElevation = 0.dp,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Filled.Close,
          contentDescription = stringResource(R.string.player_layout_editor_cancel),
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = stringResource(R.string.player_layout_editor_cancel),
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }

  val saveButton: @Composable () -> Unit = {
    val shape = RoundedCornerShape(50)
    Surface(
      modifier = Modifier.clip(shape),
      onClick = onSave,
      shape = shape,
      color = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
      tonalElevation = 0.dp,
      shadowElevation = 0.dp,
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Filled.Check,
          contentDescription = stringResource(R.string.player_layout_editor_save),
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = stringResource(R.string.player_layout_editor_save),
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }

  if (isPortrait) {
    Column(
      modifier = modifier,
      horizontalAlignment = Alignment.End,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      saveButton()
      cancelButton()
    }
  } else {
    Row(
      modifier = modifier,
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      cancelButton()
      saveButton()
    }
  }
}
