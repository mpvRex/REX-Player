package xyz.mpv.rex.ui.player

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * Non-blocking synchronization manager for libmpv native teardown and creation.
 *
 * Ensures that if a previous PlayerActivity instance is executing native `MPVLib.destroy()`,
 * a newly launched PlayerActivity instance cleanly awaits native teardown completion
 * using Kotlin StateFlows without blocking the Android UI main thread.
 *
 * Also coordinates background native calls (such as asynchronous subtitle loading) against
 * `MPVLib.destroy()` so native teardown never frees the `mpv_handle` mid-call.
 */
object MPVLifecycleLock {
  private const val TAG = "MPVLifecycleLock"
  private const val DEFAULT_DESTROY_WAIT_MS = 100L

  private val _isTearingDown = MutableStateFlow(false)
  val isTearingDown = _isTearingDown.asStateFlow()

  private val nativeAccessLock = ReentrantReadWriteLock()
  private val teardownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Volatile
  var isNativeInitialized: Boolean = false
    private set

  /**
   * Executes [block] while holding a shared native-access read lock if and only if native MPV
   * is currently initialized and not tearing down. Returns `null` when native access is unsafe.
   */
  fun <T> withNativeAccess(block: () -> T): T? {
    val readLock = nativeAccessLock.readLock()
    readLock.lock()
    return try {
      if (!isNativeInitialized || _isTearingDown.value) {
        null
      } else {
        block()
      }
    } finally {
      readLock.unlock()
    }
  }

  /**
   * Called when native MPV initialization is complete in MPVView.postInitOptions().
   */
  fun onNativeInitialized() {
    isNativeInitialized = true
    Log.d(TAG, "Native MPV marked initialized")
  }

  /**
   * Called when MPV teardown begins in PlayerActivity.cleanupMPV() or HeadlessPlaybackController.stop().
   */
  fun onTeardownStart() {
    _isTearingDown.value = true
    isNativeInitialized = false
    Log.d(TAG, "Native MPV teardown started")
  }

  /**
   * Runs [destroyNative] exclusively after all in-flight [withNativeAccess] calls complete,
   * then marks teardown complete. If an in-flight call does not finish within [waitTimeoutMs],
   * the destroy is offloaded to an IO thread so the main thread does not ANR while
   * [isTearingDown] remains `true` until teardown actually finishes.
   */
  fun runNativeDestroy(
    waitTimeoutMs: Long = DEFAULT_DESTROY_WAIT_MS,
    destroyNative: () -> Unit,
  ) {
    val writeLock = nativeAccessLock.writeLock()
    val acquiredInline = try {
      writeLock.tryLock(waitTimeoutMs, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      false
    }

    if (acquiredInline) {
      try {
        destroyNative()
      } finally {
        writeLock.unlock()
        onTeardownComplete()
      }
      return
    }

    Log.w(TAG, "Background native call still in flight after ${waitTimeoutMs}ms; finishing MPV destroy on IO thread")
    teardownScope.launch {
      writeLock.lock()
      try {
        destroyNative()
      } finally {
        writeLock.unlock()
        onTeardownComplete()
      }
    }
  }

  /**
   * Called when MPV teardown completes in PlayerActivity.cleanupMPV().
   */
  fun onTeardownComplete() {
    _isTearingDown.value = false
    isNativeInitialized = false
    Log.d(TAG, "Native MPV teardown completed")
  }

  /**
   * Non-blockingly suspends until any ongoing native MPV teardown finishes.
   */
  suspend fun awaitTeardown() {
    if (!_isTearingDown.value) return

    Log.d(TAG, "Awaiting native MPV teardown completion...")
    _isTearingDown.first { !it }
    Log.d(TAG, "Native MPV teardown wait finished")
  }
}
