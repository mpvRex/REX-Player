package xyz.mpv.rex.ui.player.managers

/**
 * Signal source used by [SkipSilenceManager] to detect skippable gaps.
 */
enum class SkipSilenceSource {
  AUDIO,
  SUBTITLE_GAPS,
}

/**
 * Source credited when a Fast-Forward boost accrues savings in `user_statistics`.
 */
enum class SkipSilenceBoostSource {
  AUDIO_FF,
  SUBTITLE_FF,
}

/**
 * Eligibility state of the currently selected primary subtitle track for subtitle-gap lookahead.
 * Hidden tracks (`sub-visibility=no`) are treated as normal [USABLE] tracks as long as they are
 * supported non-forced text tracks.
 */
enum class SubtitleTrackStatus {
  USABLE,
  NO_TRACK,
  BITMAP_TRACK,
  FORCED_TRACK,
  UNSUPPORTED_TRACK,
}

data class ParsedAssEvent(
  val effect: String,
  val text: String,
)

object SubtitleGapFilter {
  private val BITMAP_SUBTITLE_CODECS = setOf(
    "hdmv_pgs_subtitle",
    "pgssub",
    "dvd_subtitle",
    "dvdsub",
    "vobsub",
    "dvb_subtitle",
    "dvbsub",
    "xsub",
  )

  private val TEXT_SUBTITLE_CODECS = setOf(
    "subrip",
    "srt",
    "ass",
    "ssa",
    "webvtt",
    "vtt",
    "webvtt-mp4",
    "mov_text",
    "tx3g",
    "text",
    "microdvd",
    "jacosub",
    "sami",
    "realtext",
    "subviewer",
    "subviewer1",
    "stl",
    "mpl2",
    "pjs",
    "vplayer",
    "ttml",
    "eia_608",
    "eia_708",
    "arib_caption",
  )

  private val ASS_HARD_OVERRIDE_TAGS = setOf(
    "pos",
    "move",
    "clip",
    "iclip",
    "org",
    "pbo",
    "p",
  )
  private val ASS_TRANSITION_EFFECT_PREFIXES = listOf("banner", "scroll up", "scroll down")

  private val ASS_OVERRIDE_REGEX = Regex("""\{[^}]*\}""")
  private val HTML_TAG_REGEX = Regex("""</?[a-zA-Z][^>]*>""")
  private val BRACKETED_CUE_REGEX = Regex("""\[[\s\S]*?]""")
  private val PARENTHETICAL_CUE_REGEX = Regex("""\([\s\S]*?\)""")
  private val SPEAKER_DASH_REGEX = Regex("""^[-–—]+\s*""")
  private val SPEAKER_LABEL_ONLY_REGEX = Regex("""^[A-Za-z0-9 .,'"-]{1,24}:\s*$""")
  private val FORCED_TITLE_REGEX = Regex("""\bforced\b""", RegexOption.IGNORE_CASE)
  private val INVISIBLE_CHARS_REGEX = Regex("""[\u200B\u200C\u200D\uFEFF]""")
  private val MUSIC_NOTE_CHARS = setOf('♪', '♫', '♩', '♬')
  private val MUSIC_EMOJI_PREFIXES = listOf("🎵", "🎶")

  fun isSubtitleTrackSelected(sid: String?): Boolean {
    val trimmed = sid?.trim()?.lowercase() ?: return false
    return trimmed.isNotEmpty() && trimmed != "no" && trimmed != "false" && trimmed != "0"
  }

  /**
   * Classifies whether the primary subtitle track can drive subtitle-gap lookahead.
   * Rejects missing tracks, bitmap image codecs (PGS/VobSub/DVB), non-text/unknown codecs,
   * and forced tracks. Hidden tracks are treated as normal ([SubtitleTrackStatus.USABLE]).
   */
  fun classifySubtitleTrack(
    sid: String?,
    codec: String?,
    forced: Boolean,
    title: String?,
    @Suppress("UNUSED_PARAMETER") visible: Boolean = true,
  ): SubtitleTrackStatus {
    if (!isSubtitleTrackSelected(sid)) return SubtitleTrackStatus.NO_TRACK

    val normalizedCodec = codec?.trim()?.lowercase().orEmpty()
    if (normalizedCodec.isEmpty()) return SubtitleTrackStatus.NO_TRACK
    if (normalizedCodec in BITMAP_SUBTITLE_CODECS) return SubtitleTrackStatus.BITMAP_TRACK
    if (normalizedCodec !in TEXT_SUBTITLE_CODECS) return SubtitleTrackStatus.UNSUPPORTED_TRACK

    if (forced || FORCED_TITLE_REGEX.containsMatchIn(title.orEmpty())) {
      return SubtitleTrackStatus.FORCED_TRACK
    }

    return SubtitleTrackStatus.USABLE
  }

  /**
   * Parses an ASS/SSA dialogue payload, supporting both FFmpeg's `rect->ass` format
   * (`ReadOrder,Layer,Style,Name,MarginL,MarginR,MarginV,Effect,Text`) and full script lines
   * (`Dialogue: Layer,Start,End,Style,Name,MarginL,MarginR,MarginV,Effect,Text`).
   */
  fun parseAssPayload(raw: String): ParsedAssEvent {
    val isFullDialogue = raw.startsWith("Dialogue:", ignoreCase = true)
    val body = if (isFullDialogue) raw.substring(9).trimStart() else raw
    val expectedCommas = if (isFullDialogue) 9 else 8
    val effectFieldIndex = expectedCommas - 1

    var commaCount = 0
    var effectStart = -1
    var effectEnd = -1
    var i = 0
    while (i < body.length) {
      if (body[i] == ',') {
        commaCount++
        if (commaCount == effectFieldIndex) {
          effectStart = i + 1
        } else if (commaCount == expectedCommas) {
          effectEnd = i
          val effect = if (effectStart in 0..effectEnd) body.substring(effectStart, effectEnd) else ""
          val text = body.substring(i + 1)
          return ParsedAssEvent(effect = effect, text = text)
        }
      }
      i++
    }
    return ParsedAssEvent(effect = "", text = body)
  }

  /**
   * Returns `true` for ASS/SSA transition effects (`Banner`, `Scroll up`, `Scroll down`) that
   * `libass` treats as non-dialogue positioned events (`evt_type != EVENT_NORMAL`).
   */
  fun isAssTransitionEffect(effect: String): Boolean {
    val normalized = effect.trim().lowercase()
    if (normalized.isEmpty()) return false
    return ASS_TRANSITION_EFFECT_PREFIXES.any { prefix ->
      normalized == prefix || normalized.startsWith("$prefix;") || normalized.startsWith("$prefix ")
    }
  }

  /**
   * Mirrors `libass`'s `ass_event_has_hard_overrides`: returns `true` when an ASS/SSA event
   * contains override tags (`\pos`, `\move`, `\clip`, `\iclip`, `\org`, `\pbo`, `\p`) that
   * make the event unaffected by user subtitle styling (signs, typesetting, vector drawings).
   */
  fun hasAssHardOverrides(text: String): Boolean {
    var i = 0
    val len = text.length
    while (i < len) {
      val c = text[i]
      if (c == '\\' && i + 1 < len) {
        i += 2
      } else if (c == '{') {
        i++
        while (i < len && text[i] != '}') {
          if (text[i] == '\\') {
            val tagStart = i + 1
            var tagEnd = tagStart
            while (tagEnd < len && (text[tagEnd] in 'a'..'z' || text[tagEnd] in 'A'..'Z')) {
              tagEnd++
            }
            if (tagEnd > tagStart) {
              val tag = text.substring(tagStart, tagEnd)
              if (tag in ASS_HARD_OVERRIDE_TAGS) {
                return true
              }
            }
            i = tagEnd
          } else {
            i++
          }
        }
        if (i < len && text[i] == '}') i++
      } else {
        i++
      }
    }
    return false
  }

  fun unescapeAssWhitespace(text: String): String {
    if (!text.contains('\\')) return text
    return text
      .replace("\\N", "\n")
      .replace("\\n", "\n")
      .replace("\\h", " ")
  }

  /**
   * Determines whether a pre-scanned [SubtitleCue] counts as spoken dialogue.
   * When [ignoreSdh] is enabled, non-speech/sound cues and native ASS/SSA events unaffected by
   * user subtitle styling (hard-override typesetting tags and transition effects) are ignored.
   */
  fun isSpokenCue(
    cue: SubtitleCue,
    isNativeAss: Boolean,
    ignoreSdh: Boolean = true,
  ): Boolean {
    val textToEvaluate = if (cue.isAssFormat) {
      val parsed = parseAssPayload(cue.text)
      if (isNativeAss && ignoreSdh &&
        (isAssTransitionEffect(parsed.effect) || hasAssHardOverrides(parsed.text))
      ) {
        return false
      }
      unescapeAssWhitespace(parsed.text)
    } else {
      if (isNativeAss && ignoreSdh && hasAssHardOverrides(cue.text)) {
        return false
      }
      unescapeAssWhitespace(cue.text)
    }
    return hasSpokenSubtitleText(textToEvaluate, ignoreSdh = ignoreSdh)
  }

  /**
   * Returns `true` when [rawText] contains dialogue text that should pause subtitle-gap boosting.
   *
   * When [ignoreSdh] is enabled, bracketed/parenthetical sound cues (`[music playing]`, `(sighs)`),
   * music-note lines (`♪ ... ♪`), and orphaned speaker labels (`JOHN: [laughs]`) are ignored.
   */
  fun hasSpokenSubtitleText(
    rawText: String?,
    ignoreSdh: Boolean = true,
  ): Boolean {
    if (rawText.isNullOrBlank()) return false

    var cleaned = rawText
    if (cleaned.contains('\r')) {
      cleaned = cleaned.replace("\r\n", "\n").replace('\r', '\n')
    }
    if (cleaned.contains('\u00A0')) {
      cleaned = cleaned.replace('\u00A0', ' ')
    }
    if (cleaned.any { it == '\u200B' || it == '\u200C' || it == '\u200D' || it == '\uFEFF' }) {
      cleaned = cleaned.replace(INVISIBLE_CHARS_REGEX, "")
    }
    if (cleaned.contains('{')) {
      cleaned = cleaned.replace(ASS_OVERRIDE_REGEX, "")
    }
    if (cleaned.contains('<')) {
      cleaned = cleaned.replace(HTML_TAG_REGEX, "")
    }

    if (!ignoreSdh) {
      return cleaned.isNotBlank()
    }

    // Check raw lines for music-note cues before stripping brackets so "♪ [softly] la la ♪" drops cleanly.
    if (cleaned.any { it in MUSIC_NOTE_CHARS } || MUSIC_EMOJI_PREFIXES.any { cleaned.contains(it) }) {
      cleaned = cleaned
        .lineSequence()
        .filterNot { isMusicCueLine(it) }
        .joinToString("\n")
    }

    if (cleaned.contains('[')) {
      cleaned = cleaned.replace(BRACKETED_CUE_REGEX, " ")
    }
    if (cleaned.contains('(')) {
      cleaned = cleaned.replace(PARENTHETICAL_CUE_REGEX, " ")
    }

    return cleaned.lineSequence().any { line ->
      val stripped = line
        .trim()
        .let { if (it.startsWith('-') || it.startsWith('–') || it.startsWith('—')) it.replace(SPEAKER_DASH_REGEX, "").trim() else it }
      if (stripped.isEmpty()) return@any false
      if (stripped.endsWith(':') && stripped.length <= 25 && SPEAKER_LABEL_ONLY_REGEX.matches(stripped)) return@any false
      stripped.any { it.isLetterOrDigit() }
    }
  }

  private fun isMusicCueLine(rawLine: String): Boolean {
    val trimmed = rawLine
      .trim()
      .replace(SPEAKER_DASH_REGEX, "")
      .trim()
    if (trimmed.isEmpty()) return false
    val startsWithNote = trimmed.first() in MUSIC_NOTE_CHARS ||
      MUSIC_EMOJI_PREFIXES.any { trimmed.startsWith(it) }
    val endsWithNote = trimmed.last() in MUSIC_NOTE_CHARS ||
      MUSIC_EMOJI_PREFIXES.any { trimmed.endsWith(it) }
    return startsWithNote || endsWithNote
  }
}
