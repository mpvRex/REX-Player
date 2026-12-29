package xyz.mpv.rex.ui.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class MPVLifecycleLockTest {

  @Before
  @After
  fun resetLockState() {
    MPVLifecycleLock.onTeardownComplete()
  }

  @Test
  fun teardownLifecycle_stateTransitions_correct() = runTest {
    // Initial state should be false
    assertFalse(MPVLifecycleLock.isTearingDown.value)

    // Signal teardown start
    MPVLifecycleLock.onTeardownStart()
    assertTrue(MPVLifecycleLock.isTearingDown.value)

    // Launch async awaiter
    val awaitJob = async {
      MPVLifecycleLock.awaitTeardown()
    }

    assertFalse(awaitJob.isCompleted)

    // Signal teardown complete
    MPVLifecycleLock.onTeardownComplete()
    assertFalse(MPVLifecycleLock.isTearingDown.value)

    // Awaiter should now finish
    awaitJob.await()
    assertTrue(awaitJob.isCompleted)
  }

  @Test
  fun withNativeAccess_skipsWhenNotInitializedOrTearingDown() {
    assertNull(MPVLifecycleLock.withNativeAccess { "should-not-run" })

    MPVLifecycleLock.onNativeInitialized()
    assertEquals("ran", MPVLifecycleLock.withNativeAccess { "ran" })

    MPVLifecycleLock.onTeardownStart()
    assertNull(MPVLifecycleLock.withNativeAccess { "should-not-run-during-teardown" })
  }

  @Test
  fun runNativeDestroy_waitsForInFlightNativeAccessBeforeDestroying() {
    MPVLifecycleLock.onNativeInitialized()

    val enteredNativeAccess = CountDownLatch(1)
    val allowNativeAccessFinish = CountDownLatch(1)
    val destroyRanWhileNativeAccessActive = AtomicBoolean(false)
    val destroyCompleted = CountDownLatch(1)
    val nativeAccessStillRunning = AtomicBoolean(false)

    val worker = thread {
      MPVLifecycleLock.withNativeAccess {
        nativeAccessStillRunning.set(true)
        enteredNativeAccess.countDown()
        allowNativeAccessFinish.await(2, TimeUnit.SECONDS)
        nativeAccessStillRunning.set(false)
      }
    }

    assertTrue(enteredNativeAccess.await(2, TimeUnit.SECONDS))

    MPVLifecycleLock.onTeardownStart()
    MPVLifecycleLock.runNativeDestroy(waitTimeoutMs = 20L) {
      if (nativeAccessStillRunning.get()) {
        destroyRanWhileNativeAccessActive.set(true)
      }
      destroyCompleted.countDown()
    }

    // In-flight native access is still running, so teardown must remain active and destroy must wait
    assertEquals(1L, destroyCompleted.count)
    assertTrue(MPVLifecycleLock.isTearingDown.value)

    allowNativeAccessFinish.countDown()
    worker.join(2_000)

    assertTrue(destroyCompleted.await(2, TimeUnit.SECONDS))
    assertFalse(destroyRanWhileNativeAccessActive.get())
    // Give onTeardownComplete() a moment right after destroyCompleted fires
    val deadline = System.currentTimeMillis() + 1_000L
    while (MPVLifecycleLock.isTearingDown.value && System.currentTimeMillis() < deadline) {
      Thread.sleep(5)
    }
    assertFalse(MPVLifecycleLock.isTearingDown.value)
  }
}
