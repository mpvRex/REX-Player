package xyz.mpv.rex.ui.player.managers

import xyz.mpv.rex.preferences.PlayerPreferences
import `is`.xyz.mpv.MPVLib
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import xyz.mpv.rex.ui.player.MPVLifecycleLock
import xyz.mpv.rex.ui.player.VideoAspect

/**
 * Manages playback operations like seeking and speed control.
 */
class PlaybackManager(
    private val playerPreferences: PlayerPreferences
) {
    companion object {
        private const val TAG = "PlaybackManager"
        private const val SEEK_COALESCE_REMOTE_MS = 150L
        private const val SEEK_COALESCE_LOCAL_MS = 40L

        // mpv divides every A/V sync correction by its autosync option.
        private const val AUTOSYNC_FREE_RUN = 10_000
        private const val AUTOSYNC_AT_ONCE = 1
        private const val RESYNC_STEP_S = 0.001
        private const val RESYNC_DONE_S = 0.02
        private const val RESYNC_POLL_MS = 100L
        private const val RESYNC_STABLE_POLLS = 5

        // The longest audio buffer to expect (Bluetooth included), and the lead on top of it that can
        // only come from a stall.
        private const val MAX_AUDIO_BUFFER_S = 1.2
        private const val STALL_MARGIN_S = 0.25
        private const val STALL_POLLS = 2
    }

    private var seekJob: Job? = null
    private var resyncJob: Job? = null
    private var gentleSyncJob: Job? = null
    private var userAutosync: String? = null
    @Volatile private var lastSyncedSpeed = 1.0
    @Volatile private var lastSeekAt = 0L

    /**
     * Invoked whenever the user starts a seek, so the player can drop any pending jump highlight
     * (chapter/bookmark) that the new position no longer describes.
     */
    var onSeekRequested: (() -> Unit)? = null

    private fun canAccessMpv(): Boolean =
        MPVLifecycleLock.isNativeInitialized && !MPVLifecycleLock.isTearingDown.value

    fun cancelPendingJobs() {
        seekJob?.cancel()
        seekJob = null
        resyncJob?.cancel()
        resyncJob = null
        restoreAutosync()
    }

    fun onPlaybackRestart() {
        ensureUnmuted()
    }

    /**
     * Ensures MPV mute property is not stuck at true from prior seek guard or race condition.
     */
    fun ensureUnmuted() {
        if (!canAccessMpv()) return
        runCatching {
            if (MPVLib.getPropertyBoolean("mute") == true) {
                MPVLib.setPropertyBoolean("mute", false)
            }
        }
    }

    /**
     * Performs an absolute seek to the specified position.
     * Clamps the position between 0 and duration, and optionally within AB loop.
     * Handles streams with undetermined duration gracefully and cancels prior in-flight seeks.
     */
    fun seekTo(scope: CoroutineScope, position: Int, abLoopA: Double?, abLoopB: Double?) {
        seekJob?.cancel()
        onSeekRequested?.invoke()
        if (!canAccessMpv()) return
        seekJob = scope.launch(Dispatchers.IO) {
            if (!isActive || !canAccessMpv()) return@launch
            val isRemote = runCatching { MPVLib.getPropertyString("path") }.getOrNull()?.startsWith("http", ignoreCase = true) == true
            val coalesceMs = if (isRemote) SEEK_COALESCE_REMOTE_MS else SEEK_COALESCE_LOCAL_MS
            val timeSinceLastSeek = SystemClock.elapsedRealtime() - lastSeekAt
            if (timeSinceLastSeek < coalesceMs) {
                delay(coalesceMs - timeSinceLastSeek)
            }
            if (!isActive || !canAccessMpv()) return@launch
            lastSeekAt = SystemClock.elapsedRealtime()
            val maxDuration = runCatching { MPVLib.getPropertyInt("duration") }.getOrNull() ?: 0

            var clampedPosition = position
            if (abLoopA != null && abLoopB != null) {
                val min = minOf(abLoopA.toInt(), abLoopB.toInt())
                val max = maxOf(abLoopA.toInt(), abLoopB.toInt())
                clampedPosition = clampedPosition.coerceIn(min, max)
            }

            if (maxDuration > 0) {
                if (clampedPosition !in 0..maxDuration) return@launch
            } else {
                if (clampedPosition < 0) return@launch
            }

            if (!isActive || !canAccessMpv()) return@launch

            // Use precise seeking only if preference is explicitly enabled or for short finite videos (1..119s)
            val shouldUsePreciseSeeking = playerPreferences.usePreciseSeeking.get() || (maxDuration in 1..119)
            val seekMode = if (shouldUsePreciseSeeking) "absolute+exact" else "absolute+keyframes"
            ensureUnmuted()
            if (!canAccessMpv()) return@launch
            runCatching { MPVLib.command("seek", clampedPosition.toString(), seekMode) }
        }
    }

    /**
     * Performs an exact absolute seek without any coalescing delay.
     *
     * Used for discrete jumps to a known timestamp (chapter/bookmark taps, chapter skipping) where
     * landing on the keyframe *before* the target is visibly wrong: the UI would briefly show the
     * previous chapter. Mirrors [seekTo] but always uses an exact mode, bypasses the throttle so
     * taps feel immediate, and keeps the fractional timestamp so a chapter starting at 1234.87s is
     * not requested as 1234.0s (which is still inside the previous chapter).
     */
    fun seekToExact(scope: CoroutineScope, position: Double, abLoopA: Double?, abLoopB: Double?) {
        if (!canAccessMpv()) return
        seekJob?.cancel()
        seekJob = scope.launch(Dispatchers.IO) {
            if (!isActive || !canAccessMpv()) return@launch
            lastSeekAt = SystemClock.elapsedRealtime()
            val maxDuration = runCatching { MPVLib.getPropertyDouble("duration") }.getOrNull() ?: 0.0

            var clampedPosition = position
            if (abLoopA != null && abLoopB != null) {
                val min = minOf(abLoopA, abLoopB)
                val max = maxOf(abLoopA, abLoopB)
                clampedPosition = clampedPosition.coerceIn(min, max)
            }

            if (maxDuration > 0) {
                // Allow a hair of tolerance so seeking to the very end of a chapter list is valid.
                if (clampedPosition !in 0.0..(maxDuration + 0.5)) return@launch
            } else {
                if (clampedPosition < 0.0) return@launch
            }

            if (!isActive || !canAccessMpv()) return@launch

            // Deliberately leave hr-seek alone: it is a global mpv option, so setting it here would
            // silently change every subsequent seek (scrubbing, gestures, AB loop) for the rest of
            // the session. "absolute+exact" is already precise on its own; hr-seek only trades
            // speed for dropping the pause-while-seeking behaviour.
            ensureUnmuted()
            if (!canAccessMpv()) return@launch
            runCatching { MPVLib.command("seek", clampedPosition.toString(), "absolute+exact") }
        }
    }

    /**
     * Performs a relative seek immediately with concurrency protection and stream-safe seek modes.
     */
    fun seekBy(scope: CoroutineScope, offset: Int) {
        if (offset == 0 || !canAccessMpv()) return
        
        seekJob?.cancel()
        onSeekRequested?.invoke()
        seekJob = scope.launch(Dispatchers.IO) {
            if (!isActive || !canAccessMpv()) return@launch
            val duration = runCatching { MPVLib.getPropertyInt("duration") }.getOrNull() ?: 0
            val currentPos = runCatching { MPVLib.getPropertyInt("time-pos") }.getOrNull() ?: 0

            if (!isActive || !canAccessMpv()) return@launch
            ensureUnmuted()
            if (!canAccessMpv()) return@launch
            if (duration > 0 && currentPos + offset >= duration) {
                // Force seek to 100% to ensure EOF is triggered
                runCatching { MPVLib.command("seek", "100", "absolute-percent+exact") }
            } else {
                val shouldUsePreciseSeeking = playerPreferences.usePreciseSeeking.get() || (duration in 1..119)
                val seekMode = if (shouldUsePreciseSeeking) "relative+exact" else "relative+keyframes"
                runCatching { MPVLib.command("seek", offset.toString(), seekMode) }
            }
        }
    }

    /**
     * Resynchronizes audio and video demuxer streams after an audio track change.
     * Prevents audio muting and buffer starvation on network streams by flushing the demuxer queues
     * and aligning the audio presentation timestamp (PTS) with the master clock.
     */
    fun resyncAudioOnTrackChange(scope: CoroutineScope) {
        resyncJob?.cancel()
        if (!canAccessMpv()) return
        resyncJob = scope.launch(Dispatchers.IO) {
            delay(50)
            if (!isActive || !canAccessMpv()) return@launch
            val timePos = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
            if (timePos != null && timePos > 0.0) {
                runCatching { MPVLib.command("seek", timePos.toString(), "absolute+keyframes") }
            } else {
                runCatching { MPVLib.command("seek", "0", "relative+keyframes") }
            }
        }
    }

    fun setSpeed(speed: Float) {
        if (!canAccessMpv()) return
        runCatching { MPVLib.setPropertyFloat("speed", speed) }
    }

    fun resetSpeed() {
        setSpeed(1.0f)
    }

    /**
     * Call before the first step of a hold-to-speed-up ramp; [endSpeedRamp] must follow.
     *
     * mpv times the next frame as if the audio that is already buffered played at the new speed, so
     * speeding up makes the picture wait (about 0.2 s at 1.5x with usual Android buffers). Letting
     * the picture run ahead on its own clock for the hold avoids the freeze. Only a picture that is
     * ahead can freeze, so a late one (slide to a lower speed, slow device) is corrected at once.
     * After a stall, a pause or a seek that clock is wrong, so then mpv gets the sync back.
     */
    @Synchronized
    fun beginSpeedRamp(scope: CoroutineScope) {
        gentleSyncJob?.cancel()
        // A hold that starts before the last one is in sync again still carries that lead.
        if (userAutosync == null) lastSyncedSpeed = currentSpeed() ?: 1.0
        setTemporaryAutosync(AUTOSYNC_FREE_RUN)
        gentleSyncJob = scope.launch(Dispatchers.IO) {
            var stalledPolls = 0
            while (stalledPolls < STALL_POLLS) {
                delay(RESYNC_POLL_MS)
                if (isPausedOrSeeking()) break
                val lead = pictureLead() ?: break
                val isLate = lead < -RESYNC_DONE_S
                if (isLate) lastSyncedSpeed = currentSpeed() ?: lastSyncedSpeed
                stalledPolls = if (isStalled(lead)) stalledPolls + 1 else 0
                synchronized(this@PlaybackManager) {
                    if (isActive) setTemporaryAutosync(if (isLate) AUTOSYNC_AT_ONCE else AUTOSYNC_FREE_RUN)
                }
            }
            synchronized(this@PlaybackManager) { if (isActive) restoreAutosync() }
        }
    }

    /** Call after the last step of the ramp, or when the speed gets locked. Safe to call twice. */
    @Synchronized
    fun endSpeedRamp(scope: CoroutineScope) {
        if (userAutosync != null) syncGently(scope)
    }

    /**
     * How far the picture is ahead of the sound in seconds of the file, negative when it is late. Null
     * when mpv has no sound or no picture to compare.
     */
    private fun pictureLead(): Double? {
        if (!canAccessMpv()) return null
        // avsync is the audio position minus the video position.
        return runCatching { MPVLib.getPropertyDouble("avsync") }.getOrNull()?.let { -it }
    }

    private fun currentSpeed(): Double? {
        if (!canAccessMpv()) return null
        return runCatching { MPVLib.getPropertyDouble("speed") }.getOrNull()
    }

    /** True when the picture is further ahead than the speed change can explain. */
    private fun isStalled(lead: Double): Boolean {
        val speed = currentSpeed() ?: return false
        return lead / speed > MAX_AUDIO_BUFFER_S * (1 - lastSyncedSpeed / speed).coerceAtLeast(0.0) + STALL_MARGIN_S
    }

    /** A resume or a seek restarts the audio output and its timing, so there is no difference to keep. */
    private fun isPausedOrSeeking(): Boolean {
        if (!canAccessMpv()) return true
        return listOf("pause", "seeking").any { runCatching { MPVLib.getPropertyBoolean(it) }.getOrNull() != false }
    }

    /** The autosync value that takes a lead back in steps of about [RESYNC_STEP_S]. */
    private fun gentleAutosync(lead: Double): Int =
        if (lead < -RESYNC_DONE_S) AUTOSYNC_AT_ONCE else (lead / RESYNC_STEP_S).roundToInt().coerceIn(30, 1000)

    /**
     * Takes the picture's lead back in steps of about 1 ms, then puts the user's own autosync back.
     * Without this mpv corrects everything on the next frame, which shows as a freeze. Bigger steps
     * freeze it too: mpv corrects a waiting frame again whenever it wakes up, so the frame keeps
     * moving away until the step is small.
     */
    private fun syncGently(scope: CoroutineScope) {
        gentleSyncJob?.cancel()
        setTemporaryAutosync(gentleAutosync(pictureLead() ?: 0.0))
        gentleSyncJob = scope.launch(Dispatchers.IO) {
            var stablePolls = 0
            var stalledPolls = 0
            while (stablePolls < RESYNC_STABLE_POLLS && stalledPolls < STALL_POLLS) {
                delay(RESYNC_POLL_MS)
                if (isPausedOrSeeking()) break
                val lead = pictureLead() ?: break
                stalledPolls = if (isStalled(lead)) stalledPolls + 1 else 0
                stablePolls = if (abs(lead) < RESYNC_DONE_S) stablePolls + 1 else 0
                synchronized(this@PlaybackManager) { if (isActive) setTemporaryAutosync(gentleAutosync(lead)) }
            }
            synchronized(this@PlaybackManager) { if (isActive) restoreAutosync() }
        }
    }

    @Synchronized
    private fun setTemporaryAutosync(value: Int) {
        if (!canAccessMpv()) return
        runCatching {
            if (userAutosync == null) userAutosync = MPVLib.getPropertyString("autosync") ?: return
            MPVLib.setPropertyString("autosync", value.toString())
        }
    }

    @Synchronized
    private fun restoreAutosync() {
        gentleSyncJob?.cancel()
        gentleSyncJob = null
        val previous = userAutosync ?: return
        userAutosync = null
        if (canAccessMpv()) runCatching { MPVLib.setPropertyString("autosync", previous) }
    }

    fun setSubSpeed(speed: Double) {
        if (!canAccessMpv()) return
        runCatching {
            MPVLib.setPropertyDouble("sub-speed", speed)
            MPVLib.setPropertyDouble("secondary-sub-speed", speed)
        }
    }

    fun pauseUnpause(
        scope: CoroutineScope,
        onRequestAudioFocus: () -> Unit,
        onAbandonAudioFocus: () -> Unit,
    ) {
        if (!canAccessMpv()) return
        scope.launch(Dispatchers.IO) {
            if (!isActive || !canAccessMpv()) return@launch
            val isPaused = runCatching { MPVLib.getPropertyBoolean("pause") }.getOrNull() ?: false
            if (!canAccessMpv()) return@launch
            if (isPaused) {
                withContext(Dispatchers.Main) { onRequestAudioFocus() }
                if (!canAccessMpv()) return@launch
                runCatching { MPVLib.setPropertyBoolean("pause", false) }
            } else {
                runCatching { MPVLib.setPropertyBoolean("pause", true) }
                withContext(Dispatchers.Main) { onAbandonAudioFocus() }
            }
        }
    }

    /**
     * Pauses for a transient UI takeover (e.g. the layout editor) without abandoning audio focus, so
     * playback can resume seamlessly. Returns whether playback was running before the pause.
     */
    fun pauseForOverlay(): Boolean {
        if (!canAccessMpv()) return false
        val wasPlaying = runCatching { MPVLib.getPropertyBoolean("pause") == false }.getOrDefault(false)
        if (wasPlaying) {
            runCatching { MPVLib.setPropertyBoolean("pause", true) }
        }
        return wasPlaying
    }

    /** Resumes playback if it was running before [pauseForOverlay]. */
    fun resumeAfterOverlay(wasPlaying: Boolean) {
        if (!wasPlaying || !canAccessMpv()) return
        runCatching { MPVLib.setPropertyBoolean("pause", false) }
    }

    fun pause(scope: CoroutineScope, onAbandonAudioFocus: () -> Unit) {
        if (!canAccessMpv()) return
        scope.launch(Dispatchers.IO) {
            if (!isActive || !canAccessMpv()) return@launch
            runCatching { MPVLib.setPropertyBoolean("pause", true) }
            withContext(Dispatchers.Main) { onAbandonAudioFocus() }
        }
    }

    fun unpause(scope: CoroutineScope, onRequestAudioFocus: () -> Unit) {
        if (!canAccessMpv()) return
        scope.launch(Dispatchers.IO) {
            if (!isActive || !canAccessMpv()) return@launch
            withContext(Dispatchers.Main) { onRequestAudioFocus() }
            if (!canAccessMpv()) return@launch
            runCatching { MPVLib.setPropertyBoolean("pause", false) }
        }
    }

    fun frameStepForward(
        scope: CoroutineScope,
        paused: Boolean?,
        onPauseUnpause: () -> Unit,
        onFrameStepped: () -> Unit,
    ) {
        if (!canAccessMpv()) return
        scope.launch(Dispatchers.IO) {
            if (paused != true) {
                onPauseUnpause()
                delay(50)
            }
            if (!isActive || !canAccessMpv()) return@launch
            runCatching { MPVLib.command("no-osd", "frame-step") }
            delay(100)
            if (!isActive || !canAccessMpv()) return@launch
            onFrameStepped()
        }
    }

    fun frameStepBackward(
        scope: CoroutineScope,
        paused: Boolean?,
        onPauseUnpause: () -> Unit,
        onFrameStepped: () -> Unit,
    ) {
        if (!canAccessMpv()) return
        scope.launch(Dispatchers.IO) {
            if (paused != true) {
                onPauseUnpause()
                delay(50)
            }
            if (!isActive || !canAccessMpv()) return@launch
            runCatching { MPVLib.command("no-osd", "frame-back-step") }
            delay(100)
            if (!isActive || !canAccessMpv()) return@launch
            onFrameStepped()
        }
    }

    fun subSeek(
        scope: CoroutineScope,
        forward: Boolean,
        onDiffCalculated: (diff: Double) -> Unit,
        onFallback: () -> Unit,
    ) {
        if (!canAccessMpv()) return
        val sid = runCatching { MPVLib.getPropertyInt("sid") }.getOrNull() ?: 0
        if (sid != 0) {
            val pos1 = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: 0.0
            runCatching { MPVLib.command("sub-seek", if (forward) "1" else "-1") }

            scope.launch(Dispatchers.IO) {
                delay(50)
                if (!isActive || !canAccessMpv()) return@launch
                val pos2 = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: pos1
                val diff = pos2 - pos1
                onDiffCalculated(diff)
            }
        } else {
            onFallback()
        }
    }

    fun applyVideoAspect(
        aspect: VideoAspect,
        screenWidth: Int,
        screenHeight: Int,
        videoRotation: Int,
    ) {
        if (!canAccessMpv()) return
        runCatching {
            when (aspect) {
                VideoAspect.Fit -> {
                    MPVLib.setPropertyDouble("panscan", 0.0)
                    MPVLib.setPropertyDouble("video-aspect-override", -1.0)
                }
                VideoAspect.Crop -> {
                    MPVLib.setPropertyDouble("video-aspect-override", -1.0)
                    MPVLib.setPropertyDouble("panscan", 1.0)
                }
                VideoAspect.Stretch -> {
                    val isVideoRotated = (videoRotation % 180 == 90)
                    val screenRatio = if (isVideoRotated) {
                        screenHeight.toDouble() / screenWidth.toDouble()
                    } else {
                        screenWidth.toDouble() / screenHeight.toDouble()
                    }
                    MPVLib.setPropertyDouble("video-aspect-override", screenRatio)
                    MPVLib.setPropertyDouble("panscan", 0.0)
                }
            }
        }
    }

    fun applyCustomAspectRatio(ratio: Double) {
        if (!canAccessMpv()) return
        runCatching {
            MPVLib.setPropertyDouble("panscan", 0.0)
            MPVLib.setPropertyDouble("video-aspect-override", ratio)
        }
    }
}
