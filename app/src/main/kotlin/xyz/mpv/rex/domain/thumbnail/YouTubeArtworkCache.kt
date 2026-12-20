package xyz.mpv.rex.domain.thumbnail

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.utils.media.YouTubeUtils

/**
 * Fetches static YouTube artwork (`i.ytimg.com`) for YouTube webpage URLs so
 * [ThumbnailRepository] can display thumbnails for imported YouTube playlist items
 * without invoking video frame extractors on HTML watch pages.
 */
class YouTubeArtworkCache(
  private val fetcher: (List<String>) -> ByteArray? = YouTubeUtils::fetchFirstImageBytes,
) {
  fun videoIdFromUrl(url: String): String? = YouTubeUtils.videoIdFromUrl(url)

  suspend fun fetch(video: Video, maxDimension: Int): Bitmap? = withContext(Dispatchers.IO) {
    val videoId = videoIdFromUrl(video.path) ?: return@withContext null
    val candidates = YouTubeUtils.thumbnailUrlCandidates(videoId, preferHighRes = false)
    val bytes = fetcher(candidates) ?: return@withContext null
    decodeBytesSafely(bytes, maxDimension)
  }

  private fun decodeBytesSafely(bytes: ByteArray, maxDimension: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

    val sampleSize = calculateThumbnailSampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
    val decodeOpts = BitmapFactory.Options().apply {
      inSampleSize = sampleSize
      inPreferredConfig = Bitmap.Config.RGB_565
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
      ?.scaleToThumbnailMax(maxDimension)
  }.getOrNull()
}
