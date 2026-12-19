package xyz.mpv.rex.ui.player.managers

import android.net.Uri
import android.os.ParcelFileDescriptor
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.ceil

data class ScanTarget(
  val uri: Uri,
  val audioStreamIndex: Int = -1,
)

fun interface NativeEnvelopeScanner {
  fun scanChunk(
    path: String,
    audioStreamIndex: Int,
    startSec: Double,
    maxDurationSec: Double,
    binDurationMs: Int,
    scanId: Long,
  ): ByteArray?
}

/**
 * Returns `true` for URIs that FFmpeg can open locally (`file://`, plain paths, `content://`).
 * Network schemes (`http`, `https`, `smb`, `rtsp`, `dav`, etc.) return `false`.
 */
fun isLocallyScannableUri(uri: Uri?): Boolean {
  if (uri == null) return false
  val scheme = uri.scheme?.lowercase()
  return scheme == null || scheme == "file" || scheme == "content"
}

/**
 * Progressive background scanner that populates an [AudioEnvelope] in 120 s chunks up to
 * 6 minutes ahead of the current playhead using `mpvRex-libmpv`'s native FFmpeg scanner.
 */
class AudioEnvelopeScanner(
  private val scope: CoroutineScope,
  private val openContentFd: (Uri) -> ParcelFileDescriptor?,
  private val nativeScanner: NativeEnvelopeScanner = NativeEnvelopeScanner { path, streamIdx, startSec, maxDurSec, binMs, scanId ->
    MPVLib.scanAudioEnvelope(
      path = path,
      audioStreamIndex = streamIdx,
      startSec = startSec,
      maxDurationSec = maxDurSec,
      binDurationMs = binMs,
      scanId = scanId,
    )
  },
  private val cancelNativeScan: (Long) -> Unit = { scanId ->
    runCatching { MPVLib.cancelAudioEnvelopeScan(scanId) }
  },
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val binDurationMs: Int = AudioEnvelope.DEFAULT_BIN_DURATION_MS,
  private val chunkDurationSec: Double = CHUNK_DURATION_SEC,
  private val lookaheadDurationSec: Double = LOOKAHEAD_DURATION_SEC,
  private val behindPlayheadSec: Double = BEHIND_PLAYHEAD_SEC,
  private val seekRecenterThresholdSec: Double = SEEK_RECENTER_THRESHOLD_SEC,
) {
  private val stateLock = Any()
  private val nextScanId = AtomicLong(1L)

  private var scanJob: Job? = null
  private var wakeChannel: Channel<Unit>? = null
  private var activeEnvelope: AudioEnvelope? = null
  private var currentPlayheadSec: Double = 0.0
  private var inFlightScanId: Long = 0L
  private var inFlightStartSec: Double = -1.0

  fun start(
    target: ScanTarget,
    initialPlayheadSec: Double,
    onEnvelopeUpdated: (AudioEnvelope) -> Unit,
    onScanFailed: (String) -> Unit,
  ) {
    stop()

    val envelope = AudioEnvelope(binDurationMs)
    val channel = Channel<Unit>(Channel.CONFLATED)

    synchronized(stateLock) {
      activeEnvelope = envelope
      wakeChannel = channel
      currentPlayheadSec = initialPlayheadSec.coerceAtLeast(0.0)
      inFlightScanId = 0L
      inFlightStartSec = -1.0
    }

    val job = scope.launch(ioDispatcher) {
      val maxChunkBins = ceil(chunkDurationSec / envelope.binDurationSec).toInt().coerceAtLeast(1)

      while (isActive) {
        val playhead = synchronized(stateLock) { currentPlayheadSec }
        val windowStartSec = (playhead - behindPlayheadSec).coerceAtLeast(0.0)
        val windowEndSec = playhead + lookaheadDurationSec
        val windowStartBin = envelope.timeToBin(windowStartSec)
        val windowEndBin = envelope.timeToBin(windowEndSec).coerceAtLeast(windowStartBin + 1)

        val nextStartBin = envelope.firstUnscannedBin(windowStartBin, windowEndBin)
        if (nextStartBin == null) {
          // Lookahead window is completely populated (or EOF reached); sleep until playhead moves.
          val received = channel.receiveCatching()
          if (received.isClosed) break
          continue
        }

        val runBins = envelope.unscannedRunLength(nextStartBin, maxChunkBins).coerceAtLeast(1)
        val chunkStartSec = envelope.binToTime(nextStartBin)
        val chunkMaxDurSec = runBins * envelope.binDurationSec
        val scanId = nextScanId.getAndIncrement()

        synchronized(stateLock) {
          inFlightScanId = scanId
          inFlightStartSec = chunkStartSec
        }

        val rawResult = try {
          scanTargetChunk(
            target = target,
            startSec = chunkStartSec,
            maxDurationSec = chunkMaxDurSec,
            scanId = scanId,
          )
        } finally {
          synchronized(stateLock) {
            if (inFlightScanId == scanId) {
              inFlightScanId = 0L
              inFlightStartSec = -1.0
            }
          }
        }

        if (!isActive) break

        if (rawResult == null || rawResult.isEmpty()) {
          if (!envelope.hasAnyScannedData()) {
            onScanFailed("Native envelope scanner returned null/empty for ${target.uri}")
          }
          break
        }

        val flags = rawResult[0].toInt() and 0xFF
        if ((flags and FLAG_CANCELLED) != 0) {
          // Cancelled due to seek re-centering or stop; loop immediately to pick up new playhead.
          continue
        }

        val isEof = (flags and FLAG_EOF) != 0
        val binCount = rawResult.size - 1
        if (binCount == 0 && !isEof) {
          if (!envelope.hasAnyScannedData()) {
            onScanFailed("Native envelope scanner returned zero bins before EOF")
          }
          break
        }

        envelope.mergeChunk(
          startBin = nextStartBin,
          chunkBins = rawResult,
          offset = 1,
          length = binCount,
          isEof = isEof,
        )
        onEnvelopeUpdated(envelope)
      }
    }

    synchronized(stateLock) {
      scanJob = job
    }
  }

  fun updatePlayhead(playheadSec: Double) {
    val clamped = playheadSec.coerceAtLeast(0.0)
    var scanIdToCancel = 0L
    var channelToWake: Channel<Unit>? = null

    synchronized(stateLock) {
      currentPlayheadSec = clamped
      channelToWake = wakeChannel
      val env = activeEnvelope
      val activeId = inFlightScanId
      val activeStart = inFlightStartSec
      if (env != null && activeId != 0L && activeStart >= 0.0) {
        val jumpDist = abs(clamped - activeStart)
        val playheadBin = env.timeToBin(clamped)
        if (jumpDist > seekRecenterThresholdSec && !env.isScannedAt(playheadBin)) {
          scanIdToCancel = activeId
        }
      }
    }

    if (scanIdToCancel != 0L) {
      cancelNativeScan(scanIdToCancel)
    }
    channelToWake?.trySend(Unit)
  }

  fun stop() {
    var jobToCancel: Job?
    var scanIdToCancel: Long
    var channelToClose: Channel<Unit>?

    synchronized(stateLock) {
      jobToCancel = scanJob
      scanJob = null
      scanIdToCancel = inFlightScanId
      inFlightScanId = 0L
      inFlightStartSec = -1.0
      channelToClose = wakeChannel
      wakeChannel = null
      activeEnvelope = null
    }

    if (scanIdToCancel != 0L) {
      cancelNativeScan(scanIdToCancel)
    }
    channelToClose?.close()
    jobToCancel?.cancel()
  }

  private fun scanTargetChunk(
    target: ScanTarget,
    startSec: Double,
    maxDurationSec: Double,
    scanId: Long,
  ): ByteArray? {
    val uri = target.uri
    val scheme = uri.scheme?.lowercase()
    return when (scheme) {
      "content" -> {
        val pfd = runCatching { openContentFd(uri) }.getOrNull() ?: return null
        pfd.use { descriptor ->
          runCatching {
            nativeScanner.scanChunk(
              path = "fd://${descriptor.fd}",
              audioStreamIndex = target.audioStreamIndex,
              startSec = startSec,
              maxDurationSec = maxDurationSec,
              binDurationMs = binDurationMs,
              scanId = scanId,
            )
          }.getOrNull()
        }
      }
      "file" -> {
        val filePath = uri.path?.takeIf { it.isNotBlank() } ?: return null
        runCatching {
          nativeScanner.scanChunk(
            path = filePath,
            audioStreamIndex = target.audioStreamIndex,
            startSec = startSec,
            maxDurationSec = maxDurationSec,
            binDurationMs = binDurationMs,
            scanId = scanId,
          )
        }.getOrNull()
      }
      null -> {
        val filePath = uri.path?.takeIf { it.isNotBlank() } ?: uri.toString()
        runCatching {
          nativeScanner.scanChunk(
            path = filePath,
            audioStreamIndex = target.audioStreamIndex,
            startSec = startSec,
            maxDurationSec = maxDurationSec,
            binDurationMs = binDurationMs,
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

    const val CHUNK_DURATION_SEC = 120.0
    const val LOOKAHEAD_DURATION_SEC = 360.0
    const val BEHIND_PLAYHEAD_SEC = 1.0
    const val SEEK_RECENTER_THRESHOLD_SEC = 15.0
  }
}
