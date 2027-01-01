package xyz.mpv.rex.feature.privatespace

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.mpv.rex.R
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.presentation.components.CollapsibleHeaderScreen
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.utils.media.MediaFormatter
import xyz.mpv.rex.utils.permission.PermissionUtils
import java.io.File

/** Summary shown once the picker finishes moving the selected videos. */
internal data class ImportSummary(
  val imported: Int,
  val deleteFailed: Int,
  val failed: Int,
)

/**
 * Full-screen picker listing every video in shared storage. Selected videos are copied into
 * Private Space and their originals are deleted, so they vanish from Gallery and the media
 * library. Needs storage access (all-files on Android 11+ for the non-scoped build).
 */
@Composable
internal fun PrivateSpacePickerScreen(
  onBack: () -> Unit,
  onFinished: (ImportSummary) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val navBarHeight = LocalNavigationBarHeight.current

  var permissionGranted by remember { mutableStateOf(PermissionUtils.isStoragePermissionGranted(context)) }
  var resumeTick by remember { mutableIntStateOf(0) }
  var videos by remember { mutableStateOf<List<Video>?>(null) }
  var loading by remember { mutableStateOf(true) }
  var selectedIds by remember { mutableStateOf(setOf<Long>()) }
  var importing by remember { mutableStateOf(false) }
  var importCurrent by remember { mutableIntStateOf(0) }
  var importTotal by remember { mutableIntStateOf(0) }

  val runtimePermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { resumeTick++ }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          permissionGranted = PermissionUtils.isStoragePermissionGranted(context)
          resumeTick++
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(permissionGranted, resumeTick) {
    if (!permissionGranted) {
      videos = null
      loading = false
      return@LaunchedEffect
    }
    loading = true
    val loaded = loadDeviceVideos(context)
    videos = loaded
    loading = false
    // Drop selections that no longer exist.
    val ids = loaded.map { it.id }.toSet()
    selectedIds = selectedIds.filter { it in ids }.toSet()
  }

  BackHandler(enabled = !importing) { onBack() }

  val allSelected = videos != null && videos!!.isNotEmpty() && selectedIds.size == videos!!.size

  fun startImport() {
    val list = (videos ?: emptyList()).filter { it.id in selectedIds }
    if (list.isEmpty() || importing) return
    importing = true
    importTotal = list.size
    importCurrent = 0
    scope.launch {
      var imported = 0
      var deleteFailed = 0
      var failed = 0
      for ((index, video) in list.withIndex()) {
        importCurrent = index + 1
        val outcome = PrivateSpaceRepository.importVideo(context, video)
        if (outcome.video != null) {
          imported++
          if (!outcome.originalDeleted) deleteFailed++
        } else {
          failed++
        }
      }
      importing = false
      onFinished(ImportSummary(imported, deleteFailed, failed))
    }
  }

  CollapsibleHeaderScreen(
    title = stringResource(R.string.private_space_picker_title),
    showBackButton = true,
    onBackClick = { if (!importing) onBack() },
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
    actions = {
      if (permissionGranted && !videos.isNullOrEmpty() && !importing) {
        TextButton(
          onClick = {
            val all = videos.orEmpty()
            selectedIds =
              if (allSelected) {
                emptySet()
              } else {
                all.map { it.id }.toSet()
              }
          }
        ) {
          Text(
            stringResource(
              if (allSelected) R.string.private_space_picker_clear_all else R.string.private_space_picker_select_all
            )
          )
        }
      }
    },
    floatingActionButton = {
      if (permissionGranted && selectedIds.isNotEmpty() && !importing) {
        ExtendedFloatingActionButton(
          onClick = { startImport() },
          icon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
          text = { Text(stringResource(R.string.private_space_picker_import, selectedIds.size)) },
        )
      }
    },
  ) { contentModifier ->
    Box(modifier = contentModifier.fillMaxSize()) {
      when {
        !permissionGranted ->
          StoragePermissionPrompt(
            modifier = Modifier.align(Alignment.Center),
            onRequest = {
              PermissionUtils.requestStorageAccess(context) {
                runtimePermissionLauncher.launch(PermissionUtils.getStoragePermission())
              }
            },
          )

        loading || videos == null ->
          CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))

        videos!!.isEmpty() ->
          Text(
            text = stringResource(R.string.private_space_picker_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.align(Alignment.Center),
          )

        else ->
          LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = navBarHeight + 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(videos.orEmpty(), key = { it.id }) { video ->
              val checked = video.id in selectedIds
              val toggle = {
                if (!importing) {
                  selectedIds =
                    if (checked) {
                      selectedIds - video.id
                    } else {
                      selectedIds + video.id
                    }
                }
              }
              Card(
                modifier = Modifier.fillMaxWidth().clickable(onClick = toggle),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Checkbox(checked = checked, onCheckedChange = { toggle() })
                  Spacer(Modifier.width(4.dp))
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = video.displayName,
                      style = MaterialTheme.typography.bodyLarge,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                      text =
                        "${video.bucketDisplayName.ifBlank { "Storage" }} · " +
                          "${video.durationFormatted} · ${video.sizeFormatted}",
                      style = MaterialTheme.typography.bodySmall,
                      color = MaterialTheme.colorScheme.outline,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
              }
            }
          }
      }
    }
  }

  if (importing) {
    Dialog(
      onDismissRequest = {},
      properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
      Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
        Column(
          modifier = Modifier.padding(horizontal = 32.dp, vertical = 24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          CircularProgressIndicator()
          Spacer(Modifier.height(16.dp))
          Text(
            text = stringResource(R.string.private_space_importing_title),
            style = MaterialTheme.typography.titleMedium,
          )
          Spacer(Modifier.height(6.dp))
          Text(
            text = stringResource(
              R.string.private_space_importing_progress,
              importCurrent,
              importTotal,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@Composable
private fun StoragePermissionPrompt(
  modifier: Modifier = Modifier,
  onRequest: () -> Unit,
) {
  Column(
    modifier = modifier.padding(horizontal = 32.dp, vertical = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = Icons.Rounded.Lock,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.outline,
      modifier = Modifier.size(52.dp),
    )
    Spacer(Modifier.height(16.dp))
    Text(
      text = stringResource(R.string.private_space_picker_permission_title),
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.private_space_picker_permission_desc),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(20.dp))
    Button(onClick = onRequest) {
      Text(stringResource(R.string.private_space_picker_permission_button))
    }
  }
}

/** Queries every video in shared storage, newest first. */
private suspend fun loadDeviceVideos(context: Context): List<Video> =
  withContext(Dispatchers.IO) {
    val result = mutableListOf<Video>()
    val projection =
      arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DATA,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.DATE_MODIFIED,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.MIME_TYPE,
        MediaStore.Video.Media.BUCKET_ID,
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Video.Media.WIDTH,
        MediaStore.Video.Media.HEIGHT,
      )
    try {
      context.contentResolver
        .query(
          MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
          projection,
          null,
          null,
          "${MediaStore.Video.Media.DATE_MODIFIED} DESC",
        )
        ?.use { cursor ->
          val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
          val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
          val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
          val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
          val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
          val dateModifiedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
          val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
          val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
          val bucketIdCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
          val bucketNameCol =
            cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
          val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
          val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)

          while (cursor.moveToNext()) {
            val path = cursor.getString(dataCol) ?: continue
            if (path.isBlank()) continue
            val file = File(path)
            if (!file.exists() || file.length() <= 0L) continue

            val id = cursor.getLong(idCol)
            val displayName = cursor.getString(nameCol) ?: file.name
            val size = cursor.getLong(sizeCol)
            val duration = cursor.getLong(durationCol)
            val dateModified = cursor.getLong(dateModifiedCol)
            val dateAdded = cursor.getLong(dateAddedCol)
            val mimeType = cursor.getString(mimeCol) ?: "video/*"
            val bucketId = cursor.getString(bucketIdCol) ?: ""
            val bucketName = cursor.getString(bucketNameCol) ?: ""
            val width = cursor.getInt(widthCol)
            val height = cursor.getInt(heightCol)

            result.add(
              Video(
                id = id,
                title = displayName.substringBeforeLast('.'),
                displayName = displayName,
                path = path,
                uri =
                  Uri.withAppendedPath(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    id.toString(),
                  ),
                duration = duration,
                durationFormatted = MediaFormatter.formatDuration(duration),
                size = size,
                sizeFormatted = MediaFormatter.formatFileSize(size),
                dateModified = dateModified,
                dateAdded = dateAdded,
                mimeType = mimeType,
                bucketId = bucketId,
                bucketDisplayName = bucketName,
                width = width,
                height = height,
                rotation = 0,
                fps = 0f,
                resolution = MediaFormatter.formatResolution(width, height),
                hasEmbeddedSubtitles = false,
                subtitleCodec = "",
                isAudio = false,
              )
            )
          }
        }
    } catch (e: Exception) {
      Log.e("PrivateSpace", "Failed to query device videos", e)
    }
    result
  }
