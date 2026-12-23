package xyz.mpv.rex.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.ui.player.managers.SubtitleGapFilter
import xyz.mpv.rex.ui.player.managers.SubtitleTrackStatus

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
    assertEquals(
      SubtitleTrackStatus.HIDDEN,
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
}
