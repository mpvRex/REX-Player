package xyz.mpv.rex.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.preferences.AudioChannels
import xyz.mpv.rex.ui.player.managers.AudioFilterLabels
import xyz.mpv.rex.ui.player.managers.AudioFilterManager

class AudioFilterManagerTest {

  private class FakeMpvAudioChain {
    val filters = mutableListOf<String>()
    val properties = mutableMapOf<String, String>()
    val commands = mutableListOf<List<String>>()
    val setPropertyCalls = mutableListOf<Pair<String, String>>()

    fun currentAf(): String = filters.joinToString(",")

    fun setProperty(prop: String, value: String) {
      setPropertyCalls.add(prop to value)
      properties[prop] = value
    }

    fun execute(cmd: Array<out String>) {
      val list = cmd.toList()
      commands.add(list)
      if (list.size == 3 && list[0] == "af") {
        val op = list[1]
        val arg = list[2]
        val label = arg.substringBefore(":")
        when (op) {
          "pre" -> {
            val idx = filters.indexOfFirst { it.substringBefore(":") == label }
            if (idx >= 0) filters[idx] = arg else filters.add(0, arg)
          }
          "add" -> {
            val idx = filters.indexOfFirst { it.substringBefore(":") == label }
            if (idx >= 0) filters[idx] = arg else filters.add(arg)
          }
          "remove" -> {
            filters.removeAll { it.substringBefore(":") == label }
          }
        }
      }
    }
  }

  @Test
  fun `skip silence is prepended before dynaudnorm and reverse stereo and toggles independently`() {
    val mpv = FakeMpvAudioChain()
    val manager = AudioFilterManager(
      canAccessMpv = { true },
      getPropertyString = { if (it == "af") mpv.currentAf() else mpv.properties[it] },
      setPropertyString = mpv::setProperty,
      executeCommand = mpv::execute,
    )

    manager.syncFromPreferences(
      volumeNormalization = true,
      audioChannels = AudioChannels.ReverseStereo,
      skipSilenceEnabled = true,
    )

    // Skip silence must sit upstream of dynaudnorm so normalization does not defeat threshold detection.
    assertEquals(3, mpv.filters.size)
    assertEquals(AudioFilterLabels.SKIP_SILENCE_FILTER_SPEC, mpv.filters[0])
    assertEquals(AudioFilterLabels.DYNAUDNORM_FILTER_SPEC, mpv.filters[1])
    assertEquals(AudioFilterLabels.REVERSE_STEREO_FILTER_SPEC, mpv.filters[2])

    // Never writes raw "af" property directly.
    assertFalse(mpv.setPropertyCalls.any { it.first == "af" })

    // Switching audio channels away from ReverseStereo keeps both skip silence and dynaudnorm.
    manager.setAudioChannels(AudioChannels.Stereo)
    assertEquals("stereo", mpv.properties["audio-channels"])
    assertEquals(
      listOf(AudioFilterLabels.SKIP_SILENCE_FILTER_SPEC, AudioFilterLabels.DYNAUDNORM_FILTER_SPEC),
      mpv.filters,
    )
    assertFalse(mpv.setPropertyCalls.any { it.first == "af" })

    // Disabling skip silence leaves dynaudnorm intact.
    manager.setSkipSilence(false)
    assertEquals(listOf(AudioFilterLabels.DYNAUDNORM_FILTER_SPEC), mpv.filters)

    // Disabling dynaudnorm leaves filter chain empty.
    manager.setVolumeNormalization(false)
    assertTrue(mpv.filters.isEmpty())
  }

  @Test
  fun `enabling already-attached skip silence or dynaudnorm does not reissue redundant filter commands`() {
    val mpv = FakeMpvAudioChain()
    val manager = AudioFilterManager(
      canAccessMpv = { true },
      getPropertyString = { if (it == "af") mpv.currentAf() else mpv.properties[it] },
      setPropertyString = mpv::setProperty,
      executeCommand = mpv::execute,
    )

    manager.setVolumeNormalization(true)
    manager.setSkipSilence(true)
    val countAfterFirst = mpv.commands.size

    manager.setVolumeNormalization(true)
    manager.setSkipSilence(true)
    assertEquals(countAfterFirst, mpv.commands.size)
  }

  @Test
  fun `canAccessMpv false blocks all native commands and property writes`() {
    val mpv = FakeMpvAudioChain()
    val manager = AudioFilterManager(
      canAccessMpv = { false },
      getPropertyString = { mpv.currentAf() },
      setPropertyString = mpv::setProperty,
      executeCommand = mpv::execute,
    )

    manager.syncFromPreferences(
      volumeNormalization = true,
      audioChannels = AudioChannels.ReverseStereo,
      skipSilenceEnabled = true,
    )
    manager.clearManagedFilters()

    assertTrue(mpv.commands.isEmpty())
    assertTrue(mpv.setPropertyCalls.isEmpty())
  }

  @Test
  fun `reverse stereo sets audio-channels to AutoSafe value without overwriting global af`() {
    val mpv = FakeMpvAudioChain()
    mpv.filters.add("@user_eq:equalizer=f=1000:width_type=o:w=1:g=3")
    val manager = AudioFilterManager(
      canAccessMpv = { true },
      getPropertyString = { if (it == "af") mpv.currentAf() else mpv.properties[it] },
      setPropertyString = mpv::setProperty,
      executeCommand = mpv::execute,
    )

    manager.setAudioChannels(AudioChannels.ReverseStereo)

    assertEquals(AudioChannels.AutoSafe.value, mpv.properties[AudioChannels.AutoSafe.property])
    assertTrue(mpv.filters.contains("@user_eq:equalizer=f=1000:width_type=o:w=1:g=3"))
    assertTrue(mpv.filters.contains(AudioFilterLabels.REVERSE_STEREO_FILTER_SPEC))
    assertFalse(mpv.setPropertyCalls.any { it.first == "af" })
  }
}
