package xyz.mpv.rex.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity
data class PlaylistEntity(
  @PrimaryKey(autoGenerate = true) val id: Int = 0,
  val name: String,
  val createdAt: Long,
  val updatedAt: Long,
  val m3uSourceUrl: String? = null, // URL of the playlist source (M3U/M3U8 or yt-dlp web playlist), null for manual playlists
  val isM3uPlaylist: Boolean = false, // True if this playlist was created from an M3U source (legacy flag — see sourceType)
  val customThumbnailPath: String? = null, // Custom video/cover path chosen as playlist thumbnail
  val sourceType: String? = null, // Origin: null = local, SOURCE_TYPE_M3U, SOURCE_TYPE_WEB (yt-dlp imported)
) {
  companion object {
    const val SOURCE_TYPE_M3U = "m3u"
    const val SOURCE_TYPE_WEB = "web"
  }

  /**
   * True when the playlist holds remote/web items that need the "network playlist"
   * rendering path (Stream-URL info, no Share/no Reorder, remote item mapping).
   */
  val isRemotePlaylist: Boolean
    get() = isM3uPlaylist || sourceType == SOURCE_TYPE_WEB

  /**
   * True for yt-dlp imported playlists (currently YouTube) whose refresh/sync
   * must go through the REX Ytdlp add-on instead of the M3U parser.
   */
  val isWebPlaylist: Boolean
    get() = sourceType == SOURCE_TYPE_WEB

  /**
   * True when this playlist can be re-fetched/synced from its remote source URL.
   */
  val canSyncFromSource: Boolean
    get() = isRemotePlaylist && !m3uSourceUrl.isNullOrBlank()
}
