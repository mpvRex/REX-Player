package xyz.mpv.rex.ui.browser.dialogs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import xyz.mpv.rex.R
import xyz.mpv.rex.database.entities.PlaylistAutoSyncPeriod
import xyz.mpv.rex.database.entities.PlaylistEntity

@Composable
fun autoSyncPeriodLabel(period: PlaylistAutoSyncPeriod): String =
  when (period) {
    PlaylistAutoSyncPeriod.EVERY_TIME -> stringResource(R.string.playlist_auto_sync_every_time)
    PlaylistAutoSyncPeriod.DAILY -> stringResource(R.string.playlist_auto_sync_daily)
    PlaylistAutoSyncPeriod.THREE_DAYS -> stringResource(R.string.playlist_auto_sync_3_days)
    PlaylistAutoSyncPeriod.WEEKLY -> stringResource(R.string.playlist_auto_sync_weekly)
  }

/**
 * Shared auto-sync toggle + period dropdown field used in both the YouTube playlist
 * import dialog and the Edit YouTube Playlist dialog.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YoutubeAutoSyncSection(
  autoSyncEnabled: Boolean,
  onAutoSyncEnabledChange: (Boolean) -> Unit,
  selectedPeriod: PlaylistAutoSyncPeriod,
  onPeriodSelected: (PlaylistAutoSyncPeriod) -> Unit,
  enabled: Boolean = true,
  modifier: Modifier = Modifier,
) {
  var periodMenuExpanded by remember { mutableStateOf(false) }

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Card(
      modifier = Modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.large,
      colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
      ),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.playlist_auto_sync),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = stringResource(R.string.playlist_auto_sync_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = autoSyncEnabled,
          onCheckedChange = { checked ->
            onAutoSyncEnabledChange(checked)
            if (!checked) periodMenuExpanded = false
          },
          enabled = enabled,
        )
      }
    }

    AnimatedVisibility(visible = autoSyncEnabled) {
      ExposedDropdownMenuBox(
        expanded = periodMenuExpanded && enabled,
        onExpandedChange = { if (enabled) periodMenuExpanded = it },
        modifier = Modifier.fillMaxWidth(),
      ) {
        OutlinedTextField(
          value = autoSyncPeriodLabel(selectedPeriod),
          onValueChange = { },
          readOnly = true,
          enabled = enabled,
          singleLine = true,
          label = { Text(stringResource(R.string.playlist_auto_sync_period)) },
          trailingIcon = {
            ExposedDropdownMenuDefaults.TrailingIcon(expanded = periodMenuExpanded && enabled)
          },
          modifier = Modifier
            .fillMaxWidth()
            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
          expanded = periodMenuExpanded && enabled,
          onDismissRequest = { periodMenuExpanded = false },
        ) {
          PlaylistAutoSyncPeriod.entries.forEach { period ->
            DropdownMenuItem(
              text = { Text(autoSyncPeriodLabel(period)) },
              onClick = {
                onPeriodSelected(period)
                periodMenuExpanded = false
              },
            )
          }
        }
      }
    }
  }
}

/**
 * Dialog for editing an existing YouTube playlist's name and auto-sync configuration.
 */
@Composable
fun EditYoutubePlaylistDialog(
  playlist: PlaylistEntity,
  onDismiss: () -> Unit,
  onSave: (name: String, autoSyncPeriod: PlaylistAutoSyncPeriod?) -> Unit,
) {
  var playlistName by remember(playlist.id) {
    mutableStateOf(
      TextFieldValue(
        text = playlist.name,
        selection = TextRange(playlist.name.length),
      ),
    )
  }
  var autoSyncEnabled by remember(playlist.id) {
    mutableStateOf(playlist.isAutoSyncEnabled)
  }
  var selectedPeriod by remember(playlist.id) {
    mutableStateOf(playlist.parsedAutoSyncPeriod ?: PlaylistAutoSyncPeriod.DEFAULT)
  }
  val focusRequester = remember { FocusRequester() }

  LaunchedEffect(Unit) {
    focusRequester.requestFocus()
  }

  Dialog(onDismissRequest = onDismiss) {
    Card(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      shape = MaterialTheme.shapes.extraLarge,
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Text(
          text = stringResource(R.string.edit_youtube_playlist),
          style = MaterialTheme.typography.headlineSmall,
        )

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          OutlinedTextField(
            value = playlistName,
            onValueChange = { playlistName = it },
            label = { Text(stringResource(R.string.playlist_name)) },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .focusRequester(focusRequester),
          )

          YoutubeAutoSyncSection(
            autoSyncEnabled = autoSyncEnabled,
            onAutoSyncEnabledChange = { autoSyncEnabled = it },
            selectedPeriod = selectedPeriod,
            onPeriodSelected = { selectedPeriod = it },
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(
            onClick = onDismiss,
            shape = MaterialTheme.shapes.extraLarge,
          ) {
            Text(stringResource(R.string.generic_cancel))
          }
          Spacer(modifier = Modifier.width(8.dp))
          Button(
            onClick = {
              val trimmed = playlistName.text.trim()
              if (trimmed.isNotBlank()) {
                onSave(trimmed, if (autoSyncEnabled) selectedPeriod else null)
              }
            },
            enabled = playlistName.text.isNotBlank(),
            shape = MaterialTheme.shapes.extraLarge,
          ) {
            Text(stringResource(R.string.save))
          }
        }
      }
    }
  }
}
