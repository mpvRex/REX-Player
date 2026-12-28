package xyz.mpv.rex.ui.browser.shorts

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import xyz.mpv.rex.R
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.browser.LocalBottomBarPresent
import xyz.mpv.rex.ui.browser.LocalNavigationBarHeight
import xyz.mpv.rex.ui.browser.MainScreen
import xyz.mpv.rex.ui.theme.MpvexShortsTheme
import xyz.mpv.rex.ui.player.MPVView
import xyz.mpv.rex.ui.preferences.BlockedShortsScreen
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import `is`.xyz.mpv.MPVLib
import org.koin.compose.koinInject
import xyz.mpv.rex.preferences.PlayerPreferences
import xyz.mpv.rex.ui.player.PlayerTutorialManager
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.preferences.BrowserPreferences
import xyz.mpv.rex.ui.player.controls.components.glassSurface
import xyz.mpv.rex.utils.media.MediaUtils
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerStateManager
import xyz.mpv.rex.ui.motion.RexPress
import xyz.mpv.rex.ui.player.HeadlessPlaybackController
import xyz.mpv.rex.ui.player.PlayerActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlin.random.Random
import kotlin.math.abs

@Serializable
data class ShortsScreen(
    val initialVideoPath: String? = null,
    val blockedOnly: Boolean = false
) : Screen {

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val backstack = LocalBackStack.current
        val miniPlayerStateManager = koinInject<MiniPlayerStateManager>()
        val headlessPlaybackController = koinInject<HeadlessPlaybackController>()
        val playerPreferences = koinInject<PlayerPreferences>()
        val keepScreenOnWhenPaused by playerPreferences.keepScreenOnWhenPaused.collectAsState()
        val viewModel: ShortsViewModel = viewModel(
            factory = ShortsViewModel.factory(context.applicationContext as android.app.Application)
        )

        val shorts by viewModel.shorts.collectAsState()
        val isLoading by viewModel.isLoading.collectAsState()
        val totalShortsCount by viewModel.totalShortsCount.collectAsState()
        val lovedPaths by viewModel.lovedPaths.collectAsState()
        val blockedPaths by viewModel.blockedPaths.collectAsState()
        val autoSwipe by viewModel.autoSwipe.collectAsState()
        val currentSpeed by viewModel.currentSpeed.collectAsState()
        
        val view = LocalView.current
        val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        
        if (!view.isInEditMode) {
            DisposableEffect(Unit) {
                val window = view.context.findActivity()?.window
                val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }
                insetsController?.isAppearanceLightStatusBars = false
                insetsController?.isAppearanceLightNavigationBars = false
                onDispose {
                    insetsController?.isAppearanceLightStatusBars = !isDarkTheme
                    insetsController?.isAppearanceLightNavigationBars = !isDarkTheme
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    view.keepScreenOn = false
                }
            }
        }

        LaunchedEffect(Unit) {
            if (headlessPlaybackController.isSessionActive || headlessPlaybackController.ownsNativeSession) {
                headlessPlaybackController.stop()
            }
            miniPlayerStateManager.clearState()
            PlayerActivity.finishBackgroundInstance()
            viewModel.loadShorts(initialVideoPath, blockedOnly)
        }

        // Shorts always renders on black, whatever the user's app theme. The ambient
        // `isDarkTheme` above is read outside this wrapper on purpose: it restores the
        // system-bar icon appearance on exit and must reflect the user's theme, not this one.
        MpvexShortsTheme {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            if (isLoading && shorts.isEmpty()) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else if (shorts.isEmpty()) {
                Text(
                    text = if (blockedOnly) stringResource(R.string.shorts_no_blocked_videos_found) else stringResource(R.string.shorts_no_vertical_videos_found),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                var mpvView by remember { mutableStateOf<MPVView?>(null) }
                var isPlayerReady by remember { mutableStateOf(false) }
                var playingPageIndex by remember { mutableIntStateOf(0) }
                
                var currentPlaybackProgress by remember { mutableFloatStateOf(0f) }
                var currentPlaybackPaused by remember { mutableStateOf(false) }
                var isManuallyPaused by remember { mutableStateOf(false) }
                var isFreeModeEnabled by remember { mutableStateOf(false) }
                // Temporary pinch zoom+pan of the video surface; springs back when fingers lift.
                // While pinching the pager is scroll-locked so the gesture can't change shorts.
                var pinchZoom by remember { mutableFloatStateOf(1f) }
                var pinchPan by remember { mutableStateOf(Offset.Zero) }
                var isPinching by remember { mutableStateOf(false) }
                var pinchResetJob by remember { mutableStateOf<Job?>(null) }
                
                // Compute once: the feed now grows while the user watches, so keying this
                // on `shorts` would restart the pager on every appended page.
                val initialIndex = remember {
                    viewModel.getInitialPageIndex(initialVideoPath)
                }
                val pagerState = rememberPagerState(
                    initialPage = initialIndex.coerceIn(0, (shorts.size - 1).coerceAtLeast(0)),
                    pageCount = { 
                        if (shorts.isNotEmpty()) shorts.size + 1 else 0 
                    }
                )

                // Tapping the already-selected Shorts tab in the bottom navigation bar emits a
                // scroll-to-top request (see MainScreen); restart the feed from the first short.
                LaunchedEffect(pagerState) {
                    MainScreen.scrollToTopRequest.collect { tabId ->
                        if (tabId == "shorts") {
                            pagerState.animateScrollToPage(0)
                        }
                    }
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                val density = LocalDensity.current
                val coroutineScope = rememberCoroutineScope()
                var isLifecycleResumed by remember {
                    mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                }

                // The whole pager area is inset between the status bar and the bottom bar
                // (LocalNavigationBarHeight on the Shorts tab, or the system navigation bar
                // inset on the pushed route where LocalBottomBarPresent is false). Pages are
                // exactly this area, so frames centre with equal letterbox gaps when settled
                // AND touch seamlessly at the seam mid-scroll — insetting each surface inside
                // a full-height page instead stacked the two insets into a black band between
                // shorts during a swipe. Page-bottom UI anchors to this area's bottom with
                // plain padding.
                val statusTopPadding =
                    with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding() }
                val navBarBottomInset =
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val bottomBarPadding = if (LocalBottomBarPresent.current) {
                    LocalNavigationBarHeight.current
                } else {
                    LocalNavigationBarHeight.current.coerceAtLeast(navBarBottomInset)
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .padding(top = statusTopPadding, bottom = bottomBarPadding)
                        // Clip sliding pages/surface to the inset area: without this the
                        // pager draws overflowing pages into the status/bar bands mid-scroll.
                        .clipToBounds()
                ) {
                    val heightPx = with(density) { maxHeight.toPx() }
                    val totalScroll = pagerState.currentPage + pagerState.currentPageOffsetFraction
                    val scrollOffset = totalScroll * heightPx

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .graphicsLayer {
                                translationX = pinchPan.x
                                translationY = -scrollOffset + (playingPageIndex * heightPx) + pinchPan.y
                                alpha = if (isPlayerReady && pagerState.settledPage < shorts.size) 1f else 0f
                                scaleX = pinchZoom
                                scaleY = pinchZoom
                                transformOrigin = TransformOrigin(0f, 0f)
                            }
                    ) {
                        ShortsPlayerHost(
                            modifier = Modifier.fillMaxSize(),
                            onReady = { mpvView = it },
                            onPlayerReadyChange = { ready ->
                                isPlayerReady = ready
                                if (ready) {
                                    playingPageIndex = pagerState.settledPage
                                }
                            },
                            onProgressUpdate = { timePos, duration ->
                                currentPlaybackProgress = if (duration > 0) {
                                    (timePos / duration.toDouble()).toFloat().coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                            },
                            onPauseUpdate = { paused ->
                                currentPlaybackPaused = paused
                            },
                            onPlaybackEnd = {
                                if (autoSwipe && pagerState.currentPage < shorts.size) {
                                    coroutineScope.launch {
                                        delay(100)
                                        pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                    }
                                }
                            }
                        )
                    }

                    val isTopScreen = backstack.lastOrNull() == MainScreen || backstack.lastOrNull() == this@ShortsScreen
                    LaunchedEffect(isTopScreen) {
                        if (isTopScreen) {
                            if (!isManuallyPaused && pagerState.settledPage < shorts.size) {
                                MPVLib.setPropertyBoolean("pause", false)
                            }
                        } else {
                            MPVLib.setPropertyBoolean("pause", true)
                        }
                    }

                    DisposableEffect(lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            when (event) {
                                Lifecycle.Event.ON_PAUSE -> {
                                    isLifecycleResumed = false
                                    MPVLib.setPropertyBoolean("pause", true)
                                }
                                Lifecycle.Event.ON_RESUME -> {
                                    isLifecycleResumed = true
                                    val isTop = backstack.lastOrNull() == MainScreen || backstack.lastOrNull() == this@ShortsScreen
                                    if (pagerState.settledPage < shorts.size && !isManuallyPaused && isTop) {
                                        MPVLib.setPropertyBoolean("pause", false)
                                    }
                                }
                                else -> {}
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            lifecycleOwner.lifecycle.removeObserver(observer)
                        }
                    }

                    val isPlayingEndCard = pagerState.settledPage >= shorts.size
                    val isPlaybackPaused = currentPlaybackPaused || isManuallyPaused
                    val shouldKeepScreenOn = isTopScreen &&
                        isLifecycleResumed &&
                        !isPlayingEndCard &&
                        (!isPlaybackPaused || keepScreenOnWhenPaused)

                    DisposableEffect(shouldKeepScreenOn) {
                        val window = view.context.findActivity()?.window
                        if (shouldKeepScreenOn) {
                            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            view.keepScreenOn = true
                        } else {
                            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            view.keepScreenOn = false
                        }
                        onDispose {
                            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            view.keepScreenOn = false
                        }
                    }

                    LaunchedEffect(autoSwipe, mpvView) {
                        if (mpvView != null) {
                            MPVLib.setPropertyString("loop-file", if (autoSwipe) "no" else "inf")
                        }
                    }

                    val currentVideoPath = shorts.getOrNull(pagerState.settledPage)?.path
                    LaunchedEffect(pagerState.settledPage, mpvView, currentVideoPath) {
                        if (mpvView != null && shorts.isNotEmpty()) {
                            if (pagerState.settledPage < shorts.size) {
                                val video = shorts[pagerState.settledPage]
                                MPVLib.command("loadfile", video.path)
                                MPVLib.setPropertyString("loop-file", if (autoSwipe) "no" else "inf")
                                MPVLib.setPropertyBoolean("pause", false)
                                isManuallyPaused = false
                                viewModel.syncPlaybackSpeed()
                                
                                viewModel.onShortSettled(video)
                            } else {
                                MPVLib.setPropertyBoolean("pause", true)
                                isPlayerReady = false
                            }
                        }
                    }

                    ShortsPager(
                        shorts = shorts,
                        pagerState = pagerState,
                        lovedPaths = lovedPaths,
                        blockedPaths = blockedPaths,
                        isPlayerReady = isPlayerReady,
                        currentSpeed = currentSpeed,
                        playingPageIndex = playingPageIndex,
                        playbackProgress = currentPlaybackProgress,
                        playbackPaused = currentPlaybackPaused,
                        isFreeModeEnabled = isFreeModeEnabled,
                        onFreeModeToggle = { isFreeModeEnabled = !isFreeModeEnabled },
                        pinchZoom = pinchZoom,
                        pinchPan = pinchPan,
                        isPinching = isPinching,
                        onPinchStart = {
                            // Lock pager scroll for the whole pinch (until every finger lifts)
                            // and snap back instantly if the first finger had already started
                            // scrolling — an animated settle can lose to the ongoing drag/fling.
                            isPinching = true
                            if (pagerState.currentPageOffsetFraction != 0f) {
                                coroutineScope.launch {
                                    pagerState.scrollToPage(pagerState.settledPage)
                                }
                            }
                        },
                        onPinchZoom = { zoom, pan ->
                            pinchResetJob?.cancel()
                            pinchZoom = zoom
                            pinchPan = pan
                            // Zooming back out below fit size exits free mode, restoring the UI.
                            if (zoom < 1f) isFreeModeEnabled = false
                        },
                        onPinchEnd = { enterFreeMode ->
                            pinchResetJob = coroutineScope.launch {
                                val startZoom = pinchZoom
                                val startPan = pinchPan
                                Animatable(0f).animateTo(
                                    targetValue = 1f,
                                    animationSpec = spring()
                                ) {
                                    pinchZoom = startZoom + (1f - startZoom) * value
                                    pinchPan = startPan * (1f - value)
                                }
                                pinchZoom = 1f
                                pinchPan = Offset.Zero
                            }
                            if (enterFreeMode) isFreeModeEnabled = true
                        },
                        onPinchReleased = {
                            isPinching = false
                            if (pagerState.currentPageOffsetFraction != 0f) {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(pagerState.settledPage)
                                }
                            }
                        },
                        onTogglePause = {
                            val currentPause = MPVLib.getPropertyBoolean("pause") ?: false
                            val nextPause = !currentPause
                            MPVLib.setPropertyBoolean("pause", nextPause)
                            isManuallyPaused = nextPause
                        },
                        viewModel = viewModel,
                        onLove = { viewModel.toggleLove(it) },
                        onBlock = { viewModel.toggleBlock(it) },
                        onRestart = {
                            coroutineScope.launch {
                                pagerState.animateScrollToPage(0)
                            }
                        },
                        onReshuffle = {
                            coroutineScope.launch {
                                viewModel.loadShorts(forceRefresh = true)
                                pagerState.scrollToPage(0)
                            }
                        }
                    )

                }
            }

            // Constant black status-bar strip at the root level, drawn above everything:
            // mid-scroll the pager can draw overflowing pages into the status band, and
            // neither the black root background nor the inset alone keeps it black then.
            val rootStatusBarHeight =
                with(LocalDensity.current) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rootStatusBarHeight)
                    .background(Color.Black)
                    .align(Alignment.TopCenter)
            )

            // Bottom system-bar protective strip at the root level for the pushed route
            // (no app bottom bar). Kept outside the inset pager area so it covers only the
            // system navigation bar instead of overlapping the progress bar and More label.
            if (!LocalBottomBarPresent.current) {
                val rootNavigationBarHeight =
                    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rootNavigationBarHeight)
                        .background(Color.Black)
                        .align(Alignment.BottomCenter)
                )
            }
        }
        }
    }

    private fun androidx.compose.ui.graphics.Color.luminance(): Float {
        return 0.299f * red + 0.587f * green + 0.114f * blue
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}

// Spread (pinch-out) past this zoom while pinching, then release, to enter free mode.
private const val SHORTS_FREE_MODE_PINCH_THRESHOLD = 1.4f

// Zooming out shrinks the video below its fit size (down to this scale) so it can be panned.
private const val SHORTS_MIN_PINCH_ZOOM = 0.80f

// Soft centred halo (Instagram-Reels style) instead of a hard offset drop shadow:
// translucent black, near-zero offset, wide blur — feathered on every side rather
// than a solid ghost glyph down-right. Weight is left to each caller (the old style
// forced Bold onto, e.g., the 11sp seek timestamps).
private val textWithSoftShadow = TextStyle(
    shadow = Shadow(
        color = Color.Black.copy(alpha = 0.45f),
        offset = Offset(0f, 1f),
        blurRadius = 8f
    )
)

// Instagram-style scrub timestamps: always m:ss (0:23), never the "23s" chip
// shorthand MediaFormatter uses for sub-minute durations elsewhere in the app.
private fun formatScrubTimestamp(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
    }
}

@Composable
private fun FinishedPageItem(
    onRestart: () -> Unit,
    onReshuffle: () -> Unit
) {
    val browserPreferences = koinInject<BrowserPreferences>()
    val enableGlass by browserPreferences.enableGlassShortsControls.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(320.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            Color.Transparent
                        )
                    )
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = stringResource(R.string.shorts_all_finished_title),
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                style = textWithSoftShadow
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.shorts_all_finished_message),
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 15.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(36.dp))

            // 1. Restart from Beginning Button
            Button(
                onClick = onRestart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Replay,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.shorts_restart_from_beginning),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2. Re-shuffle Feed Button
            val reshuffleModifier = if (enableGlass) {
                Modifier.glassSurface(
                    shape = RoundedCornerShape(16.dp),
                    backgroundColor = Color.White.copy(alpha = 0.08f),
                    borderColor = Color.White.copy(alpha = 0.2f),
                    borderWidth = 1.dp
                )
            } else {
                Modifier.background(Color.White.copy(alpha = 0.12f), shape = RoundedCornerShape(16.dp))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .then(reshuffleModifier)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onReshuffle() },
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.shorts_reshuffle_feed),
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun ShortsPager(
    shorts: List<Video>,
    pagerState: PagerState,
    lovedPaths: Set<String>,
    blockedPaths: Set<String>,
    isPlayerReady: Boolean,
    currentSpeed: Double,
    playingPageIndex: Int,
    playbackProgress: Float,
    playbackPaused: Boolean,
    isFreeModeEnabled: Boolean,
    onFreeModeToggle: () -> Unit,
    pinchZoom: Float,
    pinchPan: Offset,
    isPinching: Boolean,
    onPinchStart: () -> Unit,
    onPinchZoom: (Float, Offset) -> Unit,
    onPinchEnd: (Boolean) -> Unit,
    onPinchReleased: () -> Unit,
    onTogglePause: () -> Unit,
    viewModel: ShortsViewModel,
    onLove: (Video) -> Unit,
    onBlock: (Video) -> Unit,
    onRestart: () -> Unit,
    onReshuffle: () -> Unit
) {
    VerticalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
        // A pinch must never scroll to another short.
        userScrollEnabled = !isPinching,
        beyondViewportPageCount = 1,
        key = { page -> if (page < shorts.size) shorts[page].path else "finished_end_card" }
    ) { page ->
        if (page < shorts.size) {
            val video = shorts[page]
            ShortPageItem(
                video = video,
                isCurrent = page == pagerState.currentPage,
                isSettled = page == pagerState.settledPage,
                isPlaying = page == playingPageIndex,
                isPlayerReady = isPlayerReady,
                isLoved = lovedPaths.contains(video.path),
                isBlocked = blockedPaths.contains(video.path),
                currentSpeed = currentSpeed,
                playbackProgress = playbackProgress,
                playbackPaused = playbackPaused,
                isFreeModeEnabled = isFreeModeEnabled,
                onFreeModeToggle = onFreeModeToggle,
                pinchZoom = pinchZoom,
                pinchPan = pinchPan,
                isPinching = isPinching,
                onPinchStart = onPinchStart,
                onPinchZoom = onPinchZoom,
                onPinchEnd = onPinchEnd,
                onPinchReleased = onPinchReleased,
                onTogglePause = onTogglePause,
                viewModel = viewModel,
                onLove = { onLove(video) },
                onBlock = { onBlock(video) }
            )
        } else {
            FinishedPageItem(
                onRestart = onRestart,
                onReshuffle = onReshuffle
            )
        }
    }
}

@Composable
private fun ShortPageItem(
    video: Video,
    isCurrent: Boolean,
    isSettled: Boolean,
    isPlaying: Boolean,
    isPlayerReady: Boolean,
    isLoved: Boolean,
    isBlocked: Boolean,
    currentSpeed: Double,
    playbackProgress: Float,
    playbackPaused: Boolean,
    isFreeModeEnabled: Boolean,
    onFreeModeToggle: () -> Unit,
    pinchZoom: Float,
    pinchPan: Offset,
    isPinching: Boolean,
    onPinchStart: () -> Unit,
    onPinchZoom: (Float, Offset) -> Unit,
    onPinchEnd: (Boolean) -> Unit,
    onPinchReleased: () -> Unit,
    onTogglePause: () -> Unit,
    viewModel: ShortsViewModel,
    onLove: () -> Unit,
    onBlock: () -> Unit
) {
    val backstack = LocalBackStack.current
    val coroutineScope = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(0f) }
    var isPaused by remember { mutableStateOf(false) }
    var thumbnail by remember { mutableStateOf<Bitmap?>(null) }
    var showInfo by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }

    val playerPreferences = koinInject<PlayerPreferences>()
    val playerTutorialManager = koinInject<PlayerTutorialManager>()
    val holdForMultipleSpeed by playerPreferences.holdForMultipleSpeed.collectAsState()
    
    var isLongPressSpeedActive by remember { mutableStateOf(false) }
    var isSpeedLockedState by remember { mutableStateOf(false) }
    val view = LocalView.current
    var lastTapTime by remember { mutableStateOf(0L) }
    var lastTapPosition by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(video.path) {
        isSpeedLockedState = false
        isLongPressSpeedActive = false
        MPVLib.setPropertyFloat("speed", 1.0f)
    }

    LaunchedEffect(isPaused) {
        if (isPaused) {
            isSpeedLockedState = false
            isLongPressSpeedActive = false
            MPVLib.setPropertyFloat("speed", 1.0f)
        }
    }

    // A pinch starting on a side zone must not leave hold-to-speed running.
    LaunchedEffect(isPinching) {
        if (isPinching) {
            isLongPressSpeedActive = false
            MPVLib.setPropertyFloat("speed", if (isSpeedLockedState) holdForMultipleSpeed else 1.0f)
        }
    }
    
    LaunchedEffect(holdForMultipleSpeed) {
        if (isSpeedLockedState) MPVLib.setPropertyFloat("speed", holdForMultipleSpeed)
    }

    // --- Visual Refinements ---
    var heartTapOffset by remember { mutableStateOf(Offset.Zero) }
    val heartScale = remember { Animatable(0f) }
    val heartAlpha = remember { Animatable(0f) }
    var loveJellyTrigger by remember { mutableIntStateOf(0) }
    
    var isSeeking by remember { mutableStateOf(false) }
    var seekProgress by remember { mutableFloatStateOf(0f) }
    
    var playPauseTrigger by remember { mutableStateOf(0L) }
    
    LaunchedEffect(video.path) {
        thumbnail = viewModel.getThumbnail(video)
    }

    LaunchedEffect(playbackProgress, isPlaying, isSeeking) {
        if (isPlaying) {
            if (!isSeeking) {
                progress = playbackProgress
            }
        } else {
            progress = 0f
        }
    }


    LaunchedEffect(playbackPaused, isPlaying) {
        if (isPlaying) {
            isPaused = playbackPaused
        } else {
            isPaused = false
        }
    }
    
    LaunchedEffect(isPaused) {
        if (isPlayerReady) {
            playPauseTrigger = System.currentTimeMillis()
        }
    }

    // Bar metrics: idle 2.5dp at reduced opacity, thickening to 5.5dp solid
    // white while scrubbing.
    val progressBarHeight by animateDpAsState(
        targetValue = if (isSeeking) 5.5.dp else 2.5.dp,
        animationSpec = tween(300)
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            // 1. Taps (pause/resume) and Double Taps (like/confetti)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { offset ->
                        val screenHeight = size.height
                        val topThreshold = screenHeight * 0.1f
                        val bottomThreshold = screenHeight * 0.9f
                        if (offset.y in topThreshold..bottomThreshold) {
                            if (isSettled && isPlaying) {
                                onTogglePause()
                            }
                        }
                    },
                    onDoubleTap = { offset ->
                        if (isSettled) {
                            heartTapOffset = offset
                            loveJellyTrigger++
                            coroutineScope.launch {
                                heartAlpha.snapTo(1f)
                                heartScale.snapTo(0.7f)
                                heartScale.animateTo(1.5f, spring(dampingRatio = 0.5f))
                                delay(300)
                                launch { heartScale.animateTo(2f, tween(400)) }
                                launch { heartAlpha.animateTo(0f, tween(400)) }
                            }
                            // Double click only ADDS love, never removes it.
                            if (!isLoved) onLove()
                        }
                    }
                )
            }
            // 2. Pinch zoom+pan while two fingers are down; springs back on release (host).
            // Spreading past the threshold enters free mode on release. Pager scroll is
            // locked via onPinchStart/onPinchReleased so this never changes shorts.
            .pointerInput(isSettled, isSeeking) {
                if (isSettled && !isSeeking) {
                    awaitEachGesture {
                        val first = awaitFirstDown(requireUnconsumed = false)
                        val positions = mutableMapOf<PointerId, Offset>(first.id to first.position)
                        var secondId: PointerId? = null
                        var scale = 1f
                        var peakScale = 1f
                        var pan = Offset.Zero
                        var prevDistance = 0f
                        var prevCentroid = Offset.Zero
                        var trackingTwo = false
                        var pinchEnded = false
                        try {
                            while (true) {
                                // Initial pass: consuming here means the pager's Main-pass
                                // drag detector sees these changes as already consumed and
                                // never accumulates a scroll/fling from a pinch.
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                var trackedReleased = false
                                event.changes.forEach { change ->
                                    if (change.pressed) {
                                        positions[change.id] = change.position
                                    } else {
                                        if (change.id == first.id || change.id == secondId) {
                                            trackedReleased = true
                                        }
                                        positions.remove(change.id)
                                    }
                                }
                                if (secondId == null) {
                                    secondId = positions.keys.firstOrNull { it != first.id }
                                }
                                val second = secondId
                                val firstPos = positions[first.id]
                                val secondPos = second?.let { positions[it] }
                                if (trackedReleased || second == null || firstPos == null || secondPos == null) {
                                    break
                                }
                                if (!trackingTwo) {
                                    trackingTwo = true
                                    onPinchStart()
                                }
                                val centroid = (firstPos + secondPos) / 2f
                                val distance = (firstPos - secondPos).getDistance()
                                if (prevDistance > 0f && distance > 0f) {
                                    // Zoom about the moving centroid = zoom and pan in one step:
                                    // the content point that was under the fingers last frame
                                    // stays under them now, so spreading zooms and dragging
                                    // both fingers (even at a constant distance) pans.
                                    val newScale = (scale * distance / prevDistance)
                                        .coerceIn(SHORTS_MIN_PINCH_ZOOM, 3f)
                                    val contentPoint = (prevCentroid - pan) / scale
                                    pan = centroid - contentPoint * newScale
                                    scale = newScale
                                    peakScale = maxOf(peakScale, scale)
                                    // Pan range wide enough to bring any video corner to the
                                    // screen centre at any scale (including shrunk below 1x),
                                    // but no further (video can't be lost off-screen).
                                    pan = Offset(
                                        pan.x.coerceIn(size.width / 2f - scale * size.width, size.width / 2f),
                                        pan.y.coerceIn(size.height / 2f - scale * size.height, size.height / 2f)
                                    )
                                    onPinchZoom(scale, pan)
                                }
                                prevCentroid = centroid
                                prevDistance = distance
                                event.changes.forEach { it.consume() }
                            }
                            if (trackingTwo) {
                                // Keep the pager locked until every finger is up, so the
                                // remaining finger can't be taken as a scroll drag.
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                    if (event.changes.none { it.pressed }) break
                                }
                                pinchEnded = true
                                onPinchEnd(peakScale >= SHORTS_FREE_MODE_PINCH_THRESHOLD)
                                onPinchReleased()
                            }
                        } finally {
                            if (trackingTwo && !pinchEnded) {
                                onPinchEnd(false)
                                onPinchReleased()
                            }
                        }
                    }
                }
            }
    ) {
        // Match the video's fit/fill decision (see ShortsPlayerHost) so the thumbnail crops
        // the same way the frame will; display aspect is rotation-corrected. The page is
        // already the status-bar-to-bottom-bar area, so its aspect is the decision viewport.
        val videoDisplayAspect = when {
            video.width <= 0 || video.height <= 0 -> 0f
            video.rotation % 180 == 90 -> video.height.toFloat() / video.width.toFloat()
            else -> video.width.toFloat() / video.height.toFloat()
        }
        val fillViewport = maxHeight > 0.dp &&
            shouldFillShortsViewport(videoDisplayAspect, maxWidth / maxHeight)

        val showThumbnail = !isPlaying || !isPlayerReady

        // Pinch transform belongs to the settled page only: applying the shared zoom/pan
        // to neighbour pages lets their scaled thumbnails overflow into this page.
        val effectivePinchZoom = if (isSettled) pinchZoom else 1f
        val effectivePinchPan = if (isSettled) pinchPan else Offset.Zero

        Crossfade(
            targetState = showThumbnail,
            animationSpec = tween(300),
            label = "thumbnail_fade",
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = effectivePinchPan.x
                    translationY = effectivePinchPan.y
                    scaleX = effectivePinchZoom
                    scaleY = effectivePinchZoom
                    transformOrigin = TransformOrigin(0f, 0f)
                }
        ) { targetShowThumbnail ->
            if (targetShowThumbnail) {
                thumbnail?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().background(Color.Black),
                        contentScale = if (fillViewport) ContentScale.Crop else ContentScale.Fit
                    )
                } ?: Box(modifier = Modifier.fillMaxSize().background(Color.Black))
            } else {
                Box(modifier = Modifier.fillMaxSize())
            }
        }

        if (!isCurrent) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f)))
        }

        // Premium Heart Animation Overlay (still at tap location for visual feedback)
        if (heartAlpha.value > 0f) {
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = Color.Red,
                modifier = Modifier
                    .size(100.dp)
                    .graphicsLayer {
                        translationX = heartTapOffset.x - 150f
                        translationY = heartTapOffset.y - 150f
                        scaleX = heartScale.value
                        scaleY = heartScale.value
                        alpha = heartAlpha.value
                    }
            )
        }
        
        // Central Play/Pause Animation Overlay
        if (playPauseTrigger > 0L) {
            val scale = remember { Animatable(0.6f) }
            val alpha = remember { Animatable(0f) }
            LaunchedEffect(playPauseTrigger) {
                alpha.snapTo(0f)
                scale.snapTo(0.6f)
                launch { scale.animateTo(1.2f, spring(dampingRatio = 0.5f)) }
                launch { alpha.animateTo(0.8f, tween(150)) }
                delay(300)
                launch { scale.animateTo(1.5f, tween(300)) }
                launch { alpha.animateTo(0f, tween(300)) }
            }
            if (alpha.value > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .scale(scale.value)
                        .alpha(alpha.value)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.5f))
                        .padding(16.dp)
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }
        }

        // Hold-to-speed zones: left and right 35%. Placed before the UI so buttons and bar draw on top and take their own touches.
        listOf(Alignment.CenterStart, Alignment.CenterEnd).forEach { zone ->
            Box(
                modifier = Modifier
                    .align(zone)
                    .fillMaxHeight()
                    .fillMaxWidth(0.35f)
                    .pointerInput(isSettled, isPlaying, isPaused, isPinching, holdForMultipleSpeed) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!(isSettled && isPlaying && !isPaused && !isPinching)) return@awaitEachGesture
                            val releasedEarly = withTimeoutOrNull(400L) {
                                do {
                                    val ev = awaitPointerEvent()
                                } while (ev.changes.any { it.pressed && !it.isConsumed })
                                true
                            }
                            if (releasedEarly != null) return@awaitEachGesture
                            isLongPressSpeedActive = true
                            MPVLib.setPropertyFloat("speed", holdForMultipleSpeed)
                            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                            try {
                                var held = true
                                var startY: Float? = null
                                var lockToggled = false
                                while (held) {
                                    val ev = awaitPointerEvent()
                                    val change = ev.changes.firstOrNull { it.id == down.id }
                                    if (change != null && !lockToggled) {
                                        val from = startY ?: change.previousPosition.y.also { startY = it }
                                        if (change.position.y - from > 64.dp.toPx()) {
                                            lockToggled = true
                                            isSpeedLockedState = !isSpeedLockedState
                                            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                        }
                                    }
                                    ev.changes.forEach { it.consume() }
                                    held = ev.changes.any { it.pressed }
                                }
                            } finally {
                                isLongPressSpeedActive = false
                                MPVLib.setPropertyFloat("speed", if (isSpeedLockedState) holdForMultipleSpeed else 1.0f)
                            }
                        }
                    }
            )
        }

        // UI hides only while zoomed in; at or below fit size (zoomed out) it stays.
        val isUiHiddenForZoom = isPinching && pinchZoom > 1f
        val isUiVisible = (!isFreeModeEnabled || isPaused) && !isSeeking && !isUiHiddenForZoom && !isLongPressSpeedActive

        if (isUiVisible) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))
                        )
                    )
                    .padding(start = 16.dp, end = 96.dp, bottom = 20.dp)
            ) {
                Text(
                    text = video.displayName,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = textWithSoftShadow
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val res = video.resolution
                    if (res.isNotEmpty() && res != "0x0") {
                        MetadataChip(text = res)
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    if (video.sizeFormatted.isNotEmpty()) {
                        MetadataChip(text = video.sizeFormatted)
                    }
                }
            }
        }

        // Full-width progress bar pinned to this page's bottom edge, so it slides
        // with the page (between the video content and the bottom navigation bar).
        // Always composed (not gated on isUiVisible) so a drag that hides the UI
        // cannot cancel its own gesture; only faded out while zoomed in.
        Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(32.dp)
                    .alpha(if (isUiHiddenForZoom) 0f else 1f)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!isSettled) return@awaitEachGesture
                            val duration = MPVLib.getPropertyInt("duration") ?: 0
                            if (duration <= 0) return@awaitEachGesture
                            // Claim the gesture immediately so the pager / tap detector
                            // cannot steal it before the drag begins.
                            down.consume()
                            isSeeking = true
                            seekProgress = (down.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            var pointerId = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId }
                                    ?: event.changes.firstOrNull() ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                val delta = (change.position.x - change.previousPosition.x) / size.width.toFloat()
                                seekProgress = (seekProgress + delta).coerceIn(0f, 1f)
                                change.consume()
                            }
                            val finalDuration = MPVLib.getPropertyInt("duration") ?: 0
                            if (finalDuration > 0) {
                                MPVLib.setPropertyInt("time-pos", (seekProgress * finalDuration).toInt())
                                progress = seekProgress
                            }
                            isSeeking = false
                        }
                    },
                contentAlignment = Alignment.BottomStart
            ) {
                val shownProgress = if (isSeeking) seekProgress else progress
                // Plain square-edged bar, not Material3 LinearProgressIndicator:
                // that draws rounded caps and a stop-indicator dot at the right
                // end of the track, neither of which we want here.
                // Idle: translucent white over the dark track; scrubbing: solid white.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(progressBarHeight)
                        .background(Color(0xFF363636))
                ) {
                    if (shownProgress > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(shownProgress.coerceIn(0f, 1f))
                                .background(
                                    if (isSeeking) Color.White
                                    else Color.White.copy(alpha = 0.6f)
                                )
                        )
                    }
                }
            }

            // Scrub timestamps: a sibling of the 32dp progress box, NOT a child of it.
            // Inside that box, a bottom-padded row was measured against the box's
            // 32dp height, leaving <12dp for 15sp text and clipping the glyphs.
            // Here it is measured against the full page and floats above the bar
            // like Instagram's (16dp side insets, clear gap over the seeking bar).
            if (isSeeking) {
                val scrubDurationMs = (MPVLib.getPropertyInt("duration") ?: 0) * 1000L
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomStart)
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = progressBarHeight + 14.dp
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatScrubTimestamp((seekProgress * scrubDurationMs).toLong()),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        style = textWithSoftShadow
                    )
                    Text(
                        text = formatScrubTimestamp(scrubDurationMs),
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        style = textWithSoftShadow
                    )
                }
            }

            if (isLongPressSpeedActive) {
                val speedLabel = if (holdForMultipleSpeed % 1f == 0f) "${holdForMultipleSpeed.toInt()}x" else "${holdForMultipleSpeed}x"
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowDownward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(
                            if (isSpeedLockedState) R.string.shorts_pull_down_to_unlock_speed
                            else R.string.shorts_pull_down_to_lock_speed,
                            speedLabel
                        ),
                        color = Color.White,
                        fontSize = 15.sp,
                        style = textWithSoftShadow
                    )
                }
            }

            if (!isSeeking && !isUiHiddenForZoom && !isLongPressSpeedActive) ActionColumn(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = 16.dp, end = 16.dp),
                isLoved = isLoved,
                isBlocked = isBlocked,
                isFreeModeEnabled = isFreeModeEnabled,
                onLove = onLove,
                onBlock = onBlock,
                onFreeModeToggle = onFreeModeToggle,
                onMore = { showMore = true },
                loveJellyTrigger = loveJellyTrigger
            )
        }

        if (showInfo) {
            ModalBottomSheet(
                onDismissRequest = { showInfo = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                dragHandle = { ShortsSheetDragHandle() }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    ShortsSheetHeader(
                        icon = Icons.Default.Info,
                        title = stringResource(R.string.shorts_video_info_title),
                        subtitle = video.displayName
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ShortsInfoSheetRow(
                        label = stringResource(R.string.name),
                        value = video.displayName
                    )
                    ShortsInfoSheetRow(
                        label = stringResource(R.string.field_resolution),
                        value = "${video.width} x ${video.height}"
                    )
                    ShortsInfoSheetRow(
                        label = stringResource(R.string.path),
                        value = video.path
                    )
                }
            }
        }

        if (showMore) {
            val isAutoSwipeEnabled by viewModel.autoSwipe.collectAsState()
            val context = LocalContext.current
            MoreActionsSheet(
                onDismiss = { showMore = false },
                isAutoSwipeEnabled = isAutoSwipeEnabled,
                onToggleAutoSwipe = { viewModel.toggleAutoSwipe() },
                onShare = {
                    showMore = false
                    MediaUtils.shareVideos(context, listOf(video))
                },
                onShowBlocked = {
                    showMore = false
                    backstack.add(BlockedShortsScreen)
                },
                onShowInfo = {
                    showMore = false
                    showInfo = true
                },
                onDeleteShort = {
                    showMore = false
                    showDeleteConfirmation = true
                }
            )
        }

        if (showDeleteConfirmation) {
            AlertDialog(
                onDismissRequest = { showDeleteConfirmation = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurface,
                title = { Text(text = stringResource(R.string.delete_short)) },
                text = {
                    Column {
                        Text(text = stringResource(R.string.delete_short_confirm_message), modifier = Modifier.padding(bottom = 8.dp))
                        Text(text = stringResource(R.string.path) + ":", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Text(text = video.path, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDeleteConfirmation = false
                            val currentList = viewModel.shorts.value
                            val currentIndex = currentList.indexOf(video)
                            val nextVideo = if (currentIndex != -1 && currentIndex < currentList.size - 1) {
                                currentList[currentIndex + 1]
                            } else if (currentIndex > 0) {
                                currentList[currentIndex - 1]
                            } else {
                                null
                            }
                            
                            if (nextVideo != null) {
                                MPVLib.command("loadfile", nextVideo.path)
                            } else {
                                MPVLib.command("stop")
                            }
                            
                            viewModel.deleteShort(video)
                        }
                    ) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteConfirmation = false }) {
                        Text(stringResource(R.string.generic_cancel))
                    }
                }
            )
        }
}

@Composable
private fun ShortsSheetDragHandle() {
    Box(
        modifier = Modifier
            .padding(top = 16.dp, bottom = 10.dp)
            .size(width = 36.dp, height = 4.dp)
            .background(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                shape = CircleShape,
            )
    )
}

@Composable
private fun ShortsSheetHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortsSheetActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    supportingText: String? = null,
    supportingColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onLongClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.Transparent,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(24.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Normal,
                    color = tint,
                )
                if (!supportingText.isNullOrEmpty()) {
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodySmall,
                        color = supportingColor,
                    )
                }
            }
            trailingContent?.invoke()
        }
    }
}

@Composable
private fun ShortsInfoSheetRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun MoreActionsSheet(
    onDismiss: () -> Unit,
    isAutoSwipeEnabled: Boolean,
    onToggleAutoSwipe: () -> Unit,
    onShare: () -> Unit,
    onShowBlocked: () -> Unit,
    onShowInfo: () -> Unit,
    onDeleteShort: () -> Unit
) {
    val playerPreferences = koinInject<PlayerPreferences>()
    val holdForMultipleSpeed by playerPreferences.holdForMultipleSpeed.collectAsState()
    val view = LocalView.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { ShortsSheetDragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
                .verticalScroll(rememberScrollState())
        ) {
            ShortsSheetActionItem(
                icon = Icons.Default.Speed,
                label = stringResource(R.string.auto_swipe_to_next_short),
                supportingText = stringResource(R.string.auto_swipe_to_next_short_desc),
                onClick = onToggleAutoSwipe,
                trailingContent = {
                    Switch(
                        checked = isAutoSwipeEnabled,
                        onCheckedChange = { onToggleAutoSwipe() },
                        thumbContent = {
                            Crossfade(
                                targetState = isAutoSwipeEnabled,
                                animationSpec = tween(durationMillis = 200),
                                label = "SwitchIconAnimation"
                            ) { isChecked ->
                                if (isChecked) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(SwitchDefaults.IconSize),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    )
                }
            )

            val speedPreferences = koinInject<PlayerPreferences>()
            val selectedSpeed by speedPreferences.holdForMultipleSpeed.collectAsState()
            ShortsSheetActionItem(
                icon = Icons.Default.Speed,
                label = stringResource(R.string.long_press_speed),
                onClick = {},
                trailingContent = {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(3.dp)
                    ) {
                        listOf(1.5f to "1.5x", 2.0f to "2x", 2.5f to "2.5x", 3.0f to "3x").forEach { (speed, text) ->
                            val selected = selectedSpeed == speed
                            Text(
                                text = text,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .clickable { speedPreferences.holdForMultipleSpeed.set(speed) }
                                    .padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            )

            ShortsSheetActionItem(
                icon = Icons.Default.Share,
                label = stringResource(R.string.generic_share),
                onClick = onShare
            )

            ShortsSheetActionItem(
                icon = Icons.Default.Info,
                label = stringResource(R.string.video_information),
                onClick = onShowInfo
            )

            ShortsSheetActionItem(
                icon = Icons.Default.Block,
                label = stringResource(R.string.blocked_videos_manager),
                onClick = onShowBlocked
            )

            ShortsSheetActionItem(
                icon = Icons.Default.Delete,
                label = stringResource(R.string.delete_short),
                supportingText = stringResource(R.string.delete_short_desc),
                tint = MaterialTheme.colorScheme.error,
                supportingColor = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                onClick = onDeleteShort
            )
        }
    }
}

@Composable
private fun ActionColumn(
    modifier: Modifier = Modifier,
    isLoved: Boolean,
    isBlocked: Boolean,
    isFreeModeEnabled: Boolean,
    onLove: () -> Unit,
    onBlock: () -> Unit,
    onFreeModeToggle: () -> Unit,
    onMore: () -> Unit,
    loveJellyTrigger: Int = 0
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (isFreeModeEnabled) {
            // Free mode (entered by pinch-out) hides the action buttons; this single
            // exit button, where More was, brings them back.
            ActionButton(
                icon = Icons.Filled.FullscreenExit,
                label = stringResource(R.string.shorts_action_free),
                iconColor = MaterialTheme.colorScheme.primary,
                onClick = onFreeModeToggle
            )
        } else {
            // Love Button (Semi-transparent as requested)
            Box(modifier = Modifier.alpha(0.8f)) {
                ActionButton(
                    icon = if (isLoved) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    label = if (isLoved) stringResource(R.string.shorts_action_loved) else stringResource(R.string.shorts_action_love),
                    iconColor = if (isLoved) Color.Red else Color.White,
                    jellyOnTrigger = true,
                    externalJellyTrigger = loveJellyTrigger,
                    onClick = onLove
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            ActionButton(
                icon = Icons.Filled.Block,
                label = if (isBlocked) stringResource(R.string.shorts_action_blocked) else stringResource(R.string.shorts_action_block),
                iconColor = if (isBlocked) Color.Red else Color.White,
                jellyOnTrigger = true,
                onClick = onBlock
            )

            Spacer(modifier = Modifier.height(12.dp))

            ActionButton(icon = Icons.Filled.MoreVert, label = stringResource(R.string.shorts_action_more), onClick = onMore)
        }
    }
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    iconColor: Color = Color.White,
    jellyOnTrigger: Boolean = false,
    externalJellyTrigger: Int = 0,
    onClick: () -> Unit
) {
    val browserPreferences = koinInject<BrowserPreferences>()
    val enableGlass by browserPreferences.enableGlassShortsControls.collectAsState()

    val interactionSource = remember { MutableInteractionSource() }
    val scale by RexPress.pressScale(interactionSource, RexPress.SCALE_SMALL_TARGET)

    var jellyCount by remember { mutableIntStateOf(0) }
    var lastExternalJellyTrigger by remember { mutableIntStateOf(externalJellyTrigger) }
    val jellyScaleX = remember { Animatable(1f) }
    val jellyScaleY = remember { Animatable(1f) }

    LaunchedEffect(jellyCount, externalJellyTrigger) {
        val externalFired = externalJellyTrigger > lastExternalJellyTrigger
        lastExternalJellyTrigger = externalJellyTrigger
        if (jellyOnTrigger && (jellyCount > 0 || externalFired)) {
            jellyScaleX.snapTo(1.22f)
            jellyScaleY.snapTo(0.80f)
            val jellySpring = spring<Float>(dampingRatio = 0.42f, stiffness = 500f)
            launch { jellyScaleX.animateTo(1f, jellySpring) }
            launch { jellyScaleY.animateTo(1f, jellySpring) }
        }
    }

    val buttonModifier = if (enableGlass) {
        Modifier.glassSurface(
            shape = CircleShape,
            backgroundColor = Color.White.copy(alpha = 0.05f),
            borderColor = Color.White.copy(alpha = 0.15f),
            borderWidth = 1.dp,
            outerShadowColor = Color.Black.copy(alpha = 0.00f),
            outerShadowBlur = 0.dp,
            outerShadowOffsetX = 0.dp,
            outerShadowOffsetY = 0.dp,
            innerHighlightColor = Color.White.copy(alpha = 0.35f),
            innerHighlightBlur = 5.dp,
            innerHighlightOffsetX = (-2).dp,
            innerHighlightOffsetY = (-2).dp,
            innerShadowColor = Color.Black.copy(alpha = 0.35f),
            innerShadowBlur = 5.dp,
            innerShadowOffsetX = 2.dp,
            innerShadowOffsetY = 2.dp
        )
    } else {
        Modifier.background(Color.White.copy(alpha = 0.15f), shape = CircleShape)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.scale(scale)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .graphicsLayer {
                    scaleX = jellyScaleX.value
                    scaleY = jellyScaleY.value
                }
                .then(buttonModifier)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = androidx.compose.foundation.LocalIndication.current,
                    onClick = {
                        if (jellyOnTrigger) jellyCount++
                        onClick()
                    }
                )
        ) {
            Box {
                // Soft centred halo behind the glyph (same position, blurred) instead
                // of a solid black copy shifted 1px down-right, which read as a hard
                // duplicate edge on light frames.
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.Black.copy(alpha = 0.45f),
                    modifier = Modifier.size(24.dp).blur(1.5.dp)
                )
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = iconColor,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            style = textWithSoftShadow
        )
    }
}

@Composable
private fun MetadataChip(text: String) {
    val browserPreferences = koinInject<BrowserPreferences>()
    val enableGlass by browserPreferences.enableGlassShortsControls.collectAsState()

    val chipModifier = if (enableGlass) {
        Modifier.glassSurface(
            shape = RoundedCornerShape(6.dp),
            backgroundColor = Color.White.copy(alpha = 0.05f),
            borderColor = Color.White.copy(alpha = 0.15f),
            borderWidth = 1.dp,
            outerShadowColor = Color.Black.copy(alpha = 0.00f),
            outerShadowBlur = 0.dp,
            outerShadowOffsetX = 0.dp,
            outerShadowOffsetY = 0.dp,
            innerHighlightColor = Color.White.copy(alpha = 0.35f),
            innerHighlightBlur = 5.dp,
            innerHighlightOffsetX = (-2).dp,
            innerHighlightOffsetY = (-2).dp,
            innerShadowColor = Color.Black.copy(alpha = 0.35f),
            innerShadowBlur = 5.dp,
            innerShadowOffsetX = 2.dp,
            innerShadowOffsetY = 2.dp
        )
    } else {
        Modifier.background(Color.White.copy(alpha = 0.15f), shape = RoundedCornerShape(6.dp))
    }

    Box(
        modifier = Modifier
            .then(chipModifier)
            .clip(RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
