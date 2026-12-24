package xyz.mpv.rex.utils.media

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Pure utilities for recognizing YouTube playlist/video URLs and fetching
 * YouTube static artwork (`i.ytimg.com`) for imported playlists and items.
 */
object YouTubeUtils {
  private const val CONNECT_TIMEOUT_MS = 8_000
  private const val READ_TIMEOUT_MS = 10_000
  private const val MAX_IMAGE_BYTES = 5 * 1024 * 1024 // 5 MB safety cap
  private const val USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

  private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
  private val MOBILE_UA_REGEX = Regex("\\b(Mobile|Android|iPhone|iPad|iPod)\\b", RegexOption.IGNORE_CASE)

  /**
   * True when [userAgent] identifies a mobile/tablet browser. YouTube redirects
   * mobile UAs to its single-column mobile layout, which breaks yt-dlp's
   * `YoutubeTabIE` playlist parser (`Unable to recognize tab page`).
   */
  fun isMobileUserAgent(userAgent: String?): Boolean =
    !userAgent.isNullOrBlank() && MOBILE_UA_REGEX.containsMatchIn(userAgent)

  private val YT_HOSTS = setOf(
    "youtube.com",
    "music.youtube.com",
    "youtube-nocookie.com",
    "youtu.be",
    "yt.be",
  )

  private val YT_IMAGE_HOSTS = setOf(
    "i.ytimg.com",
    "i1.ytimg.com",
    "i2.ytimg.com",
    "i3.ytimg.com",
    "i4.ytimg.com",
    "img.youtube.com",
  )

  private val CHANNEL_OR_COLLECTION_PREFIXES = listOf(
    "/playlist",
    "/@",
    "/channel/",
    "/c/",
    "/user/",
    "/watch_videos",
  )

  /**
   * True when [url] is an http(s) YouTube URL pointing to a playlist (or a video
   * carrying a `list=` parameter, or a channel/collection URL that yt-dlp can
   * extract as a playlist). Bare homepages and single video URLs without `list=`
   * return `false`.
   */
  fun isYoutubePlaylistUrl(url: String): Boolean {
    val uri = parseHttpUri(url) ?: return false
    val host = uri.host?.lowercase() ?: return false
    if (!isYouTubeHost(host)) return false

    val queryParams = parseQueryParams(uri.rawQuery)
    if (!queryParams["list"].isNullOrBlank()) {
      return true
    }

    val path = uri.path.orEmpty()
    return CHANNEL_OR_COLLECTION_PREFIXES.any { prefix ->
      path.equals(prefix, ignoreCase = true) || path.startsWith(prefix, ignoreCase = true)
    }
  }

  /**
   * Extracts the `list` query parameter from a YouTube URL, or `null` if absent.
   */
  fun playlistIdFromUrl(url: String): String? {
    val uri = parseHttpUri(url) ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (!isYouTubeHost(host)) return null
    return parseQueryParams(uri.rawQuery)["list"]?.trim()?.takeIf { it.isNotBlank() }
  }

  /**
   * Normalizes YouTube video+playlist URLs (e.g. `watch?v=...&list=PL...`) to a
   * canonical playlist URL so yt-dlp extracts the full playlist cleanly.
   * For playlist/channel URLs without a `list=` parameter, returns the trimmed URL.
   */
  fun canonicalPlaylistUrl(url: String): String {
    val trimmed = url.trim()
    val playlistId = playlistIdFromUrl(trimmed) ?: return trimmed
    return "https://www.youtube.com/playlist?list=${URLEncoder.encode(playlistId, "UTF-8")}"
  }

  /**
   * Extracts the 11-character YouTube video ID from a watch, short, embed, live,
   * `youtu.be`, or `i.ytimg.com/vi/<id>/...` URL; returns `null` otherwise.
   */
  fun videoIdFromUrl(url: String): String? {
    val uri = parseHttpUri(url) ?: return null
    val host = uri.host?.lowercase() ?: return null
    val pathSegments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }

    if (host in YT_IMAGE_HOSTS) {
      // e.g. https://i.ytimg.com/vi/<id>/hqdefault.jpg or /vi_webp/<id>/...
      if (pathSegments.size >= 2 && (pathSegments[0] == "vi" || pathSegments[0] == "vi_webp")) {
        return validVideoIdOrNull(pathSegments[1])
      }
      return null
    }

    if (!isYouTubeHost(host)) return null

    if (host == "youtu.be" || host.endsWith(".youtu.be") || host == "yt.be" || host.endsWith(".yt.be")) {
      return pathSegments.firstOrNull()?.let(::validVideoIdOrNull)
    }

    val queryParams = parseQueryParams(uri.rawQuery)
    queryParams["v"]?.let(::validVideoIdOrNull)?.let { return it }

    if (pathSegments.size >= 2) {
      val first = pathSegments[0].lowercase()
      if (first == "shorts" || first == "embed" || first == "live" || first == "v" || first == "e") {
        return validVideoIdOrNull(pathSegments[1])
      }
    }

    return null
  }

  /**
   * Returns ordered `i.ytimg.com` artwork candidates for [videoId].
   *
   * - When [preferHighRes] is `true` (playlist covers), prefers `maxresdefault` (1280x720, 16:9)
   *   then `sddefault` / `hqdefault` / `mqdefault`.
   * - When [preferHighRes] is `false` (list/grid thumbnails), prefers `mqdefault` (320x180,
   *   native 16:9 without 4:3 letterbox bars) then `hqdefault`.
   */
  fun thumbnailUrlCandidates(videoId: String, preferHighRes: Boolean = true): List<String> {
    if (validVideoIdOrNull(videoId) == null) return emptyList()
    return if (preferHighRes) {
      listOf(
        "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg",
        "https://i.ytimg.com/vi/$videoId/sddefault.jpg",
        "https://i.ytimg.com/vi/$videoId/mqdefault.jpg",
        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
      )
    } else {
      listOf(
        "https://i.ytimg.com/vi/$videoId/mqdefault.jpg",
        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
      )
    }
  }

  /**
   * Attempts each URL in [candidates] in order and returns the raw bytes of the
   * first HTTP 200 non-empty image response, or `null` if all fail.
   */
  fun fetchFirstImageBytes(candidates: List<String>): ByteArray? {
    for (candidate in candidates) {
      val trimmed = candidate.trim()
      if (trimmed.isBlank()) continue
      val bytes = runCatching { downloadImageBytes(trimmed) }.getOrNull()
      if (bytes != null && bytes.isNotEmpty()) {
        return bytes
      }
    }
    return null
  }

  private fun downloadImageBytes(urlString: String): ByteArray? {
    val connection = (URL(urlString).openConnection() as? HttpURLConnection) ?: return null
    return try {
      connection.instanceFollowRedirects = true
      connection.connectTimeout = CONNECT_TIMEOUT_MS
      connection.readTimeout = READ_TIMEOUT_MS
      connection.requestMethod = "GET"
      connection.setRequestProperty("User-Agent", USER_AGENT)
      connection.setRequestProperty("Accept", "image/*,*/*;q=0.8")

      val code = connection.responseCode
      if (code !in 200..299) return null

      val contentType = connection.contentType?.lowercase().orEmpty()
      if (contentType.isNotBlank() && !contentType.startsWith("image/") && !contentType.contains("octet-stream")) {
        return null
      }

      val contentLength = connection.contentLengthLong
      if (contentLength > MAX_IMAGE_BYTES) return null

      connection.inputStream.use { input ->
        val out = ByteArrayOutputStream(if (contentLength > 0) contentLength.toInt() else 16 * 1024)
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
          val read = input.read(buffer)
          if (read <= 0) break
          total += read
          if (total > MAX_IMAGE_BYTES) return null
          out.write(buffer, 0, read)
        }
        out.toByteArray().takeIf { it.isNotEmpty() }
      }
    } finally {
      connection.disconnect()
    }
  }

  private fun parseHttpUri(raw: String): URI? {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "http" && scheme != "https") return null
    return uri
  }

  private fun isYouTubeHost(host: String): Boolean =
    YT_HOSTS.any { ytHost -> host == ytHost || host.endsWith(".$ytHost") }

  private fun validVideoIdOrNull(candidate: String): String? =
    candidate.trim().takeIf { VIDEO_ID_REGEX.matches(it) }

  private fun parseQueryParams(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (pair in rawQuery.split('&')) {
      if (pair.isBlank()) continue
      val eq = pair.indexOf('=')
      val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
      val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
      val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
      val value = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
      if (key.isNotBlank() && !result.containsKey(key)) {
        result[key] = value
      }
    }
    return result
  }
}
