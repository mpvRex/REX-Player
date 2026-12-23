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
 * Eligibility state of the currently selected primary subtitle track for subtitle-gap boosting.
 */
enum class SubtitleTrackStatus {
  USABLE,
  NO_TRACK,
  BITMAP_TRACK,
  FORCED_TRACK,
  HIDDEN,
  UNSUPPORTED_TRACK,
}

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
   * Classifies whether the primary subtitle track can reliably drive subtitle-gap boosting.
   * Rejects missing tracks, bitmap image codecs (PGS/VobSub/DVB), non-text/unknown codecs,
   * forced tracks, and hidden subtitles (`sub-visibility=no`).
   */
  fun classifySubtitleTrack(
    sid: String?,
    codec: String?,
    forced: Boolean,
    title: String?,
    visible: Boolean,
  ): SubtitleTrackStatus {
    if (!isSubtitleTrackSelected(sid)) return SubtitleTrackStatus.NO_TRACK

    val normalizedCodec = codec?.trim()?.lowercase().orEmpty()
    if (normalizedCodec.isEmpty()) return SubtitleTrackStatus.NO_TRACK
    if (normalizedCodec in BITMAP_SUBTITLE_CODECS) return SubtitleTrackStatus.BITMAP_TRACK
    if (normalizedCodec !in TEXT_SUBTITLE_CODECS) return SubtitleTrackStatus.UNSUPPORTED_TRACK

    if (forced || FORCED_TITLE_REGEX.containsMatchIn(title.orEmpty())) {
      return SubtitleTrackStatus.FORCED_TRACK
    }
    if (!visible) return SubtitleTrackStatus.HIDDEN

    return SubtitleTrackStatus.USABLE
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
      .replace("\r\n", "\n")
      .replace('\r', '\n')
      .replace('\u00A0', ' ')
      .replace(INVISIBLE_CHARS_REGEX, "")
      .replace(ASS_OVERRIDE_REGEX, "")
      .replace(HTML_TAG_REGEX, "")

    if (!ignoreSdh) {
      return cleaned.isNotBlank()
    }

    // Check raw lines for music-note cues before stripping brackets so "♪ [softly] la la ♪" drops cleanly.
    val withoutMusicLines = cleaned
      .lineSequence()
      .filterNot { isMusicCueLine(it) }
      .joinToString("\n")

    cleaned = withoutMusicLines
      .replace(BRACKETED_CUE_REGEX, " ")
      .replace(PARENTHETICAL_CUE_REGEX, " ")

    return cleaned.lineSequence().any { line ->
      val stripped = line
        .trim()
        .replace(SPEAKER_DASH_REGEX, "")
        .trim()
      if (stripped.isEmpty()) return@any false
      if (SPEAKER_LABEL_ONLY_REGEX.matches(stripped)) return@any false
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
