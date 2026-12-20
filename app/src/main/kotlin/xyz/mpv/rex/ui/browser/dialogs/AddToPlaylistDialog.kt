package xyz.mpv.rex.ui.browser.dialogs

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Stream
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import xyz.mpv.rex.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import xyz.mpv.rex.database.entities.PlaylistEntity
import xyz.mpv.rex.database.repository.PlaylistDuplicateCheck
import xyz.mpv.rex.database.repository.PlaylistRepository
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.ui.browser.cards.MediaMetadataChip
import xyz.mpv.rex.ui.browser.states.EmptyState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToPlaylistDialog(
  isOpen: Boolean,
  videos: List<Video>,
  onDismiss: () -> Unit,
  onSuccess: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val repository = koinInject<PlaylistRepository>()
  val playlistsFromDb by repository.observeAllPlaylists().collectAsState(initial = emptyList())
  val playlists = remember(playlistsFromDb) {
    playlistsFromDb.sortedBy { it.name.lowercase() }
  }
  val scope = rememberCoroutineScope()
  var showCreateDialog by remember { mutableStateOf(false) }
  var pendingDuplicateWarning by remember { mutableStateOf<Pair<PlaylistEntity, PlaylistDuplicateCheck>?>(null) }
  val context = LocalContext.current

  if (!isOpen) return

  val candidateItems = remember(videos) {
    videos.map { video -> video.path to video.displayName }
  }

  fun showAddedToast(playlistName: String, addedCount: Int, skippedDuplicates: Int = 0) {
    val message = when {
      skippedDuplicates == 1 ->
        context.getString(R.string.playlist_added_skipped_one_duplicate, addedCount, playlistName)
      skippedDuplicates > 1 ->
        context.getString(R.string.playlist_added_skipped_duplicates, addedCount, playlistName, skippedDuplicates)
      addedCount == 1 ->
        context.getString(R.string.video_added_to, playlistName)
      else ->
        context.getString(R.string.n_videos_added_to, addedCount, playlistName)
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
  }

  if (showCreateDialog) {
    CreatePlaylistDialog(
      onDismiss = { showCreateDialog = false },
      onConfirm = { name ->
        scope.launch {
          val playlistId = repository.createPlaylist(name)
          val items = videos.map { video ->
            video.path to video.displayName
          }
          repository.addItemsToPlaylist(playlistId.toInt(), items)
          val message = if (videos.size == 1) {
            context.getString(R.string.video_added_to, name)
          } else {
            context.getString(R.string.n_videos_added_to, videos.size, name)
          }
          Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
          showCreateDialog = false
          onSuccess()
          onDismiss()
        }
      }
    )
    return
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    modifier = modifier,
    dragHandle = { AddToPlaylistDragHandle() },
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Text(
        text = stringResource(R.string.add_to_playlist),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
      )
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        // Show video count
        Text(
          text = if (videos.size == 1) {
            stringResource(R.string.adding_one_video_to_playlist)
          } else {
            stringResource(R.string.adding_n_videos_to_playlist, videos.size)
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Create new playlist button
        OutlinedButton(
          onClick = { showCreateDialog = true },
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.extraLarge,
        ) {
          Icon(
            imageVector = Icons.Filled.Add,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = stringResource(R.string.create_new_playlist),
            fontWeight = FontWeight.Medium,
          )
        }

        // Existing playlists
        if (playlists.isNotEmpty()) {
          Text(
            text = stringResource(R.string.existing_playlists),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
          )

          LazyColumn(
            modifier = Modifier.height(300.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
          ) {
            items(playlists, key = { it.id }) { playlist ->
              PlaylistItemCard(
                playlist = playlist,
                repository = repository,
                onClick = {
                  scope.launch {
                    val check = withContext(Dispatchers.IO) {
                      repository.partitionPlaylistDuplicates(playlist.id, candidateItems)
                    }
                    if (check.hasDuplicates) {
                      pendingDuplicateWarning = playlist to check
                    } else {
                      repository.addItemsToPlaylist(playlist.id, candidateItems)
                      showAddedToast(playlist.name, candidateItems.size)
                    }
                  }
                },
              )
            }
          }
        } else {
          // Empty state. EmptyState fills its parent and leaves 64.dp for the bottom navigation
          // bar, so it needs a bounded box here: the sheet's content column is unconstrained.
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(220.dp),
          ) {
            EmptyState(
              icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
              title = stringResource(R.string.no_playlists_yet),
              message = stringResource(R.string.create_first_playlist_above),
            )
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        TextButton(
          onClick = onDismiss,
          shape = MaterialTheme.shapes.extraLarge,
        ) {
          Text(stringResource(R.string.generic_cancel), fontWeight = FontWeight.Medium)
        }
        Button(
          onClick = {
            onSuccess()
            onDismiss()
          },
          colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
          ),
          shape = MaterialTheme.shapes.extraLarge,
        ) {
          Text(stringResource(R.string.done), fontWeight = FontWeight.Bold)
        }
      }
    }
  }

  pendingDuplicateWarning?.let { (playlist, check) ->
    DuplicatePlaylistItemsDialog(
      playlistName = playlist.name,
      totalSelectedCount = videos.size,
      duplicateCheck = check,
      onDismiss = { pendingDuplicateWarning = null },
      onSkipDuplicates = {
        pendingDuplicateWarning = null
        scope.launch {
          repository.addItemsToPlaylist(playlist.id, check.newItems)
          showAddedToast(
            playlistName = playlist.name,
            addedCount = check.newItems.size,
            skippedDuplicates = check.duplicateItems.size,
          )
        }
      },
      onAddAllAnyway = {
        pendingDuplicateWarning = null
        scope.launch {
          repository.addItemsToPlaylist(playlist.id, candidateItems)
          showAddedToast(playlist.name, candidateItems.size)
        }
      },
    )
  }
}

/** Drag handle matching the one the other browser sheets draw. */
@Composable
private fun AddToPlaylistDragHandle() {
  Box(
    modifier =
      Modifier
        .padding(vertical = 12.dp)
        .size(width = 32.dp, height = 4.dp)
        .background(
          color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
          shape = MaterialTheme.shapes.extraLarge,
        ),
  )
}

@Composable
private fun PlaylistItemCard(
  playlist: PlaylistEntity,
  repository: PlaylistRepository,
  onClick: () -> Unit,
) {
  val itemCount by repository.observePlaylistItemCount(playlist.id).collectAsState(initial = 0)
  val iconVector = when {
    playlist.isWebPlaylist -> Icons.Filled.SmartDisplay
    playlist.isM3uPlaylist -> Icons.Filled.Stream
    else -> Icons.AutoMirrored.Filled.PlaylistPlay
  }
  val typeLabel = when {
    playlist.isWebPlaylist -> "YouTube"
    playlist.isM3uPlaylist -> "Network"
    else -> "Local"
  }
  val (chipColor, chipBgColor) = when {
    playlist.isWebPlaylist ->
      MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.secondaryContainer
    playlist.isM3uPlaylist ->
      MaterialTheme.colorScheme.tertiary to MaterialTheme.colorScheme.tertiaryContainer
    else ->
      MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
  }

  Card(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick),
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(
      containerColor = MaterialTheme.colorScheme.surfaceVariant,
    ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = iconVector,
        contentDescription = null,
        modifier = Modifier.size(36.dp),
        tint = chipColor,
      )
      Spacer(modifier = Modifier.width(12.dp))
      Column(
        modifier = Modifier.weight(1f),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = playlist.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          MediaMetadataChip(
            text = typeLabel,
            color = chipBgColor,
            contentColor = chipColor,
          )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = stringResource(R.string.playlist_videos_count, itemCount, formatDate(playlist.updatedAt)),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun DuplicatePlaylistItemsDialog(
  playlistName: String,
  totalSelectedCount: Int,
  duplicateCheck: PlaylistDuplicateCheck,
  onDismiss: () -> Unit,
  onSkipDuplicates: () -> Unit,
  onAddAllAnyway: () -> Unit,
) {
  val duplicateNames = remember(duplicateCheck) {
    duplicateCheck.duplicateItems.map { it.second }.distinct()
  }

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      modifier = Modifier.fillMaxWidth(),
      shape = MaterialTheme.shapes.extraLarge,
      color = MaterialTheme.colorScheme.surface,
      tonalElevation = 6.dp,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Icon(
          imageVector = Icons.Filled.WarningAmber,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(28.dp),
        )

        Text(
          text = stringResource(R.string.playlist_duplicate_title),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
        )

        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          val headerMessage = when {
            totalSelectedCount == 1 ->
              stringResource(
                R.string.playlist_duplicate_single_message,
                duplicateNames.firstOrNull().orEmpty(),
                playlistName,
              )
            duplicateCheck.allDuplicates ->
              stringResource(
                R.string.playlist_duplicate_all_message,
                duplicateCheck.duplicateItems.size,
                playlistName,
              )
            else ->
              stringResource(
                R.string.playlist_duplicate_partial_message,
                duplicateCheck.duplicateItems.size,
                totalSelectedCount,
                playlistName,
              )
          }

          Text(
            text = headerMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          if (totalSelectedCount > 1 && duplicateNames.isNotEmpty()) {
            Card(
              colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
              ),
              shape = MaterialTheme.shapes.large,
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(max = 180.dp)
                  .verticalScroll(rememberScrollState())
                  .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                duplicateNames.forEach { name ->
                  Text(
                    text = "• $name",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }

        if (duplicateCheck.allDuplicates) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            OutlinedButton(
              onClick = onAddAllAnyway,
              modifier = Modifier.weight(1f),
              shape = MaterialTheme.shapes.extraLarge,
            ) {
              Text(
                text = stringResource(R.string.playlist_duplicate_add_anyway),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            Button(
              onClick = onDismiss,
              modifier = Modifier.weight(1f),
              shape = MaterialTheme.shapes.extraLarge,
            ) {
              Text(
                text = stringResource(R.string.generic_cancel),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
              )
            }
          }
        } else {
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = onSkipDuplicates,
              modifier = Modifier.fillMaxWidth(),
              shape = MaterialTheme.shapes.extraLarge,
            ) {
              Text(
                text = stringResource(R.string.playlist_duplicate_skip),
                fontWeight = FontWeight.Bold,
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                shape = MaterialTheme.shapes.extraLarge,
              ) {
                Text(
                  text = stringResource(R.string.generic_cancel),
                  maxLines = 1,
                )
              }
              FilledTonalButton(
                onClick = onAddAllAnyway,
                modifier = Modifier.weight(1f),
                shape = MaterialTheme.shapes.extraLarge,
              ) {
                Text(
                  text = stringResource(R.string.playlist_duplicate_add_all),
                  maxLines = 1,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CreatePlaylistDialog(
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var playlistName by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = stringResource(R.string.create_new_playlist),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      OutlinedTextField(
        value = playlistName,
        onValueChange = { playlistName = it },
        label = { Text(stringResource(R.string.playlist_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
      )
    },
    confirmButton = {
      Button(
        onClick = {
          if (playlistName.isNotBlank()) {
            onConfirm(playlistName.trim())
          }
        },
        enabled = playlistName.isNotBlank(),
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text(stringResource(R.string.create), fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text(stringResource(R.string.generic_cancel), fontWeight = FontWeight.Medium)
      }
    },
    containerColor = MaterialTheme.colorScheme.surface,
    tonalElevation = 6.dp,
    shape = MaterialTheme.shapes.extraLarge,
  )
}

private fun formatDate(timestamp: Long): String {
  val sdf = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
  return sdf.format(Date(timestamp))
}
