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

  fun decode(raw: String): PlayerLayout =
    runCatching { json.decodeFromString(PlayerLayout.serializer(), raw) }
      .getOrElse { PlayerLayout.Empty }
}
