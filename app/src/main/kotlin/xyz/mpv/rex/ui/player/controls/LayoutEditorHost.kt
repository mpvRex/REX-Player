package xyz.mpv.rex.ui.player.controls

import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.PlayerLayoutOps
import xyz.mpv.rex.preferences.PlayerLayoutShare
import xyz.mpv.rex.preferences.PlayerLayoutShareJson
import xyz.mpv.rex.preferences.RegionLayout
import xyz.mpv.rex.preferences.getPlayerButtonLabel
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.PlayerViewModel.LayoutSelection
import xyz.mpv.rex.ui.theme.spacing

/**
 * Full-screen layout editor overlaying the paused video frame with an inert replica of the player
 * controls, an unused-button palette on the left, and move/remove controls on the right.
 */
@Composable
fun LayoutEditorHost(
  appearancePreferences: AppearancePreferences,
  snapshot: LayoutEditorSnapshot,
  viewModel: PlayerViewModel? = null,
  onExit: () -> Unit = { viewModel?.exitLayoutEditor() },
  onToggleOrientation: (() -> Unit)? = null,
  gradientOpacity: Float = 1f,
) {
  // Seed TOP_LEFT and CENTER if legacy layout had no nodes there so their buttons are editable.
  val initialLayout =
    remember(snapshot.layout, snapshot.isPortrait) {
      val topLeftRegion =
        if (snapshot.isPortrait) LayoutRegion.PORTRAIT_TOP_LEFT else LayoutRegion.TOP_LEFT
      val centerRegion =
        if (snapshot.isPortrait) LayoutRegion.PORTRAIT_CENTER else LayoutRegion.CENTER
      var seeded = snapshot.layout
      if (seeded[topLeftRegion].nodes.isEmpty()) {
        val topLeftButtons = PlayerLayoutOps.parseCsv(appearancePreferences.topLeftControls.get())
        if (topLeftButtons.isNotEmpty()) {
          seeded =
            seeded.with(
              topLeftRegion,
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
      if (snapshot.isPortrait) {
        // Portrait's top-right More button used to be drawn by the player as fixed chrome. It now
        // lives in the layout tree, so seed it once for tree-less installs; afterwards an empty
        // region means the user deleted it and it stays gone.
        val topRightRegion = LayoutRegion.PORTRAIT_TOP_RIGHT
        if (seeded[topRightRegion].nodes.isEmpty() && appearancePreferences.playerLayoutJson.get() == null) {
          seeded =
            seeded.with(
              topRightRegion,
              RegionLayout(listOf(LayoutNode.Button(button = PlayerButton.MORE_OPTIONS))),
            )
        }
      }
      val placedInOrientation =
        LayoutRegion.of(snapshot.isPortrait).flatMap { seeded[it].allButtons() }
      if (seeded[centerRegion].nodes.isEmpty() && placedInOrientation.none { it in mediaButtons }) {
        seeded =
          seeded.with(
            centerRegion,
            if (snapshot.isPortrait) {
              PlayerLayoutOps.defaultPortraitCenterRegion()
            } else {
              PlayerLayoutOps.defaultCenterRegion()
            },
          )
      }
      seeded
    }
  val initialStyle = remember { appearancePreferences.currentControlStyle() }
  val initialGlass = remember { appearancePreferences.enableGlassPlayerControls.get() }
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val cancelAndExit: () -> Unit = {
    if (appearancePreferences.enableGlassPlayerControls.get() != initialGlass) {
      appearancePreferences.enableGlassPlayerControls.set(initialGlass)
    }
    onExit()
  }
  // The centre row has no width bound of its own, so with many buttons it runs under the left
  // palette and the right-hand column, where its ends cannot be tapped or reordered. Reserve both
  // sides here and let the replica scroll the centre within what is left.
  val editorScreenWidthDp = LocalConfiguration.current.screenWidthDp.dp
  val context = androidx.compose.ui.platform.LocalContext.current
  val editorCenterMaxWidth =
    if (snapshot.isPortrait) {
      (editorScreenWidthDp - CenterRightReservePortrait).coerceAtLeast(CenterMinWidth)
    } else {
      (editorScreenWidthDp - PaletteWidthLandscape - CenterRightReserveLandscape)
        .coerceAtLeast(CenterMinWidth)
    }
  var draftLayout by remember { mutableStateOf(initialLayout) }
  var draftStyle by remember { mutableStateOf(initialStyle) }
  var selection by remember { mutableStateOf<LayoutSelection?>(null) }
  var pendingAddItem by remember { mutableStateOf<PendingPaletteItem?>(null) }
  var isRemoveMode by remember { mutableStateOf(false) }
  var showStyleSheet by remember { mutableStateOf(false) }
  // Set when a save drops the More button from the layout: the editor stays open behind a notice so
  // the user is told how to open the More sheet without it, instead of being silently stranded.
  var showNoMoreButtonNotice by remember { mutableStateOf(false) }
  // A decoded layout waiting for the user to choose which orientation to apply it to.
  var pendingPaste by remember { mutableStateOf<PendingLayoutPaste?>(null) }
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

  // While the notice is up, Back must mean the same thing as its OK button (acknowledge and close),
  // not silently bypass the explanation the user was owed.
  BackHandler(enabled = showNoMoreButtonNotice) { onExit() }
  // A paste card waiting for an answer behaves like the region picker: Back cancels just that choice.
  BackHandler(enabled = !showNoMoreButtonNotice && pendingPaste != null) { pendingPaste = null }
  BackHandler(enabled = !showNoMoreButtonNotice && pendingPaste == null, onBack = cancelAndExit)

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
                pendingPaste = null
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
          centerMaxWidth = editorCenterMaxWidth,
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
        }

        Column(
          modifier = rightPanelModifier,
          horizontalAlignment = Alignment.End,
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (onToggleOrientation != null) {
              RightSideRotateButton(
                isPortrait = snapshot.isPortrait,
                onClick = {
                  selection = null
                  pendingAddItem = null
                  onToggleOrientation()
                },
              )
            }

            RightSideStyleButton(
              isActive = showStyleSheet,
              onClick = { showStyleSheet = !showStyleSheet },
            )
          }

          LayoutEditorPasteButton(
            onClick = {
              val clipboard =
                context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
              val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
              if (text.isNullOrBlank()) {
                Toast.makeText(context, R.string.player_layout_share_nothing_to_paste, Toast.LENGTH_SHORT).show()
              } else {
                PlayerLayoutShareJson.decode(text)
                  .onSuccess { share -> pendingPaste = PendingLayoutPaste.Of(share) }
                  .onFailure {
                    Toast.makeText(context, R.string.player_layout_share_invalid, Toast.LENGTH_SHORT).show()
                  }
              }
            },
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
            onCancel = cancelAndExit,
            onSave = {
              appearancePreferences.setPlayerLayoutFromEditor(draftLayout)
              if (draftStyle != initialStyle) {
                appearancePreferences.setControlStyle(draftStyle)
              }
              // Saving without the More button leaves the user with no visible way back into the
              // More sheet, so hold the editor open and explain how to reach it. Saving again is
              // then just the normal close.
              val moreButtonPresent =
                LayoutRegion.entries.any { region ->
                  draftLayout[region].allButtons().contains(PlayerButton.MORE_OPTIONS)
                }
              if (moreButtonPresent || showNoMoreButtonNotice) {
                onExit()
              } else {
                // Drop any open picker/selection first so the notice is the only thing on top of the
                // replica; otherwise the region picker can peek out from behind the card.
                pendingAddItem = null
                selection = null
                showStyleSheet = false
                showNoMoreButtonNotice = true
              }
            },
          )
        }

        // Region picker overlay is drawn after the right-hand column so its options always sit on
        // top of the side buttons instead of being painted over by them.
        pendingAddItem?.let { item ->
          Box(
            modifier =
              if (snapshot.isPortrait) {
                Modifier
                  .align(Alignment.BottomStart)
                  .padding(
                    start = MaterialTheme.spacing.medium + PaletteWidthPortrait + 6.dp,
                    bottom = 84.dp,
                  )
              } else {
                Modifier
                  .align(Alignment.CenterStart)
                  .padding(start = MaterialTheme.spacing.large + PaletteWidthLandscape + 6.dp)
              },
          ) {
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
                    // Drop any now-empty capsule so the newly added button always shows in the player:
                    // an empty group renders nothing, but an empty-but-non-empty region can still win
                    // the shared `[region].nodes.ifEmpty { … }` fallbacks.
                    draftLayout = PlayerLayoutOps.dropEmptyGroups(nextLayout, targetRegion)
                    selection = LayoutSelection(targetRegion, nodeId, item.button)
                  }
                }
                pendingAddItem = null
              },
            )
          }
        }

        if (showStyleSheet) {
          LayoutEditorStyleSheet(
            style = draftStyle,
            onStyleChange = { draftStyle = it },
            onDismiss = { showStyleSheet = false },
            enableGlass = enableGlass,
            onEnableGlassChange = { appearancePreferences.enableGlassPlayerControls.set(it) },
          )
        }

        if (showNoMoreButtonNotice) {
          LayoutEditorNoMoreButtonNotice(
            onDismiss = onExit,
            modifier =
              if (snapshot.isPortrait) {
                Modifier
                  .align(Alignment.BottomCenter)
                  .padding(bottom = 84.dp)
              } else {
                Modifier
                  .align(Alignment.CenterEnd)
                  .padding(end = MaterialTheme.spacing.large)
              },
          )
        }

        (pendingPaste as? PendingLayoutPaste.Of)?.let { pending ->
          val share = pending.share
          Box(
            modifier =
              if (snapshot.isPortrait) {
                Modifier
                  .align(Alignment.BottomEnd)
                  .padding(end = MaterialTheme.spacing.medium, bottom = 84.dp)
              } else {
                Modifier
                  .align(Alignment.CenterEnd)
                  .padding(end = MaterialTheme.spacing.large)
              },
          ) {
            PastePickerCard(
              share = share,
              onApply = { regions, includeStyle ->
                // Applied to the draft, not saved: the user reviews the replica and then hits Save,
                // so a pasted layout can still be cancelled like any other edit.
                draftLayout = draftLayout.copy(regions = draftLayout.regions + regions)
                if (includeStyle) share.style?.let { draftStyle = it }
                selection = null
                pendingAddItem = null
                pendingPaste = null
              },
            )
          }
        }
      }
    }
  }
}

/** A pasted layout waiting for the user to pick what to take from it. */
private sealed interface PendingLayoutPaste {
  data class Of(val share: PlayerLayoutShare) : PendingLayoutPaste
}

private sealed interface PendingPaletteItem {
  data object Group : PendingPaletteItem
  data class Button(val button: PlayerButton) : PendingPaletteItem
}

private val PaletteWidthLandscape = 222.dp
private val PaletteWidthPortrait = 196.dp

/** Space the right-hand column (Style/arrows/Remove/Save) needs so the centre does not go under it. */
private val CenterRightReserveLandscape = 210.dp

/** Portrait centre only shares the screen with the right-hand column and the side padding. */
private val CenterRightReservePortrait = 96.dp

/** Never shrink the centre below this even if the maths would; scrolling takes over beyond it. */
private val CenterMinWidth = 120.dp

@Composable
private fun UnusedButtonsContainer(
  unusedButtons: List<PlayerButton>,
  selectedItem: PendingPaletteItem?,
  isPortrait: Boolean,
  onItemClick: (PendingPaletteItem) -> Unit,
  modifier: Modifier = Modifier,
) {
  val containerInteraction = remember { MutableInteractionSource() }
  val containerWidth = if (isPortrait) PaletteWidthPortrait else PaletteWidthLandscape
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
        LayoutRegion.PORTRAIT_TOP_LEFT to R.string.player_layout_editor_region_top_left,
        LayoutRegion.PORTRAIT_TOP_RIGHT to R.string.player_layout_editor_region_top_right,
        LayoutRegion.PORTRAIT_CENTER to R.string.player_layout_editor_region_center,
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

  Box(
    modifier =
      modifier
        .widthIn(min = 132.dp, max = 160.dp)
        .shadow(10.dp, RoundedCornerShape(14.dp))
        .clip(RoundedCornerShape(14.dp))
        .background(Color(0xFF1C1C1E).copy(alpha = 0.95f))
        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
        .clickable(
          interactionSource = cardInteraction,
          indication = null,
          onClick = {},
        ),
  ) {
    Column(
      modifier = Modifier.padding(4.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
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
        val rowShape = RoundedCornerShape(8.dp)
        val rowInteraction = remember { MutableInteractionSource() }
        Box(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(rowShape)
              .background(Color.White.copy(alpha = 0.10f))
              .clickable(
                interactionSource = rowInteraction,
                indication = ripple(),
                onClick = { onSelectRegion(region) },
              ),
          contentAlignment = Alignment.CenterStart,
        ) {
          Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }
    }
  }
}

/**
 * Applies a layout pasted from the clipboard to the editor's draft.
 *
 * Kept as its own pill so the paste side lives where the result is visible: the merged draft is shown
 * in the replica and is only written when the user hits Save.
 */
@Composable
private fun LayoutEditorPasteButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(50)
  LayoutEditorPill(
    onClick = onClick,
    modifier = modifier,
    shape = shape,
    background = Color(0xFF1C1C1E).copy(alpha = 0.82f),
    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Filled.ContentPaste,
        contentDescription = stringResource(R.string.player_layout_share_paste),
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = stringResource(R.string.player_layout_share_paste),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

/**
 * Asks what to take from a pasted layout: which orientation, and whether to take its style too.
 *
 * This is the editor's own card rather than a Material dialog, matching [RegionPickerCard]: it sits
 * next to the Paste pill, uses the same dark surface, and lists plain rows. Both answers are on one
 * screen because pasting should stay one decision, not two dialogs.
 */
@Composable
private fun PastePickerCard(
  share: PlayerLayoutShare,
  onApply: (regions: Map<LayoutRegion, RegionLayout>, includeStyle: Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val cardInteraction = remember { MutableInteractionSource() }
  val hasLandscape = share.layout.regions.keys.any { !it.isPortrait }
  val hasPortrait = share.layout.regions.keys.any { it.isPortrait }
  var includeStyle by remember(share) { mutableStateOf(share.style != null) }

  Box(
    modifier =
      modifier
        .widthIn(min = 150.dp, max = 190.dp)
        .shadow(10.dp, RoundedCornerShape(14.dp))
        .clip(RoundedCornerShape(14.dp))
        .background(Color(0xFF1C1C1E).copy(alpha = 0.95f))
        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
        .clickable(
          interactionSource = cardInteraction,
          indication = null,
          onClick = {},
        ),
  ) {
    Column(
      modifier = Modifier.padding(4.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = stringResource(R.string.player_layout_share_apply_title),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = Color.White.copy(alpha = 0.6f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
      )

      val rowShape = RoundedCornerShape(8.dp)
      val actions =
        buildList {
          if (hasLandscape) {
            add(
              R.string.player_layout_share_apply_landscape to share.layout.regions.filterKeys { !it.isPortrait },
            )
          }
          if (hasPortrait) {
            add(
              R.string.player_layout_share_apply_portrait to share.layout.regions.filterKeys { it.isPortrait },
            )
          }
          if (hasLandscape && hasPortrait) {
            add(R.string.player_layout_share_apply_both to share.layout.regions)
          }
        }
      actions.forEach { (labelRes, regions) ->
        PickerCardRow(shape = rowShape, onClick = { onApply(regions, includeStyle) }) {
          Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      // Only shown when the share actually carries a style, so an old or foreign blob never offers
      // a choice that would do nothing.
      if (share.style != null) {
        PickerCardRow(shape = rowShape, onClick = { includeStyle = !includeStyle }) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Checkbox(
              checked = includeStyle,
              onCheckedChange = { includeStyle = it },
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = stringResource(R.string.player_layout_share_include_style),
              style = MaterialTheme.typography.bodySmall,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }

      // No Cancel row: tapping anywhere outside the card dismisses it, exactly like the region picker.
    }
  }
}

/** A single tappable row on the editor's dark cards, matching [RegionPickerCard]'s styling. */
@Composable
private fun PickerCardRow(
  shape: Shape,
  onClick: () -> Unit,
  content: @Composable () -> Unit,
) {
  val interaction = remember { MutableInteractionSource() }
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(Color.White.copy(alpha = 0.10f))
        .clickable(
          interactionSource = interaction,
          indication = ripple(),
          onClick = onClick,
        ),
    contentAlignment = Alignment.CenterStart,
  ) {
    Box(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
      content()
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

  LayoutEditorPill(
    onClick = onClick,
    modifier = modifier,
    shape = shape,
    background = bg,
    border = border,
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
private fun RightSideRotateButton(
  isPortrait: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val label = if (isPortrait) "Landscape" else "Portrait"
  LayoutEditorPill(
    onClick = onClick,
    modifier = modifier,
    shape = RoundedCornerShape(50),
    background = Color(0xFF1C1C1E).copy(alpha = 0.82f),
    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.Filled.ScreenRotation,
        contentDescription = label,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

/**
 * Compact pill used by every right-side control.
 *
 * Material3's clickable [Surface] wraps its content in `minimumInteractiveComponentSize()` (a 48dp
 * minimum), which silently padded each pill and produced large gaps between them. A plain box keeps
 * the visual height at the content's height while still being clickable.
 */
@Composable
private fun LayoutEditorPill(
  onClick: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  shape: Shape = RoundedCornerShape(50),
  background: Color = Color(0xFF1C1C1E).copy(alpha = 0.82f),
  border: BorderStroke? = null,
  enabled: Boolean = true,
  content: @Composable () -> Unit,
) {
  val interaction = remember { MutableInteractionSource() }
  Box(
    modifier =
      modifier
        .clip(shape)
        .background(background)
        .then(if (border != null) Modifier.border(border, shape) else Modifier)
        .then(
          if (onClick != null) {
            Modifier.clickable(
              interactionSource = interaction,
              indication = ripple(),
              enabled = enabled,
              onClick = onClick,
            )
          } else {
            Modifier
          },
        ),
    contentAlignment = Alignment.Center,
  ) {
    content()
  }
}

/**
 * Shown after saving a layout that has no More button.
 *
 * With the More button gone there is no visible way to reopen the More sheet, and the layout editor
 * lives inside that sheet. This stays in the editor's own visual language (the same rounded card as
 * [LayoutEditorStyleSheet]) rather than a Material dialog, and it is the one moment the user needs to
 * be told: they just removed their own way in.
 */
@Composable
private fun LayoutEditorNoMoreButtonNotice(
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val cardInteraction = remember { MutableInteractionSource() }
  // Fade the scrim and the card together; fading the card over an already-opaque scrim reads as a
  // flash, so both share this animation value.
  var alpha by remember { mutableFloatStateOf(0f) }
  val contentAlpha by animateFloatAsState(
    alpha,
    animationSpec = tween(220),
    label = "noMoreButtonNoticeAlpha",
  )
  LaunchedEffect(Unit) { alpha = 1f }

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .alpha(contentAlpha),
  ) {
    // Dim the editor a little so the card reads as a step, not another palette. The taps are still
    // swallowed so the layout cannot be edited underneath it.
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .background(Color.Black.copy(alpha = 0.45f))
          .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {},
          ),
    )

    // Same dark card as the region picker and the paste card, so saving a layout talks in the
    // editor's own language rather than switching to a Material surface.
    Box(
      modifier =
        Modifier
          .align(Alignment.Center)
          .padding(MaterialTheme.spacing.medium)
          .widthIn(min = 180.dp, max = 300.dp)
          .shadow(10.dp, RoundedCornerShape(14.dp))
          .clip(RoundedCornerShape(14.dp))
          .background(Color(0xFF1C1C1E).copy(alpha = 0.95f))
          .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
          .clickable(
            interactionSource = cardInteraction,
            indication = null,
            onClick = {},
          ),
    ) {
      Column(
        modifier = Modifier.padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = stringResource(R.string.player_layout_editor_no_more_button_body),
          style = MaterialTheme.typography.bodySmall,
          color = Color.White.copy(alpha = 0.85f),
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
        )

        PickerCardRow(shape = RoundedCornerShape(8.dp), onClick = onDismiss) {
          Text(
            text = stringResource(R.string.generic_ok),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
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
  LayoutEditorPill(
    modifier = modifier,
    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      MoverArrow(
        icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
        contentDescription = stringResource(R.string.player_layout_editor_move_left),
        enabled = canMoveLeft,
        onClick = onMoveLeft,
      )
      MoverArrow(
        icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = stringResource(R.string.player_layout_editor_move_right),
        enabled = canMoveRight,
        onClick = onMoveRight,
      )
    }
  }
}

/** Compact arrow that matches the height of the other right-side pills. */
@Composable
private fun MoverArrow(
  icon: ImageVector,
  contentDescription: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val interaction = remember { MutableInteractionSource() }
  Box(
    modifier =
      Modifier
        .size(22.dp)
        .clip(RoundedCornerShape(50))
        .clickable(
          interactionSource = interaction,
          indication = ripple(bounded = true),
          enabled = enabled,
          onClick = onClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f),
      modifier = Modifier.size(20.dp),
    )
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
  LayoutEditorPill(
    onClick = onClick,
    modifier = modifier,
    shape = shape,
    background = Color(0xFF1C1C1E).copy(alpha = if (enabled) 0.82f else 0.50f),
    border = BorderStroke(1.dp, Color.White.copy(alpha = if (enabled) 0.22f else 0.10f)),
    enabled = enabled,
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
        tint = Color.White.copy(alpha = alpha),
      )
      Text(
        text = stringResource(R.string.player_layout_editor_remove_group),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = Color.White.copy(alpha = alpha),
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

  LayoutEditorPill(
    onClick = onClick,
    modifier = modifier,
    shape = shape,
    background = bg,
    border = border,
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
    LayoutEditorPill(
      onClick = onCancel,
      border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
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
    LayoutEditorPill(
      onClick = onSave,
      background = MaterialTheme.colorScheme.primary,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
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
          tint = MaterialTheme.colorScheme.onPrimary,
        )
        Text(
          text = stringResource(R.string.player_layout_editor_save),
          style = MaterialTheme.typography.labelMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onPrimary,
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
