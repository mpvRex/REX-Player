package xyz.mpv.rex.domain.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * Bounded, self-evicting disk cache for thumbnails.
 *
 * Stored under `cacheDir` (NOT `filesDir`) so Android classifies it as Cache:
 * the OS "Clear cache" action and low-storage eviction reclaim it automatically.
 *
 * Byte usage is tracked in memory so normal writes avoid scanning the directory.
 * When tracked bytes exceed [maxBytes], least-recently-used files (by
 * lastModified, bumped at most once per [touchIntervalMs] on cache hits) are
 * evicted down to [trimTargetBytes] so trimming stays rare and amortized.
 */
internal class ThumbnailDiskCache(
  context: Context,
  private val maxBytes: Long = DEFAULT_MAX_BYTES,
  private val trimTargetBytes: Long = (maxBytes * TRIM_TARGET_RATIO).toLong(),
  private val jpegQuality: Int = JPEG_QUALITY,
  private val touchIntervalMs: Long = TOUCH_INTERVAL_MS,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  val rootDir: File = File(context.cacheDir, "thumbnails")
  val networkDir: File = File(rootDir, "network").apply { mkdirs() }
  val localDir: File = File(rootDir, "local").apply { mkdirs() }

  private val legacyRootDir = File(context.filesDir, "thumbnails")
  private val effectiveTrimTargetBytes: Long = trimTargetBytes.coerceIn(0L, maxBytes)
  private val budgetLock = Any()
  private var bytesInitialized: Boolean = false
  private var estimatedBytes: Long = 0L

  /**
   * Deletes the legacy `filesDir/thumbnails` tree (hundreds of MB of old
   * User Data thumbnails), cleans up stale temp files, initializes byte
   * accounting, and trims the cache if over budget.
   */
  fun performStartupMaintenance() {
    runCatching {
      if (legacyRootDir.exists()) {
        legacyRootDir.deleteRecursively()
        Log.d(TAG, "Migrated: removed legacy thumbnail directory")
      }
    }.onFailure { Log.w(TAG, "Failed to remove legacy thumbnail dir", it) }

    runCatching {
      collectAllFilesUnder(rootDir)
        .filter { it.isFile && it.name.endsWith(TEMP_SUFFIX) }
        .forEach { it.delete() }
    }.onFailure { Log.w(TAG, "Failed to clean stale thumbnail temp files", it) }

    trimToBudget()
  }

  fun decodeFile(file: File, targetDimension: Int): Bitmap? = runCatching {
    if (!file.exists()) return@runCatching null
    val options = BitmapFactory.Options().apply {
      inJustDecodeBounds = true
      BitmapFactory.decodeFile(file.absolutePath, this)
      inSampleSize = calculateThumbnailSampleSize(outWidth, outHeight, targetDimension)
      inJustDecodeBounds = false
      // Disk thumbnails are opaque JPEGs; RGB_565 halves in-memory footprint.
      inPreferredConfig = Bitmap.Config.RGB_565
    }
    val decoded = BitmapFactory.decodeFile(file.absolutePath, options)
    if (decoded == null) {
      // Self-heal corrupt or truncated files so the next request regenerates cleanly.
      val len = file.length()
      if (file.delete()) {
        synchronized(budgetLock) {
          if (bytesInitialized) {
            estimatedBytes = (estimatedBytes - len).coerceAtLeast(0L)
          }
        }
      }
      return@runCatching null
    }
    // Throttle LRU timestamp updates to avoid metadata writes on every scroll pass.
    val now = clock()
    if (now - file.lastModified() >= touchIntervalMs) {
      file.setLastModified(now)
    }
    decoded
  }.onFailure { e ->
    Log.e(TAG, "Safe decode FAILED for ${file.absolutePath}", e)
  }.getOrNull()

  /**
   * Atomically encodes the bitmap (downscaled to [maxDimension]) as JPEG into
   * [dir]/[fileName] via a sibling temp file, then trims if the byte budget
   * is exceeded. Returns true when published to disk.
   */
  fun writeBitmap(dir: File, fileName: String, bitmap: Bitmap, maxDimension: Int): Boolean {
    var tempFile: File? = null
    return runCatching {
      dir.mkdirs()
      val target = File(dir, fileName)
      val oldLen = if (target.exists()) target.length() else 0L
      val staged = File(dir, "$fileName.${Thread.currentThread().id}.${System.nanoTime()}$TEMP_SUFFIX")
      tempFile = staged

      val maxEdge = maxOf(bitmap.width, bitmap.height)
      val toWrite = if (maxEdge > maxDimension && bitmap.width > 0 && bitmap.height > 0) {
        val scale = maxDimension.toFloat() / maxEdge
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        Bitmap.createScaledBitmap(bitmap, w, h, true)
      } else {
        bitmap
      }
      try {
        FileOutputStream(staged).use { out ->
          toWrite.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
          out.flush()
        }
      } finally {
        if (toWrite !== bitmap) toWrite.recycle()
      }

      val newLen = staged.length()
      val renamed = staged.renameTo(target) || (target.delete() && staged.renameTo(target))
      if (!renamed) {
        staged.delete()
        error("Failed to atomically publish thumbnail $fileName")
      }
      tempFile = null

      val shouldTrim = synchronized(budgetLock) {
        if (!bytesInitialized) {
          estimatedBytes = collectCacheFiles().sumOf { it.length() }
          bytesInitialized = true
        } else {
          estimatedBytes = (estimatedBytes - oldLen + newLen).coerceAtLeast(0L)
        }
        estimatedBytes > maxBytes
      }
      if (shouldTrim) {
        trimToBudget()
      }
      true
    }.onFailure { e ->
      tempFile?.delete()
      Log.e(TAG, "writeBitmap FAILED for $fileName", e)
    }.getOrDefault(false)
  }

  /** Clears cached thumbnails for a single network connection. */
  fun clearConnection(connectionId: Long) {
    runCatching {
      val connDir = File(networkDir, connectionId.toString())
      if (connDir.exists()) {
        val removed = collectAllFilesUnder(connDir)
          .filter { it.isFile && !it.name.endsWith(TEMP_SUFFIX) }
          .sumOf { it.length() }
        connDir.deleteRecursively()
        synchronized(budgetLock) {
          if (bytesInitialized) {
            estimatedBytes = (estimatedBytes - removed).coerceAtLeast(0L)
          }
        }
      }
    }.onFailure { Log.w(TAG, "clearConnection failed for $connectionId", it) }
  }

  /** Clears all locally cached thumbnails while preserving network thumbnails. */
  fun clearLocal() {
    runCatching {
      var removed = 0L
      localDir.listFiles()?.forEach { child ->
        val len = if (child.isDirectory) {
          collectAllFilesUnder(child)
            .filter { it.isFile && !it.name.endsWith(TEMP_SUFFIX) }
            .sumOf { it.length() }
        } else if (!child.name.endsWith(TEMP_SUFFIX)) {
          child.length()
        } else {
          0L
        }
        if (child.deleteRecursively()) removed += len
      }
      synchronized(budgetLock) {
        if (bytesInitialized) {
          estimatedBytes = (estimatedBytes - removed).coerceAtLeast(0L)
        }
      }
    }.onFailure { Log.w(TAG, "clearLocal failed", it) }
  }

  /** Clears both local and network disk thumbnail caches. */
  fun clearAll() {
    runCatching {
      if (networkDir.exists()) networkDir.listFiles()?.forEach { it.deleteRecursively() }
      if (localDir.exists()) localDir.listFiles()?.forEach { it.deleteRecursively() }
      synchronized(budgetLock) {
        estimatedBytes = 0L
        bytesInitialized = true
      }
    }.onFailure { Log.w(TAG, "clearAll failed", it) }
  }

  /** Total bytes currently held by published cache files. */
  fun currentBytes(): Long = collectCacheFiles().sumOf { it.length() }

  /**
   * Recomputes exact disk usage; when above [maxBytes], deletes least-recently-used
   * files until total size is at or below [effectiveTrimTargetBytes].
   */
  fun trimToBudget() {
    synchronized(budgetLock) {
      runCatching {
        val files = collectCacheFiles().sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        if (total > maxBytes) {
          for (file in files) {
            if (total <= effectiveTrimTargetBytes) break
            val len = file.length()
            if (file.delete()) total -= len
          }
        }
        estimatedBytes = total.coerceAtLeast(0L)
        bytesInitialized = true
      }.onFailure { Log.w(TAG, "trimToBudget failed", it) }
    }
  }

  private fun collectCacheFiles(): List<File> =
    collectAllFilesUnder(rootDir).filter { it.isFile && !it.name.endsWith(TEMP_SUFFIX) }

  private fun collectAllFilesUnder(baseDir: File): List<File> {
    val result = mutableListOf<File>()
    fun walk(dir: File) {
      val children = dir.listFiles() ?: return
      for (child in children) {
        if (child.isDirectory) walk(child) else result.add(child)
      }
    }
    if (baseDir.exists()) walk(baseDir)
    return result
  }

  companion object {
    private const val TAG = "ThumbnailDiskCache"
    private const val TEMP_SUFFIX = ".tmp"

    /** Maximum edge length (px) for on-disk thumbnails. */
    const val THUMBNAIL_DIMENSION: Int = 512

    /** Maximum disk bytes for thumbnails. */
    const val DEFAULT_MAX_BYTES: Long = 128L * 1024 * 1024

    /** Evict down to 80% of budget when trimming so eviction stays amortized. */
    const val TRIM_TARGET_RATIO: Double = 0.8

    /** Lossy JPEG quality for disk thumbnails; 100 disables DCT/quantization savings. */
    const val JPEG_QUALITY: Int = 80

    /** Minimum elapsed time before bumping a cache hit's lastModified timestamp. */
    const val TOUCH_INTERVAL_MS: Long = 60L * 60 * 1000
  }
}
