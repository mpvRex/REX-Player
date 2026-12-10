package xyz.mpv.rex.preferences

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore

class AppearancePreferencesProfileTest {

  private class InMemoryPreference(
    private val key: String,
    private val defaultValue: Any?,
    private val storage: MutableMap<String, Any?>,
  ) : Preference<Any?> {
    private val flow = MutableStateFlow(get())

    override fun key(): String = key
    override fun get(): Any? = if (storage.containsKey(key)) storage[key] else defaultValue
    override fun set(value: Any?) {
      storage[key] = value
      flow.value = value
    }
    override fun isSet(): Boolean = storage.containsKey(key)
    override fun delete() {
      storage.remove(key)
      flow.value = defaultValue
    }
    override fun defaultValue(): Any? = defaultValue
    override fun changes(): Flow<Any?> = flow.asStateFlow()
    override fun stateIn(scope: CoroutineScope) = flow.asStateFlow()

    @Suppress("UNCHECKED_CAST")
    fun <T> typed(): Preference<T> = this as Preference<T>
  }

  private class InMemoryPreferenceStore : PreferenceStore {
    private val storage = mutableMapOf<String, Any?>()

    override fun getString(key: String, defaultValue: String): Preference<String> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<String>)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Long>)

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Int>)

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Float>)

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Boolean>)

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
      @Suppress("UNCHECKED_CAST")
      (InMemoryPreference(key, defaultValue, storage) as Preference<Set<String>>)

    override fun <T> getObject(
      key: String,
      defaultValue: T,
      serializer: (T) -> String,
      deserializer: (String) -> T,
    ): Preference<T> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<T>)

    override fun getAll(): Map<String, *> = storage
  }

  private fun layoutWith(button: PlayerButton): PlayerLayout =
    PlayerLayout(
      mapOf(
        LayoutRegion.TOP_RIGHT to
          RegionLayout(listOf(LayoutNode.Button(button = button))),
      ),
    )

  private fun AppearancePreferences.allLiveButtons(): List<PlayerButton> =
    LayoutRegion.all.flatMap { playerLayout()[it].allButtons() }

  @Test
  fun activeProfile_defaultsToFirst_andEmptySlotKeepsLiveLayout() {
    val preferences = AppearancePreferences(InMemoryPreferenceStore())
    preferences.setPlayerLayout(layoutWith(PlayerButton.MORE_OPTIONS))

    assertEquals(1, preferences.activePlayerLayoutProfile.get())
    assertTrue(preferences.switchPlayerLayoutProfile(2))
    assertEquals(2, preferences.activePlayerLayoutProfile.get())
    assertEquals(
      listOf(PlayerButton.MORE_OPTIONS),
      preferences.playerLayout()[LayoutRegion.TOP_RIGHT].allButtons(),
    )
  }

  @Test
  fun switchingProfiles_isolatesLayoutAndStyle_likePasteRoundTrip() {
    val preferences = AppearancePreferences(InMemoryPreferenceStore())
    preferences.setPlayerLayout(layoutWith(PlayerButton.MORE_OPTIONS))
    preferences.setControlStyle(ControlStyle.Default.copy(cornerRadiusDp = 4f))

    // Profile 2 starts from profile 1's layout, then diverges.
    assertTrue(preferences.switchPlayerLayoutProfile(2))
    preferences.setPlayerLayout(layoutWith(PlayerButton.PLAYLIST))
    preferences.setControlStyle(ControlStyle.Default.copy(cornerRadiusDp = 12f))

    // Back to profile 1: its layout and style are restored, profile 2's button is gone.
    assertTrue(preferences.switchPlayerLayoutProfile(1))
    assertEquals(
      listOf(PlayerButton.MORE_OPTIONS),
      preferences.playerLayout()[LayoutRegion.TOP_RIGHT].allButtons(),
    )
    assertFalse(preferences.allLiveButtons().contains(PlayerButton.PLAYLIST))
    assertEquals(4f, preferences.currentControlStyle().cornerRadiusDp, 0.001f)

    // And forward again: profile 2 kept its own edits.
    assertTrue(preferences.switchPlayerLayoutProfile(2))
    assertEquals(
      listOf(PlayerButton.PLAYLIST),
      preferences.playerLayout()[LayoutRegion.TOP_RIGHT].allButtons(),
    )
    assertEquals(12f, preferences.currentControlStyle().cornerRadiusDp, 0.001f)
  }

  @Test
  fun switchingToActiveOrOutOfRangeProfile_coercesWithoutLosingLayout() {
    val preferences = AppearancePreferences(InMemoryPreferenceStore())
    preferences.setPlayerLayout(layoutWith(PlayerButton.MORE_OPTIONS))

    assertTrue(preferences.switchPlayerLayoutProfile(1))
    assertEquals(1, preferences.activePlayerLayoutProfile.get())

    assertTrue(preferences.switchPlayerLayoutProfile(99))
    assertEquals(AppearancePreferences.PLAYER_LAYOUT_PROFILE_COUNT, preferences.activePlayerLayoutProfile.get())
    assertEquals(
      listOf(PlayerButton.MORE_OPTIONS),
      preferences.playerLayout()[LayoutRegion.TOP_RIGHT].allButtons(),
    )
  }
}
