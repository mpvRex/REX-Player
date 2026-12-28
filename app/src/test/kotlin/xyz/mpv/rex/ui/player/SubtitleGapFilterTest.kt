package xyz.mpv.rex.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.ui.player.managers.SubtitleCue
import xyz.mpv.rex.ui.player.managers.SubtitleCueData
import xyz.mpv.rex.ui.player.managers.SubtitleCueScanner
import xyz.mpv.rex.ui.player.managers.SubtitleGapFilter
import xyz.mpv.rex.ui.player.managers.SubtitleTrackStatus
import xyz.mpv.rex.ui.player.managers.decodeSubtitleCueData
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class SubtitleGapFilterTest {

  @Test
  fun `classifySubtitleTrack accepts visible non-forced text tracks`() {
    assertEquals(
      SubtitleTrackStatus.USABLE,
      SubtitleGapFilter.classifySubtitleTrack(
        sid = "1",
        codec = "subrip",
        forced = false,
        title = "English",
        visible = true,
      ),
    )
    assertEquals(
      SubtitleTrackStatus.USABLE,
      SubtitleGapFilter.classifySubtitleTrack(
        sid = "2",
        codec = "ASS",
        forced = false,
        title = "Full Dialogue",
        visible = true,
      ),
    )
    assertEquals(
      SubtitleTrackStatus.USABLE,
      SubtitleGapFilter.classifySubtitleTrack(
        sid = "3",
        codec = "webvtt",
        forced = false,
        title = null,
        visible = true,
      ),
    )
  }

  @Test
  fun `classifySubtitleTrack rejects missing, bitmap, unsupported, forced, and hidden tracks`() {
    assertEquals(
      SubtitleTrackStatus.NO_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("no", "subrip", false, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.NO_TRACK,
      SubtitleGapFilter.classifySubtitleTrack(null, "subrip", false, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.NO_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("1", "", false, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.BITMAP_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("1", "hdmv_pgs_subtitle", false, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.BITMAP_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("1", "dvd_subtitle", false, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.BITMAP_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("1", "dvb_subtitle", false, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.UNSUPPORTED_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("1", "unknown_codec", false, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.FORCED_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("1", "subrip", true, "English", true),
    )
    assertEquals(
      SubtitleTrackStatus.FORCED_TRACK,
      SubtitleGapFilter.classifySubtitleTrack("1", "subrip", false, "English (Forced)", true),
    )
    // Hidden non-forced text tracks are treated as normal USABLE tracks
    assertEquals(
      SubtitleTrackStatus.USABLE,
      SubtitleGapFilter.classifySubtitleTrack("1", "subrip", false, "English", false),
    )
  }

  @Test
  fun `hasSpokenSubtitleText strips formatting tags and ignores SDH cues when enabled`() {
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText(null))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText(""))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("   \n  "))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("{\\an8\\pos(100,200)}"))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("[music playing]"))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("(sighs deeply)"))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("♪ La la la ♪"))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("- ♪ Soft piano"))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("JOHN: [laughs]"))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("<i>[door slams]</i>\n(footsteps)"))
    assertFalse(SubtitleGapFilter.hasSpokenSubtitleText("♪ [softly] ooh ♪"))
  }

  @Test
  fun `hasSpokenSubtitleText preserves dialogue and honors ignoreSdh=false`() {
    assertTrue(SubtitleGapFilter.hasSpokenSubtitleText("Hello there."))
    assertTrue(SubtitleGapFilter.hasSpokenSubtitleText("{\\i1}Yes, [laughs] I know.{\\i0}"))
    assertTrue(SubtitleGapFilter.hasSpokenSubtitleText("[music playing]\nWe have to leave now."))
    assertTrue(SubtitleGapFilter.hasSpokenSubtitleText("I love ♪ music"))
    assertTrue(SubtitleGapFilter.hasSpokenSubtitleText("[music playing]", ignoreSdh = false))
    assertTrue(SubtitleGapFilter.hasSpokenSubtitleText("♪ La la la ♪", ignoreSdh = false))
  }

  @Test
  fun `ASS hard overrides and transition effects are ignored only for native ASS tracks`() {
    assertTrue(SubtitleGapFilter.hasAssHardOverrides("{\\pos(420,180)}TOKYO STATION"))
    assertTrue(SubtitleGapFilter.hasAssHardOverrides("{\\move(0,0,100,100)}Banner"))
    assertTrue(SubtitleGapFilter.hasAssHardOverrides("{\\clip(0,0,10,10)}Sign"))
    assertTrue(SubtitleGapFilter.hasAssHardOverrides("{\\iclip(0,0,10,10)}Sign"))
    assertTrue(SubtitleGapFilter.hasAssHardOverrides("{\\org(0,0)}Rotated"))
    assertTrue(SubtitleGapFilter.hasAssHardOverrides("{\\pbo-4}Offset"))
    assertTrue(SubtitleGapFilter.hasAssHardOverrides("{\\p1}m 0 0 l 100 0 100 100{\\p0}"))

    assertFalse(SubtitleGapFilter.hasAssHardOverrides("{\\i1}Wait up!{\\i0}"))
    assertFalse(SubtitleGapFilter.hasAssHardOverrides("{\\b1\\an8}Top dialogue"))
    assertFalse(SubtitleGapFilter.hasAssHardOverrides("{\\pax}Not a hard override"))

    assertTrue(SubtitleGapFilter.isAssTransitionEffect("Banner;10;0;50"))
    assertTrue(SubtitleGapFilter.isAssTransitionEffect("Scroll up;0;100;5"))
    assertTrue(SubtitleGapFilter.isAssTransitionEffect("scroll down"))
    assertFalse(SubtitleGapFilter.isAssTransitionEffect(""))
    assertFalse(SubtitleGapFilter.isAssTransitionEffect("Karaoke"))

    val signCue = SubtitleCue(1.0, 4.0, "1,0,Sign,,0,0,0,,{\\pos(420,180)}TOKYO STATION", isAssFormat = true)
    val drawCue = SubtitleCue(1.0, 4.0, "2,0,Sign,,0,0,0,,{\\p1}m 0 0 l 100 0", isAssFormat = true)
    val scrollCue = SubtitleCue(1.0, 4.0, "3,0,Credits,,0,0,0,Scroll up;0;100;5,Staff Roll", isAssFormat = true)
    val dialogueCue = SubtitleCue(1.0, 4.0, "4,0,Default,,0,0,0,,{\\i1}Hello, world!", isAssFormat = true)
    val fullDialogueSign = SubtitleCue(1.0, 4.0, "Dialogue: 0,0:00:01.00,0:00:04.00,Sign,,0,0,0,,{\\pos(10,20)}SIGN", isAssFormat = true)

    assertFalse(SubtitleGapFilter.isSpokenCue(signCue, isNativeAss = true, ignoreSdh = true))
    assertFalse(SubtitleGapFilter.isSpokenCue(drawCue, isNativeAss = true, ignoreSdh = true))
    assertFalse(SubtitleGapFilter.isSpokenCue(scrollCue, isNativeAss = true, ignoreSdh = true))
    assertTrue(SubtitleGapFilter.isSpokenCue(dialogueCue, isNativeAss = true, ignoreSdh = true))
    assertFalse(SubtitleGapFilter.isSpokenCue(fullDialogueSign, isNativeAss = true, ignoreSdh = true))

    // Non-native ASS (e.g. FFmpeg-converted SRT) keeps text even if it contains literal {\pos}
    assertTrue(SubtitleGapFilter.isSpokenCue(signCue, isNativeAss = false, ignoreSdh = true))

    // Disabling ignoreSdh keeps hard-overridden and transition-effect ASS lines too
    assertTrue(SubtitleGapFilter.isSpokenCue(signCue, isNativeAss = true, ignoreSdh = false))
    assertTrue(SubtitleGapFilter.isSpokenCue(drawCue, isNativeAss = true, ignoreSdh = false))
    assertTrue(SubtitleGapFilter.isSpokenCue(scrollCue, isNativeAss = true, ignoreSdh = false))
    assertTrue(SubtitleGapFilter.isSpokenCue(fullDialogueSign, isNativeAss = true, ignoreSdh = false))
  }

  @Test
  fun `decodeSubtitleCueData parses binary wire format including UTF-8 emojis`() {
    val bos = ByteArrayOutputStream()
    val dos = DataOutputStream(bos)
    dos.writeByte(SubtitleCueScanner.FLAG_EOF)
    dos.writeByte(1) // isNativeAss
    val textBytes = "1,0,Default,,0,0,0,,Hello ♪ \uD83D\uDE00".toByteArray(Charsets.UTF_8)
    dos.writeLong(1250L)
    dos.writeLong(4500L)
    dos.writeByte(SubtitleCueScanner.RECT_ASS)
    dos.writeInt(textBytes.size)
    dos.write(textBytes)
    dos.flush()

    val decoded = decodeSubtitleCueData(bos.toByteArray())!!
    assertTrue(decoded.reachedEof)
    assertTrue(decoded.isNativeAss)
    assertEquals(1, decoded.cues.size)
    assertEquals(1.25, decoded.cues[0].startSec, 0.0001)
    assertEquals(4.5, decoded.cues[0].endSec, 0.0001)
    assertEquals("1,0,Default,,0,0,0,,Hello ♪ \uD83D\uDE00", decoded.cues[0].text)
    assertTrue(decoded.cues[0].isAssFormat)
  }

  @Test
  fun `SubtitleCueData merges overlaps, ignores non-speech cues, and applies sub-delay and sub-speed`() {
    val data = SubtitleCueData(
      cues = listOf(
        SubtitleCue(3.0, 5.0, "1,0,Default,,0,0,0,,First line", isAssFormat = true),
        SubtitleCue(4.5, 6.0, "2,0,Default,,0,0,0,,Overlapping second line", isAssFormat = true),
        // Ignored SDH and ASS sign inside the gap [6.0..12.0]
        SubtitleCue(7.0, 9.0, "3,0,Default,,0,0,0,,[music playing]", isAssFormat = true),
        SubtitleCue(9.5, 11.0, "4,0,Sign,,0,0,0,,{\\pos(10,20)}CAFE", isAssFormat = true),
        SubtitleCue(12.0, 14.0, "5,0,Default,,0,0,0,,Back to dialogue", isAssFormat = true),
      ),
      isNativeAss = true,
      reachedEof = true,
    )

    // Spoken merged intervals (in sub time): [3.0..6.0], [12.0..14.0]
    // With subDelay = +1.0, subSpeed = 1.0, totalDuration = 20.0:
    //   video speech: [4.0..7.0], [13.0..15.0]
    //   raw gaps: [0.0..4.0], [7.0..13.0], [15.0..20.0]
    val windows = data.extractSkippableWindows(
      minDurationMs = 1500,
      edgeBufferMs = 300,
      ignoreSdh = true,
      subDelaySec = 1.0,
      subSpeed = 1.0,
      totalDurationSec = 20.0,
    )
    assertEquals(3, windows.size)
    assertEquals(0.3, windows[0].skipStartSec, 0.001)
    assertEquals(3.7, windows[0].skipEndSec, 0.001)
    assertEquals(7.3, windows[1].skipStartSec, 0.001)
    assertEquals(12.7, windows[1].skipEndSec, 0.001)
    assertEquals(15.3, windows[2].skipStartSec, 0.001)
    assertEquals(19.7, windows[2].skipEndSec, 0.001)

    // With subSpeed = 2.0, subDelay = 0.0: speech [6.0..12.0], [24.0..28.0]
    val scaled = data.extractSkippableWindows(
      minDurationMs = 1500,
      edgeBufferMs = 300,
      ignoreSdh = true,
      subDelaySec = 0.0,
      subSpeed = 2.0,
      totalDurationSec = null,
    )
    assertEquals(2, scaled.size)
    assertEquals(0.3, scaled[0].skipStartSec, 0.001)
    assertEquals(5.7, scaled[0].skipEndSec, 0.001)
    assertEquals(12.3, scaled[1].skipStartSec, 0.001)
    assertEquals(23.7, scaled[1].skipEndSec, 0.001)
  }

  @Test
  fun `isLikelyForcedTrack flags sparse unlabeled tracks only on videos at least 5 minutes long`() {
    // 10-minute movie (600 s) with only 4 short foreign lines (0.4 lines/min, ~1.3% coverage) -> LIKELY FORCED
    val sparseData = SubtitleCueData(
      cues = listOf(
        SubtitleCue(60.0, 62.0, "Bonjour", isAssFormat = false),
        SubtitleCue(180.0, 182.0, "Merci", isAssFormat = false),
        SubtitleCue(320.0, 322.0, "Allons-y", isAssFormat = false),
        SubtitleCue(500.0, 502.0, "Au revoir", isAssFormat = false),
      ),
      isNativeAss = false,
      reachedEof = true,
    )
    assertTrue(sparseData.isLikelyForcedTrack(ignoreSdh = true, totalDurationSec = 600.0))

    // Same cues on a 4-minute video (240 s < 300 s) -> never guessed as forced
    assertFalse(sparseData.isLikelyForcedTrack(ignoreSdh = true, totalDurationSec = 240.0))

    // Unknown duration -> never guessed as forced
    assertFalse(sparseData.isLikelyForcedTrack(ignoreSdh = true, totalDurationSec = null))

    // Normal 5-minute video (300 s) with 10 dialogue lines (2.0 lines/min) -> NOT forced
    val normalData = SubtitleCueData(
      cues = (0 until 10).map { i ->
        SubtitleCue(i * 25.0, i * 25.0 + 3.0, "Line $i", isAssFormat = false)
      },
      isNativeAss = false,
      reachedEof = true,
    )
    assertFalse(normalData.isLikelyForcedTrack(ignoreSdh = true, totalDurationSec = 300.0))

    // Low line count (3 lines over 600 s = 0.3/min) BUT huge screen coverage (120 s = 20% >= 5%) -> NOT forced
    val longCoverageData = SubtitleCueData(
      cues = listOf(
        SubtitleCue(10.0, 50.0, "Long narration 1", isAssFormat = false),
        SubtitleCue(100.0, 140.0, "Long narration 2", isAssFormat = false),
        SubtitleCue(200.0, 240.0, "Long narration 3", isAssFormat = false),
      ),
      isNativeAss = false,
      reachedEof = true,
    )
    assertFalse(longCoverageData.isLikelyForcedTrack(ignoreSdh = true, totalDurationSec = 600.0))
  }
}
