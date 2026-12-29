package xyz.mpv.rex.ui.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import android.util.Rational
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.PlayerPreferences
import `is`.xyz.mpv.MPVLib
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.math.roundToInt

private const val PIP_INTENTS_FILTER = "pip_action"
private const val PIP_INTENT_ACTION = "pip_action_code"
private const val PIP_PLAY = 1
private const val PIP_PAUSE = 2
private const val PIP_REWIND = 3
private const val PIP_FORWARD = 4
private const val PIP_MIN_ASPECT = 0.42f
private const val PIP_MAX_ASPECT = 2.39f
private const val PIP_ASPECT_SCALE = 10_000

internal fun computeNaturalVideoAspect(
  width: Int,
  height: Int,
  par: Double?,
  rotate: Int,
): Double? {
  if (width <= 0 || height <= 0) return null
  val validPar = par?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
  val rawDar = (width.toDouble() * validPar) / height.toDouble()
  val isRotated = ((rotate % 180) + 180) % 180 == 90
  return if (isRotated) 1.0 / rawDar else rawDar
}

internal fun resolvePipAspectDimensions(
  isStretchedMode: Boolean,
  naturalAspect: Double?,
  outWidth: Int,
  outHeight: Int,
): Pair<Int, Int>? {
  val rawAspect = if (isStretchedMode) {
    naturalAspect ?: return null
  } else {
    if (outWidth <= 0 || outHeight <= 0) return null
    outWidth.toDouble() / outHeight.toDouble()
  }

  if (!rawAspect.isFinite() || rawAspect <= 0.0) return null

  // If the unstretched ratio already fits Android's PiP bounds, preserve exact integer dims when available.
  if (!isStretchedMode && rawAspect.toFloat() in PIP_MIN_ASPECT..PIP_MAX_ASPECT) {
    return outWidth to outHeight
  }

  val clamped = rawAspect.coerceIn(PIP_MIN_ASPECT.toDouble(), PIP_MAX_ASPECT.toDouble())
  return (clamped * PIP_ASPECT_SCALE).roundToInt() to PIP_ASPECT_SCALE
}

class MPVPipHelper(
  private val activity: AppCompatActivity,
  private val mpvView: MPVView,
  private val isStretchedMode: () -> Boolean = { false },
) : KoinComponent {
  private val playerPreferences: PlayerPreferences by inject()
  private var pipReceiver: BroadcastReceiver? = null

  fun onPictureInPictureModeChanged(isInPipMode: Boolean) {
    if (isInPipMode) {
      registerPipReceiver()
      updatePictureInPictureParams()
    } else {
      unregisterPipReceiver()
    }
  }

  @Suppress("UnspecifiedRegisterReceiverFlag")
  private fun registerPipReceiver() {
    pipReceiver =
      object : BroadcastReceiver() {
        override fun onReceive(
          context: Context?,
          intent: Intent?,
        ) {
          // Use precise seeking for videos shorter than 2 minutes (120 seconds) or if preference is enabled
          val duration = MPVLib.getPropertyInt("duration") ?: 0
          val shouldUsePreciseSeeking = playerPreferences.usePreciseSeeking.get() || (duration in 1..119)
          val seekMode = if (shouldUsePreciseSeeking) "relative+exact" else "relative+keyframes"
          when (intent?.getIntExtra(PIP_INTENT_ACTION, 0)) {
            PIP_PLAY -> MPVLib.setPropertyBoolean("pause", false)
            PIP_PAUSE -> MPVLib.setPropertyBoolean("pause", true)
            PIP_REWIND -> MPVLib.command("seek", "-10", seekMode)
            PIP_FORWARD -> MPVLib.command("seek", "10", seekMode)
          }
          updatePictureInPictureParams()
        }
      }

    val filter = IntentFilter(PIP_INTENTS_FILTER)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      activity.registerReceiver(pipReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      activity.registerReceiver(pipReceiver, filter)
    }
  }

  private fun unregisterPipReceiver() {
    pipReceiver?.let {
      runCatching { activity.unregisterReceiver(it) }
      pipReceiver = null
    }
  }

  fun updatePictureInPictureParams() {
    if (activity.isFinishing || activity.isDestroyed) return

    val params = buildPipParams()
    runCatching { activity.setPictureInPictureParams(params) }
  }

  private fun buildPipParams(): PictureInPictureParams =
    PictureInPictureParams
      .Builder()
      .apply {
        getVideoAspectRatio()?.let { aspectRatio ->
          setAspectRatio(aspectRatio)
          calculateSourceRect(aspectRatio)?.let { setSourceRectHint(it) }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          setAutoEnterEnabled(playerPreferences.autoPiPOnNavigation.get())
          setSeamlessResizeEnabled(true)
        }

        setActions(createPipActions())
      }.build()

  private fun getVideoAspectRatio(): Rational? {
    val stretched = isStretchedMode()
    val outWidth = MPVLib.getPropertyInt("video-out-params/dw") ?: 0
    val outHeight = MPVLib.getPropertyInt("video-out-params/dh") ?: 0
    val naturalAspect = if (stretched) {
      val rawW = MPVLib.getPropertyInt("video-params/w") ?: 0
      val rawH = MPVLib.getPropertyInt("video-params/h") ?: 0
      val aspectOverride = MPVLib.getPropertyDouble("video-aspect-override") ?: -1.0
      // libmpv mutates both video-params/aspect and video-params/par when video-aspect-override > 0;
      // only trust PAR when no override is active.
      val par = if (aspectOverride <= 0.0) MPVLib.getPropertyDouble("video-params/par") else null
      val rotate = MPVLib.getPropertyInt("video-params/rotate") ?: 0
      computeNaturalVideoAspect(rawW, rawH, par, rotate) ?: mpvView.getVideoOutAspect()
    } else {
      null
    }

    val (num, den) = resolvePipAspectDimensions(
      isStretchedMode = stretched,
      naturalAspect = naturalAspect,
      outWidth = outWidth,
      outHeight = outHeight,
    ) ?: return null
    return Rational(num, den)
  }

  private fun calculateSourceRect(aspectRatio: Rational): Rect? {
    val visibleRect = Rect()
    if (!mpvView.getGlobalVisibleRect(visibleRect) || visibleRect.isEmpty) return null

    val viewWidth = visibleRect.width().toFloat()
    val viewHeight = visibleRect.height().toFloat()
    if (viewWidth <= 0f || viewHeight <= 0f) return null

    val videoAspect = aspectRatio.toFloat()
    val viewAspect = viewWidth / viewHeight

    return if (viewAspect < videoAspect) {
      // Letterboxed (black bars top/bottom)
      val height = viewWidth / videoAspect
      val top = visibleRect.top + ((viewHeight - height) / 2).toInt()
      Rect(visibleRect.left, top, visibleRect.right, top + height.toInt())
    } else {
      // Pillarboxed (black bars left/right)
      val width = viewHeight * videoAspect
      val left = visibleRect.left + ((viewWidth - width) / 2).toInt()
      Rect(left, visibleRect.top, left + width.toInt(), visibleRect.bottom)
    }
  }

  private fun createPipActions(): List<RemoteAction> {
    val isPlaying = MPVLib.getPropertyBoolean("pause") == false

    return listOf(
      createRemoteAction("rewind", android.R.drawable.ic_media_rew, PIP_REWIND),
      if (isPlaying) {
        createRemoteAction("pause", R.drawable.baseline_pause_24, PIP_PAUSE)
      } else {
        createRemoteAction("play", R.drawable.baseline_play_arrow_24, PIP_PLAY)
      },
      createRemoteAction("forward", android.R.drawable.ic_media_ff, PIP_FORWARD),
    )
  }

  private fun createRemoteAction(
    title: String,
    @DrawableRes icon: Int,
    actionCode: Int,
  ): RemoteAction {
    val intent =
      Intent(PIP_INTENTS_FILTER).apply {
        putExtra(PIP_INTENT_ACTION, actionCode)
        setPackage(activity.packageName)
      }

    val pendingIntent =
      PendingIntent.getBroadcast(
        activity,
        actionCode,
        intent,
        PendingIntent.FLAG_IMMUTABLE,
      )

    return RemoteAction(
      Icon.createWithResource(activity, icon),
      title,
      title,
      pendingIntent,
    )
  }

  fun enterPipMode() {
    runCatching {
      activity.enterPictureInPictureMode(buildPipParams())
    }.onFailure {
      Log.e("MPVPipHelper", "Failed to enter PiP mode", it)
    }
  }

  fun onStop() {
    unregisterPipReceiver()
  }
}
