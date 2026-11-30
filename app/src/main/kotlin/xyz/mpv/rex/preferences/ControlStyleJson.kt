package xyz.mpv.rex.preferences

import kotlinx.serialization.json.Json

/**
 * JSON codec for preference-backed models. Uses lenient decoding with defaults so a field added in a
 * later version still loads older payloads, and a corrupt payload falls back to the caller's default
 * (see [xyz.mpv.rex.preferences.preference.AndroidPreference.Object]).
 */
internal object ControlStyleJson {
  private val json =
    Json {
      ignoreUnknownKeys = true
      encodeDefaults = true
      isLenient = true
      coerceInputValues = true
    }

  fun encode(style: ControlStyle): String = json.encodeToString(ControlStyle.serializer(), style)

  fun decode(raw: String): ControlStyle =
    runCatching { json.decodeFromString(ControlStyle.serializer(), raw) }
      .getOrElse { ControlStyle.Default }
}
