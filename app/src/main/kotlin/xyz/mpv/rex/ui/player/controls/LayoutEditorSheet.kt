package xyz.mpv.rex.ui.player.controls

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.PlayerLayout
import xyz.mpv.rex.preferences.PlayerLayoutOps
import xyz.mpv.rex.preferences.getPlayerButtonLabel
import xyz.mpv.rex.ui.preferences.components.PlayerButtonChip
import xyz.mpv.rex.ui.player.PlayerViewModel.LayoutSelection
import xyz.mpv.rex.ui.theme.spacing

/**
 * Editor chrome for the full-screen layout editor. Deliberately compact and docked to the bottom so
 * it never covers the replica's control bars, which are where the user is actually working.
 */
@Composable
fun LayoutEditorSheet(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  style: ControlStyle,
  isPortrait: Boolean,
  onSelectionChange: (LayoutSelection?) -> Unit,
  onLayoutChange: (PlayerLayout) -> Unit,
  onStyleChange: (ControlStyle) -> Unit,
  onSave: () -> Unit,
  onCancel: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var styleTab by remember { mutableStateOf(false) }

  Surface(
    modifier = modifier,
    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
  ) {
    Column(modifier = Modifier.padding(MaterialTheme.spacing.small)) {
      Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TabButton(
          label = stringResource(R.string.player_layout_editor_tab_layout),
          selected = !styleTab,
          onClick = { styleTab = false },
        )
        Spacer(Modifier.width(MaterialTheme.spacing.extraSmall))
        TabButton(
          label = stringResource(R.string.player_layout_editor_tab_style),
          selected = styleTab,
          onClick = { styleTab = true },
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onCancel) { Text(stringResource(R.string.player_layout_editor_cancel)) }
        Spacer(Modifier.width(MaterialTheme.spacing.extraSmall))
        TextButton(onClick = onSave) {
          Text(stringResource(R.string.player_layout_editor_save), fontWeight = FontWeight.SemiBold)
        }
      }
      Spacer(Modifier.height(MaterialTheme.spacing.smaller))
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(max = 180.dp)
            .verticalScroll(rememberScrollState()),
      ) {
        if (styleTab) {
          StyleControls(style = style, onStyleChange = onStyleChange)
        } else {
          LayoutControls(
            layout = layout,
            selection = selection,
            isPortrait = isPortrait,
            onSelectionChange = onSelectionChange,
            onLayoutChange = onLayoutChange,
          )
        }
      }
    }
  }
}

@Composable
private fun TabButton(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  TextButton(onClick = onClick) {
    Text(
      label,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
      color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun LayoutControls(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  isPortrait: Boolean,
  onSelectionChange: (LayoutSelection?) -> Unit,
  onLayoutChange: (PlayerLayout) -> Unit,
) {
  val region =
    selection?.region ?: if (isPortrait) LayoutRegion.PORTRAIT_BOTTOM else LayoutRegion.BOTTOM_RIGHT
  val regionLayout = layout[region]

  val target: PlayerButton? =
    selection?.let { sel ->
      sel.button
        ?: regionLayout.nodes.filterIsInstance<LayoutNode.Button>().firstOrNull { it.id == sel.nodeId }?.button
    }

  Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller)) {
    TextButton(
      onClick = {
        if (target != null) onLayoutChange(PlayerLayoutOps.moveButton(layout, region, target, -1))
      },
      enabled = target != null,
    ) { Text(stringResource(R.string.player_layout_editor_move_left)) }
    TextButton(
      onClick = {
        if (target != null) onLayoutChange(PlayerLayoutOps.moveButton(layout, region, target, 1))
      },
      enabled = target != null,
    ) { Text(stringResource(R.string.player_layout_editor_move_right)) }
    TextButton(
      onClick = {
        if (target != null) {
          onLayoutChange(PlayerLayoutOps.removeButton(layout, region, target))
          onSelectionChange(null)
        }
      },
      enabled = target != null,
    ) { Text(stringResource(R.string.player_layout_editor_remove)) }
    TextButton(
      onClick = {
        val (next, groupId) = PlayerLayoutOps.addGroup(layout, region)
        onLayoutChange(next)
        onSelectionChange(LayoutSelection(region, groupId))
      },
    ) { Text(stringResource(R.string.player_layout_editor_add_group)) }
  }

  Text(
    stringResource(R.string.player_layout_editor_add_button_to),
    style = MaterialTheme.typography.labelLarge,
  )
  val unused = PlayerLayoutOps.unusedButtons(layout, region)
  Row(
    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
    modifier = Modifier.fillMaxWidth(),
  ) {
    // A simple wrap-free row of the most useful actions is enough here; the full grid ships in the
    // replica's selection panel.
    unused.take(12).forEach { button ->
      PlayerButtonChip(
        button = button,
        enabled = true,
        onClick = { onLayoutChange(PlayerLayoutOps.addBareButton(layout, region, button)) },
      )
    }
  }
}

@Composable
internal fun StyleControls(
  style: ControlStyle,
  onStyleChange: (ControlStyle) -> Unit,
  enableGlass: Boolean? = null,
  onEnableGlassChange: ((Boolean) -> Unit)? = null,
) {
  Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall)) {
    Text(
      stringResource(R.string.player_layout_editor_corner_radius, style.cornerRadiusDp.toInt()),
      style = MaterialTheme.typography.labelLarge,
    )
    Slider(
      value = style.cornerRadiusDp,
      onValueChange = { onStyleChange(style.copy(cornerRadiusDp = it)) },
      valueRange = 0f..ControlStyle.MAX_CORNER_RADIUS,
      steps = ControlStyle.MAX_CORNER_RADIUS.toInt() - 1,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        stringResource(R.string.player_layout_editor_show_background),
        modifier = Modifier.weight(1f),
      )
      Switch(
        checked = style.showBackground,
        onCheckedChange = { onStyleChange(style.copy(showBackground = it)) },
      )
    }
    Text(
      stringResource(R.string.player_layout_editor_background_opacity, (style.backgroundOpacity * 100).toInt()),
      style = MaterialTheme.typography.labelLarge,
    )
    Slider(
      value = style.backgroundOpacity,
      onValueChange = { onStyleChange(style.copy(backgroundOpacity = it)) },
      valueRange = 0f..1f,
      enabled = style.showBackground,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.player_layout_editor_show_border), modifier = Modifier.weight(1f))
      Switch(checked = style.showBorder, onCheckedChange = { onStyleChange(style.copy(showBorder = it)) })
    }
    Text(
      stringResource(R.string.player_layout_editor_border_opacity, (style.borderOpacity * 100).toInt()),
      style = MaterialTheme.typography.labelLarge,
    )
    Slider(
      value = style.borderOpacity,
      onValueChange = { onStyleChange(style.copy(borderOpacity = it)) },
      valueRange = 0f..1f,
      enabled = style.showBorder,
    )
    val context = LocalContext.current
    val segmentedRequiresBgMsg = stringResource(R.string.player_layout_editor_segmented_groups_requires_bg)
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        if (!style.showBackground) {
          Modifier.clickable {
            Toast.makeText(context, segmentedRequiresBgMsg, Toast.LENGTH_SHORT).show()
          }
        } else {
          Modifier
        },
    ) {
      Text(
        stringResource(R.string.player_layout_editor_segmented_groups),
        color =
          if (style.showBackground) MaterialTheme.colorScheme.onSurface
          else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        modifier = Modifier.weight(1f),
      )
      Switch(
        checked = style.segmentedGroups && style.showBackground,
        enabled = style.showBackground,
        onCheckedChange = { onStyleChange(style.copy(segmentedGroups = it)) },
      )
    }
    if (enableGlass != null && onEnableGlassChange != null) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          stringResource(R.string.pref_appearance_enable_glass_player_controls_title),
          modifier = Modifier.weight(1f),
        )
        Switch(
          checked = enableGlass,
          onCheckedChange = onEnableGlassChange,
        )
      }
    }
    TextButton(onClick = { onStyleChange(ControlStyle.Default) }) {
      Text(stringResource(R.string.player_layout_editor_reset_style))
    }
  }
}
