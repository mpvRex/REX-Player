package xyz.mpv.rex.ui.preferences

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.domain.hdr.HdrToysManager
import xyz.mpv.rex.preferences.DecoderPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.presentation.MotionStyle
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.presentation.components.CollapsibleHeaderScreen
import xyz.mpv.rex.presentation.components.GroupPosition
import xyz.mpv.rex.presentation.components.GroupedListColumn
import xyz.mpv.rex.ui.player.Debanding
import xyz.mpv.rex.ui.preferences.components.SwitchPreference
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack
import kotlinx.serialization.Serializable
import me.zhanghai.compose.preference.ListPreference
import me.zhanghai.compose.preference.Preference
import me.zhanghai.compose.preference.ProvidePreferenceLocals
import org.koin.compose.koinInject

/**
 * The rendering options that can degrade the picture, heat the device or cost battery.
 *
 * Lives on its own screen instead of in the Decoder list so a normal user never meets them by
 * scrolling, while anyone troubleshooting a black screen still has one clearly named place to look
 * (the [AdvancedRenderingSettingsScreen] row at the bottom of Decoder). Deliberately not hidden
 * behind a gesture: a gate you have to guess does not stop misuse, it just makes the support thread
 * start with "where is the setting".
 *
 * The screen must stay usable when the options are mangled, so it owns a reset row. A broken
 * picture is the worst case here and one tap undoes it.
 */
@Serializable
object AdvancedRenderingSettingsScreen : Screen {
  /** Settings keep the app's original full horizontal push. */
  override val motion: MotionStyle
    get() = MotionStyle.Default

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  override fun Content() {
    val preferences = koinInject<DecoderPreferences>()
    val backstack = LocalBackStack.current
    val context = LocalContext.current
    val isVulkanSupported = remember { VulkanUtils.isVulkanSupported(context) }
    var showGpuNextWarning by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    val pageColor = MaterialTheme.colorScheme.surfaceContainer
    val cardColor = MaterialTheme.colorScheme.surface

    CollapsibleHeaderScreen(
      containerColor = pageColor,
      title = stringResource(R.string.pref_decoder_advanced_rendering_title),
      showBackButton = true,
      onBackClick = backstack::navigateBack,
    ) { contentModifier ->
      val navBarHeight = xyz.mpv.rex.ui.browser.LocalNavigationBarHeight.current
      val listState = rememberPreferenceLazyListState()
      ProvidePreferenceLocals {
        LazyColumn(
          state = listState,
          modifier = contentModifier,
          contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = navBarHeight + 16.dp),
        ) {
          // The warning is inline rather than a dismissable dialog: it is context, not a speed bump,
          // and it stays visible for every option on the screen.
          item {
            Surface(
              color = MaterialTheme.colorScheme.errorContainer,
              shape = MaterialTheme.shapes.large,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
              Text(
                text = stringResource(R.string.pref_decoder_advanced_rendering_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(16.dp),
              )
            }
          }

          item {
            PreferenceSectionHeader(title = stringResource(R.string.pref_decoder_advanced_rendering_renderer_section))
          }

          item {
            val gpuNext by preferences.gpuNext.collectAsState()
            val useVulkan by preferences.useVulkan.collectAsState()
            val useYUV420p by preferences.useYUV420P.collectAsState()

            GroupedListColumn {
              GroupedPreferenceCard(
                color = cardColor, tonalElevation = 0.dp,
                position = GroupPosition.FIRST,
                highlightKey = R.string.pref_decoder_gpu_next_title,
              ) {
                Column {
                  SwitchPreference(
                    value = gpuNext,
                    onValueChange = { enabled ->
                      if (enabled && !gpuNext && !useVulkan) {
                        showGpuNextWarning = true
                      } else {
                        preferences.gpuNext.set(enabled)
                        if (enabled && !useVulkan) {
                          preferences.enableAnime4K.set(false)
                        }
                      }
                    },
                    title = { Text(stringResource(R.string.pref_decoder_gpu_next_title)) },
                    summary = {
                      Text(
                        stringResource(R.string.pref_decoder_gpu_next_summary),
                        color = MaterialTheme.colorScheme.outline,
                      )
                    },
                  )

                  if (showGpuNextWarning) {
                    AlertDialog(
                      onDismissRequest = { showGpuNextWarning = false },
                      title = { Text(stringResource(R.string.pref_decoder_gpu_next_enable_title)) },
                      text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                          Text(stringResource(R.string.pref_decoder_gpu_next_warning))
                          Text(stringResource(R.string.pref_decoder_gpu_next_purple_screen_fix))

                          Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small
                          ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                              Text(
                                text = stringResource(R.string.pref_anime4k_incompatibility),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                              )
                              Text(
                                text = stringResource(R.string.pref_anime4k_gpu_next_error),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                              )
                            }
                          }
                        }
                      },
                      confirmButton = {
                        Button(onClick = {
                          preferences.gpuNext.set(true)
                          preferences.enableAnime4K.set(false)
                          showGpuNextWarning = false
                        }) {
                          Text(stringResource(R.string.pref_decoder_gpu_next_enable_anyway))
                        }
                      },
                      dismissButton = {
                        TextButton(onClick = { showGpuNextWarning = false }) {
                          Text(stringResource(R.string.generic_cancel))
                        }
                      }
                    )
                  }
                }
              }

              GroupedPreferenceCard(
                color = cardColor, tonalElevation = 0.dp,
                position = GroupPosition.MIDDLE,
                highlightKey = R.string.pref_decoder_vulkan_title,
              ) {
                SwitchPreference(
                  value = useVulkan,
                  onValueChange = { enabled ->
                    preferences.useVulkan.set(enabled)
                    if (!enabled) {
                      val anime4kEnabled = preferences.enableAnime4K.get()
                      val gpuNextEnabled = preferences.gpuNext.get()
                      if (anime4kEnabled && gpuNextEnabled) {
                        preferences.gpuNext.set(false)
                      }
                    }
                  },
                  enabled = isVulkanSupported,
                  title = { Text(stringResource(R.string.pref_decoder_vulkan_title) + " (Experimental)") },
                  summary = {
                    Text(
                      stringResource(
                        if (isVulkanSupported) R.string.pref_decoder_vulkan_summary
                        else R.string.pref_decoder_vulkan_not_supported
                      ),
                      color = if (isVulkanSupported) MaterialTheme.colorScheme.outline
                             else MaterialTheme.colorScheme.error,
                    )
                  },
                )
              }

              GroupedPreferenceCard(
                color = cardColor, tonalElevation = 0.dp,
                position = GroupPosition.MIDDLE,
                highlightKey = R.string.pref_decoder_yuv420p_title,
              ) {
                SwitchPreference(
                  value = useYUV420p,
                  onValueChange = { preferences.useYUV420P.set(it) },
                  title = { Text(stringResource(R.string.pref_decoder_yuv420p_title)) },
                  summary = {
                    Text(
                      stringResource(R.string.pref_decoder_yuv420p_summary),
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                )
              }

              // Debanding belongs here despite being the mildest option: it is still a per-frame
              // filter, and keeping every per-frame cost on one screen is what makes the warning
              // above honest.
              GroupedPreferenceCard(
                color = cardColor, tonalElevation = 0.dp,
                position = GroupPosition.LAST,
                highlightKey = R.string.pref_decoder_debanding_title,
              ) {
                val debanding by preferences.debanding.collectAsState()
                ListPreference(
                  value = debanding,
                  onValueChange = { preferences.debanding.set(it) },
                  values = Debanding.entries,
                  title = { Text(stringResource(R.string.pref_decoder_debanding_title)) },
                  summary = {
                    Text(
                      debanding.name,
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                )
              }
            }
          }

          item {
            PreferenceSectionHeader(title = stringResource(R.string.pref_decoder_advanced_rendering_effects_section))
          }

          item {
            val enableAnime4K by preferences.enableAnime4K.collectAsState()
            val enableHdrToys by preferences.enableHdrToys.collectAsState()
            val useVulkan by preferences.useVulkan.collectAsState()

            GroupedListColumn {
              GroupedPreferenceCard(
                color = cardColor, tonalElevation = 0.dp,
                position = GroupPosition.FIRST,
                highlightKey = R.string.pref_anime4k_title,
              ) {
                SwitchPreference(
                  value = enableAnime4K,
                  onValueChange = { enabled ->
                    preferences.enableAnime4K.set(enabled)
                    if (enabled) {
                      preferences.enableHdrToys.set(false)
                      if (!useVulkan) {
                        preferences.gpuNext.set(false)
                      }
                    }
                  },
                  title = { Text(stringResource(R.string.pref_anime4k_title)) },
                  summary = {
                    Column {
                      Text(
                        stringResource(R.string.pref_anime4k_summary),
                        color = MaterialTheme.colorScheme.outline,
                      )
                      Text(
                        text = stringResource(R.string.pref_decoder_advanced_rendering_gpu_load_hint),
                        color = MaterialTheme.colorScheme.outline,
                        style = MaterialTheme.typography.bodySmall,
                      )
                      Text(
                        text = "github.com/bloc97/Anime4K",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodySmall,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier.clickable {
                          val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/bloc97/Anime4K"))
                          context.startActivity(intent)
                        }
                      )
                    }
                  },
                )
              }

              GroupedPreferenceCard(
                color = cardColor, tonalElevation = 0.dp,
                position = GroupPosition.LAST,
                highlightKey = "HDR-to-SDR Tone Mapping (hdr-toys)",
              ) {
                Column {
                  SwitchPreference(
                    value = enableHdrToys,
                    onValueChange = { enabled ->
                      preferences.enableHdrToys.set(enabled)
                      if (enabled) {
                        preferences.gpuNext.set(true)
                        preferences.enableAnime4K.set(false)
                      }
                    },
                    title = { Text("HDR-to-SDR Tone Mapping (hdr-toys)") },
                    summary = {
                      Column {
                        Text(
                          "Apply high quality GLSL shaders for HDR-to-SDR conversion. Requires gpu-next.",
                          color = MaterialTheme.colorScheme.outline,
                        )
                        Text(
                          text = stringResource(R.string.pref_decoder_advanced_rendering_gpu_load_hint),
                          color = MaterialTheme.colorScheme.outline,
                          style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                          text = "github.com/natural-harmonia-gropius/hdr-toys",
                          color = MaterialTheme.colorScheme.primary,
                          style = MaterialTheme.typography.bodySmall,
                          textDecoration = TextDecoration.Underline,
                          modifier = Modifier.clickable {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/natural-harmonia-gropius/hdr-toys"))
                            context.startActivity(intent)
                          }
                        )
                      }
                    },
                  )

                  if (enableHdrToys) {
                    val toneMapping by preferences.hdrToysToneMapping.collectAsState()
                    val currentTone = runCatching { HdrToysManager.ToneMapping.valueOf(toneMapping) }.getOrDefault(HdrToysManager.ToneMapping.ASTRA)
                    ListPreference(
                      value = currentTone,
                      onValueChange = { preferences.hdrToysToneMapping.set(it.name) },
                      values = HdrToysManager.ToneMapping.entries,
                      title = { Text("  Tone Mapping Algorithm") },
                      summary = {
                        Text(
                          "  " + currentTone.name,
                          color = MaterialTheme.colorScheme.outline,
                        )
                      }
                    )

                    val gamutMapping by preferences.hdrToysGamutMapping.collectAsState()
                    val currentGamut = runCatching { HdrToysManager.GamutMapping.valueOf(gamutMapping) }.getOrDefault(HdrToysManager.GamutMapping.BOTTOSSON)
                    ListPreference(
                      value = currentGamut,
                      onValueChange = { preferences.hdrToysGamutMapping.set(it.name) },
                      values = HdrToysManager.GamutMapping.entries,
                      title = { Text("  Gamut Mapping Algorithm") },
                      summary = {
                        Text(
                          "  " + currentGamut.name,
                          color = MaterialTheme.colorScheme.outline,
                        )
                      }
                    )
                  }
                }
              }
            }
          }

          item {
            PreferenceSectionHeader(title = stringResource(R.string.pref_decoder_advanced_rendering_reset_section))
          }

          item {
            GroupedListColumn {
              GroupedPreferenceCard(
                color = cardColor, tonalElevation = 0.dp,
                position = GroupPosition.ONLY,
                highlightKey = R.string.pref_decoder_advanced_rendering_reset_title,
              ) {
                Preference(
                  title = { Text(stringResource(R.string.pref_decoder_advanced_rendering_reset_title)) },
                  summary = {
                    Text(
                      stringResource(R.string.pref_decoder_advanced_rendering_reset_summary),
                      color = MaterialTheme.colorScheme.outline,
                    )
                  },
                  onClick = { showResetConfirm = true },
                )
              }
            }
          }
        }
      }
    }

    if (showResetConfirm) {
      AlertDialog(
        onDismissRequest = { showResetConfirm = false },
        title = { Text(stringResource(R.string.pref_decoder_advanced_rendering_reset_title)) },
        text = { Text(stringResource(R.string.pref_decoder_advanced_rendering_reset_summary)) },
        confirmButton = {
          TextButton(onClick = {
            showResetConfirm = false
            preferences.resetAdvanced()
          }) {
            Text(stringResource(R.string.generic_reset))
          }
        },
        dismissButton = {
          TextButton(onClick = { showResetConfirm = false }) {
            Text(stringResource(R.string.generic_cancel))
          }
        },
      )
    }
  }
}
