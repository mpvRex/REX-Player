package xyz.mpv.rex.feature.privatespace

import kotlinx.serialization.Serializable

/**
 * A video that lives inside the app-private "Private Space" folder.
 *
 * The actual file is stored (unencrypted) under `noBackupFilesDir/private_space/videos/<fileName>`,
 * which is only reachable by this app. Access to the list and playback is gated by the Private
 * Space PIN (and optionally biometrics), and files moved here are deleted from shared storage so
 * they disappear from Gallery and the media library.
 *
 * @property id Stable identifier (UUID) used as the list key and metadata filename.
 * @property displayName Original file name shown to the user.
 * @property fileName File name inside the private videos directory (id + original extension so mpv
 *   can detect the container format).
 * @property sizeBytes Size of the stored copy in bytes.
 * @property durationMs Duration in milliseconds as reported by MediaStore when the file was moved.
 * @property addedAt Wall-clock time (ms) when the video was moved into Private Space.
 * @property mimeType MIME type reported when the video was moved.
 * @property folder Folder the video came from (path relative to the storage volume, e.g.
 *   "DCIM/Camera"), used to group private videos the same way they were organised on the device.
 *   Blank for items imported before folders were recorded.
 */
@Serializable
data class PrivateVideo(
  val id: String,
  val displayName: String,
  val fileName: String,
  val sizeBytes: Long,
  val durationMs: Long,
  val addedAt: Long,
  val mimeType: String = "",
  val folder: String = "",
)

/** Result of moving one video into Private Space. */
data class PrivateImportOutcome(
  val video: PrivateVideo?,
  val originalDeleted: Boolean,
  val error: String? = null,
)
