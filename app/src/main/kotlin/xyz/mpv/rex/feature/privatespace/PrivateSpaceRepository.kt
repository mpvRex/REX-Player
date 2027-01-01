package xyz.mpv.rex.feature.privatespace

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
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
  private const val INDEX_FILE = "index.json"
  private const val BUFFER_SIZE = 256 * 1024

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    prettyPrint = true
  }
  private val indexMutex = Mutex()

  private fun rootDir(context: Context): File = File(context.noBackupFilesDir, ROOT_DIR)

  private fun videosDir(context: Context): File = File(rootDir(context), VIDEOS_DIR)

  private fun indexFile(context: Context): File = File(rootDir(context), INDEX_FILE)

  /** Absolute file backing [item]; only valid inside the app's private storage. */
  fun videoFile(context: Context, item: PrivateVideo): File = File(videosDir(context), item.fileName)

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
          )

        indexMutex.withLock {
          writeIndexLocked(context, readIndexLocked(context) + item)
        }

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

  /** Copies [item] back to shared storage (Movies/REX) and removes it from Private Space. */
  suspend fun restoreVideo(context: Context, item: PrivateVideo): Boolean =
    withContext(Dispatchers.IO) {
      val source = videoFile(context, item)
      if (!source.exists()) {
        removeFromIndex(context, item.id)
        return@withContext false
      }
      val restored =
        runCatching { exportToSharedStorage(context, source, item) }
          .getOrElse { error ->
            Log.e(TAG, "Restore failed", error)
            false
          }
      if (!restored) return@withContext false
      source.delete()
      removeFromIndex(context, item.id)
      true
    }

  /** Permanently deletes the video. */
  suspend fun deleteVideo(context: Context, item: PrivateVideo): Boolean =
    withContext(Dispatchers.IO) {
      val file = videoFile(context, item)
      val deleted = if (file.exists()) file.delete() else true
      if (deleted) removeFromIndex(context, item.id)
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

  private fun exportToSharedStorage(context: Context, source: File, item: PrivateVideo): Boolean {
    val mime = item.mimeType.ifBlank { mimeFromExtension(item.displayName) }
    val name = safeDisplayName(item.displayName)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = context.contentResolver
      val values =
        ContentValues().apply {
          put(MediaStore.Video.Media.DISPLAY_NAME, name)
          put(MediaStore.Video.Media.MIME_TYPE, mime)
          put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/REX")
          put(MediaStore.Video.Media.IS_PENDING, 1)
        }
      val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      val uri = resolver.insert(collection, values) ?: return false
      try {
        val output = resolver.openOutputStream(uri) ?: error("No output stream")
        FileInputStream(source).use { input ->
          output.use { out -> copyWithCount(input, out) }
        }
        val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
        resolver.update(uri, done, null, null)
        true
      } catch (e: Exception) {
        Log.e(TAG, "Restore to MediaStore failed", e)
        runCatching { resolver.delete(uri, null, null) }
        false
      }
    } else {
      @Suppress("DEPRECATION")
      val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "REX")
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
      FileInputStream(source).use { input ->
        target.outputStream().use { out -> copyWithCount(input, out) }
      }
      MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
      true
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
