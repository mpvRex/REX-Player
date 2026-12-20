package xyz.mpv.rex.utils.media

import java.io.File
import kotlin.math.abs
import xyz.mpv.rex.database.entities.PlaybackStateEntity
import xyz.mpv.rex.database.repository.VideoMetadataCacheRepository
import xyz.mpv.rex.domain.playbackstate.repository.PlaybackStateRepository

/**
 * Decides which `PlaybackStateEntity.mediaTitle` key a video is stored under.
 *
 * Local files are identified by their content fingerprint (file size + duration), so history
 * survives renames/moves and same-named videos in different folders stay independent.
 * Key format: `c:<sizeBytes>:<durationSeconds>`.
 *
 * Rows written before this scheme are keyed by bare file name ("legacy"). They are still read as
 * a fallback, but new rows for local files are saved under `c:<sizeBytes>:<durationSeconds>` only.
 *
 * Duration is compared with a small tolerance ([DURATION_TOLERANCE_SEC]) because MediaStore,
 * MediaInfo and the player report slightly different values for the same file; the exact file
 * size is what distinguishes files.
 */
object PlaybackStateKeys {
  const val CONTENT_PREFIX = "c:"
  const val DURATION_TOLERANCE_SEC = 2L

  fun isContentKey(key: String?): Boolean = key != null && key.startsWith(CONTENT_PREFIX)

  /** Builds a content key, or null when size or duration is unknown. */
  fun contentKey(sizeBytes: Long, durationMs: Long): String? {
    if (sizeBytes <= 0L || durationMs <= 0L) return null
    return "$CONTENT_PREFIX$sizeBytes:${durationSeconds(durationMs)}"
  }

  fun durationSeconds(durationMs: Long): Long = (durationMs + 500L) / 1000L

  /** Parses `c:<size>:<durationSec>` into (size, durationSec). */
  fun parse(key: String?): Pair<Long, Long>? {
    if (!isContentKey(key)) return null
    val parts = key!!.removePrefix(CONTENT_PREFIX).split(':')
    if (parts.size != 2) return null
    val size = parts[0].toLongOrNull() ?: return null
    val duration = parts[1].toLongOrNull() ?: return null
    return size to duration
  }

  /**
   * Picks the row among [candidates] (all with the same size) that best matches [durationMs].
   * With an unknown duration only an unambiguous single candidate is accepted.
   */
  fun pickMatch(candidates: List<PlaybackStateEntity>, durationMs: Long): PlaybackStateEntity? {
    if (candidates.isEmpty()) return null
    if (durationMs <= 0L) return candidates.singleOrNull()
    val target = durationSeconds(durationMs)
    return candidates
      .mapNotNull { row -> parse(row.mediaTitle)?.let { (_, dur) -> row to abs(dur - target) } }
      .filter { it.second <= DURATION_TOLERANCE_SEC }
      .minByOrNull { it.second }
      ?.first
  }

  /** Result of resolving how to read/write the state of one video. */
  data class Resolved(
    /** Key a state for this video must be written under. */
    val key: String,
    /** Existing state (content row, else legacy name row), or null. */
    val existing: PlaybackStateEntity?,
  )

  /**
   * Resolves the state key and current state for a video.
   *
   * @param filePath absolute local path, or null/non-local for network and content URIs.
   * @param legacyName bare file name (or identifier) used by legacy rows and non-local media.
   * @param knownSizeBytes file size in bytes when already known (e.g. from MPV or `Video.size`).
   * @param knownDurationMs duration in ms when already known; when 0 the metadata cache is used.
   * @param metadataCache optional metadata cache repository for resolving local file duration.
   */
  suspend fun resolve(
    repository: PlaybackStateRepository,
    filePath: String?,
    legacyName: String,
    knownSizeBytes: Long = 0L,
    knownDurationMs: Long = 0L,
    metadataCache: VideoMetadataCacheRepository? = defaultMetadataCache(),
  ): Resolved {
    val legacyRow = if (legacyName.isNotEmpty()) repository.getVideoDataByTitle(legacyName) else null
    val file = filePath?.takeIf { it.startsWith("/") }?.let(::File)?.takeIf { it.isFile }
    val size = if (knownSizeBytes > 0L) knownSizeBytes else (file?.length() ?: 0L)
    if (size <= 0L) {
      return Resolved(legacyName, legacyRow)
    }

    var durationMs = knownDurationMs
    if (durationMs <= 0L && file != null && metadataCache != null) {
      durationMs = runCatching {
        metadataCache.getOrExtractMetadata(file, android.net.Uri.fromFile(file), file.name)?.durationMs
      }.getOrNull() ?: 0L
    }

    val sameSize = repository.getByTitlePrefix("$CONTENT_PREFIX$size:")
    pickMatch(sameSize, durationMs)?.let { return Resolved(it.mediaTitle, it) }

    val newKey = contentKey(size, durationMs) ?: return Resolved(legacyName, legacyRow)
    return Resolved(newKey, legacyRow)
  }

  private fun defaultMetadataCache(): VideoMetadataCacheRepository? =
    org.koin.core.context.GlobalContext.getOrNull()?.getOrNull()
}
