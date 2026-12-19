package xyz.mpv.rex.ui.player.managers

import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToLong

enum class SkipSilenceMode {
  FAST_FORWARD,
  TRIM,
}

data class SilenceInterval(
  val startSec: Double,
  val endSec: Double,
) {
  val durationSec: Double
    get() = (endSec - startSec).coerceAtLeast(0.0)

  val durationMs: Long
    get() = (durationSec * 1000.0).roundToLong()
}

/**
 * A confirmed silence interval adjusted with head & tail safety margins so speech endings
 * and onsets are never clipped.
 */
data class SkippableWindow(
  val rawStartSec: Double,
  val rawEndSec: Double,
  val skipStartSec: Double,
  val skipEndSec: Double,
) {
  val skippableSec: Double
    get() = (skipEndSec - skipStartSec).coerceAtLeast(0.0)

  val skippableMs: Long
    get() = (skippableSec * 1000.0).roundToLong()

  fun remainingSkippableMs(atTimeSec: Double): Long =
    ((skipEndSec - atTimeSec).coerceAtLeast(0.0) * 1000.0).roundToLong()
}

const val DEFAULT_SILENCE_PADDING_SEC = 0.5
const val MIN_SKIPPABLE_CORE_SEC = 0.15

/**
 * Computes a padded [SkippableWindow] for a detected raw silence `[rawStartSec, rawEndSec]`.
 *
 * Rules:
 *  1. Silences shorter than [minDurationMs] are ignored.
 *  2. For silences `>= 1150 ms` (`500 ms` head + `500 ms` tail + `150 ms` core), exact 500 ms
 *     head and tail padding is applied.
 *  3. If the user configures [minDurationMs] below `1150 ms`, padding scales proportionally
 *     (`min(500 ms, duration / 3)`) so shorter selected pauses still retain a meaningful core.
 *  4. Any window with a skippable core below [minCoreSec] (`150 ms`) is discarded.
 */
fun computeSkippableWindow(
  rawStartSec: Double,
  rawEndSec: Double,
  minDurationMs: Int,
  paddingSec: Double = DEFAULT_SILENCE_PADDING_SEC,
  minCoreSec: Double = MIN_SKIPPABLE_CORE_SEC,
): SkippableWindow? {
  val durationSec = rawEndSec - rawStartSec
  if (durationSec <= 0.0) return null

  val minDurationSec = minDurationMs / 1000.0
  if (durationSec + 1e-6 < minDurationSec) return null

  val effectivePadding = if (durationSec + 1e-6 >= paddingSec * 2.0 + minCoreSec) {
    paddingSec
  } else {
    min(paddingSec, durationSec / 3.0)
  }

  val skipStart = rawStartSec + effectivePadding
  val skipEnd = rawEndSec - effectivePadding
  if (skipEnd - skipStart + 1e-6 < minCoreSec) return null

  return SkippableWindow(
    rawStartSec = rawStartSec,
    rawEndSec = rawEndSec,
    skipStartSec = skipStart,
    skipEndSec = skipEnd,
  )
}

/**
 * Binary search for the active [SkippableWindow] at [timeSec] on a strictly sorted,
 * non-overlapping list of windows.
 *
 * A small [endToleranceSec] (default 50 ms) stops Fast Forward slightly before `skipEndSec`
 * to absorb audio latency and prevents Trim from re-triggering if an exact seek lands a
 * frame early.
 */
fun List<SkippableWindow>.findActiveWindow(
  timeSec: Double,
  endToleranceSec: Double = 0.05,
): SkippableWindow? {
  if (isEmpty()) return null
  var lo = 0
  var hi = size - 1
  while (lo <= hi) {
    val mid = (lo + hi) ushr 1
    val w = this[mid]
    val effectiveEnd = w.skipEndSec - endToleranceSec
    when {
      timeSec < w.skipStartSec - 1e-6 -> hi = mid - 1
      timeSec >= effectiveEnd -> lo = mid + 1
      else -> return w
    }
  }
  return null
}

/**
 * Thread-safe, progressively populated peak-dB timeline for an audio track.
 *
 * Bins are stored in a single growable [ByteArray] where valid dB levels occupy `-127..0`
 * and [UNSCANNED_BIN] (`127`) marks unscanned regions.
 */
class AudioEnvelope(
  val binDurationMs: Int = DEFAULT_BIN_DURATION_MS,
) {
  init {
    require(binDurationMs > 0) { "binDurationMs must be positive" }
  }

  private val lock = Any()
  private var bins = ByteArray(0)
  private var eofBin: Int? = null
  private var hasScannedAny = false

  val binDurationSec: Double = binDurationMs / 1000.0

  fun timeToBin(timeSec: Double): Int {
    if (timeSec <= 0.0) return 0
    return floor(timeSec / binDurationSec).toInt().coerceAtLeast(0)
  }

  fun binToTime(binIndex: Int): Double = binIndex.coerceAtLeast(0) * binDurationSec

  fun mergeChunk(
    startBin: Int,
    chunkBins: ByteArray,
    offset: Int = 0,
    length: Int = chunkBins.size - offset,
    isEof: Boolean = false,
  ) {
    if (startBin < 0 || offset < 0 || length < 0 || offset + length > chunkBins.size) return
    synchronized(lock) {
      val endBin = startBin + length
      if (endBin > bins.size) {
        val newSize = maxOf(endBin, bins.size * 2)
        val expanded = ByteArray(newSize) { UNSCANNED_BIN }
        if (bins.isNotEmpty()) {
          System.arraycopy(bins, 0, expanded, 0, bins.size)
        }
        bins = expanded
      }
      if (length > 0) {
        System.arraycopy(chunkBins, offset, bins, startBin, length)
        hasScannedAny = true
      }
      if (isEof) {
        eofBin = endBin
      }
    }
  }

  fun hasAnyScannedData(): Boolean = synchronized(lock) { hasScannedAny }

  fun getEofBin(): Int? = synchronized(lock) { eofBin }

  fun getBinDb(binIndex: Int): Byte = synchronized(lock) {
    if (binIndex < 0) return@synchronized UNSCANNED_BIN
    val eof = eofBin
    if (eof != null && binIndex >= eof) return@synchronized UNSCANNED_BIN
    if (binIndex >= bins.size) return@synchronized UNSCANNED_BIN
    bins[binIndex]
  }

  fun isScannedAt(binIndex: Int): Boolean = synchronized(lock) {
    if (binIndex < 0) return@synchronized false
    val eof = eofBin
    if (eof != null && binIndex >= eof) return@synchronized true
    binIndex < bins.size && bins[binIndex] != UNSCANNED_BIN
  }

  /**
   * Returns the first bin index in `[fromBin, toBinExclusive)` that has not yet been scanned,
   * or `null` if the entire range is scanned (or bounded by confirmed EOF).
   */
  fun firstUnscannedBin(fromBin: Int, toBinExclusive: Int): Int? = synchronized(lock) {
    val start = fromBin.coerceAtLeast(0)
    val limit = eofBin?.let { min(toBinExclusive, it) } ?: toBinExclusive
    if (start >= limit) return@synchronized null
    for (i in start until limit) {
      if (i >= bins.size || bins[i] == UNSCANNED_BIN) {
        return@synchronized i
      }
    }
    null
  }

  /**
   * Computes the contiguous unscanned run length starting at [startBin], capped at [maxBins]
   * and confirmed EOF. Avoids re-decoding chunks that are already present in the envelope.
   */
  fun unscannedRunLength(startBin: Int, maxBins: Int): Int = synchronized(lock) {
    if (startBin < 0 || maxBins <= 0) return@synchronized 0
    val limit = eofBin?.let { min(startBin + maxBins, it) } ?: (startBin + maxBins)
    if (startBin >= limit) return@synchronized 0
    var count = 0
    for (i in startBin until limit) {
      if (i < bins.size && bins[i] != UNSCANNED_BIN) {
        break
      }
      count++
    }
    count
  }

  /**
   * Extracts all confirmed, padded [SkippableWindow]s for the given [thresholdDb] and [minDurationMs].
   *
   * **Frontier safety:** Any silent run that terminates at an [UNSCANNED_BIN] (before confirmed
   * [eofBin]) is withheld until subsequent chunks close it, preventing Trim from seeking
   * prematurely to a chunk boundary.
   */
  fun extractSkippableWindows(
    thresholdDb: Int,
    minDurationMs: Int,
  ): List<SkippableWindow> = synchronized(lock) {
    val limit = eofBin?.let { min(bins.size, it) } ?: bins.size
    if (limit <= 0) return@synchronized emptyList()

    val windows = ArrayList<SkippableWindow>()
    var runStart = -1

    for (i in 0 until limit) {
      val b = bins[i]
      if (b == UNSCANNED_BIN) {
        // Hit an unscanned frontier — withhold any open silent run.
        runStart = -1
        continue
      }
      if (b.toInt() <= thresholdDb) {
        if (runStart < 0) {
          runStart = i
        }
      } else {
        if (runStart >= 0) {
          // Run closed by a confirmed non-silent bin.
          computeSkippableWindow(
            rawStartSec = binToTime(runStart),
            rawEndSec = binToTime(i),
            minDurationMs = minDurationMs,
          )?.let { windows.add(it) }
          runStart = -1
        }
      }
    }

    // Only emit a trailing silent run if we have reached confirmed EOF.
    val confirmedEof = eofBin
    if (runStart >= 0 && confirmedEof != null && limit >= confirmedEof) {
      computeSkippableWindow(
        rawStartSec = binToTime(runStart),
        rawEndSec = binToTime(confirmedEof),
        minDurationMs = minDurationMs,
      )?.let { windows.add(it) }
    }

    windows
  }

  companion object {
    const val DEFAULT_BIN_DURATION_MS = 50
    const val UNSCANNED_BIN: Byte = 127
    const val MIN_DB_BIN: Byte = -127
  }
}
