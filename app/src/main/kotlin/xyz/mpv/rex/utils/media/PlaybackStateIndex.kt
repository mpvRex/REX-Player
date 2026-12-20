package xyz.mpv.rex.utils.media

import xyz.mpv.rex.database.entities.PlaybackStateEntity
import xyz.mpv.rex.domain.media.model.Video

/**
 * Lookup index over playback states.
 *
 * New local playback history is keyed by content fingerprint (`c:<sizeBytes>:<durationSeconds>`),
 * so history survives renames/moves and same-named videos in different folders stay independent.
 * Legacy rows and non-local media are still matched by exact key or bare file name.
 */
class PlaybackStateIndex private constructor(
  private val byTitle: Map<String, PlaybackStateEntity>,
  private val bySize: Map<Long, List<PlaybackStateEntity>>,
) {
  /** Resolves by an exact stored key (content key, path, or name). */
  fun forKey(key: String?): PlaybackStateEntity? {
    if (key.isNullOrEmpty()) return null
    return byTitle[key]
  }

  /**
   * Resolves a media item by its content fingerprint (`size` + `durationMs`), falling back to a
   * legacy row keyed by exact [path] or bare file name ([displayName] / file name of [path]).
   *
   * A row keyed by a *different* content fingerprint or a *different* full path is never matched
   * just because the file names agree.
   */
  fun forMedia(
    size: Long,
    durationMs: Long,
    path: String? = null,
    displayName: String? = null,
  ): PlaybackStateEntity? {
    if (size > 0L) {
      bySize[size]?.let { candidates ->
        PlaybackStateKeys.pickMatch(candidates, durationMs)?.let { return it }
      }
    }
    return forVideoPathOrName(path, displayName)
  }

  /** Resolves by a full path, falling back to a legacy row keyed by the bare file name. */
  fun forPath(path: String?): PlaybackStateEntity? {
    if (path.isNullOrEmpty()) return null
    byTitle[path]?.let { return it }
    return forName(fileNameOf(path))
  }

  /** Resolves by an exact name key (legacy rows and non-local media). */
  fun forName(name: String?): PlaybackStateEntity? {
    if (name.isNullOrEmpty()) return null
    return byTitle[name]
  }

  /** Resolves by a path, falling back to [displayName] when it differs from the path's file name. */
  fun forVideoPathOrName(path: String?, displayName: String?): PlaybackStateEntity? {
    forPath(path)?.let { return it }
    if (displayName.isNullOrEmpty()) return null
    // forPath already tried the path's own file name, so only a distinct name is left to try.
    return if (displayName == fileNameOf(path)) null else forName(displayName)
  }

  /** Resolves by content fingerprint (`size` + `duration`), falling back to legacy path/name keys. */
  fun forVideo(video: Video): PlaybackStateEntity? =
    forMedia(
      size = video.size,
      durationMs = video.duration,
      path = video.path,
      displayName = video.displayName,
    )

  private fun fileNameOf(path: String?): String {
    if (path.isNullOrEmpty()) return ""
    return path.substringAfterLast('/').ifEmpty { path }
  }

  companion object {
    private val EMPTY = PlaybackStateIndex(emptyMap(), emptyMap())

    fun empty(): PlaybackStateIndex = EMPTY

    fun of(states: List<PlaybackStateEntity>): PlaybackStateIndex {
      if (states.isEmpty()) return EMPTY
      val byTitle = HashMap<String, PlaybackStateEntity>(states.size * 2)
      val bySize = HashMap<Long, MutableList<PlaybackStateEntity>>()
      for (state in states) {
        byTitle[state.mediaTitle] = state
        PlaybackStateKeys.parse(state.mediaTitle)?.let { (size, _) ->
          bySize.getOrPut(size) { ArrayList(1) }.add(state)
        }
      }
      return PlaybackStateIndex(byTitle, bySize)
    }
  }
}
