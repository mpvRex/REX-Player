package xyz.mpv.rex.feature.privatespace

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.utils.permission.PermissionUtils
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.math.max

/**
 * Storage for Private Space.
 *
 * Videos are moved (copied, then the original is deleted from shared storage) into
 * `noBackupFilesDir/private_space/videos/`. That directory is private to the app, excluded from
 * Android auto-backup, and never scanned by the media library, so moved videos disappear from
 * Gallery and from REX's own library. Files are NOT encrypted at rest: the lock lives in
 * [PrivateSpaceLock].
 *
 * An `index.json` next to the videos keeps the display metadata (original name, size, duration).
 */
object PrivateSpaceRepository {
  private const val TAG = "PrivateSpace"
  private const val ROOT_DIR = "private_space"
  private const val VIDEOS_DIR = "videos"
  private const val THUMBS_DIR = "thumbs"
  private const val INDEX_FILE = "index.json"
  private const val RESTORE_FALLBACK_FOLDER = "Movies/REX"
  private const val BUFFER_SIZE = 256 * 1024
  private const val THUMB_MAX_PX = 384
  private const val THUMB_QUALITY = 80

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
  }
  private val indexMutex = Mutex()

  private fun rootDir(context: Context): File = File(context.noBackupFilesDir, ROOT_DIR)

  private fun videosDir(context: Context): File = File(rootDir(context), VIDEOS_DIR)

  private fun thumbsDir(context: Context): File = File(rootDir(context), THUMBS_DIR)

  private fun indexFile(context: Context): File = File(rootDir(context), INDEX_FILE)

  /** Absolute file backing [item]; only valid inside the app's private storage. */
  fun videoFile(context: Context, item: PrivateVideo): File = File(videosDir(context), item.fileName)

  /** Preview image for [item], generated on first import (see [ensureThumbnail]). */
  fun thumbnailFile(context: Context, item: PrivateVideo): File = File(thumbsDir(context), "${item.id}.jpg")

  /**
   * Returns the preview image for [item], generating it from the stored video if it doesn't exist
   * yet (videos imported before thumbnails were introduced, or after a failed extraction).
   * Blocking, disk-touching work: call from an IO coroutine.
   */
  suspend fun ensureThumbnail(context: Context, item: PrivateVideo): File? =
    withContext(Dispatchers.IO) {
      val thumb = thumbnailFile(context, item)
      if (thumb.exists() && thumb.length() > 0L) return@withContext thumb
      val video = videoFile(context, item)
      if (!video.exists() || video.length() <= 0L) return@withContext null
      val ok =
        runCatching { generateThumbnail(context, item, video) }
          .getOrElse { error ->
            Log.w(TAG, "Thumbnail generation failed for ${item.displayName}", error)
            false
          }
      if (ok) thumb else null
    }

  /** All readable entries, newest first. Missing/empty files are skipped defensively. */
  suspend fun listVideos(context: Context): List<PrivateVideo> =
    withContext(Dispatchers.IO) {
      indexMutex.withLock {
        readIndexLocked(context)
          .filter { item ->
            val file = videoFile(context, item)
            file.exists() && file.length() > 0L
          }
          .sortedByDescending { it.addedAt }
      }
    }

  /**
   * Copies [source] from shared storage into Private Space, then deletes the original (which also
   * removes it from the media library). The copy is kept even if deleting the original fails, so
   * the caller can warn the user about the leftover file.
   */
  suspend fun importVideo(context: Context, source: Video): PrivateImportOutcome =
    withContext(Dispatchers.IO) {
      val dir = videosDir(context)
      if (!dir.exists() && !dir.mkdirs()) {
        return@withContext PrivateImportOutcome(null, false, "Couldn't create private folder")
      }

      val id = UUID.randomUUID().toString()
      val ext = extensionOf(source.displayName, source.mimeType)
      val fileName = "$id.$ext"
      val target = File(dir, fileName)
      val tmp = File(dir, "$fileName.part")

      try {
        val input = openSource(context, source)
        if (input == null) {
          return@withContext PrivateImportOutcome(null, false, "Couldn't read source file")
        }
        val copied =
          input.use { stream ->
            tmp.outputStream().use { output -> copyWithCount(stream, output) }
          }
        if (copied <= 0L) {
          tmp.delete()
          return@withContext PrivateImportOutcome(null, false, "Source file is empty")
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
          // renameTo can fail on some file systems when the destination already exists.
          val copiedOk = runCatching { tmp.copyTo(target, overwrite = true) }.isSuccess
          tmp.delete()
          if (!copiedOk || !target.exists()) {
            target.delete()
            return@withContext PrivateImportOutcome(null, false, "Couldn't save video")
          }
        }

        val item =
          PrivateVideo(
            id = id,
            displayName = source.displayName.ifBlank { "video.$ext" },
            fileName = fileName,
            sizeBytes = copied,
            durationMs = max(0L, source.duration),
            addedAt = System.currentTimeMillis(),
            mimeType = source.mimeType,
            folder = folderOf(source),
          )

        indexMutex.withLock {
          writeIndexLocked(context, readIndexLocked(context) + item)
        }

        // Best effort: a missing preview must never make the import fail.
        runCatching { generateThumbnail(context, item, target) }
          .onFailure { Log.w(TAG, "Thumbnail generation failed for ${item.displayName}", it) }

        val deleted =
          runCatching { PermissionUtils.StorageOps.deleteVideos(context, listOf(source)) }
            .getOrElse { error ->
              Log.e(TAG, "Failed to delete original after import", error)
              Pair(0, 1)
            }

        PrivateImportOutcome(item, originalDeleted = deleted.first > 0)
      } catch (e: Exception) {
        Log.e(TAG, "Import failed", e)
        tmp.delete()
        PrivateImportOutcome(null, false, e.message ?: "Unknown error")
      }
    }

  /**
   * Copies [item] back to shared storage (its original folder when possible, otherwise Movies/REX)
   * and removes it from Private Space. Returns the folder that was used, or null on failure.
   */
  suspend fun restoreVideo(context: Context, item: PrivateVideo): String? =
    withContext(Dispatchers.IO) {
      val source = videoFile(context, item)
      if (!source.exists()) {
        removeFromIndex(context, item.id)
        return@withContext null
      }
      val destination =
        runCatching { exportToSharedStorage(context, source, item) }
          .getOrElse { error ->
            Log.e(TAG, "Restore failed", error)
            null
          }
      if (destination == null) return@withContext null
      source.delete()
      thumbnailFile(context, item).delete()
      removeFromIndex(context, item.id)
      destination
    }

  /** Permanently deletes the video. */
  suspend fun deleteVideo(context: Context, item: PrivateVideo): Boolean =
    withContext(Dispatchers.IO) {
      val file = videoFile(context, item)
      val deleted = if (file.exists()) file.delete() else true
      if (deleted) {
        thumbnailFile(context, item).delete()
        removeFromIndex(context, item.id)
      }
      deleted
    }

  /** Wipes the whole vault (used by "forgot PIN" and when disabling Private Space). */
  suspend fun deleteAll(context: Context): Boolean = withContext(Dispatchers.IO) {
    indexMutex.withLock {
      rootDir(context).deleteRecursively()
    }
  }

  private suspend fun removeFromIndex(context: Context, id: String) {
    indexMutex.withLock {
      val current = readIndexLocked(context)
      val updated = current.filterNot { it.id == id }
      if (updated.size != current.size) writeIndexLocked(context, updated)
    }
  }

  private fun readIndexLocked(context: Context): List<PrivateVideo> {
    val file = indexFile(context)
    if (!file.exists()) return emptyList()
    return runCatching {
      json.decodeFromString<List<PrivateVideo>>(file.readText())
    }.getOrElse { error ->
      Log.e(TAG, "Failed to read index", error)
      emptyList()
    }
  }

  private fun writeIndexLocked(context: Context, items: List<PrivateVideo>) {
    val root = rootDir(context)
    if (!root.exists()) root.mkdirs()
    val index = indexFile(context)
    val tmp = File(root, "$INDEX_FILE.tmp")
    tmp.writeText(json.encodeToString(items))
    if (!tmp.renameTo(index)) {
      index.delete()
      if (!tmp.renameTo(index)) {
        tmp.copyTo(index, overwrite = true)
        tmp.delete()
      }
    }
  }

  private fun openSource(context: Context, source: Video): InputStream? {
    val path = source.path
    if (path.isNotBlank() && !path.startsWith("content:")) {
      val file = File(path)
      if (file.exists() && file.canRead()) {
        val stream = runCatching { FileInputStream(file) }.getOrNull()
        if (stream != null) return stream
      }
    }
    return runCatching { context.contentResolver.openInputStream(source.uri) }.getOrNull()
  }

  /**
   * Folder the video was imported from, as a path relative to its storage volume
   * ("DCIM/Camera", "Download", ...). Falls back to the MediaStore bucket name.
   */
  fun folderOf(source: Video): String {
    val parent = source.path.substringBeforeLast('/', missingDelimiterValue = "")
    if (parent.isNotBlank()) {
      val candidate =
        when {
          parent.startsWith("/storage/emulated/0/") -> parent.removePrefix("/storage/emulated/0/")
          parent.startsWith("/sdcard/") -> parent.removePrefix("/sdcard/")
          else ->
            Regex("^/storage/[^/]+/(.+)$").find(parent)?.groupValues?.get(1)
              ?: parent.trim('/')
        }
      if (candidate.isNotBlank() && !candidate.startsWith("/")) return candidate
    }
    return source.bucketDisplayName.ifBlank { "Videos" }
  }

  /**
   * Relative folder (under the primary shared storage) the video should be restored to, taken from
   * the folder it was imported from. Null when the origin is unknown (items imported before
   * folders were recorded) or cannot be written to, in which case [RESTORE_FALLBACK_FOLDER] is used.
   */
  fun restoreFolderOrNull(item: PrivateVideo): String? {
    val folder = item.folder.trim().trim('/')
    if (folder.isEmpty() || folder.contains("..")) return null
    val lower = folder.lowercase()
    // Other apps' private dirs and Android's restricted trees can't be written through MediaStore.
    if (
      lower == "android" ||
        lower.startsWith("android/data") ||
        lower.startsWith("android/obb") ||
        lower.startsWith("android/sandbox") ||
        lower.startsWith("android/media")
    ) {
      return null
    }
    return folder
  }

  /** Human-readable destination shown in the restore dialog / toast. */
  fun restoreTargetLabel(item: PrivateVideo): String =
    restoreFolderOrNull(item) ?: RESTORE_FALLBACK_FOLDER

  /**
   * Extracts a representative frame from [video] and stores it as a small JPEG so the Private
   * Space list can show previews without exposing the video to the system media scanner.
   */
  private fun generateThumbnail(context: Context, item: PrivateVideo, video: File): Boolean {
    val dir = thumbsDir(context)
    if (!dir.exists() && !dir.mkdirs()) return false
    val thumb = thumbnailFile(context, item)
    val tmp = File(dir, "${item.id}.jpg.part")
    val retriever = MediaMetadataRetriever()
    try {
      retriever.setDataSource(video.absolutePath)
      val frame = extractFrame(retriever) ?: return false
      val ok =
        runCatching {
            tmp.outputStream().use { out ->
              frame.compress(Bitmap.CompressFormat.JPEG, THUMB_QUALITY, out)
            }
          }
          .getOrDefault(false)
      if (!ok || tmp.length() <= 0L) {
        tmp.delete()
        return false
      }
      if (thumb.exists()) thumb.delete()
      if (!tmp.renameTo(thumb)) {
        val copied = runCatching { tmp.copyTo(thumb, overwrite = true) }.isSuccess
        tmp.delete()
        if (!copied || !thumb.exists()) {
          thumb.delete()
          return false
        }
      }
      return true
    } finally {
      runCatching { retriever.release() }
    }
  }

  private fun extractFrame(retriever: MediaMetadataRetriever): Bitmap? {
    val timeUsCandidates = longArrayOf(1_000_000L, 0L, -1L)
    for (timeUs in timeUsCandidates) {
      val frame =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
              val w =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                  ?.toIntOrNull() ?: 0
              val h =
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                  ?.toIntOrNull() ?: 0
              if (w > 0 && h > 0) {
                val scale = minOf(1f, THUMB_MAX_PX.toFloat() / maxOf(w, h))
                val tw = maxOf(1, (w * scale).toInt())
                val th = maxOf(1, (h * scale).toInt())
                retriever.getScaledFrameAtTime(
                  timeUs,
                  MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                  tw,
                  th,
                )
              } else {
                null
              }
            } else {
              null
            }
          }
          .getOrNull()
          ?: runCatching {
              retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            .getOrNull()
      if (frame != null) return scaleDown(frame)
    }
    return null
  }

  private fun scaleDown(frame: Bitmap): Bitmap {
    val longest = maxOf(frame.width, frame.height)
    if (longest <= THUMB_MAX_PX) return frame
    val scale = THUMB_MAX_PX.toFloat() / longest
    val w = maxOf(1, (frame.width * scale).toInt())
    val h = maxOf(1, (frame.height * scale).toInt())
    val scaled = Bitmap.createScaledBitmap(frame, w, h, true)
    if (scaled !== frame) frame.recycle()
    return scaled
  }

  /** Returns the relative folder the file landed in, or null when nothing could be written. */
  private fun exportToSharedStorage(context: Context, source: File, item: PrivateVideo): String? {
    val mime = item.mimeType.ifBlank { mimeFromExtension(item.displayName) }
    val name = safeDisplayName(item.displayName)
    val preferred = restoreFolderOrNull(item)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = context.contentResolver
      val target = preferred ?: RESTORE_FALLBACK_FOLDER
      if (exportToMediaStore(resolver, source, mime, target, name)) return target
      // The original folder was rejected (restricted tree, read-only or missing volume): fall back once.
      if (
        target != RESTORE_FALLBACK_FOLDER &&
          exportToMediaStore(resolver, source, mime, RESTORE_FALLBACK_FOLDER, name)
      ) {
        RESTORE_FALLBACK_FOLDER
      } else {
        null
      }
    } else {
      @Suppress("DEPRECATION")
      val root = Environment.getExternalStorageDirectory()
      val preferredDir = preferred?.let { File(root, it) }
      if (
        preferred != null &&
          preferredDir != null &&
          exportToLegacyFolder(context, source, preferredDir, name, mime)
      ) {
        return preferred
      }
      @Suppress("DEPRECATION")
      val fallbackDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "REX")
      if (exportToLegacyFolder(context, source, fallbackDir, name, mime)) {
        RESTORE_FALLBACK_FOLDER
      } else {
        null
      }
    }
  }

  private fun exportToMediaStore(
    resolver: ContentResolver,
    source: File,
    mime: String,
    folder: String,
    preferredName: String,
  ): Boolean {
    val relativePath = "$folder/"
    val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val name = uniqueDisplayName(resolver, collection, relativePath, preferredName)
    val values =
      ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, name)
        put(MediaStore.Video.Media.MIME_TYPE, mime)
        put(MediaStore.Video.Media.RELATIVE_PATH, relativePath)
        put(MediaStore.Video.Media.IS_PENDING, 1)
      }
    val uri = runCatching { resolver.insert(collection, values) }.getOrNull() ?: return false
    return try {
      val output = resolver.openOutputStream(uri) ?: error("No output stream")
      FileInputStream(source).use { input -> output.use { out -> copyWithCount(input, out) } }
      val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
      resolver.update(uri, done, null, null)
      true
    } catch (e: Exception) {
      Log.e(TAG, "Restore to $relativePath failed", e)
      runCatching { resolver.delete(uri, null, null) }
      false
    }
  }

  /** Appends " (1)", " (2)"... when [preferred] already exists in [relativePath]. */
  private fun uniqueDisplayName(
    resolver: ContentResolver,
    collection: Uri,
    relativePath: String,
    preferred: String,
  ): String {
    val existing = mutableSetOf<String>()
    runCatching {
      resolver
        .query(
          collection,
          arrayOf(MediaStore.Video.Media.DISPLAY_NAME),
          "${MediaStore.Video.Media.RELATIVE_PATH} = ?",
          arrayOf(relativePath),
          null,
        )
        ?.use { cursor ->
          while (cursor.moveToNext()) cursor.getString(0)?.let(existing::add)
        }
    }
    if (preferred !in existing) return preferred
    val base = preferred.substringBeforeLast('.', preferred)
    val ext = preferred.substringAfterLast('.', "")
    var n = 1
    while (true) {
      val candidate = if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext"
      if (candidate !in existing) return candidate
      n++
    }
  }

  private fun exportToLegacyFolder(
    context: Context,
    source: File,
    dir: File,
    name: String,
    mime: String,
  ): Boolean {
    if (!dir.exists() && !dir.mkdirs()) return false
    var target = File(dir, name)
    if (target.exists()) {
      val base = name.substringBeforeLast('.', name)
      val ext = name.substringAfterLast('.', "")
      var n = 1
      while (target.exists()) {
        target = File(dir, if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext")
        n++
      }
    }
    return runCatching {
        FileInputStream(source).use { input -> target.outputStream().use { out -> copyWithCount(input, out) } }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        true
      }
      .getOrElse { error ->
        Log.e(TAG, "Restore to ${dir.absolutePath} failed", error)
        runCatching { target.delete() }
        false
      }
  }

  private fun safeDisplayName(name: String): String {
    val cleaned = name.replace('/', '_').replace('\\', '_').trim().trim('.')
    if (cleaned.isNotEmpty()) return cleaned
    return "video_${System.currentTimeMillis()}.mp4"
  }

  private fun extensionOf(displayName: String, mimeType: String): String {
    val ext =
      displayName
        .substringAfterLast('.', "")
        .lowercase()
        .filter { it.isLetterOrDigit() }
    if (ext.length in 1..8) return ext
    return MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "mp4"
  }

  private fun mimeFromExtension(displayName: String): String {
    val ext = displayName.substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/*"
  }

  private fun copyWithCount(input: InputStream, output: OutputStream): Long {
    val buffer = ByteArray(BUFFER_SIZE)
    var total = 0L
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      output.write(buffer, 0, read)
      total += read
    }
    return total
  }
}
