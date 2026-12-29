package xyz.mpv.rex.utils.media

import android.util.Log
import xyz.mpv.rex.preferences.SubtitlesPreferences
import xyz.mpv.rex.repository.NetworkRepository
import xyz.mpv.rex.ui.browser.networkstreaming.proxy.NetworkStreamingProxy
import xyz.mpv.rex.ui.player.MPVLifecycleLock
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Simple utility for automatically loading subtitle files
 * Finds subtitles in the same directory that match the video filename
 */
object SubtitleOps : KoinComponent {
  private const val TAG = "SubtitleOps"
  private const val HTTP_PROBE_TIMEOUT_MS = 2000
  private val networkRepository: NetworkRepository get() = get()
  private val subtitlesPreferences: SubtitlesPreferences get() = get()
  private val context: android.content.Context get() = get()

  internal fun shouldSkipNetworkSubtitleAutoload(videoFilePath: String, videoFileName: String): Boolean {
    val p = videoFilePath.lowercase(Locale.ROOT)
    val n = videoFileName.lowercase(Locale.ROOT)

    if (p.startsWith("http://") || p.startsWith("https://")) {
      val parsedUri = android.net.Uri.parse(videoFilePath)
      val hasQuery = !parsedUri?.query.isNullOrEmpty() || videoFilePath.contains('?')
      if (hasQuery || !HttpUtils.isDirectMediaUrl(parsedUri)) {
        return true
      }
    }

    val looksLikePlaylist =
      p.endsWith(".m3u") || p.endsWith(".m3u8") ||
        p.contains(".m3u?") || p.contains(".m3u8?") ||
        n.endsWith(".m3u") || n.endsWith(".m3u8")

    val genericName = n.isBlank() || n == "network stream"

    return looksLikePlaylist || genericName
  }

  internal fun httpSubtitleExists(subtitleUrl: String): Boolean {
    var connection: HttpURLConnection? = null
    return try {
      connection = (URL(subtitleUrl).openConnection() as HttpURLConnection).apply {
        requestMethod = "HEAD"
        connectTimeout = HTTP_PROBE_TIMEOUT_MS
        readTimeout = HTTP_PROBE_TIMEOUT_MS
        instanceFollowRedirects = true
      }
      val code = connection.responseCode
      if (code !in 200..299) return false
      val contentType = connection.contentType?.lowercase(Locale.ROOT).orEmpty()
      !contentType.startsWith("text/html")
    } catch (_: Exception) {
      false
    } finally {
      connection?.disconnect()
    }
  }

  suspend fun autoloadSubtitles(
    videoFilePath: String,
    videoFileName: String,
    networkConnectionId: Long = -1L,
  ) = autoloadSubtitlesInternal(videoFilePath, videoFileName, networkConnectionId)

  internal suspend fun autoloadSubtitlesInternal(
    videoFilePath: String,
    videoFileName: String,
    networkConnectionId: Long = -1L,
    subAdd: (url: String, flag: String, title: String?) -> Unit = { url, flag, title ->
      if (title != null) {
        MPVLib.command("sub-add", url, flag, title)
      } else {
        MPVLib.command("sub-add", url, flag)
      }
    },
  ) = withContext(Dispatchers.IO) {
    try {
      // Skip file descriptor URIs (these don't have a parent directory concept)
      if (videoFilePath.startsWith("fd://")) return@withContext

      // For content:// URIs, we can't autoload (no access to parent directory)
      if (videoFilePath.startsWith("content://")) return@withContext

      // Check if this is a network file with connection ID (SMB/FTP/WebDAV via proxy)
      if (networkConnectionId != -1L) {
        // For network files, scan the directory using network client
        autoloadNetworkFileSubtitles(videoFilePath, videoFileName, networkConnectionId, subAdd)
        return@withContext
      }

      // Check if this is a network stream (http, https, ftp, ftps, smb, webdav, etc.)
      val isNetworkStream = videoFilePath.matches(Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*"))

      if (isNetworkStream) {
        if (shouldSkipNetworkSubtitleAutoload(videoFilePath, videoFileName)) {
          Log.d(TAG, "Skipping network subtitle autoload for: $videoFilePath")
          return@withContext
        }
        // For network streams, try to load subtitles with common extensions
        autoloadNetworkSubtitles(videoFilePath, videoFileName, subAdd)
      } else {
        // For local files, scan the directory
        autoloadLocalSubtitles(videoFilePath, videoFileName, subAdd)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Error loading subtitles", e)
    }
  }

  /**
   * Autoload subtitles for network files (SMB/FTP/WebDAV)
   * Lists files in the same directory and loads matching subtitle files via proxy
   */
  private suspend fun autoloadNetworkFileSubtitles(
    videoFilePath: String,
    videoFileName: String,
    networkConnectionId: Long,
    subAdd: (url: String, flag: String, title: String?) -> Unit,
  ) {
    try {
      Log.d(TAG, "Autoloading subtitles for network file: $videoFilePath")
      
      // Get the network connection
      val connection = networkRepository.getConnectionById(networkConnectionId)
      if (connection == null) {
        Log.w(TAG, "Network connection not found: $networkConnectionId")
        return
      }

      // Get the directory path (parent of the video file)
      val directoryPath = videoFilePath.substringBeforeLast('/', "")
      if (directoryPath.isEmpty()) {
        Log.w(TAG, "Could not determine directory path from: $videoFilePath")
        return
      }

      Log.d(TAG, "Scanning directory: $directoryPath")

      // Get base name without extension
      val baseName = videoFileName.substringBeforeLast('.')

      // List files in the directory
      val filesResult = networkRepository.listFiles(connection, directoryPath)
      if (filesResult.isFailure) {
        Log.w(TAG, "Failed to list network directory: ${filesResult.exceptionOrNull()?.message}")
        return
      }

      val files = filesResult.getOrNull() ?: emptyList()
      
      // Filter for subtitle files that match the video base name
      val subtitles = files.filter { file ->
        !file.isDirectory &&
          isSubtitleFile(file.name) &&
          file.name.substringBeforeLast('.').startsWith(baseName, ignoreCase = true)
      }

      if (subtitles.isEmpty()) {
        Log.d(TAG, "No matching subtitle files found for: $baseName")
        return
      }

      Log.d(TAG, "Found ${subtitles.size} subtitle file(s)")

      // Load subtitles via proxy
      val proxy = NetworkStreamingProxy.getInstance()
      if (proxy == null) {
        Log.w(TAG, "Local proxy unavailable, skipping network subtitle autoload")
        return
      }
      
      // Keep mpv calls off the main thread for network-backed subtitle sources to avoid ANRs.
      for ((index, subtitle) in subtitles.withIndex()) {
        if (!currentCoroutineContext().isActive) return
        if (!MPVLifecycleLock.isNativeInitialized || MPVLifecycleLock.isTearingDown.value) {
          Log.d(TAG, "Stopping network file subtitle autoload during teardown")
          return
        }
        try {
          // Extract just the filename without path for display
          // Handle both forward slashes and backslashes
          val displayName = subtitle.name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .takeIf { it.isNotBlank() } ?: subtitle.name

          Log.d(TAG, "Processing subtitle - name: '${subtitle.name}', displayName: '$displayName', path: '${subtitle.path}'")

          // Create a URL-safe filename for the streamId
          val urlSafeFilename = displayName
            .replace(" ", ".")
            .replace(Regex("[^a-zA-Z0-9._-]"), "")

          // Register subtitle stream with proxy using the filename in streamId
          val streamId = urlSafeFilename
          val proxyUrl = proxy.registerStream(
            streamId = streamId,
            connection = connection,
            filePath = subtitle.path,
            fileSize = subtitle.size,
            mimeType = "text/plain",
          )

          val disableByDefault = subtitlesPreferences.disableSubtitlesByDefault.get()
          val flag = if (index == 0 && !disableByDefault) "select" else "auto"

          val loaded = MPVLifecycleLock.withNativeAccess {
            // Get current subtitle track count before adding
            val trackCountBefore = MPVLib.getPropertyInt("track-list/count") ?: 0

            // Use "select" for the first subtitle unless disabled by default, "auto" for others
            subAdd(proxyUrl, flag, null)

            // Set the title for the newly added subtitle track
            val trackCountAfter = MPVLib.getPropertyInt("track-list/count") ?: 0
            if (trackCountAfter > trackCountBefore) {
              val newTrackIndex = trackCountAfter - 1
              runCatching {
                MPVLib.setPropertyString("track-list/$newTrackIndex/title", displayName)
              }
              Log.d(TAG, "Loaded network subtitle: '$displayName' (track $newTrackIndex) via proxy (flag=$flag)")
            } else {
              Log.d(TAG, "Loaded network subtitle: '$displayName' via proxy (flag=$flag)")
            }
            true
          }
          if (loaded == null) {
            Log.d(TAG, "Stopping network file subtitle autoload; native MPV unavailable")
            return
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Failed to load subtitle ${subtitle.name}: ${e.message}", e)
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Error autoloading network subtitles", e)
    }
  }

  private suspend fun autoloadLocalSubtitles(
    videoFilePath: String,
    videoFileName: String,
    subAdd: (url: String, flag: String, title: String?) -> Unit,
  ) {
    val videoFile = File(videoFilePath)
    val videoDirectory = videoFile.parentFile ?: return
    val baseName = videoFileName.substringBeforeLast('.')

    val subtitles =
      videoDirectory.listFiles()?.filter { file ->
        file.isFile &&
          isSubtitleFile(file.name) &&
          file.nameWithoutExtension.startsWith(baseName, ignoreCase = true)
      } ?: emptyList()

    if (subtitles.isNotEmpty()) {
      withContext(Dispatchers.Main) {
        for ((index, subtitle) in subtitles.withIndex()) {
          if (!isActive) break
          // MPV command format: sub-add <url> [<flags> [<title>]]
          // Use "select" for the first autoloaded subtitle unless disabled by default
          val disableByDefault = subtitlesPreferences.disableSubtitlesByDefault.get()
          val flag = if (index == 0 && !disableByDefault) "select" else "auto"
          val preferredEncoding = subtitlesPreferences.subtitleEncoding.get()
          val normalizedPath = SubtitleEncodingUtils.normalizeLocalSubtitleFile(
            context,
            subtitle,
            preferredEncoding
          )
          val executed = MPVLifecycleLock.withNativeAccess {
            subAdd(normalizedPath, flag, subtitle.name)
            true
          }
          if (executed == null) {
            Log.d(TAG, "Stopping local subtitle autoload; native MPV unavailable")
            break
          }
          Log.d(TAG, "Loaded local subtitle: ${subtitle.name} (flag=$flag, path=$normalizedPath)")
        }
      }
    }
  }

  private suspend fun autoloadNetworkSubtitles(
    videoFilePath: String,
    videoFileName: String,
    subAdd: (url: String, flag: String, title: String?) -> Unit,
  ) {
    // Get base name without extension
    val baseName = videoFileName.substringBeforeLast('.')

    // Get the base URL (path without the filename)
    val lastSlashIndex = videoFilePath.lastIndexOf('/')
    if (lastSlashIndex == -1) return

    val baseUrl = videoFilePath.substring(0, lastSlashIndex + 1)

    // Common subtitle extensions to try
    val subtitleExtensions = listOf("srt", "ass", "ssa", "vtt", "sub")

    val isHttp =
      videoFilePath.startsWith("http://", ignoreCase = true) ||
        videoFilePath.startsWith("https://", ignoreCase = true)

    // Keep mpv calls off the main thread for network URLs to avoid ANRs.
    // Try each subtitle extension
    var loadedCount = 0
    for (ext in subtitleExtensions) {
      if (!currentCoroutineContext().isActive) return
      val subtitleUrl = "$baseUrl$baseName.$ext"
      try {
        // For HTTP(S), verify the sidecar subtitle exists before handing it to libmpv.
        if (isHttp && !httpSubtitleExists(subtitleUrl)) {
          continue
        }
        if (!currentCoroutineContext().isActive) return
        val disableByDefault = subtitlesPreferences.disableSubtitlesByDefault.get()
        val flag = if (loadedCount == 0 && !disableByDefault) "select" else "auto"
        val executed = MPVLifecycleLock.withNativeAccess {
          subAdd(subtitleUrl, flag, "$baseName.$ext")
          true
        }
        if (executed == null) {
          Log.d(TAG, "Stopping network subtitle autoload; native MPV unavailable")
          return
        }
        loadedCount++
        Log.d(TAG, "Attempting to load network subtitle: $subtitleUrl (flag=$flag)")
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.d(TAG, "Could not load network subtitle $subtitleUrl: ${e.message}")
      }
    }
  }

  private fun isSubtitleFile(fileName: String): Boolean {
    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.getDefault())
    return extension in setOf(
      // Common & modern
      "srt", "vtt", "ass", "ssa",
      // DVD / Blu-ray
      "sub", "idx", "sup",
      // Streaming / XML / Professional
      "xml", "ttml", "dfxp", "itt", "ebu", "imsc", "usf",
      // Online platforms
      "sbv", "srv1", "srv2", "srv3", "json",
      // Legacy & niche
      "sami", "smi", "mpl", "pjs", "stl", "rt", "psb", "cap",
      // Broadcast captions
      "scc", "vttx",
      // Karaoke / lyrics
      "lrc", "krc",
      // Fallback / raw text
      "txt", "pgs"
    )
  }
}
