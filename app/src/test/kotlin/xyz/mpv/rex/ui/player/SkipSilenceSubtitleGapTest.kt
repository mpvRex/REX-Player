package xyz.mpv.rex.ui.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import `is`.xyz.mpv.skipsilence.SkipSilenceBoostSource
import `is`.xyz.mpv.skipsilence.SkipSilenceConfig
import `is`.xyz.mpv.skipsilence.SkipSilenceController
import `is`.xyz.mpv.skipsilence.SkipSilenceEngine
import `is`.xyz.mpv.skipsilence.SkipSilenceFallbackReason
import `is`.xyz.mpv.skipsilence.SkipSilenceMode
import `is`.xyz.mpv.skipsilence.SkipSilenceSource
import `is`.xyz.mpv.skipsilence.SkipSilenceState
import `is`.xyz.mpv.skipsilence.SubtitleCue
import `is`.xyz.mpv.skipsilence.SubtitleCueData
import `is`.xyz.mpv.skipsilence.SubtitleTrackStatus
import xyz.mpv.rex.ui.player.managers.AudioFilterManager

@OptIn(ExperimentalCoroutinesApi::class)
class SkipSilenceSubtitleGapTest {

  private fun noopFilterManager(commands: MutableList<List<String>>): AudioFilterManager =
    AudioFilterManager(
      canAccessMpv = { true },
      getPropertyString = { "" },
      setPropertyString = { _, _ -> },
      executeCommand = { commands.add(it.toList()) },
    )

  private fun legacyManager(
    scope: kotlinx.coroutines.CoroutineScope,
    audioFilterManager: AudioFilterManager,
    onSilenceBoostChanged: (Float?) -> Unit = {},
    onTrimSeekRequested: (Double) -> Unit = {},
    onPreScanRequested: (Boolean) -> Unit = {},
    onSubtitlePreScanRequested: (Boolean) -> Unit = {},
    postSeekSettleMs: Long = SkipSilenceController.DEFAULT_POST_SEEK_SETTLE_MS,
    onBoostSourceChanged: (SkipSilenceBoostSource) -> Unit = {},
  ): SkipSilenceController = SkipSilenceController(
    scope = scope,
    onLiveFilterChanged = { audioFilterManager.setSkipSilence(it) },
    onSilenceBoostChanged = onSilenceBoostChanged,
    onTrimSeekRequested = onTrimSeekRequested,
    onPreScanRequested = onPreScanRequested,
    onSubtitlePreScanRequested = onSubtitlePreScanRequested,
    postSeekSettleMs = postSeekSettleMs,
    onBoostSourceChanged = onBoostSourceChanged,
    useNativeMpvAudioFf = false,
    envelopeHysteresisDb = 0,
    envelopeSpeechHangoverMs = 0,
  )

  @Test
  fun `prescanned subtitle gaps support Trim and Fast forward with edge buffers and sub-delay`() = runTest {
    val commands = mutableListOf<List<String>>()
    val boosts = mutableListOf<Float?>()
    val trimSeeks = mutableListOf<Double>()
    val audioScans = mutableListOf<Boolean>()
    val subScans = mutableListOf<Boolean>()
    val sources = mutableListOf<SkipSilenceBoostSource>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = noopFilterManager(commands),
      onSilenceBoostChanged = { boosts.add(it) },
      onTrimSeekRequested = { trimSeeks.add(it) },
      onPreScanRequested = { audioScans.add(it) },
      onSubtitlePreScanRequested = { subScans.add(it) },
      postSeekSettleMs = 0L,
      onBoostSourceChanged = { sources.add(it) },
    )

    // Even on a network stream, a local external subtitle enables SUBTITLE_PRESCAN + Trim!
    manager.onMediaContextChanged(isNetwork = true, hasVideoTrack = true)
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE, sid = "1")
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        mode = SkipSilenceMode.TRIM,
        boostSpeed = 2.5f,
        minDurationMs = 1500,
        trimMinMs = 5000,
        edgeBufferMs = 300,
        ignoreSdh = true,
      ),
    )

    assertEquals(SkipSilenceEngine.SUBTITLE_PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.NONE, manager.subtitleFallbackReason.value)
    assertTrue(manager.isTrimAvailable.value)
    assertEquals(listOf(SkipSilenceBoostSource.SUBTITLE_FF), sources)
    assertTrue(commands.isEmpty())
    assertTrue(audioScans.isEmpty())
    assertEquals(listOf(true), subScans)

    // Spoken cues: [0..2], [10..12], [15..17] with duration = 20
    // Gaps: [2..10] -> buffered [2.3..9.7] (7400 ms >= 5000 ms -> TRIM!)
    //       [12..15] -> buffered [12.3..14.7] (2400 ms < 5000 ms -> FAST FORWARD!)
    //       [17..20] -> buffered [17.3..19.7] (2400 ms < 5000 ms -> FAST FORWARD!)
    manager.onDurationChanged(20.0)
    manager.onSubtitleCueDataReady(
      SubtitleCueData(
        cues = listOf(
          SubtitleCue(0.0, 2.0, "Hello", isAssFormat = false),
          SubtitleCue(4.0, 6.0, "[music playing]", isAssFormat = false),
          SubtitleCue(10.0, 12.0, "Next", isAssFormat = false),
          SubtitleCue(15.0, 17.0, "Done", isAssFormat = false),
        ),
        isNativeAss = false,
        reachedEof = true,
      ),
    )

    // Apply sub-delay = +0.5 s -> gap 1 becomes [2.5..10.5], buffered [2.8..10.2]
    manager.onSubtitleDelayChanged(0.5)

    // Inside edge buffer before gap 1
    manager.onTimePosChanged(2.7)
    assertTrue(trimSeeks.isEmpty())
    assertTrue(boosts.isEmpty())

    // Enter gap 1 -> Trim seek straight to 10.2 s
    manager.onTimePosChanged(2.85)
    assertEquals(listOf(10.2), trimSeeks)
    assertTrue(boosts.isEmpty())

    // Complete seek and advance into shorter gap 2 ([12.8..15.2]) -> Fast Forward
    manager.onPlaybackRestart()
    manager.onTimePosChanged(12.9)
    assertEquals(listOf<Float?>(2.5f), boosts)
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)

    // Stop 50 ms before buffered end (15.2 s)
    manager.onTimePosChanged(15.16)
    assertEquals(listOf<Float?>(2.5f, null), boosts)

    // Switching to another usable subtitle track restarts subtitle pre-scan
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE, sid = "2")
    assertEquals(listOf(true, false, true), subScans)
  }

  @Test
  fun `missing, bitmap, forced, unsupported, and scan failure fall back to audio and credit audio stats`() = runTest {
    val audioScans = mutableListOf<Boolean>()
    val subScans = mutableListOf<Boolean>()
    val sources = mutableListOf<SkipSilenceBoostSource>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = noopFilterManager(mutableListOf()),
      onSilenceBoostChanged = {},
      onPreScanRequested = { audioScans.add(it) },
      onSubtitlePreScanRequested = { subScans.add(it) },
      postSeekSettleMs = 0L,
      onBoostSourceChanged = { sources.add(it) },
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        mode = SkipSilenceMode.FAST_FORWARD,
      ),
    )

    // No subtitle selected -> falls back to local Audio PRESCAN
    assertEquals(SkipSilenceEngine.PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.NO_TRACK, manager.subtitleFallbackReason.value)
    assertEquals(listOf(SkipSilenceBoostSource.AUDIO_FF), sources)
    assertEquals(listOf(true), audioScans)

    // Bitmap track -> stays on Audio fallback
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.BITMAP_TRACK, sid = "1")
    assertEquals(SkipSilenceEngine.PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.BITMAP_TRACK, manager.subtitleFallbackReason.value)

    // Forced track -> stays on Audio fallback
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.FORCED_TRACK, sid = "2")
    assertEquals(SkipSilenceEngine.PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.FORCED_TRACK, manager.subtitleFallbackReason.value)

    // Usable track -> switches to SUBTITLE_PRESCAN and stops audio pre-scan
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE, sid = "3")
    assertEquals(SkipSilenceEngine.SUBTITLE_PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.NONE, manager.subtitleFallbackReason.value)
    assertEquals(listOf(true, false), audioScans)
    assertEquals(listOf(true), subScans)
    assertEquals(SkipSilenceBoostSource.SUBTITLE_FF, sources.last())

    // Subtitle pre-scan failure -> falls back to Audio PRESCAN again
    manager.onSubtitlePreScanFailed()
    assertEquals(SkipSilenceEngine.PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.SCAN_UNAVAILABLE, manager.subtitleFallbackReason.value)
    assertEquals(SkipSilenceBoostSource.AUDIO_FF, sources.last())
  }

  @Test
  fun `toggling ignoreSdh off recovers from NO_SPOKEN_CUES fallback without rescanning`() = runTest {
    val subScans = mutableListOf<Boolean>()
    val manager = legacyManager(
      scope = this,
      audioFilterManager = noopFilterManager(mutableListOf()),
      onSilenceBoostChanged = {},
      onSubtitlePreScanRequested = { subScans.add(it) },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = true, hasVideoTrack = true)
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE, sid = "1")
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        ignoreSdh = true,
      ),
    )
    assertEquals(SkipSilenceEngine.SUBTITLE_PRESCAN, manager.activeEngine.value)

    // Only SDH cues -> falls back to LIVE_ASTATS on network stream
    manager.onSubtitleCueDataReady(
      SubtitleCueData(
        cues = listOf(SubtitleCue(1.0, 3.0, "[music playing]", isAssFormat = false)),
        isNativeAss = false,
        reachedEof = true,
      ),
    )
    assertEquals(SkipSilenceEngine.LIVE_ASTATS, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.NO_SPOKEN_CUES, manager.subtitleFallbackReason.value)
    assertFalse(manager.isTrimAvailable.value)

    // Turn ignoreSdh off -> recovers immediately to SUBTITLE_PRESCAN without restarting scan
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        ignoreSdh = false,
      ),
    )
    assertEquals(SkipSilenceEngine.SUBTITLE_PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.NONE, manager.subtitleFallbackReason.value)
    assertTrue(manager.isTrimAvailable.value)
    assertEquals(listOf(true), subScans)
  }

  @Test
  fun `sparse unlabeled subtitle track falls back to audio with LIKELY_FORCED reason and credits audio stats`() = runTest {
    val audioScans = mutableListOf<Boolean>()
    val sources = mutableListOf<SkipSilenceBoostSource>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = noopFilterManager(mutableListOf()),
      onSilenceBoostChanged = {},
      onPreScanRequested = { audioScans.add(it) },
      onSubtitlePreScanRequested = {},
      postSeekSettleMs = 0L,
      onBoostSourceChanged = { sources.add(it) },
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    // Fallback reason is reported under Detection method even while Skip silence is OFF
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = false,
        source = SkipSilenceSource.SUBTITLE_GAPS,
      ),
    )
    assertEquals(SkipSilenceFallbackReason.NO_TRACK, manager.subtitleFallbackReason.value)

    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE, sid = "1")
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
      ),
    )
    assertEquals(SkipSilenceEngine.SUBTITLE_PRESCAN, manager.activeEngine.value)

    // 10-minute movie with only 3 short lines (0.3 lines/min, 1% coverage)
    manager.onDurationChanged(600.0)
    manager.onSubtitleCueDataReady(
      SubtitleCueData(
        cues = listOf(
          SubtitleCue(60.0, 62.0, "Hola", isAssFormat = false),
          SubtitleCue(240.0, 242.0, "Gracias", isAssFormat = false),
          SubtitleCue(420.0, 422.0, "Adios", isAssFormat = false),
        ),
        isNativeAss = false,
        reachedEof = true,
      ),
    )

    assertEquals(SkipSilenceEngine.PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.LIKELY_FORCED, manager.subtitleFallbackReason.value)
    assertEquals(SkipSilenceBoostSource.AUDIO_FF, sources.last())
    assertEquals(listOf(true), audioScans)
  }

  @Test
  fun `toggling ignoreSdh off recovers ASS styled signs without rescanning`() = runTest {
    val subScans = mutableListOf<Boolean>()
    val manager = legacyManager(
      scope = this,
      audioFilterManager = noopFilterManager(mutableListOf()),
      onSilenceBoostChanged = {},
      onSubtitlePreScanRequested = { subScans.add(it) },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = true, hasVideoTrack = true)
    manager.onSubtitleTrackStatusChanged(SubtitleTrackStatus.USABLE, sid = "1")
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        ignoreSdh = true,
      ),
    )

    // Only a positioned ASS sign -> falls back to LIVE_ASTATS when ignoreSdh = true
    manager.onSubtitleCueDataReady(
      SubtitleCueData(
        cues = listOf(SubtitleCue(1.0, 4.0, "1,0,Sign,,0,0,0,,{\\pos(100,200)}STATION", isAssFormat = true)),
        isNativeAss = true,
        reachedEof = true,
      ),
    )
    assertEquals(SkipSilenceEngine.LIVE_ASTATS, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.NO_SPOKEN_CUES, manager.subtitleFallbackReason.value)

    // Turning ignoreSdh off recovers immediately to SUBTITLE_PRESCAN without rescanning
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        source = SkipSilenceSource.SUBTITLE_GAPS,
        ignoreSdh = false,
      ),
    )
    assertEquals(SkipSilenceEngine.SUBTITLE_PRESCAN, manager.activeEngine.value)
    assertEquals(SkipSilenceFallbackReason.NONE, manager.subtitleFallbackReason.value)
    assertEquals(listOf(true), subScans)
  }
}
