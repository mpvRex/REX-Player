package xyz.mpv.rex.ui.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.ui.player.managers.AudioFilterManager
import xyz.mpv.rex.ui.player.managers.SkipSilenceBoostSource
import xyz.mpv.rex.ui.player.managers.SkipSilenceConfig
import xyz.mpv.rex.ui.player.managers.SkipSilenceEngine
import xyz.mpv.rex.ui.player.managers.SkipSilenceManager
import xyz.mpv.rex.ui.player.managers.SkipSilenceMode
import xyz.mpv.rex.ui.player.managers.SkipSilenceSource
import xyz.mpv.rex.ui.player.managers.SkipSilenceState
import xyz.mpv.rex.ui.player.managers.SubtitleTrackStatus

@OptIn(ExperimentalCoroutinesApi::class)
class SkipSilenceSubtitleGapTest {

  private fun noopFilterManager(commands: MutableList<List<String>>): AudioFilterManager =
    AudioFilterManager(
      canAccessMpv = { true },
      getPropertyString = { "" },
      setPropertyString = { _, _ -> },
      executeCommand = { commands.add(it.toList()) },
    )

  @Test
  fun `subtitle gap engine boosts after delay without audio filters or prescan and restores on speech`() = runTest {
    val commands = mutableListOf<List<String>>()
    val boosts = mutableListOf<Float?>()
    val preScans = mutableListOf<Boolean>()
    val sources = mutableListOf<SkipSilenceBoostSource>()
    var polledSubText: String? = ""

    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = noopFilterManager(commands),
      onSilenceBoostChanged = { boosts.add(it) },
      onPreScanRequested = { preScans.add(it) },
      readCurrentSubText = { polledSubText },
      postSeekSettleMs = 0L,
      onBoostSourceChanged = { sources.add(it) },
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        mode = SkipSilenceMode.TRIM, // Subtitle mode stays Fast-Forward only
        boostSpeed = 2.25f,
        subGapDelayMs = 800,
        ignoreSdh = true,
      ),
    )

    assertEquals(SkipSilenceEngine.SUBTITLE_GAPS, manager.activeEngine.value)
    assertEquals(SkipSilenceState.PENDING_SILENCE, manager.state.value)
    assertEquals(listOf(SkipSilenceBoostSource.SUBTITLE_FF), sources)
    assertTrue(commands.isEmpty())
    assertTrue(preScans.isEmpty())

    advanceTimeBy(799)
    runCurrent()
    assertTrue(boosts.isEmpty())

    advanceTimeBy(1)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    assertEquals(listOf<Float?>(2.25f), boosts)

    // SDH-only caption keeps boosting when ignoreSdh = true
    manager.onSubtitleTextChanged("[music playing]")
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    assertEquals(listOf<Float?>(2.25f), boosts)

    // Real spoken line cancels boost immediately
    polledSubText = "Watch out!"
    manager.onSubtitleTextChanged(polledSubText)
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertEquals(listOf<Float?>(2.25f, null), boosts)

    // Clearing line restarts debounce timer
    polledSubText = ""
    manager.onSubtitleTextChanged(polledSubText)
    assertEquals(SkipSilenceState.PENDING_SILENCE, manager.state.value)

    // Hiding subtitles suspends immediately
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.HIDDEN)
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    advanceTimeBy(1_000)
    runCurrent()
    assertEquals(listOf<Float?>(2.25f, null), boosts)
  }

  @Test
  fun `toggling ignoreSdh off treats SDH caption as dialogue and cancels boost`() = runTest {
    val boosts = mutableListOf<Float?>()
    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = noopFilterManager(mutableListOf()),
      onSilenceBoostChanged = { boosts.add(it) },
      readCurrentSubText = { "[music playing]" },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = true, hasVideoTrack = true)
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        boostSpeed = 2.0f,
        subGapDelayMs = 500,
        ignoreSdh = true,
      ),
    )

    advanceTimeBy(500)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    assertEquals(listOf<Float?>(2.0f), boosts)

    // Turning ignoreSdh off re-evaluates lastRawSubText ("[music playing]") as speech
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        boostSpeed = 2.0f,
        subGapDelayMs = 500,
        ignoreSdh = false,
      ),
    )
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertEquals(listOf<Float?>(2.0f, null), boosts)
  }

  @Test
  fun `unusable subtitle track keeps manager suspended without boosting`() = runTest {
    val boosts = mutableListOf<Float?>()
    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = noopFilterManager(mutableListOf()),
      onSilenceBoostChanged = { boosts.add(it) },
      readCurrentSubText = { "" },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.BITMAP_TRACK)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        boostSpeed = 2.0f,
        subGapDelayMs = 500,
      ),
    )

    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    advanceTimeBy(2_000)
    runCurrent()
    assertTrue(boosts.isEmpty())
  }
}
