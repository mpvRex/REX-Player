package xyz.mpv.rex.ui.preferences

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.PlayerPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.MotionStyle
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.ui.player.controls.LayoutEditorHost
import xyz.mpv.rex.ui.player.controls.LayoutEditorSnapshot
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack

/**
 * Hosts the player's interactive [LayoutEditorHost] directly from settings so users can edit and
 * style player controls without starting playback. Saving or canceling pops back to the caller.
 */
@Serializable
object InteractiveLayoutEditorScreen : Screen {
  override val motion: MotionStyle
    get() = MotionStyle.Default

  @Composable
  override fun Content() {
    val backstack = LocalBackStack.current
    val appearancePrefs = koinInject<AppearancePreferences>()
    val playerPrefs = koinInject<PlayerPreferences>()
    val gradientOpacity by playerPrefs.playerGradientOpacity.collectAsState()
    val configuration = LocalConfiguration.current
    val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    val layout = remember { appearancePrefs.playerLayout() }

    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(activity, view) {
      val window = activity?.window
      val controller = window?.let { WindowCompat.getInsetsController(it, view) }
      val prevBehavior = controller?.systemBarsBehavior
      val prevOrientation = activity?.requestedOrientation
      activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
      if (controller != null) {
        controller.systemBarsBehavior =
          WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
      }
      onDispose {
        if (controller != null) {
          controller.show(WindowInsetsCompat.Type.systemBars())
          if (prevBehavior != null) {
            controller.systemBarsBehavior = prevBehavior
          }
        }
        if (activity != null && prevOrientation != null) {
          activity.requestedOrientation = prevOrientation
        }
      }
    }

    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black),
    ) {
      LayoutEditorHost(
        appearancePreferences = appearancePrefs,
        gradientOpacity = gradientOpacity,
        snapshot =
          LayoutEditorSnapshot(
            layout = layout,
            isPortrait = isPortrait,
          ),
        onExit = backstack::navigateBack,
        onToggleOrientation = {
          activity?.requestedOrientation =
            if (isPortrait) {
              ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
              ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        },
      )
    }
  }
}
