package xyz.mpv.rex.utils.media

import android.util.Log
import xyz.mpv.rex.database.repository.MediaPlayCountRepository
import xyz.mpv.rex.domain.playbackstate.repository.PlaybackStateRepository
import org.koin.java.KoinJavaComponent.inject
import java.io.File

/**
 * Utility for managing playback state when files are renamed or deleted.
 */
object PlaybackStateOps {
  private const val TAG = "PlaybackStateOps"
  private val repository: PlaybackStateRepository by inject(PlaybackStateRepository::class.java)
  private val mediaPlayCountRepository: MediaPlayCountRepository by inject(MediaPlayCountRepository::class.java)

  /**
   * Called when a video file is renamed
   * Updates the playback state entry to use the new filename
   *
   * @param oldPath The original file path
   * @param newPath The new file path after renaming
   */
  suspend fun onVideoRenamed(
    oldPath: String,
    newPath: String,
  ) {
    if (oldPath.isBlank() || newPath.isBlank()) return

    try {
      // Content-keyed playback states (size + duration) survive renames/moves untouched.
      // Legacy bare-file-name rows are intentionally left alone so same-named files in other
      // folders are never mutated.
      mediaPlayCountRepository.updateFilePath(oldPath, newPath)
    } catch (e: Exception) {
      Log.w(TAG, "Failed to update playback state: ${e.message}")
    }
  }

  /**
   * Called when a video file is deleted
   */
  suspend fun onVideoDeleted(filePath: String) {
    if (filePath.isBlank()) return

    try {
      // Do not delete by bare file name: legacy rows may be shared with same-named files in other
      // folders, and content-keyed rows are tied to the media content itself.
      mediaPlayCountRepository.deleteByFilePath(filePath)
      Log.d(TAG, "✓ Deleted play count for: $filePath")
    } catch (e: Exception) {
      Log.w(TAG, "Failed to delete playback state: ${e.message}")
    }
  }
}
