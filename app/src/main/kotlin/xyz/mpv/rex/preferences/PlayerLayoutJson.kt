package xyz.mpv.rex.preferences

import kotlinx.serialization.json.Json

/** JSON codec for the persisted [PlayerLayout]. Lenient so new fields/regions degrade safely. */
internal object PlayerLayoutJson {
  private val json =
    Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
      isLenient = true
      coerceInputValues = true
      classDiscriminator = "type"
    }

  fun encode(layout: PlayerLayout): String = json.encodeToString(PlayerLayout.serializer(), layout)

  /** `null` when [raw] is corrupt, so callers fall back to the CSV migration instead of no controls. */
  fun decode(raw: String): PlayerLayout? =
    runCatching { json.decodeFromString(PlayerLayout.serializer(), raw) }.getOrNull()
}
