package xyz.mpv.rex.ui.browser.shorts

import android.util.Xml
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import xyz.mpv.rex.R
import xyz.mpv.rex.ui.player.MPVLifecycleLock
import xyz.mpv.rex.ui.player.MPVView
import xyz.mpv.rex.ui.player.MpvConfigSync
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import org.xmlpull.v1.XmlPullParser

/**
 * Max fraction of the frame width fill mode may crop away (both sides combined).
 * At or below this, filling the viewport height (Instagram-style centre crop) loses
 * so little content that it beats letterboxing; above it, keep the whole frame visible.
 */
internal const val SHORTS_MAX_FILL_SIDE_CROP_FRACTION = 0.15f

/**
 * Whether a video should crop-fill the Shorts viewport instead of fitting whole-frame.
 *
 * Fill only applies between two portrait aspects: the video is portrait, the surface is
 * portrait, the video is wider than the surface (otherwise fit already fills the width),
 * and cropping the sides down to the surface aspect would remove at most
 * [SHORTS_MAX_FILL_SIDE_CROP_FRACTION] of the frame width. Wide/low-height videos (and
 * square or landscape ones) always fit whole-frame. Aspect is always preserved — fill
 * crops, it never stretches.
 */
internal fun shouldFillShortsViewport(videoAspect: Float, viewportAspect: Float): Boolean {
    if (videoAspect <= 0f || viewportAspect <= 0f) return false
    if (videoAspect >= 1f || viewportAspect >= 1f) return false
    if (videoAspect <= viewportAspect) return false
    val sideCropFraction = 1f - viewportAspect / videoAspect
    return sideCropFraction <= SHORTS_MAX_FILL_SIDE_CROP_FRACTION
}

@Composable
fun ShortsPlayerHost(
    modifier: Modifier = Modifier,
    onReady: (MPVView) -> Unit,
    onPlayerReadyChange: (Boolean) -> Unit,
    onProgressUpdate: (timePos: Double, duration: Long) -> Unit = { _, _ -> },
    onPauseUpdate: (Boolean) -> Unit = {},
    onPlaybackEnd: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    
    val mpvView = remember {
        val parser = context.resources.getLayout(R.layout.shorts_dummy_layout)
        var type: Int
        while (parser.next().also { type = it } != XmlPullParser.START_TAG && type != XmlPullParser.END_DOCUMENT) {
        }
        val attrs = Xml.asAttributeSet(parser)
        
        MPVView(context, attrs).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    }

    // Surface size (drives the fit/fill decision) and the current file's display aspect.
    var hostSizePx by remember { mutableStateOf(IntSize.Zero) }
    var videoAspect by remember { mutableStateOf<Double?>(null) }

    DisposableEffect(Unit) {
        var fileLoadedJob: Job? = null
        val observer = object : MPVLib.EventObserver {
            private var lastTimePos = 0.0
            private var lastDuration = 0L

            override fun event(eventId: Int, data: MPVNode) {
                when (eventId) {
                    MPVLib.MpvEvent.MPV_EVENT_START_FILE -> {
                        fileLoadedJob?.cancel()
                        fileLoadedJob = null
                        onPlayerReadyChange(false)
                        lastTimePos = 0.0
                        lastDuration = 0L
                        videoAspect = null
                        onProgressUpdate(0.0, 0L)
                    }
                    MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                        videoAspect = mpvView.getVideoOutAspect()
                        fileLoadedJob?.cancel()
                        fileLoadedJob = coroutineScope.launch {
                            delay(150)
                            onPlayerReadyChange(true)
                        }
                    }
                }
            }
            override fun eventProperty(property: String) {}
            override fun eventProperty(property: String, value: Long) {
                if (property == "duration") {
                    lastDuration = value
                    onProgressUpdate(lastTimePos, lastDuration)
                } else if (property == "video-params/rotate") {
                    videoAspect = mpvView.getVideoOutAspect()
                }
            }
            override fun eventProperty(property: String, value: Boolean) {
                when (property) {
                    "pause" -> onPauseUpdate(value)
                    "eof-reached" -> {
                        if (value) {
                            onPlaybackEnd()
                        }
                    }
                }
            }
            override fun eventProperty(property: String, value: String) {}
            override fun eventProperty(property: String, value: Double) {
                if (property == "time-pos") {
                    lastTimePos = value
                    onProgressUpdate(lastTimePos, lastDuration)
                } else if (property == "video-params/aspect") {
                    videoAspect = mpvView.getVideoOutAspect()
                }
            }
            override fun eventProperty(property: String, value: MPVNode) {}
        }

        if (MPVLifecycleLock.isTearingDown.value) {
            runBlocking(Dispatchers.IO) {
                MPVLifecycleLock.awaitTeardown()
            }
        }
        MpvConfigSync.prepare(context)

        mpvView.initialize(context.filesDir.path, context.cacheDir.path)

        // Default to fitting the whole frame; the per-video decision below switches to
        // crop-fill (panscan) only when the side crop would be small. A panscan/aspect
        // override can leak in from the user's mpv.conf or a previous full-player aspect
        // choice (the libmpv session is shared), so reset the override for this session
        // and restore the prior values on dispose rather than leaking Shorts' choice out.
        val previousPanscan = MPVLib.getPropertyDouble("panscan")
        val previousAspectOverride = MPVLib.getPropertyDouble("video-aspect-override")
        MPVLib.setPropertyDouble("panscan", 0.0)
        MPVLib.setPropertyDouble("video-aspect-override", -1.0)

        MPVLib.setPropertyString("loop-file", "inf")
        MPVLib.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        MPVLib.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_INT64)
        MPVLib.observeProperty("video-params/aspect", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
        MPVLib.observeProperty("video-params/rotate", MPVLib.MpvFormat.MPV_FORMAT_INT64)
        MPVLib.addObserver(observer)
        onReady(mpvView)
        
        onDispose {
            fileLoadedJob?.cancel()
            fileLoadedJob = null
            MPVLib.removeObserver(observer)
            previousPanscan?.let { MPVLib.setPropertyDouble("panscan", it) }
            previousAspectOverride?.let { MPVLib.setPropertyDouble("video-aspect-override", it) }
            MPVLifecycleLock.onTeardownStart()
            try {
                mpvView.destroy()
            } finally {
                MPVLifecycleLock.onTeardownComplete()
            }
        }
    }

    // Per-video fit/fill decision: crop-fill (Instagram-style, sides cropped equally) only
    // for portrait videos whose aspect is close to the surface aspect; everything else
    // keeps the whole frame visible. Aspect is always preserved — fill never stretches.
    LaunchedEffect(videoAspect, hostSizePx) {
        val aspect = videoAspect
        val size = hostSizePx
        if (aspect != null && size.width > 0 && size.height > 0) {
            val viewportAspect = size.width.toFloat() / size.height.toFloat()
            val fill = shouldFillShortsViewport(aspect.toFloat(), viewportAspect)
            MPVLib.setPropertyDouble("panscan", if (fill) 1.0 else 0.0)
        }
    }

    AndroidView(
        factory = {
            FrameLayout(context).apply {
                (mpvView.parent as? ViewGroup)?.removeView(mpvView)
                addView(mpvView)
            }
        },
        modifier = modifier.onSizeChanged { hostSizePx = it }
    )
}
