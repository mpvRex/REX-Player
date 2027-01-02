package xyz.mpv.rex.feature.privatespace

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.VideoLibrary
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import xyz.mpv.rex.R
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.domain.thumbnail.ThumbnailRepository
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
  var openFolder by remember { mutableStateOf<String?>(null) }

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

  val grouped =
    remember(videos) {
      videos
        ?.groupBy { PrivateSpaceRepository.folderOf(it) }
        ?.toList()
        ?.sortedByDescending { (_, list) -> list.maxOf { it.dateModified } }
    }
  // A folder that disappeared (media rescanned/removed) falls back to the folder overview.
  val activeFolder = openFolder?.takeIf { folder -> grouped?.any { it.first == folder } == true }
  val folderVideos =
    remember(grouped, activeFolder) {
      if (activeFolder == null) emptyList()
      else grouped?.firstOrNull { it.first == activeFolder }?.second.orEmpty()
    }

  BackHandler(enabled = !importing) {
    if (activeFolder != null) openFolder = null else onBack()
  }

  val allSelected = folderVideos.isNotEmpty() && folderVideos.all { it.id in selectedIds }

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
    title = activeFolder ?: stringResource(R.string.private_space_picker_title),
    showBackButton = true,
    onBackClick = {
      if (!importing) {
        if (activeFolder != null) openFolder = null else onBack()
      }
    },
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
    actions = {
      if (permissionGranted && activeFolder != null && folderVideos.isNotEmpty() && !importing) {
        TextButton(
          onClick = {
            val ids = folderVideos.map { it.id }.toSet()
            selectedIds =
              if (allSelected) {
                selectedIds - ids
              } else {
                selectedIds + ids
              }
          }
        ) {
          Text(
            stringResource(
              if (allSelected) {
                R.string.private_space_picker_clear_all
              } else {
                R.string.private_space_picker_select_all
              }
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
      val groups = grouped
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

        loading || videos == null || groups == null ->
          CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))

        videos!!.isEmpty() ->
          Text(
            text = stringResource(R.string.private_space_picker_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.align(Alignment.Center),
          )

        activeFolder == null ->
          LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = navBarHeight + 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(groups, key = { it.first }) { (folder, folderItems) ->
              PickerFolderRow(
                folder = folder,
                videos = folderItems,
                selectedCount = folderItems.count { it.id in selectedIds },
                enabled = !importing,
                onClick = { openFolder = folder },
              )
            }
          }

        else ->
          LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = navBarHeight + 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            items(folderVideos, key = { it.id }) { video ->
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
              PickerVideoRow(video = video, checked = checked, onClick = toggle)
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

@Composable
private fun PickerThumbnail(
  video: Video,
  modifier: Modifier = Modifier,
  iconSize: Dp = 24.dp,
) {
  val thumbnailRepository = koinInject<ThumbnailRepository>()
  val density = LocalDensity.current
  val widthPx = with(density) { THUMB_WIDTH.roundToPx() }
  val heightPx = with(density) { THUMB_HEIGHT.roundToPx() }
  var bitmap by remember(video.id) { mutableStateOf<Bitmap?>(null) }
  LaunchedEffect(video.id) {
    bitmap =
      withContext(Dispatchers.IO) {
        runCatching { thumbnailRepository.getThumbnail(video, widthPx, heightPx) }.getOrNull()
      }
  }
  Box(
    modifier = modifier.background(MaterialTheme.colorScheme.secondaryContainer),
    contentAlignment = Alignment.Center,
  ) {
    val thumb = bitmap
    if (thumb != null) {
      Image(
        bitmap = thumb.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Icon(
        imageVector = Icons.Rounded.VideoLibrary,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(iconSize),
      )
    }
  }
}

@Composable
private fun PickerFolderRow(
  folder: String,
  videos: List<Video>,
  selectedCount: Int,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val totalSize = remember(videos) { videos.sumOf { it.size } }
  Card(
    modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PickerThumbnail(
        video = videos.first(),
        modifier = Modifier.size(width = 88.dp, height = 50.dp).clip(RoundedCornerShape(10.dp)),
        iconSize = 22.dp,
      )
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = folder,
          style = MaterialTheme.typography.bodyLarge,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text =
            stringResource(
              R.string.private_space_folder_summary,
              videos.size,
              MediaFormatter.formatFileSize(totalSize),
            ) +
              if (selectedCount > 0) {
                " · " +
                  stringResource(R.string.private_space_picker_selected_count, selectedCount)
              } else {
                ""
              },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(
        imageVector = Icons.Rounded.ChevronRight,
        contentDescription = stringResource(R.string.private_space_open_folder, folder),
        tint = MaterialTheme.colorScheme.outline,
      )
    }
  }
}

@Composable
private fun PickerVideoRow(
  video: Video,
  checked: Boolean,
  onClick: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Checkbox(checked = checked, onCheckedChange = { onClick() })
      Box(modifier = Modifier.size(width = 96.dp, height = 54.dp).clip(RoundedCornerShape(10.dp))) {
        PickerThumbnail(video = video, modifier = Modifier.fillMaxSize())
        if (video.duration > 0L) {
          Text(
            text = video.durationFormatted,
            style = MaterialTheme.typography.labelSmall,
            color = androidx.compose.ui.graphics.Color.White,
            maxLines = 1,
            modifier =
              Modifier.align(Alignment.BottomEnd)
                .padding(4.dp)
                .background(
                  androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.62f),
                  RoundedCornerShape(4.dp),
                )
                .padding(horizontal = 4.dp, vertical = 1.dp),
          )
        }
      }
      Spacer(Modifier.width(10.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = video.displayName,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = video.sizeFormatted,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.outline,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

private val THUMB_WIDTH = 96.dp
private val THUMB_HEIGHT = 54.dp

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
