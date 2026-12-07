package xyz.mpv.rex.preferences

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The portable form of a player layout, used to hand one person's player UI to another.
 *
 * This is a share envelope, not a storage format: the app keeps using `player_layout` and
 * `control_style` as before. It exists so a layout can be pasted into another device and reproduce
 * the same buttons in the same regions, optionally with the same styling.
 */
@Serializable
data class PlayerLayoutShare(
  /** Bumped only if the envelope shape changes; decoding rejects anything newer than this. */
  val version: Int = CurrentVersion,
  val layout: PlayerLayout,
  /** Null only for old shares made before all shares carried a style; see [exportPlayerLayoutShare]. */
  val style: ControlStyle? = null,
) {
  companion object {
    const val CurrentVersion = 1
    const val FormatTag = "mpvRex-layout"
  }
}

/**
 * Encodes and decodes [PlayerLayoutShare] for copy/paste.
 *
 * Decoding is deliberately forgiving: unknown keys and unknown buttons are dropped rather than
 * treated as fatal, so a layout made by a newer build still imports what this build understands.
 * Genuinely unreadable text returns a [Result.failure] so the caller can show a message.
 */
internal object PlayerLayoutShareJson {
  private val json =
    Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
      isLenient = true
      coerceInputValues = true
      classDiscriminator = "type"
    }

  fun encode(share: PlayerLayoutShare): String =
    json.encodeToString(PlayerLayoutShare.serializer(), share)

  /**
   * Parses [raw], ignoring surrounding whitespace. Fails with a readable [IllegalArgumentException]
   * when the text is not a layout share, or with [UnsupportedOperationException] when it was made by
   * a newer version that this build cannot be certain about.
   */
  fun decode(raw: String): Result<PlayerLayoutShare> {
    val text = raw.trim()
    if (text.isEmpty()) return Result.failure(IllegalArgumentException("empty"))
    val parsed =
      runCatching { json.decodeFromString(PlayerLayoutShare.serializer(), text) }
        .getOrElse { return Result.failure(it) }
    if (parsed.version > PlayerLayoutShare.CurrentVersion) {
      return Result.failure(UnsupportedOperationException("version ${parsed.version}"))
    }
    return Result.success(parsed)
  }
}
