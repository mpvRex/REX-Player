package xyz.mpv.rex.ui.player.controls

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GroupWork
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.PlayerLayout
import xyz.mpv.rex.preferences.PlayerLayoutOps
import xyz.mpv.rex.preferences.getPlayerButtonLabel
import xyz.mpv.rex.ui.preferences.components.PlayerButtonChip
import xyz.mpv.rex.ui.theme.spacing

import org.koin.compose.koinInject

/**
 * Floating bottom panel of the in-player layout editor. Edits a *draft* of the layout and style and
 * commits on "Done"; "Cancel" discards the draft. The player underneath keeps rendering the live
 * (committed) style, so each Style tab change is applied through [onPreviewStyle] for a live preview
 * over the paused frame while it is still uncommitted.
 */
 @OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayoutEditorPanel(
  layout: PlayerLayout,
  selected: Pair<LayoutRegion, String>?,
  style: ControlStyle,
  isPortrait: Boolean,
  onSelectionChange: (Pair<LayoutRegion, String>?) -> Unit,
  onLayoutCommit: (PlayerLayout) -> Unit,
  onStylePreview: (ControlStyle) -> Unit,
  onStyleCommit: (ControlStyle) -> Unit,
  onDone: () -> Unit,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var tab by remember { mutableStateOf(0) }
  // The region picker is panel-owned: it is not part of the selection (which only names a node), so it
  // survives selecting/deselecting nodes.
  var region by remember { mutableStateOf(selected?.first ?: LayoutRegion.TOP_RIGHT) }
  val tabs = listOf(stringResource(R.string.player_layout_editor_tab_layout), stringResource(R.string.player_layout_editor_tab_style))

  Surface(
    modifier = modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
    tonalElevation = 3.dp,
    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
  ) {
    Column(modifier = Modifier.padding(horizontal = MaterialTheme.spacing.medium)) {
      // Header
      Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = MaterialTheme.spacing.smaller),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.player_layout_editor_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel) { Text(stringResource(R.string.player_layout_editor_cancel)) }
        FilledTonalButton(onClick = onDone) { Text(stringResource(R.string.player_layout_editor_done)) }
      }

      PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        tabs.forEachIndexed { index, title ->
          Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
        }
      }

      Spacer(Modifier.height(MaterialTheme.spacing.smaller))

      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(max = if (isPortrait) 360.dp else 260.dp)
            .verticalScroll(rememberScrollState())
            .padding(bottom = MaterialTheme.spacing.smaller),
      ) {
        if (tab == 0) {
          LayoutTab(
            layout = layout,
            region = region,
            onRegionChange = { region = it },
            selected = selected?.takeIf { it.first == region }?.second,
            onSelectionChange = { nodeId -> onSelectionChange(nodeId?.let { region to it }) },
            onLayoutCommit = onLayoutCommit,
          )
        } else {
          StyleTab(style = style, onPreview = onStylePreview, onCommit = onStyleCommit)
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayoutTab(
  layout: PlayerLayout,
  region: LayoutRegion,
  onRegionChange: (LayoutRegion) -> Unit,
  selected: String?,
  onSelectionChange: (String?) -> Unit,
  onLayoutCommit: (PlayerLayout) -> Unit,
) {
  val nodeId = selected

  // Region selector
  Text(stringResource(R.string.player_layout_editor_region), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
  Spacer(Modifier.height(MaterialTheme.spacing.extraSmall))
  FlowRow(
    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
    modifier = Modifier.fillMaxWidth(),
  ) {
    LayoutRegion.entries.forEach { r ->
      FilterChip(
        selected = r == region,
        onClick = {
          onRegionChange(r)
          onSelectionChange(null)
        },
        label = { Text(r.prettyName()) },
      )
    }
  }

  Spacer(Modifier.height(MaterialTheme.spacing.small))
  val regionLayout = layout[region]

  if (nodeId == null) {
    // Nothing selected: region-level actions + the unused-button picker.
    if (regionLayout.nodes.isEmpty()) {
      Text(stringResource(R.string.player_layout_editor_empty_region), style = MaterialTheme.typography.bodySmall)
      Spacer(Modifier.height(MaterialTheme.spacing.extraSmall))
    }
    val unused = PlayerLayoutOps.unusedButtons(layout, region)
    Row(verticalAlignment = Alignment.CenterVertically) {
      FilledTonalButton(
        onClick = {
          val (next, newGroupId) = PlayerLayoutOps.addGroup(layout, region)
          onLayoutCommit(next)
          onSelectionChange(newGroupId)
        },
      ) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(MaterialTheme.spacing.extraSmall))
        Text(stringResource(R.string.player_layout_editor_add_group))
      }
    }

    if (unused.isNotEmpty()) {
      Spacer(Modifier.height(MaterialTheme.spacing.small))
      Text(
        stringResource(R.string.player_layout_editor_add_button_to),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
        modifier = Modifier.fillMaxWidth(),
      ) {
        unused.forEach { button ->
          PlayerButtonChip(
            button = button,
            enabled = true,
            onClick = { onLayoutCommit(PlayerLayoutOps.addBareButton(layout, region, button)) },
          )
        }
      }
    }
    Spacer(Modifier.height(MaterialTheme.spacing.extraSmall))
    Text(
      stringResource(R.string.player_layout_editor_hint),
      style = MaterialTheme.typography.bodySmall,
    )
    return
  }

  // A node / button is selected: show its toolbar.
  val group = regionLayout.nodes.filterIsInstance<LayoutNode.Group>().firstOrNull { it.id == nodeId }
  val selectedButton =
    regionLayout.nodes.flatMap { nodesOf(it) }.firstOrNull { it.second == nodeId }?.first

  if (group != null) {
    Text(
      stringResource(R.string.player_layout_editor_group_summary, group.buttons.size),
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
    )
    NodeToolbar(
      onLeft = { onLayoutCommit(PlayerLayoutOps.moveNode(layout, region, group.id, nodeIndex(regionLayout, group.id) - 1)) },
      onRight = { onLayoutCommit(PlayerLayoutOps.moveNode(layout, region, group.id, nodeIndex(regionLayout, group.id) + 1)) },
      onDelete = { onLayoutCommit(PlayerLayoutOps.removeNode(layout, region, group.id)) },
      onUngroup = null,
    )
    if (group.buttons.isNotEmpty()) {
      Spacer(Modifier.height(MaterialTheme.spacing.extraSmall))
      Text(stringResource(R.string.player_layout_editor_buttons_in_group), style = MaterialTheme.typography.bodySmall)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall)) {
        group.buttons.forEach { button ->
          FilterChip(
            selected = false,
            onClick = { onLayoutCommit(PlayerLayoutOps.removeButton(layout, region, button)) },
            label = { Text(getPlayerButtonLabel(button)) },
          )
        }
      }
    }

    // Fill the group: any button not yet used in this orientation can be added to it. Buttons already
    // in this group are excluded by the filter below.
    val alreadyInGroup = group.buttons.toSet()
    val unusedForGroup =
      PlayerLayoutOps.unusedButtonsIncludingUsedIn(layout, region, alreadyInGroup).filter { it !in alreadyInGroup }
    if (unusedForGroup.isNotEmpty()) {
      Spacer(Modifier.height(MaterialTheme.spacing.extraSmall))
      Text(
        stringResource(R.string.player_layout_editor_add_button_to_group),
        style = MaterialTheme.typography.bodySmall,
      )
      FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall)) {
        unusedForGroup.forEach { button ->
          PlayerButtonChip(
            button = button,
            enabled = true,
            onClick = { onLayoutCommit(PlayerLayoutOps.addToGroup(layout, region, group.id, button)) },
          )
        }
      }
    }
  } else if (selectedButton != null) {
    Text(
      stringResource(R.string.player_layout_editor_button_label, getPlayerButtonLabel(selectedButton)),
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
    )
    NodeToolbar(
      onLeft = { onLayoutCommit(PlayerLayoutOps.moveButton(layout, region, selectedButton, -1)) },
      onRight = { onLayoutCommit(PlayerLayoutOps.moveButton(layout, region, selectedButton, 1)) },
      onDelete = { onLayoutCommit(PlayerLayoutOps.removeButton(layout, region, selectedButton)) },
      onUngroup = null,
    )
    val groups = regionLayout.nodes.filterIsInstance<LayoutNode.Group>()
    if (groups.isNotEmpty()) {
      Spacer(Modifier.height(MaterialTheme.spacing.extraSmall))
      Text(stringResource(R.string.player_layout_editor_move_into_group), style = MaterialTheme.typography.bodySmall)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall)) {
        groups.forEachIndexed { index, g ->
          FilterChip(
            selected = false,
            onClick = {
              onLayoutCommit(PlayerLayoutOps.moveButtonIntoGroup(layout, region, selectedButton, g.id))
            },
            label = { Text(stringResource(R.string.player_layout_editor_group_label, index + 1)) },
          )
        }
      }
    }
  } else {
    // "ungroup" produces a standalone button with a fresh id; treat any other id as a standalone node.
    val standalone = regionLayout.nodes.filterIsInstance<LayoutNode.Button>().firstOrNull { it.id == nodeId }
    if (standalone != null) {
      Text(
        stringResource(R.string.player_layout_editor_button_label, getPlayerButtonLabel(standalone.button)),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
      )
      NodeToolbar(
        onLeft = { onLayoutCommit(PlayerLayoutOps.moveButton(layout, region, standalone.button, -1)) },
        onRight = { onLayoutCommit(PlayerLayoutOps.moveButton(layout, region, standalone.button, 1)) },
        onDelete = { onLayoutCommit(PlayerLayoutOps.removeButton(layout, region, standalone.button)) },
        onUngroup = null,
      )
    } else {
      Text(stringResource(R.string.player_layout_editor_selection_gone), style = MaterialTheme.typography.bodySmall)
    }
  }

  Spacer(Modifier.height(MaterialTheme.spacing.smaller))
  Row {
    val parentGroup = regionLayout.nodes
      .filterIsInstance<LayoutNode.Group>()
      .firstOrNull { g -> selectedButton != null && g.buttons.contains(selectedButton) }
    if (parentGroup != null && selectedButton != null) {
      TextButton(onClick = { onLayoutCommit(PlayerLayoutOps.ungroupButton(layout, region, selectedButton)) }) {
        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(MaterialTheme.spacing.extraSmall))
        Text(stringResource(R.string.player_layout_editor_ungroup))
      }
    }
  }
}

@Composable
private fun NodeToolbar(
  onLeft: () -> Unit,
  onRight: () -> Unit,
  onDelete: () -> Unit,
  onUngroup: (() -> Unit)?,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onLeft) { Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.player_layout_editor_move_left)) }
    IconButton(onClick = onRight) { Icon(Icons.Default.ArrowForward, contentDescription = stringResource(R.string.player_layout_editor_move_right)) }
    onUngroup?.let {
      IconButton(onClick = it) { Icon(Icons.Default.GroupWork, contentDescription = stringResource(R.string.player_layout_editor_ungroup)) }
    }
    IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.player_layout_editor_remove)) }
  }
}

private fun nodesOf(node: LayoutNode): List<Pair<PlayerButton, String>> =
  when (node) {
    is LayoutNode.Group -> node.buttons.map { it to node.id }
    is LayoutNode.Button -> listOf(node.button to node.id)
  }

private fun nodeIndex(regionLayout: xyz.mpv.rex.preferences.RegionLayout, nodeId: String): Int =
  regionLayout.nodes.indexOfFirst { it.id == nodeId }

@Composable
private fun LayoutRegion.prettyName(): String =
  when (this) {
    LayoutRegion.TOP_LEFT -> stringResource(R.string.player_layout_editor_region_top_left)
    LayoutRegion.TOP_RIGHT -> stringResource(R.string.player_layout_editor_region_top_right)
    LayoutRegion.BOTTOM_LEFT -> stringResource(R.string.player_layout_editor_region_bottom_left)
    LayoutRegion.BOTTOM_RIGHT -> stringResource(R.string.player_layout_editor_region_bottom_right)
    LayoutRegion.PORTRAIT_BOTTOM -> stringResource(R.string.player_layout_editor_region_portrait_bottom)
  }

@Composable
private fun StyleTab(
  style: ControlStyle,
  onPreview: (ControlStyle) -> Unit,
  onCommit: (ControlStyle) -> Unit,
) {
  var draft by remember(style) { mutableStateOf(style) }

  fun update(newStyle: ControlStyle) {
    draft = newStyle
    onPreview(newStyle)
  }

  Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller)) {
    // Corner radius
    Text(
      stringResource(R.string.player_layout_editor_corner_radius, draft.cornerRadiusDp.toInt()),
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
    )
    Slider(
      value = draft.cornerRadiusDp,
      onValueChange = { update(draft.copy(cornerRadiusDp = it)) },
      valueRange = 0f..ControlStyle.MAX_CORNER_RADIUS,
      steps = ControlStyle.MAX_CORNER_RADIUS.toInt() - 1,
      onValueChangeFinished = { onCommit(draft) },
    )

    SwitchRow(
      label = stringResource(R.string.player_layout_editor_show_background),
      checked = draft.showBackground,
      onCheckedChange = {
        val s = draft.copy(showBackground = it)
        update(s)
        onCommit(s)
      },
    )

    Text(
      stringResource(R.string.player_layout_editor_background_opacity, (draft.backgroundOpacity * 100).toInt()),
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
    )
    Slider(
      value = draft.backgroundOpacity,
      onValueChange = { update(draft.copy(backgroundOpacity = it)) },
      valueRange = 0f..1f,
      onValueChangeFinished = { onCommit(draft) },
      enabled = draft.showBackground,
    )

    SwitchRow(
      label = stringResource(R.string.player_layout_editor_show_border),
      checked = draft.showBorder,
      onCheckedChange = {
        val s = draft.copy(showBorder = it)
        update(s)
        onCommit(s)
      },
    )

    Text(
      stringResource(R.string.player_layout_editor_border_opacity, (draft.borderOpacity * 100).toInt()),
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
    )
    Slider(
      value = draft.borderOpacity,
      onValueChange = { update(draft.copy(borderOpacity = it)) },
      valueRange = 0f..1f,
      onValueChangeFinished = { onCommit(draft) },
      enabled = draft.showBorder,
    )

    Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller)) {
      TextButton(onClick = {
        val s = ControlStyle.Default
        update(s)
        onCommit(s)
      }) { Text(stringResource(R.string.player_layout_editor_reset_style)) }
    }
  }
}

@Composable
private fun SwitchRow(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}
