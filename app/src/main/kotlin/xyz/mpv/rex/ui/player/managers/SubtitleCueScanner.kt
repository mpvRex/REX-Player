package xyz.mpv.rex.ui.player.managers

import android.net.Uri
import android.os.ParcelFileDescriptor
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class SubtitleCue(
  val startSec: Double,
  val endSec: Double,
  val text: String,
  val isAssFormat: Boolean,
)

data class SubtitleScanTarget(
  val uri: Uri,
  val subtitleStreamIndex: Int = -1,
)

data class SubtitleCueData(
  val cues: List<SubtitleCue>,
  val isNativeAss: Boolean,
  val reachedEof: Boolean,
) {
  fun hasAnySpokenCue(ignoreSdh: Boolean): Boolean =
    cues.any { SubtitleGapFilter.isSpokenCue(it, isNativeAss = isNativeAss, ignoreSdh = ignoreSdh) }

  /**
   * Density heuristic (Option A) for catching unlabeled forced subtitle tracks (for example,
   * tracks that only contain occasional foreign-language lines without a `forced` flag or title).
   *
   * Returns `true` only when:
   *  - [totalDurationSec] is known and at least [SPARSE_MIN_DURATION_SEC] (5 minutes), AND
   *  - spoken cue density is below [SPARSE_MAX_LINES_PER_MIN] (`1.0` line/minute), AND
   *  - merged spoken screen-time coverage is below [SPARSE_MAX_COVERAGE_RATIO] (`5%`).
   */
  fun isLikelyForcedTrack(
    ignoreSdh: Boolean,
    totalDurationSec: Double?,
    subDelaySec: Double = 0.0,
    subSpeed: Double = 1.0,
  ): Boolean {
    val duration = totalDurationSec?.takeIf { it.isFinite() && it >= SubtitleCueScanner.SPARSE_MIN_DURATION_SEC }
      ?: return false
    val safeSpeed = if (subSpeed.isFinite() && subSpeed > 0.0) subSpeed else 1.0
    val safeDelay = if (subDelaySec.isFinite()) subDelaySec else 0.0

    val intervals = ArrayList<Pair<Double, Double>>()
    var spokenCueCount = 0
    for (cue in cues) {
      if (!SubtitleGapFilter.isSpokenCue(cue, isNativeAss = isNativeAss, ignoreSdh = ignoreSdh)) {
        continue
      }
      var vStart = cue.startSec * safeSpeed + safeDelay
      var vEnd = cue.endSec * safeSpeed + safeDelay
      if (vEnd <= 0.0 || vStart >= duration || vEnd <= vStart) continue
      if (vStart < 0.0) vStart = 0.0
      if (vEnd > duration) vEnd = duration
      if (vEnd > vStart) {
        spokenCueCount++
        intervals.add(vStart to vEnd)
      }
    }

    if (spokenCueCount == 0) return false

    intervals.sortWith(compareBy({ it.first }, { it.second }))
    var coveredSec = 0.0
    var curStart = intervals[0].first
    var curEnd = intervals[0].second
    for (i in 1 until intervals.size) {
      val (s, e) = intervals[i]
      if (s <= curEnd + 1e-6) {
        if (e > curEnd) curEnd = e
      } else {
        coveredSec += (curEnd - curStart)
        curStart = s
        curEnd = e
      }
    }
    coveredSec += (curEnd - curStart)

    val linesPerMin = spokenCueCount / (duration / 60.0)
    val coverageRatio = coveredSec / duration
    return linesPerMin < SubtitleCueScanner.SPARSE_MAX_LINES_PER_MIN &&
      coverageRatio < SubtitleCueScanner.SPARSE_MAX_COVERAGE_RATIO
  }

  /**
   * Builds sorted, non-overlapping padded [SkippableWindow]s directly in **video playback time**
   * (applying `subDelaySec` and `subSpeed` the same way mpv does: `videoPts = subPts * subSpeed + subDelay`).
   *
   * Individual cues are filtered BEFORE merging so an ignored SDH or ASS typesetting cue never
   * merges into (or splits) real spoken dialogue.
   */
  fun extractSkippableWindows(
    minDurationMs: Int,
    edgeBufferMs: Int,
    ignoreSdh: Boolean,
    subDelaySec: Double = 0.0,
    subSpeed: Double = 1.0,
    totalDurationSec: Double? = null,
  ): List<SkippableWindow> {
    val safeSpeed = if (subSpeed.isFinite() && subSpeed > 0.0) subSpeed else 1.0
    val safeDelay = if (subDelaySec.isFinite()) subDelaySec else 0.0
    val limitDuration = totalDurationSec?.takeIf { it.isFinite() && it > 0.0 }

    val speechIntervals = ArrayList<Pair<Double, Double>>()
    for (cue in cues) {
      if (!SubtitleGapFilter.isSpokenCue(cue, isNativeAss = isNativeAss, ignoreSdh = ignoreSdh)) {
        continue
      }
      var vStart = cue.startSec * safeSpeed + safeDelay
      var vEnd = cue.endSec * safeSpeed + safeDelay
      if (vEnd <= 0.0 || vEnd <= vStart) continue
      if (limitDuration != null) {
        if (vStart >= limitDuration) continue
        if (vEnd > limitDuration) vEnd = limitDuration
      }
      if (vStart < 0.0) vStart = 0.0
      if (vEnd > vStart) {
        speechIntervals.add(vStart to vEnd)
      }
    }

    if (speechIntervals.isEmpty()) return emptyList()

    speechIntervals.sortWith(compareBy({ it.first }, { it.second }))

    val merged = ArrayList<Pair<Double, Double>>(speechIntervals.size)
    var curStart = speechIntervals[0].first
    var curEnd = speechIntervals[0].second
    for (i in 1 until speechIntervals.size) {
      val (s, e) = speechIntervals[i]
      if (s <= curEnd + 1e-6) {
        if (e > curEnd) curEnd = e
      } else {
        merged.add(curStart to curEnd)
        curStart = s
        curEnd = e
      }
    }
    merged.add(curStart to curEnd)

    val paddingSec = edgeBufferMs.coerceAtLeast(0) / 1000.0
    val windows = ArrayList<SkippableWindow>()

    // Leading gap before first spoken cue
    if (merged[0].first > 0.0) {
      computeSkippableWindow(
        rawStartSec = 0.0,
        rawEndSec = merged[0].first,
        minDurationMs = minDurationMs,
        paddingSec = paddingSec,
      )?.let(windows::add)
    }

    // Gaps between consecutive merged spoken blocks
    for (i in 0 until merged.size - 1) {
      val gapStart = merged[i].second
      val gapEnd = merged[i + 1].first
      if (gapEnd > gapStart) {
        computeSkippableWindow(
          rawStartSec = gapStart,
          rawEndSec = gapEnd,
          minDurationMs = minDurationMs,
          paddingSec = paddingSec,
        )?.let(windows::add)
      }
    }

    // Trailing gap after last spoken cue (only when media duration is known)
    if (limitDuration != null && limitDuration > merged.last().second) {
      computeSkippableWindow(
        rawStartSec = merged.last().second,
        rawEndSec = limitDuration,
        minDurationMs = minDurationMs,
        paddingSec = paddingSec,
      )?.let(windows::add)
    }

    return windows
  }
}

fun interface NativeSubtitleScanner {
  fun scanCues(
    path: String,
    subtitleStreamIndex: Int,
    scanId: Long,
  ): ByteArray?
}

/**
 * Decodes the binary wire payload returned by `MPVLib.scanSubtitleCues`.
 *
 * Wire format: `[flags:1][isNativeAss:1]` followed by repeated records:
 *   `[startMs:8 BE][endMs:8 BE][rectType:1][textLen:4 BE][utf8Bytes:textLen]`
 */
fun decodeSubtitleCueData(raw: ByteArray): SubtitleCueData? {
  if (raw.size < 2) return null
  val flags = raw[0].toInt() and 0xFF
  val isNativeAss = (raw[1].toInt() and 0xFF) != 0
  val reachedEof = (flags and SubtitleCueScanner.FLAG_EOF) != 0

  val cues = ArrayList<SubtitleCue>()
  var pos = 2
  while (pos + 21 <= raw.size) {
    val startMs = readBe64(raw, pos)
    val endMs = readBe64(raw, pos + 8)
    val rectType = raw[pos + 16].toInt() and 0xFF
    val textLen = readBe32(raw, pos + 17)
    pos += 21
    if (textLen < 0 || pos + textLen > raw.size) break
    val text = String(raw, pos, textLen, Charsets.UTF_8)
    pos += textLen
    if (endMs > startMs && text.isNotEmpty()) {
      cues.add(
        SubtitleCue(
          startSec = startMs / 1000.0,
          endSec = endMs / 1000.0,
          text = text,
          isAssFormat = rectType == SubtitleCueScanner.RECT_ASS,
        ),
      )
    }
  }

  return SubtitleCueData(
    cues = cues,
    isNativeAss = isNativeAss,
    reachedEof = reachedEof,
  )
}

private fun readBe64(buf: ByteArray, offset: Int): Long {
  var result = 0L
  for (i in 0 until 8) {
    result = (result shl 8) or (buf[offset + i].toLong() and 0xFFL)
  }
  return result
}

private fun readBe32(buf: ByteArray, offset: Int): Int {
  var result = 0
  for (i in 0 until 4) {
    result = (result shl 8) or (buf[offset + i].toInt() and 0xFF)
  }
  return result
}

/**
 * Background pre-scanner that extracts all text cues from a local media container's embedded
 * subtitle track or from a local external subtitle file using `mpvRex-libmpv`'s native FFmpeg scanner.
 */
class SubtitleCueScanner(
  private val scope: CoroutineScope,
  private val openContentFd: (Uri) -> ParcelFileDescriptor?,
  private val nativeScanner: NativeSubtitleScanner = NativeSubtitleScanner { path, streamIdx, scanId ->
    MPVLib.scanSubtitleCues(
      path = path,
      subtitleStreamIndex = streamIdx,
      scanId = scanId,
    )
  },
  private val cancelNativeScan: (Long) -> Unit = { scanId ->
    runCatching { MPVLib.cancelSubtitleCueScan(scanId) }
  },
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val stateLock = Any()
  private val nextScanId = AtomicLong(1_000_000L)

  private var scanJob: Job? = null
  private var inFlightScanId: Long = 0L

  fun start(
    target: SubtitleScanTarget,
    onCueDataReady: (SubtitleCueData) -> Unit,
    onScanFailed: (String) -> Unit,
  ) {
    stop()

    val scanId = nextScanId.getAndIncrement()
    synchronized(stateLock) {
      inFlightScanId = scanId
    }

    val job = scope.launch(ioDispatcher) {
      val raw = try {
        scanTarget(target, scanId)
      } finally {
        synchronized(stateLock) {
          if (inFlightScanId == scanId) {
            inFlightScanId = 0L
          }
        }
      }

      if (raw == null || raw.size < 2) {
        onScanFailed("Native subtitle scanner returned null/empty for ${target.uri}")
        return@launch
      }

      val flags = raw[0].toInt() and 0xFF
      if ((flags and FLAG_CANCELLED) != 0) {
        return@launch
      }

      val decoded = decodeSubtitleCueData(raw)
      if (decoded == null) {
        onScanFailed("Failed to decode subtitle cue payload for ${target.uri}")
        return@launch
      }

      onCueDataReady(decoded)
    }

    synchronized(stateLock) {
      scanJob = job
    }
  }

  fun stop() {
    var jobToCancel: Job?
    var scanIdToCancel: Long
    synchronized(stateLock) {
      jobToCancel = scanJob
      scanJob = null
      scanIdToCancel = inFlightScanId
      inFlightScanId = 0L
    }
    if (scanIdToCancel != 0L) {
      cancelNativeScan(scanIdToCancel)
    }
    jobToCancel?.cancel()
  }

  private fun scanTarget(
    target: SubtitleScanTarget,
    scanId: Long,
  ): ByteArray? {
    val uri = target.uri
    val scheme = uri.scheme?.lowercase()
    return when (scheme) {
      "content" -> {
        val pfd = runCatching { openContentFd(uri) }.getOrNull() ?: return null
        pfd.use { descriptor ->
          runCatching {
            nativeScanner.scanCues(
              path = "fd://${descriptor.fd}",
              subtitleStreamIndex = target.subtitleStreamIndex,
              scanId = scanId,
            )
          }.getOrNull()
        }
      }
      "file" -> {
        val filePath = uri.path?.takeIf { it.isNotBlank() } ?: return null
        runCatching {
          nativeScanner.scanCues(
            path = filePath,
            subtitleStreamIndex = target.subtitleStreamIndex,
            scanId = scanId,
          )
        }.getOrNull()
      }
      null -> {
        val filePath = uri.path?.takeIf { it.isNotBlank() } ?: uri.toString()
        runCatching {
          nativeScanner.scanCues(
            path = filePath,
            subtitleStreamIndex = target.subtitleStreamIndex,
            scanId = scanId,
          )
        }.getOrNull()
      }
      else -> null
    }
  }

  companion object {
    const val FLAG_EOF = 0x01
    const val FLAG_CANCELLED = 0x02
    const val RECT_TEXT = 0
    const val RECT_ASS = 1

    const val SPARSE_MIN_DURATION_SEC = 300.0
    const val SPARSE_MAX_LINES_PER_MIN = 1.0
    const val SPARSE_MAX_COVERAGE_RATIO = 0.05
  }
}
