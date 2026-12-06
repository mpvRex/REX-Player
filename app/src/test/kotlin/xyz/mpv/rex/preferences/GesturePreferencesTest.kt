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

class GesturePreferencesTest {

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

    @Suppress("UNCHECKED_CAST")
    private fun bool(key: String, defaultValue: Boolean) =
      InMemoryPreference(key, defaultValue, storage).typed<Boolean>()

    override fun getString(key: String, defaultValue: String): Preference<String> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<String>)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Long>)

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Int>)

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Float>)

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
      bool(key, defaultValue)

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<Set<String>>)

    override fun <T> getObject(
      key: String,
      defaultValue: T,
      serializer: (T) -> String,
      deserializer: (String) -> T,
    ): Preference<T> =
      @Suppress("UNCHECKED_CAST") (InMemoryPreference(key, defaultValue, storage) as Preference<T>)

    override fun getAll(): Map<String, *> = storage
  }

  /**
   * On by default on purpose: with the More button removed from the player layout this gesture is
   * the only way back into the More sheet, so defaulting it off would ship a trap.
   */
  @Test
  fun fourFingerTapOpensMoreSheet_defaultsToTrue_andPersistsChanges() {
    val preferences = GesturePreferences(InMemoryPreferenceStore())

    assertTrue(preferences.fourFingerTapOpensMoreSheet.get())

    preferences.fourFingerTapOpensMoreSheet.set(false)
    assertFalse(preferences.fourFingerTapOpensMoreSheet.get())

    preferences.fourFingerTapOpensMoreSheet.delete()
    assertTrue(preferences.fourFingerTapOpensMoreSheet.get())
  }

  @Test
  fun fourFingerTapOpensMoreSheet_usesItsOwnKey() {
    val preferences = GesturePreferences(InMemoryPreferenceStore())

    assertEquals("four_finger_tap_opens_more_sheet", preferences.fourFingerTapOpensMoreSheet.key())
    assertEquals(true, preferences.fourFingerTapOpensMoreSheet.defaultValue())
  }
}
