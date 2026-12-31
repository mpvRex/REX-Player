package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.koin.compose.koinInject
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.PlayerLayout
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.preferences.surfaceColors
import xyz.mpv.rex.ui.player.PlayerViewModel.LayoutSelection
import xyz.mpv.rex.ui.player.controls.components.ControlsButton
import xyz.mpv.rex.ui.player.controls.components.ControlsGroup
import xyz.mpv.rex.ui.player.controls.components.LocalControlsButtonShape
import xyz.mpv.rex.ui.player.controls.components.LocalInControlsDock
import xyz.mpv.rex.ui.player.controls.components.SegmentedControlsGroup
import xyz.mpv.rex.ui.player.controls.components.segmentedButtonShape
import xyz.mpv.rex.ui.player.controls.components.glassSurface
import xyz.mpv.rex.ui.theme.spacing

/**
 * A pixel-faithful, completely inert copy of the player's controls.
 *
 * It draws the player's corner regions using [PlayerButtonContext.Render] with `interactive = false`,
 * so every button keeps its exact artwork, live values, and active state without firing playback actions.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun PlayerControlsReplica(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  isPortrait: Boolean,
  mediaTitle: String?,
  buttonContext: PlayerButtonContext?,
  onSelect: (LayoutSelection) -> Unit,
  modifier: Modifier = Modifier,
  centerMaxWidth: Dp = Dp.Unspecified,
) {
  Box(modifier = modifier.fillMaxSize()) {
    if (isPortrait) {
      ReplicaPortrait(
        layout = layout,
        selection = selection,
        buttonContext = buttonContext,
        onSelect = onSelect,
        centerMaxWidth = centerMaxWidth,
      )
    } else {
      ReplicaLandscape(
        layout = layout,
        selection = selection,
        buttonContext = buttonContext,
        onSelect = onSelect,
        centerMaxWidth = centerMaxWidth,
      )
    }
  }
}

// ============================ Landscape ============================

@Composable
private fun BoxScope.ReplicaLandscape(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  buttonContext: PlayerButtonContext?,
  onSelect: (LayoutSelection) -> Unit,
  centerMaxWidth: Dp,
) {
  ReplicaRegion(
    region = LayoutRegion.TOP_LEFT,
    layout = layout,
    isPortrait = false,
    buttonContext = buttonContext,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.TopStart)
        .padding(top = MaterialTheme.spacing.small, start = MaterialTheme.spacing.large),
  )

  ReplicaRegion(
    region = LayoutRegion.TOP_RIGHT,
    layout = layout,
    isPortrait = false,
    buttonContext = buttonContext,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.TopEnd)
        .padding(top = MaterialTheme.spacing.small, end = MaterialTheme.spacing.large),
  )

  ReplicaRegion(
    region = LayoutRegion.BOTTOM_LEFT,
    layout = layout,
    isPortrait = false,
    buttonContext = buttonContext,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.BottomStart)
        .padding(bottom = MaterialTheme.spacing.medium, start = MaterialTheme.spacing.medium),
  )

  ReplicaRegion(
    region = LayoutRegion.CENTER,
    layout = layout,
    isPortrait = false,
    buttonContext = buttonContext,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.Center)
        .editorScrollableCenter(maxWidth = centerMaxWidth),
  )

  ReplicaRegion(
    region = LayoutRegion.BOTTOM_RIGHT,
    layout = layout,
    isPortrait = false,
    buttonContext = buttonContext,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.BottomEnd)
        .padding(bottom = MaterialTheme.spacing.medium, end = MaterialTheme.spacing.medium),
  )
}

// ============================ Portrait ============================

@Composable
private fun BoxScope.ReplicaPortrait(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  buttonContext: PlayerButtonContext?,
  onSelect: (LayoutSelection) -> Unit,
  centerMaxWidth: Dp,
) {
  ReplicaTopRowPortrait(
    layout = layout,
    selection = selection,
    buttonContext = buttonContext,
    onSelect = onSelect,
    modifier = Modifier.align(Alignment.TopCenter),
  )

  ReplicaRegion(
    region = LayoutRegion.PORTRAIT_CENTER,
    layout = layout,
    isPortrait = true,
    buttonContext = buttonContext,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.Center)
        .editorScrollableCenter(maxWidth = centerMaxWidth),
  )

  ReplicaRegion(
    region = LayoutRegion.PORTRAIT_BOTTOM,
    layout = layout,
    isPortrait = true,
    buttonContext = buttonContext,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.extraSmall,
    centerWhenFits = true,
    modifier =
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .padding(
          start = MaterialTheme.spacing.medium,
          end = MaterialTheme.spacing.medium,
          bottom = MaterialTheme.spacing.medium,
        ),
  )
}

// ============================ Shared pieces ============================

@Composable
private fun ReplicaTopRowPortrait(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  buttonContext: PlayerButtonContext?,
  onSelect: (LayoutSelection) -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier.fillMaxWidth().padding(MaterialTheme.spacing.medium)) {
    ReplicaRegion(
      region = LayoutRegion.PORTRAIT_TOP_LEFT,
      layout = layout,
      isPortrait = true,
      buttonContext = buttonContext,
      selection = selection,
      onSelect = onSelect,
      spacing = MaterialTheme.spacing.small,
      modifier = Modifier.align(Alignment.CenterStart),
    )
    ReplicaRegion(
      region = LayoutRegion.PORTRAIT_TOP_RIGHT,
      layout = layout,
      isPortrait = true,
      buttonContext = buttonContext,
      selection = selection,
      onSelect = onSelect,
      spacing = MaterialTheme.spacing.small,
      modifier = Modifier.align(Alignment.CenterEnd),
    )
  }
}

@Composable
private fun ReplicaTextElement(label: String) {
  val appearancePreferences = koinInject<AppearancePreferences>()
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val style = LocalControlStyle.current
  val inDock = LocalInControlsDock.current

  val pillShape = LocalControlsButtonShape.current ?: style.shape
  val pillHeight = if (inDock) 38.dp else 42.dp
  val resolved = style.surfaceColors(inDock = inDock, useGlass = enableGlass, matchTheme = matchTheme)

  if (inDock && style.showBackground) {
    Box(
      modifier =
        Modifier
          .height(pillHeight)
          .widthIn(max = 220.dp)
          .clip(pillShape)
          .padding(horizontal = 8.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = resolved.content,
      )
    }
    return
  }

  val glassModifier =
    if (resolved.useGlass) {
      Modifier.glassSurface(
        shape = pillShape,
        backgroundColor = resolved.glassBackground,
        borderColor = resolved.glassBorder,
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

  M3Surface(
    modifier = Modifier.then(glassModifier).height(pillHeight).widthIn(max = 220.dp).clip(pillShape),
    shape = pillShape,
    color = resolved.surface,
    contentColor = resolved.content,
    tonalElevation = 0.dp,
    shadowElevation = 0.dp,
    border = resolved.border,
  ) {
    Box(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = resolved.content,
      )
    }
  }
}

@Composable
private fun ReplicaButtonSlot(
  button: PlayerButton,
  isPortrait: Boolean,
  buttonContext: PlayerButtonContext?,
) {
  val buttonSize = if (LocalInControlsDock.current) 38.dp else ControlStyle.CAPSULE_HEIGHT
  when (button) {
    PlayerButton.CURRENT_CHAPTER -> {
      // Placeholder in both orientations. The real player hides this pill in portrait
      // (isPortraitButtonVisible) and whenever there is no chapter/bookmark stop, but the editor
      // must still draw it — otherwise a placed pill is invisible and cannot be selected, moved or
      // removed, even though it occupies a slot in the layout tree.
      ReplicaTextElement(label = stringResource(R.string.btn_label_chapter))
    }
    PlayerButton.VIDEO_TITLE -> ReplicaTextElement(label = stringResource(R.string.btn_label_title))
    else ->
      if (buttonContext != null) {
        buttonContext.Render(
          button = button,
          isPortrait = isPortrait,
          buttonSize = buttonSize,
          interactive = false,
        )
      } else {
        ControlsButton(
          icon = button.icon,
          onClick = {},
          enabled = false,
          modifier = Modifier.size(buttonSize),
        )
      }
  }
}

/**
 * One layout region, drawn exactly as [RegionRenderer] draws it for the real player: groups become
 * `ControlsGroup` capsules, bare buttons stand alone. An empty region draws nothing, matching the
 * player.
 */
@Composable
private fun ReplicaRegion(
  region: LayoutRegion,
  layout: PlayerLayout,
  isPortrait: Boolean,
  buttonContext: PlayerButtonContext?,
  selection: LayoutSelection?,
  onSelect: (LayoutSelection) -> Unit,
  spacing: androidx.compose.ui.unit.Dp,
  modifier: Modifier = Modifier,
  centerWhenFits: Boolean = false,
) {
  val nodes = layout[region].nodes
  if (nodes.isEmpty()) return
  if (centerWhenFits) {
    // Mirror BottomPlayerControlsPortrait: the Box centers the wrap-content row while it fits the
    // filled width; when the buttons overflow, the scrollable row takes the full width and scrolls
    // horizontally, so every button stays reachable in the editor instead of clipping at the end.
    val scrollState = rememberScrollState()
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
      NodeRow(
        nodes = nodes,
        modifier = Modifier.horizontalScroll(scrollState),
        groupGap = spacing,
      ) { node ->
        ReplicaNode(node, region, selection, buttonContext, onSelect, isPortrait)
      }
    }
  } else {
    NodeRow(nodes = nodes, modifier = modifier, groupGap = spacing) { node ->
      ReplicaNode(node, region, selection, buttonContext, onSelect, isPortrait)
    }
  }
}

@Composable
private fun ReplicaNode(
  node: LayoutNode,
  region: LayoutRegion,
  selection: LayoutSelection?,
  buttonContext: PlayerButtonContext?,
  onSelect: (LayoutSelection) -> Unit,
  isPortrait: Boolean,
) {
      when (node) {
        is LayoutNode.Group -> {
          if (node.buttons.isEmpty()) {
            val selected =
              selection?.region == region && selection.nodeId == node.id && selection.button == null
            val shape = LocalControlStyle.current.shape
            ReplicaSelectable(
              selected = selected,
              onSelect = { onSelect(LayoutSelection(region, node.id, null)) },
              modifier = Modifier.replicaButtonRing(selected),
            ) {
              ControlsGroup {
                Box(
                  modifier =
                    Modifier
                      .width(44.dp)
                      .height(38.dp)
                      .border(1.dp, Color.White.copy(alpha = 0.35f), shape),
                  contentAlignment = Alignment.Center,
                ) {
                  Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.player_layout_editor_group),
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }
          } else {
            val style = LocalControlStyle.current
            if (style.segmentedGroups && style.showBackground) {
              val outerRadius = style.cornerRadiusDp.dp
              SegmentedControlsGroup {
                node.buttons.forEachIndexed { index, button ->
                  val selected =
                    selection?.region == region && selection.nodeId == node.id && selection.button == button
                  CompositionLocalProvider(
                    LocalControlsButtonShape provides
                      segmentedButtonShape(
                        index = index,
                        count = node.buttons.size,
                        outerRadius = outerRadius,
                      ),
                  ) {
                    ReplicaSelectable(
                      selected = selected,
                      onSelect = { onSelect(LayoutSelection(region, node.id, button)) },
                      modifier = Modifier.replicaButtonRing(selected),
                    ) {
                      ReplicaButtonSlot(
                        button = button,
                        isPortrait = isPortrait,
                        buttonContext = buttonContext,
                      )
                    }
                  }
                }
              }
            } else {
              ControlsGroup {
                node.buttons.forEach { button ->
                  val selected =
                    selection?.region == region && selection.nodeId == node.id && selection.button == button
                  ReplicaSelectable(
                    selected = selected,
                    onSelect = { onSelect(LayoutSelection(region, node.id, button)) },
                    modifier = Modifier.replicaButtonRing(selected),
                  ) {
                    ReplicaButtonSlot(
                      button = button,
                      isPortrait = isPortrait,
                      buttonContext = buttonContext,
                    )
                  }
                }
              }
            }
          }
        }
        is LayoutNode.Button -> {
          val selected =
            selection?.region == region &&
              selection.nodeId == node.id &&
              (selection.button == null || selection.button == node.button)
          ReplicaSelectable(
            selected = selected,
            onSelect = { onSelect(LayoutSelection(region, node.id, node.button)) },
            modifier = Modifier.replicaButtonRing(selected),
          ) {
            ReplicaButtonSlot(
              button = node.button,
              isPortrait = isPortrait,
              buttonContext = buttonContext,
            )
          }
        }
    }
}

/**
 * Caps the centre region to the width the editor leaves free and lets it scroll horizontally.
 *
 * The centre row has no bound of its own, so with many buttons it runs under the left palette and
 * the right-hand column, where its ends cannot be tapped or reordered. Capping the width and adding
 * a horizontal scroll keeps every button reachable by dragging. This is applied only from the layout
 * editor replica; the live player renders the centre exactly as before.
 *
 * A [Dp.Unspecified] max width means "no cap", which keeps the previous unbounded behaviour.
 */
@Composable
private fun Modifier.editorScrollableCenter(maxWidth: Dp): Modifier {
  if (maxWidth == Dp.Unspecified || maxWidth <= 0.dp) return this
  val scrollState = rememberScrollState()
  return this
    .widthIn(max = maxWidth)
    .then(Modifier.clipToBounds())
    .horizontalScroll(scrollState)
}

/** Draws a visible selection ring and tint overlay over a button without changing its size. */
@Composable
private fun Modifier.replicaButtonRing(selected: Boolean): Modifier {
  if (!selected) return this
  val ringColor = MaterialTheme.colorScheme.primary
  val cornerRadiusDp = ControlStyle.coerceRadius(LocalControlStyle.current.cornerRadiusDp).dp
  return this.drawWithContent {
    drawContent()
    val radiusPx = cornerRadiusDp.toPx()
    val strokePx = 2.dp.toPx()
    val inset = strokePx / 2f
    drawRoundRect(
      color = ringColor.copy(alpha = 0.22f),
      cornerRadius = CornerRadius(radiusPx, radiusPx),
    )
    drawRoundRect(
      color = ringColor,
      topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
      size = androidx.compose.ui.geometry.Size(size.width - strokePx, size.height - strokePx),
      cornerRadius = CornerRadius(radiusPx, radiusPx),
      style = Stroke(width = strokePx),
    )
  }
}

/** Wraps a container so a tap selects it. Inert otherwise. */
@Composable
private fun ReplicaSelectable(
  selected: Boolean,
  onSelect: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val interaction = remember { MutableInteractionSource() }
  Box(
    modifier =
      modifier.clickable(interactionSource = interaction, indication = null, onClick = onSelect),
    content = content,
  )
}
