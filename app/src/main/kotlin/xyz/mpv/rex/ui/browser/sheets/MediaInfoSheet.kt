@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package xyz.mpv.rex.ui.browser.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import xyz.mpv.rex.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import xyz.mpv.rex.utils.media.MediaFormatter
import xyz.mpv.rex.utils.media.MediaInfoOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import xyz.mpv.rex.ui.controls.TonalIconTone
import xyz.mpv.rex.ui.controls.tonalIconButtonColors
import xyz.mpv.rex.presentation.components.PlayerSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaInfoSheet(uri: Uri, onDismiss: () -> Unit) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    dragHandle = {
      Box(
        modifier = Modifier
          .padding(top = 16.dp, bottom = 12.dp)
          .size(width = 36.dp, height = 4.dp)
          .background(
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
            shape = CircleShape,
          )
      )
    },
  ) {
    MediaInfoBody(uri = uri, showHeading = true)
  }
}

/**
 * The player's version of the file-info panel, on the same docked sheet as every other player
 * sheet. The content is [MediaInfoBody], so the browser and the player cannot drift apart.
 */
@Composable
fun PlayerMediaInfoSheet(uri: Uri, onDismiss: () -> Unit) {
  PlayerSheet(onDismissRequest = onDismiss, headerTitle = stringResource(R.string.media_info_title)) {
    MediaInfoBody(uri = uri, showHeading = false)
  }
}

/**
 * @param showHeading draws the "Media info" heading above the file name. The player's sheet already
 *   has a header, so it passes false and keeps only the file name with copy and share.
 */
@Composable
private fun MediaInfoBody(uri: Uri, showHeading: Boolean) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var isLoading by remember { mutableStateOf(true) }
  var error by remember { mutableStateOf<String?>(null) }
  var textContent by remember { mutableStateOf<String?>(null) }
  var fullMediaInfoText by remember { mutableStateOf<String?>(null) }
  val defaultFileName = stringResource(R.string.media_info_default_file_name)
  val unknownFileName = stringResource(R.string.media_info_unknown_file_name)
  val failedToLoadText = stringResource(R.string.media_info_failed_to_load)
  val unknownErrorText = stringResource(R.string.media_info_unknown_error)
  val analyzingText = stringResource(R.string.media_info_analyzing)
  val initialName = uri.lastPathSegment?.substringAfterLast('/') ?: defaultFileName
  var fileName by remember { mutableStateOf(initialName) }

  LaunchedEffect(uri) {
    withContext(Dispatchers.IO) {
      val resolvedFileName = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
          val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
          if (nameIndex >= 0 && cursor.moveToFirst()) {
            cursor.getString(nameIndex) ?: uri.lastPathSegment ?: unknownFileName
          } else {
            uri.lastPathSegment ?: unknownFileName
          }
        } ?: uri.lastPathSegment ?: unknownFileName
      } catch (e: Exception) {
        uri.lastPathSegment ?: unknownFileName
      }

      withContext(Dispatchers.Main) {
        fileName = resolvedFileName
      }

      try {
        val textResult = MediaInfoOps.generateTextOutput(context, uri, resolvedFileName)
        withContext(Dispatchers.Main) {
          textResult.onSuccess { text ->
            fullMediaInfoText = text
            textContent = text.trim()
            isLoading = false
          }.onFailure { e ->
            error = e.message ?: failedToLoadText
            isLoading = false
          }
        }
      } catch (e: Exception) {
        withContext(Dispatchers.Main) {
          error = e.message ?: unknownErrorText
          isLoading = false
        }
      }
    }
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(start = 20.dp, end = 16.dp, bottom = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(
      modifier = Modifier
        .weight(1f)
        .padding(end = 12.dp),
    ) {
      if (showHeading) {
        Text(
          text = stringResource(R.string.media_info_title),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(2.dp))
      }
      Text(
        text = fileName,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (showHeading) FontWeight.Medium else FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (!isLoading && error == null && textContent != null) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilledTonalIconButton(
          onClick = {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText(
              context.getString(R.string.media_info_clipboard_label, fileName),
              textContent!!,
            )
            clipboard.setPrimaryClip(clip)
            Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
          },
          shape = CircleShape,
          colors = tonalIconButtonColors(TonalIconTone.Secondary),
        ) {
          Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.copy))
        }
        FilledTonalIconButton(
          onClick = {
            scope.launch { shareMediaInfo(context, textContent!!, fileName) }
          },
          shape = CircleShape,
          colors = tonalIconButtonColors(TonalIconTone.Secondary),
        ) {
          Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.generic_share))
        }
      }
    }
  }
  when {
    isLoading -> {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(240.dp),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          CircularProgressIndicator(
            strokeWidth = 4.dp,
            strokeCap = StrokeCap.Round,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(44.dp),
          )
          Text(
            text = analyzingText,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    error != null -> {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .padding(20.dp),
        contentAlignment = Alignment.Center,
      ) {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
          shape = MaterialTheme.shapes.extraLargeIncreased,
        ) {
          Text(
            text = stringResource(R.string.media_info_error_prefix, error ?: ""),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(20.dp),
          )
        }
      }
    }
    fullMediaInfoText != null -> {
      val sections = remember(fullMediaInfoText) { parseMediaInfoSections(fullMediaInfoText!!) }
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        sections.forEach { section ->
          MediaInfoSectionCard(section)
        }
        Spacer(modifier = Modifier.height(16.dp))
      }
    }
  }
}

private data class InfoSection(val name: String, val properties: List<Pair<String, String>>)

private fun parseMediaInfoSections(text: String): List<InfoSection> {
    val sections = mutableListOf<InfoSection>()
    val lines = text.lines()
    var currentSectionName: String? = null
    val currentProperties = mutableListOf<Pair<String, String>>()

    for (line in lines) {
        when {
            line.trim().startsWith("=") || line.trim().isEmpty() -> continue
            line.contains("MEDIA INFO -") -> continue
            !line.startsWith(" ") && !line.contains(":") && line.trim().isNotEmpty() -> {
                if (currentSectionName != null && currentProperties.isNotEmpty()) {
                    sections.add(InfoSection(currentSectionName, currentProperties.toList()))
                    currentProperties.clear()
                }
                currentSectionName = line.trim()
            }
            line.contains(":") -> {
                val parts = line.split(":", limit = 2)
                if (parts.size == 2) {
                    val key = parts[0].trim()
                    val value = parts[1].trim()
                    if (key.isNotEmpty() && value.isNotEmpty()) currentProperties.add(key to value)
                }
            }
        }
    }
    if (currentSectionName != null && currentProperties.isNotEmpty()) {
        sections.add(InfoSection(currentSectionName, currentProperties.toList()))
    }
    return sections
}

@Composable
private fun MediaInfoSectionCard(section: InfoSection) {
    val sectionIcon = when {
        section.name.startsWith("Video", ignoreCase = true) -> Icons.Outlined.Movie
        section.name.startsWith("Audio", ignoreCase = true) -> Icons.Outlined.Audiotrack
        section.name.startsWith("Text", ignoreCase = true) -> Icons.Outlined.Subtitles
        else -> Icons.Outlined.Info
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        shape = MaterialTheme.shapes.extraLargeIncreased,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            // Expressive Section Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = sectionIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = section.name,
                        style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        text = "${section.properties.size}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                thickness = 1.dp,
            )

            // Properties
            SelectionContainer {
                Column {
                    section.properties.forEachIndexed { index, (key, value) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = key,
                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                            )
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1.4f),
                                )
                            }
                        }

                        if (index < section.properties.size - 1) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f),
                                thickness = 0.5.dp,
                            )
                        }
                    }
                }
            }
        }
    }
}

private suspend fun shareMediaInfo(context: Context, content: String, fileName: String) {
    withContext(Dispatchers.IO) {
        try {
            // Internal cache file name, not user-facing UI text — intentionally not localized.
            val textFileName = "mediainfo_${fileName.substringBeforeLast('.')}.txt"
            val file = File(context.cacheDir, textFileName)
            file.writeText(content)
            withContext(Dispatchers.Main) {
                val fileUri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, fileUri)
                    putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.media_info_share_subject, fileName))
                    putExtra(Intent.EXTRA_TEXT, context.getString(R.string.media_info_share_text, fileName))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(shareIntent, context.getString(R.string.media_info_share_chooser_title)),
                )
            }
        } catch (e: Exception) {
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    context.getString(R.string.media_info_share_failed, e.message ?: ""),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MultiSelectionInfoSheet(count: Int, totalBytes: Long, totalDurationMs: Long, onDismiss: () -> Unit, unit: String = "file") {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val context = LocalContext.current

    val unitPluralRes = when (unit) {
        "folder" -> R.plurals.item_type_folder_plural
        "video" -> R.plurals.item_type_video_plural
        "playlist" -> R.plurals.item_type_playlist_plural
        "item" -> R.plurals.item_type_item_plural
        else -> R.plurals.item_type_file_plural
    }
    val countWithUnit = "$count ${context.resources.getQuantityString(unitPluralRes, count)}"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 12.dp)
                    .size(width = 32.dp, height = 4.dp)
                    .background(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        shape = MaterialTheme.shapes.extraLarge,
                    )
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.media_info_selection_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.media_info_selected_label),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = countWithUnit,
                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.total_size),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = MediaFormatter.formatFileSize(totalBytes),
                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.media_info_total_length),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = MediaFormatter.formatDuration(totalDurationMs),
                                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}
