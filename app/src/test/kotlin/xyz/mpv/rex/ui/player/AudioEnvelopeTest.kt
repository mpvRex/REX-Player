package xyz.mpv.rex.ui.player

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import `is`.xyz.mpv.skipsilence.AudioEnvelope
import `is`.xyz.mpv.skipsilence.AudioEnvelopeScanner
import `is`.xyz.mpv.skipsilence.ScanTarget
import `is`.xyz.mpv.skipsilence.SkippableWindow
import `is`.xyz.mpv.skipsilence.computeSkippableWindow
import `is`.xyz.mpv.skipsilence.findActiveWindow

@OptIn(ExperimentalCoroutinesApi::class)
class AudioEnvelopeTest {

  @Test
  fun `computeSkippableWindow applies exact edge buffers and measures minDurationMs between them`() {
    // Raw 1.0..4.0 (3.0 s) with default 300 ms buffer -> 1.3..3.7 (2.4 s >= 1.5 s)
    val defaultWin = computeSkippableWindow(rawStartSec = 1.0, rawEndSec = 4.0, minDurationMs = 1500)
    assertNotNull(defaultWin)
    assertEquals(1.3, defaultWin!!.skipStartSec, 0.0001)
    assertEquals(3.7, defaultWin.skipEndSec, 0.0001)
    assertEquals(2400L, defaultWin.skippableMs)

    // Raw 1.0..3.0 (2.0 s) with 300 ms buffer -> 1.4 s middle (< 1.5 s) -> rejected!
    assertNull(computeSkippableWindow(rawStartSec = 1.0, rawEndSec = 3.0, minDurationMs = 1500, paddingSec = 0.3))

    // Raw 1.0..3.1 (2.1 s) with 300 ms buffer -> 1.5 s middle (>= 1.5 s) -> accepted!
    val exactWin = computeSkippableWindow(rawStartSec = 1.0, rawEndSec = 3.1, minDurationMs = 1500, paddingSec = 0.3)
    assertNotNull(exactWin)
    assertEquals(1.3, exactWin!!.skipStartSec, 0.0001)
    assertEquals(2.8, exactWin.skipEndSec, 0.0001)
  }

  @Test
  fun `computeSkippableWindow never shrinks edge buffers and supports zero buffer`() {
    // Even with minDurationMs = 500 ms and 1000 ms buffer, a 1500 ms gap has 0 ms between edges -> rejected
    assertNull(computeSkippableWindow(rawStartSec = 10.0, rawEndSec = 11.5, minDurationMs = 500, paddingSec = 1.0))

    // 2500 ms gap with 1000 ms buffer -> exact 1000 ms start & end buffer, 500 ms middle -> accepted
    val padded = computeSkippableWindow(rawStartSec = 10.0, rawEndSec = 12.5, minDurationMs = 500, paddingSec = 1.0)
    assertNotNull(padded)
    assertEquals(11.0, padded!!.skipStartSec, 0.0001)
    assertEquals(11.5, padded.skipEndSec, 0.0001)
    assertEquals(500L, padded.skippableMs)

    // Zero buffer skips from exact start to exact end
    val zero = computeSkippableWindow(rawStartSec = 2.0, rawEndSec = 3.5, minDurationMs = 1500, paddingSec = 0.0)
    assertNotNull(zero)
    assertEquals(2.0, zero!!.skipStartSec, 0.0001)
    assertEquals(3.5, zero.skipEndSec, 0.0001)
  }

  @Test
  fun `extractSkippableWindows withholds open silence at unscanned frontier until closed or EOF`() {
    val envelope = AudioEnvelope(binDurationMs = 50)
    // Chunk 1: 0.0..4.0 s -> speech [0.0..1.0) (-10 dB), silence [1.0..4.0) (-60 dB), NOT EOF
    val chunk1 = ByteArray(80) { i -> if (i < 20) (-10).toByte() else (-60).toByte() }
    envelope.mergeChunk(startBin = 0, chunkBins = chunk1, isEof = false)

    // Open-ended silence at chunk boundary must be withheld!
    assertTrue(envelope.extractSkippableWindows(thresholdDb = -30, minDurationMs = 1500).isEmpty())

    // Chunk 2: 4.0..5.0 s -> silence [4.0..4.5) (-60 dB), speech [4.5..5.0) (-12 dB)
    val chunk2 = ByteArray(20) { i -> if (i < 10) (-60).toByte() else (-12).toByte() }
    envelope.mergeChunk(startBin = 80, chunkBins = chunk2, isEof = false)

    val windows = envelope.extractSkippableWindows(
      thresholdDb = -30,
      minDurationMs = 1500,
      edgeBufferMs = 500,
      hysteresisDb = 0,
      speechHangoverMs = 0,
    )
    assertEquals(1, windows.size)
    assertEquals(1.0, windows[0].rawStartSec, 0.001)
    assertEquals(4.5, windows[0].rawEndSec, 0.001)
    assertEquals(1.5, windows[0].skipStartSec, 0.001)
    assertEquals(4.0, windows[0].skipEndSec, 0.001)
  }

  @Test
  fun `extractSkippableWindows emits trailing silence once EOF is confirmed`() {
    val envelope = AudioEnvelope(binDurationMs = 50)
    // 0.0..0.5 speech, 0.5..3.0 silence, EOF confirmed at 3.0 s
    val bins = ByteArray(60) { i -> if (i < 10) (-10).toByte() else (-80).toByte() }
    envelope.mergeChunk(startBin = 0, chunkBins = bins, isEof = true)

    val windows = envelope.extractSkippableWindows(
      thresholdDb = -30,
      minDurationMs = 1500,
      edgeBufferMs = 500,
      hysteresisDb = 0,
      speechHangoverMs = 0,
    )
    assertEquals(1, windows.size)
    assertEquals(1.0, windows[0].skipStartSec, 0.001)
    assertEquals(2.5, windows[0].skipEndSec, 0.001)
    assertNull(envelope.firstUnscannedBin(0, 200))
  }

  @Test
  fun `extractSkippableWindows applies Schmitt hysteresis and speech hangover to protect trailing syllables`() {
    val envelope = AudioEnvelope(binDurationMs = 20)
    // 0.0..0.5s speech (-10 dB), 0.5..0.6s quiet tail (-31 dB, above enter=-33 dB),
    // 0.6..3.6s deep silence (-60 dB), 3.6..4.0s speech (-10 dB)
    val bins = ByteArray(200) { i ->
      when {
        i < 25 -> (-10).toByte()
        i < 30 -> (-31).toByte()
        i < 180 -> (-60).toByte()
        else -> (-10).toByte()
      }
    }
    envelope.mergeChunk(startBin = 0, chunkBins = bins, isEof = true)

    val windows = envelope.extractSkippableWindows(
      thresholdDb = -30,
      minDurationMs = 1500,
      edgeBufferMs = 300,
      hysteresisDb = 3,
      speechHangoverMs = 100,
    )
    assertEquals(1, windows.size)
    // Silence starts after -31 dB tail (0.6s) + 100ms hangover (5 bins) = 0.7s
    assertEquals(0.7, windows[0].rawStartSec, 0.001)
    assertEquals(3.6, windows[0].rawEndSec, 0.001)
    assertEquals(1.0, windows[0].skipStartSec, 0.001)
    assertEquals(3.3, windows[0].skipEndSec, 0.001)
  }

  @Test
  fun `non-contiguous chunk merging preserves unscanned sentinel gap and unscannedRunLength stops at scanned bins`() {
    val envelope = AudioEnvelope(binDurationMs = 50)
    val speech = ByteArray(20) { (-10).toByte() }
    envelope.mergeChunk(startBin = 0, chunkBins = speech, isEof = false)
    envelope.mergeChunk(startBin = 100, chunkBins = speech, isEof = false)

    assertTrue(envelope.isScannedAt(19))
    assertFalse(envelope.isScannedAt(20))
    assertEquals(AudioEnvelope.UNSCANNED_BIN, envelope.getBinDb(50))
    assertTrue(envelope.isScannedAt(100))

    assertEquals(20, envelope.firstUnscannedBin(0, 120))
    assertEquals(80, envelope.unscannedRunLength(20, 200))
    assertEquals(50, envelope.unscannedRunLength(20, 50))
  }

  @Test
  fun `findActiveWindow uses binary search and respects endToleranceSec`() {
    val windows = listOf(
      SkippableWindow(rawStartSec = 1.0, rawEndSec = 4.0, skipStartSec = 1.5, skipEndSec = 3.5),
      SkippableWindow(rawStartSec = 10.0, rawEndSec = 15.0, skipStartSec = 10.5, skipEndSec = 14.5),
    )

    assertNull(windows.findActiveWindow(1.49))
    assertEquals(windows[0], windows.findActiveWindow(1.50))
    assertEquals(windows[0], windows.findActiveWindow(3.44))
    assertNull(windows.findActiveWindow(3.46)) // inside 50 ms end tolerance
    assertNull(windows.findActiveWindow(5.0))
    assertEquals(windows[1], windows.findActiveWindow(12.0))
    assertNull(windows.findActiveWindow(14.46))
  }

  @Test
  fun `AudioEnvelopeScanner scans progressive chunks until EOF and invokes callbacks`() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val fakeUri = mockk<Uri>()
    every { fakeUri.scheme } returns "file"
    every { fakeUri.path } returns "/storage/emulated/0/lecture.mkv"

    val scannedStarts = mutableListOf<Double>()
    val updates = mutableListOf<AudioEnvelope>()
    val failures = mutableListOf<String>()

    val scanner = AudioEnvelopeScanner(
      scope = this,
      openContentFd = { null },
      nativeScanner = { _, _, startSec, _, _, _ ->
        scannedStarts.add(startSec)
        if (startSec < 2.0) {
          // 2.0 s of silence (40 bins @ 50 ms), not EOF
          ByteArray(41) { idx -> if (idx == 0) 0 else (-60).toByte() }
        } else {
          // 1.0 s of speech (20 bins @ 50 ms), EOF
          ByteArray(21) { idx ->
            if (idx == 0) AudioEnvelopeScanner.FLAG_EOF.toByte() else (-10).toByte()
          }
        }
      },
      cancelNativeScan = {},
      ioDispatcher = dispatcher,
      binDurationMs = 50,
      chunkDurationSec = 2.0,
      lookaheadDurationSec = 10.0,
    )

    scanner.start(
      target = ScanTarget(uri = fakeUri, audioStreamIndex = 1),
      initialPlayheadSec = 0.0,
      onEnvelopeUpdated = { updates.add(it) },
      onScanFailed = { failures.add(it) },
    )
    advanceUntilIdle()

    assertTrue(failures.isEmpty())
    assertEquals(listOf(0.0, 2.0), scannedStarts)
    assertEquals(2, updates.size)
    val windows = updates.last().extractSkippableWindows(thresholdDb = -30, minDurationMs = 1000, edgeBufferMs = 500)
    assertEquals(1, windows.size)
    assertEquals(0.5, windows[0].skipStartSec, 0.001)
    assertEquals(1.5, windows[0].skipEndSec, 0.001)

    scanner.stop()
  }

  @Test
  fun `AudioEnvelopeScanner reports failure when native scanner returns null on first chunk`() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val fakeUri = mockk<Uri>()
    every { fakeUri.scheme } returns "file"
    every { fakeUri.path } returns "/storage/emulated/0/broken.mkv"

    val failures = mutableListOf<String>()
    val scanner = AudioEnvelopeScanner(
      scope = this,
      openContentFd = { null },
      nativeScanner = { _, _, _, _, _, _ -> null },
      cancelNativeScan = {},
      ioDispatcher = dispatcher,
    )

    scanner.start(
      target = ScanTarget(uri = fakeUri),
      initialPlayheadSec = 0.0,
      onEnvelopeUpdated = {},
      onScanFailed = { failures.add(it) },
    )
    advanceUntilIdle()

    assertEquals(1, failures.size)
    scanner.stop()
  }
}
