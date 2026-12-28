package xyz.mpv.rex.domain.ytdl

import android.os.Bundle
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.domain.ytdl.ipc.YtdlIpcConverter
import xyz.mpv.rex.domain.ytdl.model.StreamExtractionOptions
import xyz.mpv.rex.preferences.AdvancedPreferences
import xyz.mpv.rex.preferences.YtdlPreferences
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore

class MpvYtdlConfigTest {

  private class InMemoryPreference<T>(
    private val key: String,
    private val defaultValue: T,
    private val storage: MutableMap<String, Any?>,
  ) : Preference<T> {
    private val flow = MutableStateFlow(get())

    override fun key(): String = key

    @Suppress("UNCHECKED_CAST")
    override fun get(): T = if (storage.containsKey(key)) storage[key] as T else defaultValue

    override fun set(value: T) {
      storage[key] = value
      flow.value = value
    }

    override fun isSet(): Boolean = storage.containsKey(key)

    override fun delete() {
      storage.remove(key)
      flow.value = defaultValue
    }

    override fun defaultValue(): T = defaultValue
    override fun changes(): Flow<T> = flow.asStateFlow()
    override fun stateIn(scope: CoroutineScope) = flow.asStateFlow()
  }

  private class InMemoryPreferenceStore : PreferenceStore {
    private val storage = mutableMapOf<String, Any?>()

    override fun getString(key: String, defaultValue: String): Preference<String> =
      InMemoryPreference(key, defaultValue, storage)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
      InMemoryPreference(key, defaultValue, storage)

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
      InMemoryPreference(key, defaultValue, storage)

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
      InMemoryPreference(key, defaultValue, storage)

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
      InMemoryPreference(key, defaultValue, storage)

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
      InMemoryPreference(key, defaultValue, storage)

    override fun <T> getObject(
      key: String,
      defaultValue: T,
      serializer: (T) -> String,
      deserializer: (String) -> T,
    ): Preference<T> = InMemoryPreference(key, defaultValue, storage)

    override fun getAll(): Map<String, *> = storage
  }

  @Test
  fun `parses issue 531 ytdl-raw-options preserving commas inside quotes`() {
    val conf = """
      ytdl-raw-options=force-ipv4=,format-sort="+size,+res,+br",sub-langs="en.*,-.*-orig,-live_chat",write-subs=,write-auto-subs=
    """.trimIndent()

    val parsed = MpvYtdlConfigParser.parse(conf)

    assertNull(parsed.format)
    assertEquals(
      listOf(
        "force-ipv4" to "",
        "format-sort" to "+size,+res,+br",
        "sub-langs" to "en.*,-.*-orig,-live_chat",
        "write-subs" to "",
        "write-auto-subs" to "",
      ),
      parsed.rawOptions,
    )
    assertEquals(true, MpvYtdlConfigParser.resolveWriteSubs(parsed))
    assertEquals(true, MpvYtdlConfigParser.resolveWriteAutoSubs(parsed))
    assertNull(MpvYtdlConfigParser.resolveGeoBypass(parsed))
  }

  @Test
  fun `custom format selector overrides non-auto resolution preference`() {
    val store = InMemoryPreferenceStore()
    val advanced = AdvancedPreferences(store)
    val ytdl = YtdlPreferences(store, advanced)
    val customSelector =
      "bv*[height>=144]+ba[format_note*=original][format_id!$=-drc]/bv*[height>=144]+ba[format_id!$=-drc]/b[height>=144]/b"

    ytdl.qualityPreference.set("1080")
    ytdl.customFormat.set(customSelector)

    val options = ytdl.buildExtractionOptions()
    assertEquals(customSelector, options.format)
    assertTrue(ytdl.hasFormatOverride())
    assertFalse(ytdl.hasMpvConfFormatOverride())
  }

  @Test
  fun `mpv conf format takes precedence over custom format selector and resolution preference`() {
    val store = InMemoryPreferenceStore()
    val advanced = AdvancedPreferences(store)
    val ytdl = YtdlPreferences(store, advanced)

    ytdl.qualityPreference.set("720")
    ytdl.customFormat.set("best[height<=480]")
    advanced.mpvConf.set("""ytdl-format="bv*+ba/b" # preferred""")

    assertEquals("bv*+ba/b", ytdl.buildExtractionOptions().format)
    assertTrue(ytdl.hasMpvConfFormatOverride())

    // format inside ytdl-raw-options takes priority over ytdl-format
    advanced.mpvConf.set(
      """
        ytdl-format="bv*+ba/b"
        ytdl-raw-options=format="bv*[height<=360]+ba/b",force-ipv4=
      """.trimIndent(),
    )
    assertEquals("bv*[height<=360]+ba/b", ytdl.buildExtractionOptions().format)
  }

  @Test
  fun `mpv conf raw options override typed preferences including clearing proxy`() {
    val store = InMemoryPreferenceStore()
    val advanced = AdvancedPreferences(store)
    val ytdl = YtdlPreferences(store, advanced)

    ytdl.proxy.set("http://pref-proxy:8080")
    ytdl.customUserAgent.set("PrefAgent/1.0")
    ytdl.geoBypass.set(true)
    advanced.mpvConf.set(
      """
        ytdl-raw-options=proxy=,user-agent="MpvAgent/2.0",referer="https://example.com/",no-geo-bypass=,extractor-args="youtube:player_client=web"
      """.trimIndent(),
    )

    val options = ytdl.buildExtractionOptions()
    assertNull(options.proxy)
    assertEquals("MpvAgent/2.0", options.userAgent)
    assertEquals("https://example.com/", options.referer)
    assertEquals("youtube:player_client=web", options.extractorArgs)
    assertFalse(options.geoBypass)
  }

  @Test
  fun `handles list modifiers, quoting, comments, and ignores non-default profiles`() {
    val conf = """
      # global settings
      --ytdl-format='bv*+ba/b'
      ytdl-raw-options=force-ipv4=,proxy="http://a:1"
      ytdl-raw-options-append=sub-langs=en,ja
      ytdl-raw-options-pre=no-check-certificates=
      ytdl-raw-options-del=proxy
      ytdl-raw-options-add="retries=5,socket-timeout=10"

      [hdr-toys]
      profile-cond=true
      ytdl-format=worst
      ytdl-raw-options-clr=

      [default]
      ytdl-raw-options-append=extractor-args=%18%youtube:lang=en-US
    """.trimIndent()

    val parsed = MpvYtdlConfigParser.parse(conf)

    assertEquals("bv*+ba/b", parsed.format)
    assertEquals(
      listOf(
        "no-check-certificates" to "",
        "force-ipv4" to "",
        "sub-langs" to "en,ja",
        "retries" to "5",
        "socket-timeout" to "10",
        "extractor-args" to "youtube:lang=en-US",
      ),
      parsed.rawOptions,
    )
  }

  @Test
  fun `filterSubtitlesByLangs matches issue 531 rules and handles negative-only and invalid regex`() {
    val tracks = linkedMapOf(
      "en" to "https://example.com/en.vtt",
      "en-US" to "https://example.com/en-US.vtt",
      "en-orig" to "https://example.com/en-orig.vtt",
      "fr" to "https://example.com/fr.vtt",
      "live_chat" to "https://example.com/chat.json",
    )

    assertEquals(
      mapOf(
        "en" to "https://example.com/en.vtt",
        "en-US" to "https://example.com/en-US.vtt",
      ),
      MpvYtdlConfigParser.filterSubtitlesByLangs(tracks, "en.*,-.*-orig,-live_chat"),
    )
    assertEquals(
      setOf("en", "en-US", "en-orig", "fr"),
      MpvYtdlConfigParser.filterSubtitlesByLangs(tracks, "-live_chat").keys,
    )
    assertEquals(
      setOf("en", "en-US", "en-orig", "fr"),
      MpvYtdlConfigParser.filterSubtitlesByLangs(tracks, "all,-live_chat").keys,
    )
    assertEquals(
      mapOf("en" to "https://example.com/en.vtt"),
      MpvYtdlConfigParser.filterSubtitlesByLangs(tracks, "[invalid,en"),
    )
  }

  @Test
  fun `outer double-quoted ytdl-raw-options unescapes inner quotes properly`() {
    val conf = "ytdl-raw-options=\"force-ipv4=,format-sort=\\\"+size,+res,+br\\\"\""
    val parsed = MpvYtdlConfigParser.parse(conf)

    assertEquals(
      listOf(
        "force-ipv4" to "",
        "format-sort" to "+size,+res,+br",
      ),
      parsed.rawOptions,
    )
  }

  @Test
  fun `toOptionsBundle serializes rawOptions as opt_raw_options_json`() {
    val captured = mutableMapOf<String, Any?>()
    val options = StreamExtractionOptions(
      format = "bv*+ba/b",
      rawOptions = listOf(
        "force-ipv4" to "",
        "format-sort" to "+size,+res,+br",
      ),
    )

    // Bundle is stubbed on JVM; intercept constructor calls via mockkConstructor.
    io.mockk.mockkConstructor(Bundle::class)
    try {
      every { anyConstructed<Bundle>().putString(any(), any()) } answers {
        captured[firstArg()] = secondArg<String?>()
      }
      every { anyConstructed<Bundle>().putBoolean(any(), any()) } answers {
        captured[firstArg()] = secondArg<Boolean>()
      }
      every { anyConstructed<Bundle>().putInt(any(), any()) } answers {
        captured[firstArg()] = secondArg<Int>()
      }

      YtdlIpcConverter.toOptionsBundle(options)

      assertEquals("bv*+ba/b", captured["opt_format"])
      val arr = JSONArray(captured["opt_raw_options_json"] as String)
      assertEquals(2, arr.length())
      assertEquals("force-ipv4", arr.getJSONObject(0).getString("k"))
      assertEquals("", arr.getJSONObject(0).getString("v"))
      assertEquals("format-sort", arr.getJSONObject(1).getString("k"))
      assertEquals("+size,+res,+br", arr.getJSONObject(1).getString("v"))
    } finally {
      io.mockk.unmockkConstructor(Bundle::class)
    }
  }
}
