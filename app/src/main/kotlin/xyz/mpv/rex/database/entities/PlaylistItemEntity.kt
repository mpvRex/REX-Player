package xyz.mpv.rex.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  foreignKeys = [
    ForeignKey(
      entity = PlaylistEntity::class,
      parentColumns = ["id"],
      childColumns = ["playlistId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["playlistId"])],
)
data class PlaylistItemEntity(
  @PrimaryKey(autoGenerate = true) val id: Int = 0,
  val playlistId: Int,
  val filePath: String,
  val fileName: String,
  val position: Int, // Order in playlist
  val addedAt: Long,
  val lastPlayedAt: Long = 0, // When this video was last played from this playlist
  val playCount: Int = 0, // How many times played from this playlist
  val lastPosition: Long = 0, // Last playback position in milliseconds
  val videoDurationSeconds: Int? = null, // Duration in seconds for remote items (YouTube import), null = unknown
) {
  /** True when this item points to a remote/network URL rather than a local offline file. */
  val isRemoteItem: Boolean
    get() = isRemotePath(filePath)

  companion object {
    private val REMOTE_SCHEMES = listOf(
      "http://",
      "https://",
      "rtmp://",
      "rtmps://",
      "rtsp://",
      "rtsps://",
      "mms://",
      "mmsh://",
      "ftp://",
      "ftps://",
      "sftp://",
      "smb://",
    )

    fun isRemotePath(path: String): Boolean {
      val trimmed = path.trim()
      return REMOTE_SCHEMES.any { scheme -> trimmed.startsWith(scheme, ignoreCase = true) }
    }
  }
}
