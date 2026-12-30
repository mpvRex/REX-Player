package xyz.mpv.rex.ui.player

import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import xyz.mpv.rex.R
import xyz.mpv.rex.database.entities.BookmarkEntity
import xyz.mpv.rex.preferences.AudioChannels
import xyz.mpv.rex.preferences.AudioPreferences
import xyz.mpv.rex.preferences.DecoderPreferences
import xyz.mpv.rex.preferences.GesturePreferences
import xyz.mpv.rex.preferences.PlayerPreferences
import xyz.mpv.rex.preferences.SubtitlesPreferences
import xyz.mpv.rex.repository.wyzie.WyzieSearchRepository
import xyz.mpv.rex.repository.wyzie.WyzieSubtitle
import xyz.mpv.rex.utils.media.ChecksumUtils
import xyz.mpv.rex.utils.media.MediaInfoParser
import `is`.xyz.mpv.MPVLib
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import xyz.mpv.rex.utils.storage.FileTypeUtils
import androidx.documentfile.provider.DocumentFile
import xyz.mpv.rex.domain.ytdl.model.VideoQuality
import xyz.mpv.rex.preferences.AdvancedPreferences
import xyz.mpv.rex.ui.browser.miniplayer.MiniPlayerStateManager
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty
import `is`.xyz.mpv.skipsilence.AudioEnvelopeScanner
import `is`.xyz.mpv.skipsilence.NativeSkipSilenceBridge
import `is`.xyz.mpv.skipsilence.ScanTarget
import `is`.xyz.mpv.skipsilence.SkipSilenceConfig
import `is`.xyz.mpv.skipsilence.SkipSilenceController
import `is`.xyz.mpv.skipsilence.SkipSilenceFallbackReason
import `is`.xyz.mpv.skipsilence.SkipSilenceMode
import `is`.xyz.mpv.skipsilence.SkipSilenceSource
import `is`.xyz.mpv.skipsilence.SkipSilenceTimeTracker
import `is`.xyz.mpv.skipsilence.SubtitleCueScanner
import `is`.xyz.mpv.skipsilence.SubtitleGapFilter
import `is`.xyz.mpv.skipsilence.SubtitleScanTarget
import `is`.xyz.mpv.skipsilence.SubtitleTrackStatus
import `is`.xyz.mpv.skipsilence.isLocallyScannableUri
import xyz.mpv.rex.ui.player.managers.AudioFilterManager
import xyz.mpv.rex.ui.player.managers.CustomButtonManager
import xyz.mpv.rex.ui.player.managers.BookmarkManager
import xyz.mpv.rex.ui.player.managers.PlaybackManager
import xyz.mpv.rex.ui.player.managers.PlaybackSpeedController
import xyz.mpv.rex.ui.player.managers.PlayerGestureManager
import xyz.mpv.rex.ui.player.managers.PlayerSnapshotManager
import xyz.mpv.rex.ui.player.managers.PlaylistManager
import xyz.mpv.rex.database.repository.UserStatisticsRepository
import xyz.mpv.rex.ui.player.managers.SubtitleManager
import xyz.mpv.rex.ui.player.managers.TrackManager
import xyz.mpv.rex.ui.player.managers.VideoFlipFilterManager
import xyz.mpv.rex.ui.player.controls.components.sheets.ChapterSheetItem
import xyz.mpv.rex.ui.player.controls.components.sheets.activeChapterSheetItem
import xyz.mpv.rex.ui.player.controls.components.sheets.mergeChapterSheetItems
import xyz.mpv.rex.ui.player.controls.components.sheets.nextChapterSheetItem


enum class RepeatMode {
  OFF,      // No repeat
  ONE,      // Repeat current file
  ALL       // Repeat all (playlist)
}

class PlayerViewModelProviderFactory(
  private val host: PlayerHost,
) : ViewModelProvider.Factory {
  override fun <T : ViewModel> create(
    modelClass: Class<T>,
    extras: CreationExtras,
  ): T {
    if (modelClass.isAssignableFrom(PlayerViewModel::class.java)) {
      @Suppress("UNCHECKED_CAST")
      return PlayerViewModel(host) as T
    }
    throw IllegalArgumentException("Unknown ViewModel class")
  }
}

@Suppress("TooManyFunctions")
class PlayerViewModel(
  private val host: PlayerHost,
) : ViewModel(),
  KoinComponent {
  private val playerPreferences: PlayerPreferences by inject()
  private val decoderPreferences: DecoderPreferences by inject()
  private val gesturePreferences: GesturePreferences by inject()
  private val audioPreferences: AudioPreferences by inject()
  private val subtitlesPreferences: SubtitlesPreferences by inject()
  private val advancedPreferences: AdvancedPreferences by inject()
  private val json: Json by inject()
  private val playbackStateRepository: xyz.mpv.rex.domain.playbackstate.repository.PlaybackStateRepository by inject()
  private val recentlyPlayedRepository: xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository by inject()
  private val wyzieRepository: WyzieSearchRepository by inject()
  private val userStatisticsRepository: UserStatisticsRepository by inject()

  private val browserPreferences: xyz.mpv.rex.preferences.BrowserPreferences by inject()
  private val miniPlayerStateManager: MiniPlayerStateManager by inject()

  // Cache the application context to prevent leaking the Activity context
  private val appContext = host.context.applicationContext
  
  /**
   * Manager for playlist state and logic.
   */
  private val _playlistManager = PlaylistManager()
  val playlistManager: PlaylistManager get() = _playlistManager

  /**
   * Manager for subtitle state and operations.
   */
  private val _subtitleManager = SubtitleManager(
    context = appContext,
    wyzieRepository = wyzieRepository,
    subtitlesPreferences = subtitlesPreferences,
    scope = viewModelScope,
    onShowToast = { showToast(it) }
  )
  val subtitleManager: SubtitleManager get() = _subtitleManager

  /**
   * Manager for history tracking and position saving.
   */
  private val _historyManager = xyz.mpv.rex.utils.history.HistoryManager(
    context = appContext,
    recentlyPlayedRepository = recentlyPlayedRepository,
    playbackStateRepository = playbackStateRepository,
    advancedPreferences = advancedPreferences,
    scope = viewModelScope
  )
  val historyManager: xyz.mpv.rex.utils.history.HistoryManager get() = _historyManager

  /**
   * Manager for custom user-defined buttons.
   */
  private val _customButtonManager = CustomButtonManager(
    context = appContext,
    playerPreferences = playerPreferences,
    advancedPreferences = advancedPreferences,
    json = json,
    scope = viewModelScope
  )
  val customButtonManager: CustomButtonManager get() = _customButtonManager

  /**
   * Manager for playback operations (seeking, speed).
   */
  private val _playbackManager: PlaybackManager by inject()
  val playbackManager: PlaybackManager get() = _playbackManager

  /**
   * Manager for audio and subtitle tracks.
   */
  private val _trackManager = TrackManager(
    subtitlesPreferences = subtitlesPreferences,
    playbackManager = _playbackManager,
    scope = viewModelScope,
    onShowToast = { showToast(it) },
    resolveUri = { it.resolveUri(host.context) },
    onPreciseDurationChanged = { _preciseDuration.value = it }
  )
  val trackManager: TrackManager get() = _trackManager

  /**
   * Manager for snapshots and screenshots.
   */
  private val _snapshotManager by lazy {
    PlayerSnapshotManager(playerPreferences)
  }
  val snapshotManager: PlayerSnapshotManager get() = _snapshotManager

  /**
   * Manager for touch gestures, double-tap seek, and gesture action mapping.
   */
  private val _gestureManager by lazy {
    PlayerGestureManager(
      gesturePreferences = gesturePreferences,
      playerPreferences = playerPreferences,
      playbackManager = _playbackManager,
      scope = viewModelScope,
      getPosition = { pos },
      getDuration = { duration },
      onSeekTo = { seekTo(it) },
      onSeekBy = { seekBy(it) },
      onShowSeekBar = { showSeekBar() },
      onPauseUnpause = { pauseUnpause() },
      onPlayNext = { playNext() },
      onPlayPrevious = { playPrevious() },
    )
  }
  val gestureManager: PlayerGestureManager get() = _gestureManager

  // Subtitle state delegates
  val isDownloadingSub = _subtitleManager.isDownloadingSub
  val isSearchingSub = _subtitleManager.isSearchingSub
  val isOnlineSectionExpanded = _subtitleManager.isOnlineSectionExpanded
  val wyzieSearchResults = _subtitleManager.wyzieSearchResults
  val mediaSearchResults = _subtitleManager.mediaSearchResults
  val isSearchingMedia = _subtitleManager.isSearchingMedia
  val selectedTvShow = _subtitleManager.selectedTvShow
  val isFetchingTvDetails = _subtitleManager.isFetchingTvDetails
  val selectedSeason = _subtitleManager.selectedSeason
  val seasonEpisodes = _subtitleManager.seasonEpisodes
  val isFetchingEpisodes = _subtitleManager.isFetchingEpisodes
  val selectedEpisode = _subtitleManager.selectedEpisode

  // Playlist items for the playlist sheet
  private val _playlistItems = kotlinx.coroutines.flow.MutableStateFlow<List<xyz.mpv.rex.ui.player.controls.components.sheets.PlaylistItem>>(emptyList())
  val playlistItems: kotlinx.coroutines.flow.StateFlow<List<xyz.mpv.rex.ui.player.controls.components.sheets.PlaylistItem>> = _playlistItems.asStateFlow()

  fun toggleOnlineSection() = _subtitleManager.toggleOnlineSection()

  // Cache for video metadata to avoid re-extracting — LruCache handles bounds + thread-safety
  private val metadataCache = object : android.util.LruCache<String, Pair<String, String>>(100) {}

  private fun updateMetadataCache(key: String, value: Pair<String, String>) {
    metadataCache.put(key, value)
  }

  // MPV properties with efficient collection
  val paused by MPVLib.propBoolean["pause"].collectAsState(viewModelScope)
  val pos by MPVLib.propInt["time-pos"].collectAsState(viewModelScope)
  private val _mpvDuration by MPVLib.propInt["duration"].collectAsState(viewModelScope)
  val duration: Int?
    get() = if (_trackManager.isExternalAudioActive) {
      _trackManager.primaryVideoDuration.value?.toInt()
    } else {
      _preciseDuration.value.takeIf { it > 0f }?.toInt() ?: _mpvDuration.takeIf { !_isLoadingFile.value }
    }

  // External audio state and duration tracking
  val externalAudioTracks: List<String>
    get() = _trackManager.externalAudioTracks

  val primaryVideoDuration: StateFlow<Double?> = _trackManager.primaryVideoDuration

  private val _externalAudioEofEvent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  val externalAudioEofEvent = _externalAudioEofEvent.asSharedFlow()

  // High-precision position and duration for smooth seekbar
  private val _precisePosition = MutableStateFlow(0f)
  val precisePosition = _precisePosition.asStateFlow()

  /**
   * True between asking mpv to load a file and mpv reporting it loaded.
   *
   * mpv keeps answering `time-pos`/`duration` for the *outgoing* file until the new one is open,
   * which on a network stream is seconds rather than milliseconds. Without this gate the seek bar
   * shows the previous video's position and length while the next one buffers.
   */
  private val _isLoadingFile = MutableStateFlow(false)
  val isLoadingFile: StateFlow<Boolean> = _isLoadingFile.asStateFlow()

  /**
   * True while resolving or connecting to a network/web URL before playback starts.
   * Unlike [isLoadingFile], this is false for offline local files so that local video
   * playback does not display a loading indicator.
   */
  private val _isLoadingUrl = MutableStateFlow(false)
  val isLoadingUrl: StateFlow<Boolean> = _isLoadingUrl.asStateFlow()

  private val _isNetworkStream = MutableStateFlow(false)
  val isNetworkStream: StateFlow<Boolean> = _isNetworkStream.asStateFlow()

  private val _preciseDuration = MutableStateFlow(0f)
  val preciseDuration = _preciseDuration.asStateFlow()

  // Audio state
  val currentVolume = MutableStateFlow(host.audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))
  private val volumeBoostCap by MPVLib.propInt["volume-max"].collectAsState(viewModelScope)
  
  // Gesture state delegates
  val isGestureSeeking: StateFlow<Boolean> get() = _gestureManager.isGestureSeeking

  fun setGestureSeeking(isSeeking: Boolean) {
    _gestureManager.setGestureSeeking(isSeeking)
  }

  // Gesture state for vertical bouncing animation
  val isVerticalGestureActive: MutableStateFlow<Boolean> get() = _gestureManager.isVerticalGestureActive

  val maxVolume = host.audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

  val subtitleTracks: StateFlow<List<TrackNode>> =
    observeTracks(json)
      .map { it.filter { t -> t.isSubtitle } }
      .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

  val audioTracks: StateFlow<List<TrackNode>> =
    combine(
      observeTracks(json),
      _trackManager.externalAudioLabels,
    ) { nodes, labels ->
      nodes.asSequence()
        .filter { it.isAudio }
        .map { n ->
          val lbl = n.externalFilename?.let { labels[it] }
          if (lbl.isNullOrBlank()) n else n.copy(title = lbl)
        }
        .toList()
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

  /**
   * Alternate audio languages advertised by the yt-dlp add-on that are NOT yet
   * attached to mpv. They are attached on demand (see [selectAlternateAudio]) so
   * no alternate stream is buffered until the user actually wants it.
   */
  private val _availableAlternateAudio = MutableStateFlow<List<xyz.mpv.rex.domain.ytdl.model.AudioTrack>>(emptyList())
  val availableAlternateAudio: StateFlow<List<xyz.mpv.rex.domain.ytdl.model.AudioTrack>> =
    _availableAlternateAudio.asStateFlow()

  /** Publishes the alternate audio list resolved for the current web stream. */
  fun setAvailableAlternateAudio(tracks: List<xyz.mpv.rex.domain.ytdl.model.AudioTrack>) {
    _availableAlternateAudio.value = tracks
  }

  private var alternateAudioSwitchJob: Job? = null
  private var shouldResumeAfterAudioSwitch: Boolean = false

  /** Attaches and selects an alternate audio language chosen by the user. */
  fun selectAlternateAudio(track: xyz.mpv.rex.domain.ytdl.model.AudioTrack) {
    _availableAlternateAudio.value = _availableAlternateAudio.value.filterNot { it.url == track.url }
    runRemoteAudioSwitch {
      runCatching {
        _trackManager.attachRemoteAudio(track.url, track.label, select = true, lang = track.lang)
      }.onFailure { e ->
        Log.e(TAG, "Error adding remote audio (${track.label ?: track.url})", e)
      }.getOrDefault(false)
    }
  }

  /**
   * Pauses playback, displays the loading indicator, performs [switchAction] (attaching or
   * selecting a remote audio track), resyncs to the current timestamp, and waits for mpv
   * seeking/buffering to settle before resuming if playback was previously running.
   */
  private fun runRemoteAudioSwitch(switchAction: suspend () -> Boolean) {
    val previousJob = alternateAudioSwitchJob
    val wasPlaying = if (previousJob?.isActive == true) {
      shouldResumeAfterAudioSwitch
    } else {
      runCatching { MPVLib.getPropertyBoolean("pause") == false }.getOrDefault(false)
    }
    shouldResumeAfterAudioSwitch = wasPlaying
    previousJob?.cancel()

    var currentJob: Job? = null
    currentJob = viewModelScope.launch(Dispatchers.IO) {
      try {
        _isLoadingUrl.value = true
        if (wasPlaying) {
          runCatching { MPVLib.setPropertyBoolean("pause", true) }
        }

        val shouldResync = switchAction()
        if (!isActive) return@launch

        if (shouldResync) {
          // Align the remote audio stream to the current playback position.
          val timePos = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
          if (timePos != null && timePos > 0.0) {
            runCatching { MPVLib.command("seek", timePos.toString(), "absolute+keyframes") }
          } else {
            runCatching { MPVLib.command("seek", "0", "relative+keyframes") }
          }

          // Give mpv a moment to open/refill the stream and enter seeking/buffering state,
          // then wait until buffering finishes (with a safety timeout).
          delay(250)
          val deadlineMs = System.currentTimeMillis() + 8_000L
          while (isActive && System.currentTimeMillis() < deadlineMs) {
            val isSeeking = runCatching { MPVLib.getPropertyBoolean("seeking") == true }.getOrDefault(false)
            val isPausedForCache = runCatching { MPVLib.getPropertyBoolean("paused-for-cache") == true }.getOrDefault(false)
            if (!isSeeking && !isPausedForCache) {
              break
            }
            delay(60)
          }
        }
      } finally {
        if (alternateAudioSwitchJob === currentJob) {
          _isLoadingUrl.value = false
          val resume = shouldResumeAfterAudioSwitch
          shouldResumeAfterAudioSwitch = false
          if (resume) {
            runCatching { MPVLib.setPropertyBoolean("pause", false) }
          }
        }
      }
    }
    alternateAudioSwitchJob = currentJob
  }

  val chapters: StateFlow<List<dev.vivvvek.seeker.Segment>> =
    observeChapters(json)
      .stateIn(viewModelScope, SharingStarted.Lazily, persistentListOf())

  /**
   * Pins a bookmark at [positionMs] (defaults to the live position) for the current media.
   *
   * The media key is resolved here and now: on a freshly opened player the identifier flow may still
   * be blank when the tap arrives, and a bookmark saved under a blank key would never be found again.
   */
  fun addBookmark(positionMs: Long? = null) {
    val mediaKey = _mediaIdentifier.value.ifBlank { _mediaTitle.value }
    if (mediaKey.isBlank()) {
      playerUpdate.value = PlayerUpdates.ShowText(host.context.getString(R.string.bookmark_needs_media))
      return
    }
    _bookmarkManager.add(mediaKey, positionMs)
  }

  fun renameBookmark(
    id: Long,
    title: String,
  ) = _bookmarkManager.rename(id, title)

  fun deleteBookmark(id: Long) = _bookmarkManager.delete(id)

  /**
   * Seeks to the next chapter or manual bookmark after the current position.
   * Used by double-tap chapter skip so user pins are part of the skip sequence.
   */
  fun seekToNextStop() {
    val position = `is`.xyz.mpv.MPVLib.getPropertyDouble("time-pos") ?: return
    val next = nextChapterSheetItem(
      mergedItems = mergeChapterSheetItems(chapters.value, bookmarks.value),
      currentSeconds = position.toFloat(),
    ) ?: return
    seekToStop(next.startSeconds.toDouble(), next)
    unpause()
  }

  // UI state
  private val _controlsShown = MutableStateFlow(false)
  val controlsShown: StateFlow<Boolean> = _controlsShown.asStateFlow()

  private val _seekBarShown = MutableStateFlow(false)
  val seekBarShown: StateFlow<Boolean> = _seekBarShown.asStateFlow()

  private val _areControlsLocked = MutableStateFlow(false)
  val areControlsLocked: StateFlow<Boolean> = _areControlsLocked.asStateFlow()

  val playerUpdate = MutableStateFlow<PlayerUpdates>(PlayerUpdates.None)

  // Resume playback prompt state (for Ask Every Time mode)
  private val _resumePrompt = MutableStateFlow<ResumePromptData?>(null)
  val resumePrompt: StateFlow<ResumePromptData?> = _resumePrompt.asStateFlow()

  fun showResumePrompt(position: Int, duration: Int = 0) {
    _resumePrompt.value = ResumePromptData(position = position, duration = duration)
  }

  fun clearResumePrompt() {
    _resumePrompt.value = null
  }

  fun dismissResumePrompt() {
    _resumePrompt.value = null
    if (playerPreferences.autoplayOnOpen.get()) {
      host.requestAudioFocus()
      runCatching { MPVLib.setPropertyBoolean("pause", false) }
    }
  }

  fun confirmResume(position: Int) {
    _resumePrompt.value = null
    seekTo(position)
    host.requestAudioFocus()
    runCatching { MPVLib.setPropertyBoolean("pause", false) }
  }

  fun restartFromBeginning() {
    _resumePrompt.value = null
    seekTo(0)
    host.requestAudioFocus()
    runCatching { MPVLib.setPropertyBoolean("pause", false) }
  }

  val isBrightnessSliderShown = MutableStateFlow(false)
  val isVolumeSliderShown = MutableStateFlow(false)
  val volumeSliderTimestamp = MutableStateFlow(0L)
  val brightnessSliderTimestamp = MutableStateFlow(0L)
  val currentBrightness =
    MutableStateFlow(
      runCatching {
        Settings.System
          .getFloat(host.hostContentResolver, Settings.System.SCREEN_BRIGHTNESS)
          .normalize(0f, 255f, 0f, 1f)
      }.getOrElse { 0f },
    )

  // ==================== Layout editor ====================

  private val _isEditingLayout = MutableStateFlow(false)
  val isEditingLayout: StateFlow<Boolean> = _isEditingLayout.asStateFlow()

  /** Whether playback was running when the layout editor opened; used to restore it on exit. */
  private var wasPlayingBeforeEdit = false

  /**
   * What is selected in the editor: the region, the node that owns it (a group or a standalone
   * button) and, when an individual chip was tapped, that button. `button` is `null` when the whole
   * capsule is selected.
   */
  data class LayoutSelection(
    val region: xyz.mpv.rex.preferences.LayoutRegion,
    val nodeId: String,
    val button: xyz.mpv.rex.preferences.PlayerButton? = null,
  )

  /** Node / button currently selected in the editor, if any. */
  val layoutEditorSelection = MutableStateFlow<LayoutSelection?>(null)

  /**
   * Opens the More sheet *without* the three-dot button, for the four-finger tap.
   *
   * The button's own `onOpenSheet` in PlayerControls calls `hideControls()` when a sheet opens. That
   * is deliberately *not* done here: raising four fingers naturally leaves them near the bottom of
   * the screen, and toggling the whole chrome mid-touch there makes the sheet flicker under the
   * hands. Only the lock is cleared and the system bars are hidden in place (honouring the same
   * prefs the player uses), so the sheet does not sit on top of a floating navigation bar.
   *
   * @return true if the sheet was actually opened, so callers can skip feedback on a no-op.
   */
  fun openMoreSheetByGesture(): Boolean {
    if (sheetShown.value != Sheets.None) return false
    _areControlsLocked.value = false
    panelShown.value = Panels.None
    sheetShown.value = Sheets.More
    try {
      if (playerPreferences.showSystemStatusBar.get()) {
        host.windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
      }
      if (playerPreferences.showSystemNavigationBar.get()) {
        host.windowInsetsController.hide(WindowInsetsCompat.Type.navigationBars())
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to hide system bars for the More sheet", e)
    }
    return true
  }

  /**
   * Opens the full-screen layout editor: pauses playback and hides both system bars so the replica
   * gets the whole screen, exactly like the player. Nothing on the live player becomes editable.
   */
  fun enterLayoutEditor() {
    if (_isEditingLayout.value) return
    wasPlayingBeforeEdit = _playbackManager.pauseForOverlay()
    sheetShown.value = Sheets.None
    panelShown.value = Panels.None
    _areControlsLocked.value = false
    layoutEditorSelection.value = null
    _isEditingLayout.value = true
    // Immersive: no status bar, no navigation bar, no chrome around the replica.
    try {
      host.windowInsetsController.hide(
        WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars(),
      )
    } catch (e: Exception) {
      Log.e(TAG, "Failed to hide system bars for the layout editor", e)
    }
  }

  /** Closes the editor and resumes playback if it was running when the editor opened. */
  fun exitLayoutEditor() {
    if (!_isEditingLayout.value) return
    _isEditingLayout.value = false
    layoutEditorSelection.value = null
    // Re-apply the player's own system-bar policy now that the immersive editor is gone.
    if (_controlsShown.value) showControls() else hideControls()
    _playbackManager.resumeAfterOverlay(wasPlayingBeforeEdit)
    wasPlayingBeforeEdit = false
  }

  fun selectLayoutNode(
    region: xyz.mpv.rex.preferences.LayoutRegion,
    nodeId: String?,
    button: xyz.mpv.rex.preferences.PlayerButton? = null,
  ) {
    layoutEditorSelection.value =
      nodeId?.let { LayoutSelection(region = region, nodeId = it, button = button) }
  }

  val sheetShown = MutableStateFlow(Sheets.None)
  val lastMoreSheetTab = playerPreferences.lastMoreSheetTab
  val panelShown = MutableStateFlow(Panels.None)

  val audioFilterManager = AudioFilterManager()

  private val userStatisticsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val skipSilenceTimeTracker = SkipSilenceTimeTracker(
    onPersist = { trimSavedMs, trimSkipCount, fastForwardSavedMs, fastForwardSkipCount, subtitleFfSavedMs, subtitleFfSkipCount ->
      userStatisticsScope.launch {
        runCatching {
          userStatisticsRepository.recordSkipSilenceSavings(
            trimSavedMs = trimSavedMs,
            trimSkipCount = trimSkipCount,
            fastForwardSavedMs = fastForwardSavedMs,
            fastForwardSkipCount = fastForwardSkipCount,
            subtitleFfSavedMs = subtitleFfSavedMs,
            subtitleFfSkipCount = subtitleFfSkipCount,
          )
        }.onFailure { e ->
          Log.w(TAG, "Failed to persist skip silence user statistics", e)
        }
      }
    },
  )

  private val playbackSpeedController = PlaybackSpeedController(
    initialBaseSpeed = playerPreferences.defaultSpeed.get(),
    writeSilenceBoostToMpv = false,
    onGestureOverrideChanged = { active ->
      skipSilenceManager.setGestureOverrideActive(active)
    },
    onSpeedStateChanged = { isSkippingSilence, baseSpeed, effectiveSpeed, isGestureOverridden ->
      // Audio FF savings are tracked natively via `skip-silence-saved-ms`;
      // subtitle FF savings continue to be accrued via PlaybackSpeedController state.
      if (skipSilenceManager.activeEngine.value == `is`.xyz.mpv.skipsilence.SkipSilenceEngine.SUBTITLE_PRESCAN) {
        skipSilenceTimeTracker.onPlaybackSpeedStateChanged(
          isSkippingSilence = isSkippingSilence,
          baseSpeed = baseSpeed,
          effectiveSpeed = effectiveSpeed,
          isGestureOverridden = isGestureOverridden,
        )
      }
    },
  )

  val baseSpeed: StateFlow<Float> = playbackSpeedController.baseSpeed
  val userSpeed: StateFlow<Float> = playbackSpeedController.userSpeed
  val isSpeedLocked: StateFlow<Boolean> = playbackSpeedController.isSpeedLocked
  val isSkippingSilence: StateFlow<Boolean> = playbackSpeedController.isSkippingSilence

  // Starts ON when the user opted into "always on" in AudioPreferences, otherwise OFF per session.
  private val _isSkipSilenceEnabled = MutableStateFlow(audioPreferences.skipSilenceAlwaysOn.get())
  val isSkipSilenceEnabled: StateFlow<Boolean> = _isSkipSilenceEnabled.asStateFlow()

  @Volatile
  private var currentSkipSilenceUri: Uri? = null

  private val audioEnvelopeScanner: AudioEnvelopeScanner = AudioEnvelopeScanner(
    scope = viewModelScope,
    openContentFd = { uri ->
      runCatching { appContext.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
    },
  )

  private val subtitleCueScanner: SubtitleCueScanner = SubtitleCueScanner(
    scope = viewModelScope,
    openContentFd = { uri ->
      runCatching { appContext.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
    },
  )

  val skipSilenceManager: SkipSilenceController = SkipSilenceController(
    scope = viewModelScope,
    onLiveFilterChanged = { enabled ->
      audioFilterManager.setSkipSilence(enabled)
    },
    onSilenceBoostChanged = { boostSpeed ->
      playbackSpeedController.setSilenceBoostSpeed(boostSpeed)
    },
    onPreScanRequested = { active ->
      handleSkipSilencePreScanRequest(active)
    },
    onSubtitlePreScanRequested = { active ->
      handleSkipSilenceSubtitlePreScanRequest(active)
    },
    onTrimSeekConfirmed = { skippedMediaMs ->
      skipSilenceTimeTracker.onTrimSeek(
        skippedMediaMs = skippedMediaMs,
        currentBaseSpeed = playbackSpeedController.baseSpeed.value,
      )
    },
    onBoostSourceChanged = { source ->
      skipSilenceTimeTracker.onBoostSourceChanged(source)
    },
    onFlushStats = {
      skipSilenceTimeTracker.flush(force = true)
    },
    useNativeMpvAudioFf = true,
    nativeBridge = NativeSkipSilenceBridge.mpvDefault(
      canAccessMpv = {
        MPVLifecycleLock.isNativeInitialized && !MPVLifecycleLock.isTearingDown.value
      },
    ),
  )

  val isSkipSilenceTrimSupported: StateFlow<Boolean> = skipSilenceManager.isTrimAvailable
  val subtitleGapTrackStatus: StateFlow<SubtitleTrackStatus> = skipSilenceManager.subtitleTrackStatus
  val skipSilenceFallbackReason: StateFlow<SkipSilenceFallbackReason> = skipSilenceManager.subtitleFallbackReason

  // Web stream video qualities
  val availableVideoQualities = MutableStateFlow<List<VideoQuality>>(emptyList())
  val currentVideoQuality = MutableStateFlow<VideoQuality?>(null)

  fun setAvailableVideoQualities(
    qualities: List<VideoQuality>,
    current: VideoQuality? = null,
  ) {
    availableVideoQualities.value = qualities
    currentVideoQuality.value = current
  }

  fun clearVideoQualities() {
    availableVideoQualities.value = emptyList()
    currentVideoQuality.value = null
  }

  // Seek state delegates
  val seekText: StateFlow<String?> get() = _gestureManager.seekText
  val doubleTapSeekAmount: StateFlow<Int> get() = _gestureManager.doubleTapSeekAmount
  val doubleTapSeekBasePos: StateFlow<Int?> get() = _gestureManager.doubleTapSeekBasePos
  val isSeekingForwards: StateFlow<Boolean> get() = _gestureManager.isSeekingForwards

  // Frame navigation
  private val _currentFrame = MutableStateFlow(0)
  val currentFrame: StateFlow<Int> = _currentFrame.asStateFlow()

  private val _totalFrames = MutableStateFlow(0)
  val totalFrames: StateFlow<Int> = _totalFrames.asStateFlow()

  private val _isFrameNavigationExpanded = MutableStateFlow(false)
  val isFrameNavigationExpanded: StateFlow<Boolean> = _isFrameNavigationExpanded.asStateFlow()

  val isSnapshotLoading: StateFlow<Boolean> get() = _snapshotManager.isSnapshotLoading

  // Video zoom
  private val _videoZoom = MutableStateFlow(0f)
  val videoZoom: StateFlow<Float> = _videoZoom.asStateFlow()

 // Video aspect ratio (now persisted via preferences)
  private val _videoAspect = MutableStateFlow(
    if (playerPreferences.rememberVideoAspect.get()) {
      playerPreferences.defaultVideoAspect.get()
    } else {
      VideoAspect.Fit
    }
  )
  val videoAspect: StateFlow<VideoAspect> = _videoAspect.asStateFlow()

  // Current aspect ratio value (for custom ratios and tracking)
  private val _currentAspectRatio = MutableStateFlow(
    if (playerPreferences.rememberVideoAspect.get()) {
      playerPreferences.defaultCustomAspectRatio.get()
    } else {
      -1.0
    }
  )
  val currentAspectRatio: StateFlow<Double> = _currentAspectRatio.asStateFlow()

  // Timer
  private var timerJob: Job? = null
  private val _remainingTime = MutableStateFlow(0)
  val remainingTime: StateFlow<Int> = _remainingTime.asStateFlow()

  // Media title for subtitle association
  private val _mediaTitle = MutableStateFlow("")
  val mediaTitle: StateFlow<String> = _mediaTitle.asStateFlow()

  private val _mediaIdentifier = MutableStateFlow("")
  val mediaIdentifier: StateFlow<String> = _mediaIdentifier.asStateFlow()

  fun setMediaIdentifier(identifier: String) {
    // A recreated view model (player reopened) must never carry a jump highlight over into the
    // next media: the pin only makes sense for the seek that armed it.
    pendingStop.value = null
    _mediaIdentifier.value = identifier
  }

  // --- Manual bookmarks ---

  private val bookmarkRepository: xyz.mpv.rex.domain.bookmark.repository.BookmarkRepository by inject()

  private val _bookmarkManager = BookmarkManager(
    repository = bookmarkRepository,
    context = appContext,
    scope = viewModelScope,
    onShowText = { playerUpdate.value = PlayerUpdates.ShowText(it) },
  )

  /**
   * Live playback position in seconds, used to pre-fill and time new bookmarks.
   *
   * `time-pos` is a float property, so it must be observed as one: mpv only converts to the
   * requested format for `MPV_FORMAT_NONE`/`MPV_FORMAT_STRING`, so observing it as INT64 fails and
   * the flow never emits anything but its initial value.
   */
  val currentPosition: StateFlow<Float?> =
    MPVLib.propDouble["time-pos"]
      .map { it?.toFloat() }
      .stateIn(viewModelScope, SharingStarted.Lazily, null)

  /**
   * Manual bookmarks for the current media.
   *
   * Always restarted (`WhileSubscribed`) rather than `Lazily`: the manager's flow is a replayed
   * snapshot of a repository subscription, so a second subscriber after the first stopped (closing
   * and reopening the player) would otherwise sit on the initial empty list forever.
   */
  val bookmarks: StateFlow<List<BookmarkEntity>> =
    _bookmarkManager.bookmarks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  /**
   * The stop (chapter or bookmark) the user just jumped to, shown as current until playback
   * settles on it. Prevents the previous stop from flashing after a jump.
   */
  private val pendingStop = MutableStateFlow<ChapterSheetItem?>(null)
  private var optimisticStopJob: Job? = null

  /**
   * Everything the UI needs to highlight the current chapter/bookmark, already merged and with
   * the optimistic jump target applied.
   */
  val currentStopLineup: StateFlow<CurrentStopLineup> = combine(
    chapters,
    bookmarks,
    pendingStop,
    MPVLib.propDouble["time-pos"],
    MPVLib.propInt["chapter"],
  ) { chapters, bookmarks, pending, position, mpvChapterIndex ->
    // Merge once: this ran twice per emission and each merge re-sorts the whole timeline.
    val items = mergeChapterSheetItems(chapters, bookmarks)
    CurrentStopLineup(
      items = items,
      // `null` means "unknown", never index 0: `?: 0` made a not-yet-reported chapter look
      // like chapter 0 and would highlight the wrong chapter.
      active = pending ?: activeChapterSheetItem(
        mergedItems = items,
        currentSeconds = position?.toFloat(),
        activeChapterIndex = mpvChapterIndex,
      ),
    )
  }.stateIn(
    viewModelScope,
    SharingStarted.WhileSubscribed(5_000),
    CurrentStopLineup(emptyList(), null),
  )

  var currentMediaTitle: String
    get() = _mediaTitle.value
    set(value) { _mediaTitle.value = value }
  private var lastAutoSelectedMediaTitle: String? = null

  /**
   * The URI of the file currently playing, for anything that needs to open it again — the media
   * info sheet reads the file rather than the player's state, so it needs the same source MPV was
   * handed rather than a display title.
   *
   * The playlist is authoritative when it has entries. Otherwise fall back to MPV's own path, which
   * covers a single file opened directly or a stream that never went through the playlist.
   */
  fun currentPlaybackUri(): Uri? {
    playlistManager.getCurrentUri()?.let { return it }
    val path = runCatching { `is`.xyz.mpv.MPVLib.getPropertyString("path") }.getOrNull()
    if (path.isNullOrBlank()) return null
    return if (path.contains("://") || path.startsWith("content:")) {
      Uri.parse(path)
    } else {
      Uri.fromFile(java.io.File(path))
    }
  }

  // External subtitle tracking
  val externalSubtitles: List<String> get() = _subtitleManager.externalSubtitles

  // Repeat and Shuffle state
  private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
  val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

  private val _shuffleEnabled = MutableStateFlow(false)
  val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

  // A-B Loop state
  val abLoopA: StateFlow<Double?> = _playlistManager.abLoopA
  val abLoopB: StateFlow<Double?> = _playlistManager.abLoopB

  private val _isABLoopExpanded = MutableStateFlow(false)
  val isABLoopExpanded: StateFlow<Boolean> = _isABLoopExpanded.asStateFlow()

  // Mirroring state
  private val _isMirrored = MutableStateFlow(false)
  val isMirrored: StateFlow<Boolean> = _isMirrored.asStateFlow()

  // Vertical flip state
  private val _isVerticalFlipped = MutableStateFlow(false)
  val isVerticalFlipped: StateFlow<Boolean> = _isVerticalFlipped.asStateFlow()

  private val videoFlipFilterManager = VideoFlipFilterManager()

  // ==================== Ambience Mode ======================================
  val ambientController = xyz.mpv.rex.ui.player.ambient.AmbientController(
    playerPreferences = playerPreferences,
    scope = viewModelScope,
    onShowText = { isOn ->
      val text = host.context.getString(
        if (isOn) R.string.ambient_mode_on else R.string.ambient_mode_off
      )
      playerUpdate.value = PlayerUpdates.ShowText(text)
    }
  )

  // Expose ambient mode state through the controller
  val isAmbientEnabled: StateFlow<Boolean> = ambientController.isAmbientEnabled

  init {
    // Track selection is now handled by TrackSelector in PlayerActivity

    // Keep manual bookmarks in sync with the media currently playing
    _bookmarkManager.follow(_mediaIdentifier, _mediaTitle)

    attachOptimisticStopWatcher()

    // A plain seek (scrubbing, gesture seeks) supersedes any pending chapter/bookmark jump, so
    // the title stops describing the old jump target the moment the playhead is moved elsewhere.
    _playbackManager.onSeekRequested = { pendingStop.value = null }
    
    // Restore repeat mode and shuffle state from preferences
    _repeatMode.value = playerPreferences.repeatMode.get()
    _shuffleEnabled.value = playerPreferences.shuffleEnabled.get()

    // Observe repeat mode preference changes
    viewModelScope.launch {
      playerPreferences.repeatMode.changes().collect { mode ->
        _repeatMode.value = mode
        miniPlayerStateManager.updateState(
          repeatMode = mode,
          hasNext = hasNext(),
          hasPrevious = hasPrevious(),
        )
      }
    }

    // Observe shuffle enabled preference changes
    viewModelScope.launch {
      playerPreferences.shuffleEnabled.changes().collect { enabled ->
        _shuffleEnabled.value = enabled
        _playlistManager.setShuffleEnabled(enabled)
        miniPlayerStateManager.updateState(
          shuffleEnabled = enabled,
          hasNext = hasNext(),
          hasPrevious = hasPrevious(),
        )
      }
    }

    // Observe volume boost cap changes to enforce limits dynamically (in PiP)
    viewModelScope.launch {
      audioPreferences.volumeBoostCap.changes().collect { cap ->
        val maxVol = 100 + cap
        runCatching {
          MPVLib.setPropertyString("volume-max", maxVol.toString())
          
          // Clamp current volume if it exceeds the new limit
          val currentMpvVol = MPVLib.getPropertyInt("volume") ?: 100
          if (currentMpvVol > maxVol) {
            MPVLib.setPropertyInt("volume", maxVol)
          }
        }.onFailure { e ->
          Log.e(TAG, "Error setting volume-max: $maxVol", e)
        }
      }
    }

    // Observe session skip-silence toggle + remembered tuning preferences for live updates
    viewModelScope.launch {
      val audioConfigFlow = combine(
        _isSkipSilenceEnabled,
        audioPreferences.skipSilenceMode.changes(),
        audioPreferences.skipSilenceSpeed.changes(),
        audioPreferences.skipSilenceThresholdDb.changes(),
        audioPreferences.skipSilenceMinDurationMs.changes(),
      ) { enabled, mode, speed, thresholdDb, minDurationMs ->
        SkipSilenceConfig(
          enabled = enabled,
          mode = mode,
          boostSpeed = speed,
          thresholdDb = thresholdDb,
          minDurationMs = minDurationMs,
        )
      }
      val sharedConfigFlow = combine(
        audioPreferences.skipSilenceSource.changes(),
        audioPreferences.skipSilenceTrimMinMs.changes(),
        audioPreferences.skipSilenceEdgeBufferMs.changes(),
        audioPreferences.skipSilenceIgnoreSdh.changes(),
      ) { source, trimMinMs, edgeBufferMs, ignoreSdh ->
        SkipSilenceConfig(
          source = source,
          trimMinMs = trimMinMs,
          edgeBufferMs = edgeBufferMs,
          ignoreSdh = ignoreSdh,
        )
      }
      combine(audioConfigFlow, sharedConfigFlow) { base, extras ->
        base.copy(
          source = extras.source,
          trimMinMs = extras.trimMinMs,
          edgeBufferMs = extras.edgeBufferMs,
          ignoreSdh = extras.ignoreSdh,
        )
      }.collect { config ->
        skipSilenceManager.updateConfig(config)
      }
    }

    // Monitor duration and AB loop changes to automatically enable precise seeking
    viewModelScope.launch {
      combine(
        MPVLib.propInt["duration"],
        abLoopA,
        abLoopB
      ) { duration, loopA, loopB ->
        Triple(duration, loopA, loopB)
      }.collect { (duration, loopA, loopB) ->
        val videoDuration = duration ?: 0
        // Use precise seeking for videos shorter than 2 minutes, or if AB loop is active, or if preference is enabled
        val isLoopActive = loopA != null || loopB != null
        val shouldUsePreciseSeeking = playerPreferences.usePreciseSeeking.get() || (videoDuration in 1..119) || isLoopActive
        
        // Update hr-seek settings dynamically
        MPVLib.setPropertyString("hr-seek", if (shouldUsePreciseSeeking) "yes" else "no")
        MPVLib.setPropertyString("hr-seek-framedrop", if (shouldUsePreciseSeeking) "no" else "yes")
      }
    }
    
    
    // Refresh custom buttons when Lua scripts are enabled/disabled or configuration changes
    viewModelScope.launch {
      combine(
        advancedPreferences.enableLuaScripts.changes().drop(1),
        playerPreferences.customButtons.changes().drop(1)
      ) { _, _ -> }.collect {
        _customButtonManager.setup()
      }
    }

    _customButtonManager.setup()

    // Poll precise position when controls, seekbar, or gesture seek is visible (whether playing or paused)
    viewModelScope.launch {
      combine(
        controlsShown,
        seekBarShown,
        isGestureSeeking
      ) { controlsVisible, seekbarVisible, gestureSeeking ->
        controlsVisible || seekbarVisible || gestureSeeking
      }.collectLatest { shouldPoll ->
        if (shouldPoll) {
          while (isActive) {
            val time = if (_isLoadingFile.value) null else MPVLib.getPropertyDouble("time-pos")
            if (time != null) {
              val primaryDur = primaryVideoDuration.value
              if (externalAudioTracks.isNotEmpty() && primaryDur != null && primaryDur > 0) {
                if (time >= primaryDur - 0.25) {
                  _precisePosition.value = primaryDur.toFloat()
                  _externalAudioEofEvent.tryEmit(Unit)
                  delay(16)
                  continue
                }
              }
              _precisePosition.value = time.toFloat()
            }
            delay(16) // ~60fps updates
          }
        }
      }
    }

    // Update precise position whenever integer time-pos changes in MPV (e.g. seeking while paused or controls hidden)
    viewModelScope.launch {
      MPVLib.propInt["time-pos"].collect { _ ->
        val time = if (_isLoadingFile.value) null else MPVLib.getPropertyDouble("time-pos")
        if (time != null) {
          val primaryDur = primaryVideoDuration.value
          if (externalAudioTracks.isNotEmpty() && primaryDur != null && primaryDur > 0) {
            if (time >= primaryDur - 0.25) {
              _precisePosition.value = primaryDur.toFloat()
              _externalAudioEofEvent.tryEmit(Unit)
              return@collect
            }
          }
          _precisePosition.value = time.toFloat()
        }
      }
    }

    // Update precise duration when the integer duration changes (avoid polling)
    viewModelScope.launch {
      MPVLib.propInt["duration"].collect { _ ->
        val dur = MPVLib.getPropertyDouble("duration")
        if (dur != null && dur > 0) {
          if (externalAudioTracks.isEmpty()) {
            _trackManager.setPrimaryVideoDuration(dur)
          }
          val effectiveDur = if (externalAudioTracks.isNotEmpty() && (primaryVideoDuration.value ?: 0.0) > 0.0) {
            primaryVideoDuration.value!!
          } else {
            dur
          }
          _preciseDuration.value = effectiveDur.toFloat()

        } else if (dur == null || dur <= 0) {
          if (externalAudioTracks.isEmpty()) {
            _trackManager.setPrimaryVideoDuration(null)
            _preciseDuration.value = 0f
          }
        }
      }
    }
  }

  fun onMpvCoreInitialized() {
    _customButtonManager.onMpvInitialized()
    val currentMpvSpeed = runCatching { MPVLib.getPropertyFloat("speed") }.getOrNull()
    playbackSpeedController.syncSessionStart(
      currentMpvSpeed = currentMpvSpeed,
      defaultSpeed = playerPreferences.defaultSpeed.get(),
    )
    val initialPaused = runCatching { MPVLib.getPropertyBoolean("pause") }.getOrNull()
    if (initialPaused != null) {
      skipSilenceManager.onPauseChanged(initialPaused)
    }
    val initialAid = runCatching { MPVLib.getPropertyString("aid") }.getOrNull()
    if (initialAid != null) {
      skipSilenceManager.onAudioTrackChanged(initialAid)
    }
    val initialAudioDelay = runCatching { MPVLib.getPropertyDouble("audio-delay") }.getOrNull()
    if (initialAudioDelay != null) {
      skipSilenceManager.onAudioDelayChanged(initialAudioDelay)
    }
    val initialSubDelay = runCatching { MPVLib.getPropertyDouble("sub-delay") }.getOrNull()
    if (initialSubDelay != null) {
      skipSilenceManager.onSubtitleDelayChanged(initialSubDelay)
    }
    val initialSubSpeed = runCatching { MPVLib.getPropertyDouble("sub-speed") }.getOrNull()
    if (initialSubSpeed != null) {
      skipSilenceManager.onSubtitleSpeedChanged(initialSubSpeed)
    }
    val initialDuration = runCatching { MPVLib.getPropertyInt("duration") }.getOrNull()
    if (initialDuration != null && initialDuration > 0) {
      skipSilenceManager.onDurationChanged(initialDuration.toDouble())
    }
    refreshSubtitleSkipSilenceContext()
  }

  fun syncAudioFiltersFromPreferences() {
    val skipEnabled = _isSkipSilenceEnabled.value
    audioFilterManager.syncFromPreferences(
      volumeNormalization = audioPreferences.volumeNormalization.get(),
      audioChannels = audioPreferences.audioChannels.get(),
      skipSilenceEnabled = skipSilenceManager.isLiveFilterNeeded(),
    )
    skipSilenceManager.updateConfig(
      SkipSilenceConfig(
        enabled = skipEnabled,
        source = audioPreferences.skipSilenceSource.get(),
        mode = audioPreferences.skipSilenceMode.get(),
        boostSpeed = audioPreferences.skipSilenceSpeed.get(),
        thresholdDb = audioPreferences.skipSilenceThresholdDb.get(),
        minDurationMs = audioPreferences.skipSilenceMinDurationMs.get(),
        trimMinMs = audioPreferences.skipSilenceTrimMinMs.get(),
        edgeBufferMs = audioPreferences.skipSilenceEdgeBufferMs.get(),
        ignoreSdh = audioPreferences.skipSilenceIgnoreSdh.get(),
      ),
    )
  }

  fun setSkipSilenceEnabled(enabled: Boolean) {
    _isSkipSilenceEnabled.value = enabled
  }

  fun onSkipSilenceStartFile() {
    currentSkipSilenceUri = null
    audioEnvelopeScanner.stop()
    subtitleCueScanner.stop()
    skipSilenceManager.onStartFile()
    skipSilenceTimeTracker.flush(force = true)
  }

  fun onSkipSilenceMediaReady(
    uri: Uri?,
    isNetwork: Boolean,
    hasVideoTrack: Boolean,
  ) {
    currentSkipSilenceUri = uri
    val effectivelyNetwork = isNetwork || !isLocallyScannableUri(uri)
    val initialDuration = runCatching { MPVLib.getPropertyInt("duration") }.getOrNull()
    if (initialDuration != null && initialDuration > 0) {
      skipSilenceManager.onDurationChanged(initialDuration.toDouble())
    }
    val initialSubDelay = runCatching { MPVLib.getPropertyDouble("sub-delay") }.getOrNull()
    if (initialSubDelay != null) {
      skipSilenceManager.onSubtitleDelayChanged(initialSubDelay)
    }
    val initialSubSpeed = runCatching { MPVLib.getPropertyDouble("sub-speed") }.getOrNull()
    if (initialSubSpeed != null) {
      skipSilenceManager.onSubtitleSpeedChanged(initialSubSpeed)
    }
    skipSilenceManager.onMediaContextChanged(
      isNetwork = effectivelyNetwork,
      hasVideoTrack = hasVideoTrack,
    )
  }

  fun onSkipSilenceTimePosChanged(timePosSec: Double) {
    skipSilenceManager.onTimePosChanged(timePosSec)
    audioEnvelopeScanner.updatePlayhead(timePosSec)
  }

  fun onNativeSkipSilenceActiveChanged(active: Boolean) {
    skipSilenceManager.onNativeSkipSilenceActiveChanged(active)
    skipSilenceTimeTracker.onNativeAudioActiveChanged(active)
  }

  fun onNativeSkipSilenceSavedMsChanged(savedMs: Long) {
    skipSilenceTimeTracker.onNativeAudioSavedMsChanged(savedMs)
  }

  fun refreshSubtitleSkipSilenceContext(
    sidOverride: String? = null,
    visibleOverride: Boolean? = null,
  ) {
    val sid = sidOverride ?: runCatching { MPVLib.getPropertyString("sid") }.getOrNull()
    val visible = visibleOverride ?: runCatching {
      MPVLib.getPropertyBoolean("sub-visibility")
        ?: (MPVLib.getPropertyString("sub-visibility")?.trim()?.lowercase() != "no")
    }.getOrDefault(true)

    val status = if (!SubtitleGapFilter.isSubtitleTrackSelected(sid)) {
      SubtitleTrackStatus.NO_TRACK
    } else {
      val sidInt = sid?.trim()?.toIntOrNull()
      val trackMeta = resolveSubtitleTrackMetadata(sidInt)
      SubtitleGapFilter.classifySubtitleTrack(
        sid = sid,
        codec = trackMeta.codec,
        forced = trackMeta.forced,
        title = trackMeta.title,
        visible = visible,
      )
    }
    skipSilenceManager.onSubtitleTrackStatusChanged(status, sid = sid)
  }

  private data class SubtitleTrackMetadata(
    val codec: String? = null,
    val forced: Boolean = false,
    val title: String? = null,
    val ffIndex: Int = -1,
    val isExternal: Boolean = false,
    val externalFilename: String? = null,
  )

  private fun resolveSubtitleTrackMetadata(sidInt: Int?): SubtitleTrackMetadata {
    return runCatching {
      val count = MPVLib.getPropertyInt("track-list/count") ?: 0
      var selectedFallback: SubtitleTrackMetadata? = null
      for (i in 0 until count) {
        val type = MPVLib.getPropertyString("track-list/$i/type") ?: continue
        if (type != "sub") continue
        val id = MPVLib.getPropertyInt("track-list/$i/id")
        val selected = MPVLib.getPropertyBoolean("track-list/$i/selected") ?: false
        val isExternal = MPVLib.getPropertyBoolean("track-list/$i/external") ?: false
        val meta = SubtitleTrackMetadata(
          codec = MPVLib.getPropertyString("track-list/$i/codec"),
          forced = MPVLib.getPropertyBoolean("track-list/$i/forced") ?: false,
          title = MPVLib.getPropertyString("track-list/$i/title"),
          ffIndex = MPVLib.getPropertyInt("track-list/$i/ff-index") ?: -1,
          isExternal = isExternal,
          externalFilename = if (isExternal) {
            MPVLib.getPropertyString("track-list/$i/external-filename")
          } else {
            null
          },
        )
        if (sidInt != null && id == sidInt) {
          return@runCatching meta
        }
        if (selected && selectedFallback == null) {
          selectedFallback = meta
        }
      }
      if (selectedFallback != null) return@runCatching selectedFallback

      val currentCodec = MPVLib.getPropertyString("current-tracks/sub/codec")
      val currentId = MPVLib.getPropertyInt("current-tracks/sub/id")
      if (currentCodec != null && (sidInt == null || currentId == sidInt)) {
        val isExternal = MPVLib.getPropertyBoolean("current-tracks/sub/external") ?: false
        SubtitleTrackMetadata(
          codec = currentCodec,
          forced = MPVLib.getPropertyBoolean("current-tracks/sub/forced") ?: false,
          title = MPVLib.getPropertyString("current-tracks/sub/title"),
          ffIndex = MPVLib.getPropertyInt("current-tracks/sub/ff-index") ?: -1,
          isExternal = isExternal,
          externalFilename = if (isExternal) {
            MPVLib.getPropertyString("current-tracks/sub/external-filename")
          } else {
            null
          },
        )
      } else {
        SubtitleTrackMetadata()
      }
    }.getOrDefault(SubtitleTrackMetadata())
  }

  private data class SelectedAudioTrackMetadata(
    val ffIndex: Int = -1,
    val isExternal: Boolean = false,
    val externalFilename: String? = null,
  )

  private fun resolveSelectedAudioTrackMetadata(): SelectedAudioTrackMetadata {
    return runCatching {
      val count = MPVLib.getPropertyInt("track-list/count") ?: 0
      for (i in 0 until count) {
        val type = MPVLib.getPropertyString("track-list/$i/type") ?: continue
        if (type != "audio") continue
        val selected = MPVLib.getPropertyBoolean("track-list/$i/selected") ?: false
        if (!selected) continue
        val ffIndex = MPVLib.getPropertyInt("track-list/$i/ff-index") ?: -1
        val isExternal = MPVLib.getPropertyBoolean("track-list/$i/external") ?: false
        val externalFilename = if (isExternal) {
          MPVLib.getPropertyString("track-list/$i/external-filename")
        } else {
          null
        }
        return@runCatching SelectedAudioTrackMetadata(
          ffIndex = ffIndex,
          isExternal = isExternal,
          externalFilename = externalFilename,
        )
      }
      SelectedAudioTrackMetadata()
    }.getOrDefault(SelectedAudioTrackMetadata())
  }

  private fun handleSkipSilencePreScanRequest(active: Boolean) {
    if (!active) {
      audioEnvelopeScanner.stop()
      return
    }

    val trackMeta = resolveSelectedAudioTrackMetadata()
    val scanTarget: ScanTarget? = if (trackMeta.isExternal) {
      val extName = trackMeta.externalFilename?.takeIf { it.isNotBlank() }
      val extUri = extName?.let {
        if (it.contains("://") || it.startsWith("content:")) {
          Uri.parse(it)
        } else {
          Uri.fromFile(java.io.File(it))
        }
      }
      if (extUri != null && isLocallyScannableUri(extUri)) {
        ScanTarget(uri = extUri, audioStreamIndex = -1)
      } else {
        null
      }
    } else {
      val mediaUri = currentSkipSilenceUri ?: currentPlaybackUri()
      if (mediaUri != null && isLocallyScannableUri(mediaUri)) {
        ScanTarget(uri = mediaUri, audioStreamIndex = trackMeta.ffIndex)
      } else {
        null
      }
    }

    if (scanTarget == null) {
      skipSilenceManager.onPreScanFailed()
      return
    }

    val initialPlayheadSec = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull() ?: 0.0
    audioEnvelopeScanner.start(
      target = scanTarget,
      initialPlayheadSec = initialPlayheadSec,
      onEnvelopeUpdated = { env ->
        skipSilenceManager.onEnvelopeUpdated(env)
      },
      onScanFailed = { reason ->
        Log.w(TAG, "SkipSilence pre-scan failed ($reason); falling back to live astats")
        skipSilenceManager.onPreScanFailed()
      },
    )
  }

  private fun handleSkipSilenceSubtitlePreScanRequest(active: Boolean) {
    if (!active) {
      subtitleCueScanner.stop()
      return
    }

    val sidInt = runCatching { MPVLib.getPropertyString("sid")?.trim()?.toIntOrNull() }.getOrNull()
    val trackMeta = resolveSubtitleTrackMetadata(sidInt)
    val scanTarget: SubtitleScanTarget? = if (trackMeta.isExternal) {
      val extName = trackMeta.externalFilename?.takeIf { it.isNotBlank() }
      val extUri = extName?.let {
        if (it.contains("://") || it.startsWith("content:")) {
          Uri.parse(it)
        } else {
          Uri.fromFile(java.io.File(it))
        }
      }
      if (extUri != null && isLocallyScannableUri(extUri)) {
        SubtitleScanTarget(uri = extUri, subtitleStreamIndex = -1)
      } else {
        null
      }
    } else {
      val mediaUri = currentSkipSilenceUri ?: currentPlaybackUri()
      if (mediaUri != null && isLocallyScannableUri(mediaUri)) {
        SubtitleScanTarget(uri = mediaUri, subtitleStreamIndex = trackMeta.ffIndex)
      } else {
        null
      }
    }

    if (scanTarget == null) {
      skipSilenceManager.onSubtitlePreScanFailed()
      return
    }

    subtitleCueScanner.start(
      target = scanTarget,
      onCueDataReady = { data ->
        skipSilenceManager.onSubtitleCueDataReady(data)
      },
      onScanFailed = { reason ->
        Log.w(TAG, "SkipSilence subtitle pre-scan failed ($reason); falling back to audio detection")
        skipSilenceManager.onSubtitlePreScanFailed()
      },
    )
  }

  fun setAudioChannels(channels: AudioChannels) {
    audioFilterManager.setAudioChannels(channels)
  }

  fun teardownSkipSilenceAndSpeed(preserveNativeAudioFf: Boolean = false) {
    _isSkipSilenceEnabled.value = audioPreferences.skipSilenceAlwaysOn.get()
    audioEnvelopeScanner.stop()
    subtitleCueScanner.stop()
    skipSilenceManager.teardown(preserveNativeAudioFf = preserveNativeAudioFf)
    playbackSpeedController.restoreBaseSpeedForExit()
    skipSilenceTimeTracker.flush(force = true)
    if (!preserveNativeAudioFf) {
      skipSilenceTimeTracker.resetNativeCounter()
    }
  }

  // ==================== Custom Buttons ====================

    val customButtons = _customButtonManager.customButtons

    fun callCustomButton(id: String) = _customButtonManager.callButton(id)

    fun callCustomButtonLongPress(id: String) = _customButtonManager.callButtonLongPress(id)

  // Cached values
  val doubleTapToSeekDuration: Int get() = _gestureManager.doubleTapToSeekDuration
  private val inputMethodManager by lazy {
    host.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
  }

  private companion object {
    const val TAG = "PlayerViewModel"

    /**
     * How far before a jump target the reported position may still be while mpv settles, before
     * the optimistic highlight is dropped in favour of what playback actually reports.
     */
    const val OPTIMISTIC_STOP_TOLERANCE_SECONDS = 1.5

    /** How long a jump highlight is held before checking whether the seek actually landed. */
    const val OPTIMISTIC_STOP_SETTLE_MS = 700L

    /** Upper bound on the jump highlight surviving while the position never reaches the target. */
    const val OPTIMISTIC_STOP_GIVE_UP_MS = 4_000L
    val VALID_SUBTITLE_EXTENSIONS =
      setOf(
        // Common & modern
        "srt", "vtt", "ass", "ssa",
        // DVD / Blu-ray
        "sub", "idx", "sup",
        // Streaming / XML / Professional
        "xml", "ttml", "dfxp", "itt", "ebu", "imsc", "usf",
        // Online platforms
        "sbv", "srv1", "srv2", "srv3", "json",
        // Legacy & niche
        "sami", "smi", "mpl", "pjs", "stl", "rt", "psb", "cap",
        // Broadcast captions
        "scc", "vttx",
        // Karaoke / lyrics
        "lrc", "krc",
        // Fallback / raw text
        "txt", "pgs"
      )
  }

  // ==================== Timer ====================

  fun startTimer(seconds: Int) {
    timerJob?.cancel()
    _remainingTime.value = seconds
    if (seconds < 1) return

    timerJob =
      viewModelScope.launch {
        for (time in seconds downTo 0) {
          _remainingTime.value = time
          delay(1000)
        }
        MPVLib.setPropertyBoolean("pause", true)
        showToast(host.context.getString(R.string.toast_sleep_timer_ended))
      }
  }

  // ==================== Decoder ====================

  // ==================== Audio/Subtitle Management ====================

  fun addAudio(uri: Uri, select: Boolean = true, silent: Boolean = false) =
    _trackManager.addAudio(uri, select, silent)

  fun addRemoteAudio(url: String, label: String? = null, select: Boolean = false, lang: String? = null) =
    _trackManager.addRemoteAudio(url, label, select, lang)

  fun resetExternalAudioTracks() {
    _trackManager.resetExternalAudioTracks()
    _availableAlternateAudio.value = emptyList()
  }

  fun prepareForFileLoad(initialDurationSec: Float? = null, isNetwork: Boolean = false) {
    _isLoadingFile.value = true
    _isLoadingUrl.value = isNetwork
    _isNetworkStream.value = isNetwork
    resetExternalAudioTracks()
    _precisePosition.value = 0f
    if (initialDurationSec != null && initialDurationSec > 0f) {
      _trackManager.setPrimaryVideoDuration(initialDurationSec.toDouble())
      _preciseDuration.value = initialDurationSec
    } else {
      _trackManager.setPrimaryVideoDuration(null)
      _preciseDuration.value = 0f
    }
    if (!_isMirrored.value && !_isVerticalFlipped.value) {
      videoFlipFilterManager.reset()
    }
  }

  fun onFileStartLoading(isNetwork: Boolean = false) {
    _isLoadingFile.value = true
    _isLoadingUrl.value = isNetwork
    _isNetworkStream.value = isNetwork

    if (
        playerUpdate.value is PlayerUpdates.ResumedFrom ||
        playerUpdate.value is PlayerUpdates.PromptResume
    ) {
      playerUpdate.value = PlayerUpdates.None
    }

    if (externalAudioTracks.isEmpty()) {
      _precisePosition.value = 0f
      if (primaryVideoDuration.value == null) {
        _preciseDuration.value = 0f
      }
    }
  }

  fun onQualitySwitchStarted(targetPosition: Double) {
    _isLoadingFile.value = true
    _isLoadingUrl.value = true
    _isNetworkStream.value = true
    if (targetPosition > 0) {
      _precisePosition.value = targetPosition.toFloat()
    }
  }

  fun onQualitySwitchLoading() {
    _isLoadingFile.value = true
    _isLoadingUrl.value = true
    _isNetworkStream.value = true
  }

  fun onFileLoaded(durationSec: Double) {
    _isLoadingFile.value = false
    _isLoadingUrl.value = false
    if (durationSec > 0) {
      if (externalAudioTracks.isEmpty()) {
        _trackManager.setPrimaryVideoDuration(durationSec)
        _preciseDuration.value = durationSec.toFloat()
      }
    }
  }

  fun addSubtitle(uri: Uri, select: Boolean = true, silent: Boolean = false) = _subtitleManager.addSubtitle(uri, select, silent)

  private fun scanLocalSubtitles(mediaTitle: String) {
    viewModelScope.launch(Dispatchers.IO) {
      val saveFolderUri = subtitlesPreferences.subtitleSaveFolder.get()
      if (saveFolderUri.isBlank()) return@launch
      
      try {
        val sanitizedTitle = MediaInfoParser.parse(mediaTitle).title
        val fullTitle = mediaTitle.substringBeforeLast(".")
        val checksumTitle = ChecksumUtils.getCRC32(mediaTitle)
        val parentDir = DocumentFile.fromTreeUri(host.context, Uri.parse(saveFolderUri)) ?: return@launch
        
        // Scan potential folder names for compatibility: checksum, full, and sanitized
        listOf(checksumTitle, fullTitle, sanitizedTitle).distinct().forEach { folderName ->
          val movieDir = parentDir.findFile(folderName) ?: return@forEach
          if (movieDir.isDirectory) {
            movieDir.listFiles().forEach { file ->
              val fileName = file.name ?: ""
              val lower = fileName.lowercase()
              val isValid = lower.endsWith(".srt") || lower.endsWith(".vtt") ||
                            lower.endsWith(".ssa") || lower.endsWith(".ass")
              
              if (file.isFile && isValid) {
                withContext(Dispatchers.Main) {
                  // Don't auto-select during scan, just make available
                  addSubtitle(file.uri, select = false, silent = true)
                }
              }
            }
          }
        }
      } catch (e: Exception) {
        android.util.Log.e("PlayerViewModel", "Error scanning local subtitles: ${e.message}", e)
      }
    }
  }

  fun setMediaTitle(mediaTitle: String) {
    if (currentMediaTitle != mediaTitle) {
      currentMediaTitle = mediaTitle
      lastAutoSelectedMediaTitle = null
      // Clear external subtitles when media changes
      _subtitleManager.clearExternalSubtitles()
      // Scan for previously downloaded/added subtitles
      scanLocalSubtitles(mediaTitle)
    }
  }


  fun removeSubtitle(id: Int) = _subtitleManager.removeSubtitle(id, subtitleTracks.value)

  // --- Media Search and Series Management ---

  fun searchMedia(query: String) = _subtitleManager.searchMedia(query)

  fun findMedia(query: String) = _subtitleManager.findMedia(query)

  fun hasSubtitleApiKey(): Boolean = _subtitleManager.hasApiKey()

  fun clearSubtitleSearchError() = _subtitleManager.clearSearchError()

  fun selectMedia(result: xyz.mpv.rex.repository.wyzie.WyzieTmdbResult) = _subtitleManager.selectMedia(result)

  fun selectSeason(season: xyz.mpv.rex.repository.wyzie.WyzieSeason) = _subtitleManager.selectSeason(season)

  fun selectEpisode(episode: xyz.mpv.rex.repository.wyzie.WyzieEpisode) = _subtitleManager.selectEpisode(episode, currentMediaTitle)

  fun clearMediaSelection() = _subtitleManager.clearMediaSelection()

  // --- Subtitle Search ---
  fun searchSubtitles(query: String, season: Int? = null, episode: Int? = null, year: String? = null) = _subtitleManager.searchSubtitles(query, season, episode, year)

  fun downloadSubtitle(subtitle: WyzieSubtitle) = _subtitleManager.downloadSubtitle(subtitle, currentMediaTitle)


  fun toggleSubtitle(id: Int) = _trackManager.toggleSubtitle(id, subtitleTracks.value)

  fun isSubtitleSelected(id: Int): Boolean = _trackManager.isSubtitleSelected(id)

  fun selectAudioTrack(id: Int, title: String?, lang: String?) {
    val currentAid = runCatching { MPVLib.getPropertyInt("aid") ?: 0 }.getOrDefault(0)
    if (isNetworkStream.value && currentAid != id) {
      runRemoteAudioSwitch {
        runCatching {
          MPVLib.setPropertyInt("aid", id)
          TrackSelector.rememberAudioTrack(title, lang)
        }
        true
      }
    } else {
      _trackManager.selectAudioTrack(id, title, lang)
    }
  }

  private fun getFileNameFromUri(uri: Uri): String? =
    when (uri.scheme) {
      "content" ->
        host.context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
          val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }

      "file" -> uri.lastPathSegment
      else -> uri.lastPathSegment
    }

  private fun isValidSubtitleFile(fileName: String): Boolean =
    fileName.substringAfterLast('.', "").lowercase() in VALID_SUBTITLE_EXTENSIONS

  // ==================== Playback Control ====================

  fun pauseUnpause() {
    _playbackManager.pauseUnpause(
      scope = viewModelScope,
      onRequestAudioFocus = { host.requestAudioFocus() },
      onAbandonAudioFocus = { host.abandonAudioFocus() }
    )
  }

  fun pause() {
    _playbackManager.pause(
      scope = viewModelScope,
      onAbandonAudioFocus = { host.abandonAudioFocus() }
    )
  }

  fun unpause() {
    _playbackManager.unpause(
      scope = viewModelScope,
      onRequestAudioFocus = { host.requestAudioFocus() }
    )
  }

  // ==================== UI Control ====================

  fun showControls() {
    if (sheetShown.value != Sheets.None || panelShown.value != Panels.None) return
    // Showing the chrome always wins over a volume/brightness slider: the slider overlays the
    // buttons, so the tap that asked for the chrome must not leave the slider covering it.
    hideSliders()
    try {
      if (playerPreferences.showSystemStatusBar.get()) {
        host.windowInsetsController.show(WindowInsetsCompat.Type.statusBars())
        host.windowInsetsController.isAppearanceLightStatusBars = false
      }
      if (playerPreferences.showSystemNavigationBar.get()) {
        host.windowInsetsController.show(WindowInsetsCompat.Type.navigationBars())
      }
    } catch (e: Exception) {
      // Defensive: InsetsController animation can crash under FD pressure
      // (e.g. during high-res HEVC playback on certain devices)
      Log.e(TAG, "Failed to show system bars", e)
    }
    _controlsShown.value = true
  }

  fun hideControls() {
    try {
      if (playerPreferences.showSystemStatusBar.get()) {
        host.windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
      }
      if (playerPreferences.showSystemNavigationBar.get()) {
        host.windowInsetsController.hide(WindowInsetsCompat.Type.navigationBars())
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to hide system bars", e)
    }
    _controlsShown.value = false
    _seekBarShown.value = false
  }

  fun autoHideControls() {
    try {
      if (playerPreferences.showSystemStatusBar.get()) {
        host.windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())
      }
      if (playerPreferences.showSystemNavigationBar.get()) {
        host.windowInsetsController.hide(WindowInsetsCompat.Type.navigationBars())
      }
    } catch (e: Exception) {
      Log.e(TAG, "Failed to hide system bars", e)
    }
    _controlsShown.value = false
    _seekBarShown.value = true
  }

  fun showSeekBar() {
    if (sheetShown.value == Sheets.None) {
      _seekBarShown.value = true
    }
  }

  fun hideSeekBar() {
    _seekBarShown.value = false
  }

  fun lockControls() {
    _areControlsLocked.value = true
  }

  fun unlockControls() {
    _areControlsLocked.value = false
  }

  // ==================== Seeking ====================

  fun seekBy(offset: Int) {
    _playbackManager.seekBy(viewModelScope, offset)
  }

  fun seekTo(position: Int) {
    _playbackManager.seekTo(viewModelScope, position, abLoopA.value, abLoopB.value)
  }

  /**
   * Seeks to a discrete stop (chapter or bookmark) exactly, with no keyframe snapping.
   *
   * A keyframe-accurate seek lands slightly *before* a chapter boundary, so the UI momentarily
   * shows the previous chapter before settling. For a deliberate jump to a known timestamp that
   * is simply wrong, so these always use an exact seek regardless of the precise-seeking
   * preference.
   */
  fun seekToStop(positionSeconds: Double, expectedStop: ChapterSheetItem? = null) {
    if (expectedStop != null) armOptimisticStop(expectedStop)
    _playbackManager.seekToExact(viewModelScope, positionSeconds, abLoopA.value, abLoopB.value)
  }

  /**
   * Seeks to an embedded chapter by index.
   */
  fun seekToChapter(index: Int) {
    val target = chapters.value.getOrNull(index)
    if (target == null) {
      MPVLib.setPropertyInt("chapter", index)
      unpause()
      return
    }
    seekToStop(target.start.toDouble(), ChapterSheetItem.ChapterItem(index, target))
    unpause()
  }

  /** Seeks to a manual bookmark, highlighting it immediately while the seek settles. */
  fun seekToBookmark(bookmark: BookmarkEntity) {
    seekToStop(bookmark.positionMs / 1000.0, ChapterSheetItem.BookmarkItem(bookmark))
    unpause()
  }

  /**
   * Drops the optimistic stop once playback has caught up with it.
   *
   * Triggered by genuine position changes only, so it must not depend on `time-pos` emitting: a
   * seek back into the same stop, or a seek while paused, may not move the position at all. It
   * therefore also checks the live position when armed and self-expires if the seek never lands,
   * otherwise the highlight would stay pinned to the last jump forever.
   */
  private fun attachOptimisticStopWatcher() {
    viewModelScope.launch {
      MPVLib.propDouble["time-pos"].collect { position ->
        if (position != null && pendingStop.value != null) reconcilePendingStop(position)
      }
    }
  }

  private fun reconcilePendingStop(position: Double) {
    val pending = pendingStop.value ?: return
    // The pin is a jump preview, so it only holds while playback is still (roughly) passing
    // through the target. If the playhead is anywhere else, the user kept going: drop it and let
    // the position decide again, otherwise a jump that overshot (mpv resolving a chapter seek,
    // an exact seek clamped by an A-B loop, ...) would pin the old title indefinitely.
    val stillThere = kotlin.math.abs(position - pending.startSeconds) <=
      OPTIMISTIC_STOP_TOLERANCE_SECONDS
    if (!stillThere) pendingStop.value = null
  }

  private fun armOptimisticStop(stop: ChapterSheetItem) {
    pendingStop.value = stop
    optimisticStopJob?.cancel()
    optimisticStopJob = viewModelScope.launch {
      // Give the seek a moment to take effect, then drop the pin if it landed there already
      // (a paused seek produces no further time-pos updates to reconcile against).
      delay(OPTIMISTIC_STOP_SETTLE_MS)
      val position = runCatching { MPVLib.getPropertyDouble("time-pos") }.getOrNull()
      if (position != null) reconcilePendingStop(position)
      // If the seek never reached the target, stop claiming the target after a bounded wait.
      delay(OPTIMISTIC_STOP_GIVE_UP_MS)
      if (pendingStop.value == stop) pendingStop.value = null
    }
  }

  fun setBaseSpeed(speed: Float) {
    playbackSpeedController.setBaseSpeed(speed)
  }

  fun setPlaybackSpeed(speed: Float) {
    setBaseSpeed(speed)
  }

  fun resetPlaybackSpeed() {
    playbackSpeedController.resetSpeed()
  }

  fun startGestureSpeed(speed: Float) {
    playbackSpeedController.startGestureSpeed(speed)
  }

  fun updateGestureSpeed(speed: Float) {
    playbackSpeedController.updateGestureSpeed(speed)
  }

  fun setSpeedLocked(locked: Boolean) {
    playbackSpeedController.setSpeedLocked(locked)
  }

  fun endGestureSpeed() {
    playbackSpeedController.endGestureSpeed()
  }

  fun unlockSpeed() {
    playbackSpeedController.unlockSpeed()
  }

  fun onMpvSpeedChanged(speed: Float) {
    playbackSpeedController.onMpvSpeedObserved(speed)
  }

  fun setSubtitleSpeed(speed: Double) {
    _playbackManager.setSubSpeed(speed)
  }

  fun leftSeek() = _gestureManager.leftSeek()

  fun rightSeek() = _gestureManager.rightSeek()

  fun leftSubSeek() = _gestureManager.leftSubSeek()

  fun rightSubSeek() = _gestureManager.rightSubSeek()

  fun updateSeekAmount(amount: Int) = _gestureManager.updateSeekAmount(amount)

  fun updateSeekText(text: String?) = _gestureManager.updateSeekText(text)

  fun updateIsSeekingForwards(isForwards: Boolean) = _gestureManager.updateIsSeekingForwards(isForwards)

  internal fun seekToWithText(seekValue: Int, text: String?) = _gestureManager.seekToWithText(seekValue, text)

  internal fun seekByWithText(value: Int, text: String?) = _gestureManager.seekByWithText(value, text)

  // ==================== Brightness & Volume ====================

  fun changeBrightnessTo(brightness: Float) {
    val coercedBrightness = brightness.coerceIn(0f, 1f)
    if (!host.isInPictureInPictureMode) {
      host.hostWindow.attributes =
        host.hostWindow.attributes.apply {
          screenBrightness = coercedBrightness
        }
    }
    currentBrightness.value = coercedBrightness

    // Save brightness to preferences if enabled
    if (playerPreferences.rememberBrightness.get()) {
      playerPreferences.defaultBrightness.set(coercedBrightness)
    }
  }

  fun displayBrightnessSlider() {
    isBrightnessSliderShown.value = true
    brightnessSliderTimestamp.value = System.currentTimeMillis()
  }

  /** Dismisses both gesture sliders now instead of waiting for their display timeout. */
  fun hideSliders() {
    isBrightnessSliderShown.value = false
    isVolumeSliderShown.value = false
  }

  fun changeVolumeBy(change: Int) {
    val mpvVolume = MPVLib.getPropertyInt("volume")
    val absoluteMaxVolume = volumeBoostCap ?: (audioPreferences.volumeBoostCap.get() + 100)

    if (absoluteMaxVolume > 100 && currentVolume.value == maxVolume) {
      if (mpvVolume == 100 && change < 0) {
        changeVolumeTo(currentVolume.value + change)
      }
      val finalMPVVolume = (mpvVolume?.plus(change))?.coerceAtLeast(100) ?: 100
      if (finalMPVVolume in 100..absoluteMaxVolume) {
        return changeMPVVolumeTo(finalMPVVolume)
      }
    }
    changeVolumeTo(currentVolume.value + change)
  }

  fun changeVolumeTo(volume: Int) {
    val newVolume = volume.coerceIn(0..maxVolume)
    host.audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVolume, 0)
    currentVolume.value = newVolume
  }

  fun changeMPVVolumeTo(volume: Int) {
    MPVLib.setPropertyInt("volume", volume)
  }

  fun displayVolumeSlider() {
    isVolumeSliderShown.value = true
    volumeSliderTimestamp.value = System.currentTimeMillis()
  }

  // ==================== Video Aspect ====================

  private var _cachedVideoRotation = 0

  // Prepares pan and advanced zoom; aspect ratio and regular zoom are finalized with playback state.
  fun resetVisualPreferences() {

    // Cache the video rotation once it's available (used by stretch mode)
    _cachedVideoRotation = MPVLib.getPropertyInt("video-params/rotate") ?: 0
    
    // 1. Apply saved aspect ratio preference without overriding active zoom and pan
    val savedAspect = if (playerPreferences.rememberVideoAspect.get()) {
      playerPreferences.defaultVideoAspect.get()
    } else {
      VideoAspect.Fit
    }
    val savedCustomRatio = if (playerPreferences.rememberVideoAspect.get()) {
      playerPreferences.defaultCustomAspectRatio.get()
    } else {
      -1.0
    }

    if (savedCustomRatio > 0) {
      setCustomAspectRatio(savedCustomRatio, resetZoomAndPan = false, showUpdate = false, persistToPreferences = false)
    } else {
      changeVideoAspect(savedAspect, showUpdate = false, resetZoomAndPan = false, persistToPreferences = false)
    }

    // Aspect ratio and regular zoom are restored together after the video's saved state is available.
    _videoZoom.value = MPVLib.getPropertyDouble("video-zoom")?.toFloat() ?: 0f

    // Restore pan preferences or sync from mpv.conf/engine defaults.
    val prefPanX = playerPreferences.defaultVideoPanX.get()
    val prefPanY = playerPreferences.defaultVideoPanY.get()

    if (prefPanX != 0f || prefPanY != 0f) {
      MPVLib.setPropertyDouble("video-pan-x", prefPanX.toDouble())
      MPVLib.setPropertyDouble("video-pan-y", prefPanY.toDouble())
      _videoPanX.value = prefPanX
      _videoPanY.value = prefPanY
    } else {
      val mpvPanX = MPVLib.getPropertyDouble("video-pan-x")?.toFloat() ?: 0f
      val mpvPanY = MPVLib.getPropertyDouble("video-pan-y")?.toFloat() ?: 0f
      _videoPanX.value = mpvPanX
      _videoPanY.value = mpvPanY
    }

    val prefAdvancedZoomEnabled = playerPreferences.advancedZoomEnabled.get()
    _advancedZoomEnabled.value = prefAdvancedZoomEnabled
    if (prefAdvancedZoomEnabled) {
      val prefScaleX = playerPreferences.defaultVideoScaleX.get()
      val prefScaleY = playerPreferences.defaultVideoScaleY.get()
      MPVLib.setPropertyDouble("video-scale-x", prefScaleX.toDouble())
      MPVLib.setPropertyDouble("video-scale-y", prefScaleY.toDouble())
      _videoScaleX.value = prefScaleX
      _videoScaleY.value = prefScaleY
    } else {
      _videoScaleX.value = 1f
      _videoScaleY.value = 1f
      MPVLib.setPropertyDouble("video-scale-x", 1.0)
      MPVLib.setPropertyDouble("video-scale-y", 1.0)
    }
  }

  // Re-applies the currently active aspect ratio without resetting to defaults
  fun reapplyCurrentVisualPreferences() {
    _cachedVideoRotation = MPVLib.getPropertyInt("video-params/rotate") ?: 0
    val currentRatio = _currentAspectRatio.value
    if (currentRatio > 0) {
      setCustomAspectRatio(currentRatio, resetZoomAndPan = false, showUpdate = false, persistToPreferences = false)
    } else {
      changeVideoAspect(_videoAspect.value, showUpdate = false, resetZoomAndPan = false, persistToPreferences = false)
    }
    setVideoZoom(_videoZoom.value, persistToPreferences = false)
  }

  fun restoreAspectAndZoom(
    aspect: VideoAspect,
    customAspectRatio: Double,
    zoom: Float,
  ) {
    _cachedVideoRotation = MPVLib.getPropertyInt("video-params/rotate") ?: 0

    if (customAspectRatio > 0.0) {
      setCustomAspectRatio(
        customAspectRatio,
        resetZoomAndPan = false,
        showUpdate = false,
        persistToPreferences = false,
      )
    } else {
      changeVideoAspect(
        aspect,
        showUpdate = false,
        resetZoomAndPan = false,
        persistToPreferences = false,
      )
    }

    setVideoZoom(zoom, persistToPreferences = false)
  }

  fun changeVideoAspect(
    aspect: VideoAspect,
    showUpdate: Boolean = true,
    resetZoomAndPan: Boolean = true,
    persistToPreferences: Boolean = true,
    inPictureInPictureMode: Boolean = host.isInPictureInPictureMode,
  ) {
    if (resetZoomAndPan) {
      setVideoZoom(0f)
      setVideoPan(0f, 0f)
    }
    @Suppress("DEPRECATION")
    val dm = DisplayMetrics()
    @Suppress("DEPRECATION")
    host.hostWindowManager.defaultDisplay.getRealMetrics(dm)

    // In PiP mode, Stretch must not lock video-aspect-override to fullscreen display dimensions.
    val effectiveAspect =
      if (aspect == VideoAspect.Stretch && inPictureInPictureMode) {
        VideoAspect.Fit
      } else {
        aspect
      }

    _playbackManager.applyVideoAspect(
      aspect = effectiveAspect,
      screenWidth = dm.widthPixels,
      screenHeight = dm.heightPixels,
      videoRotation = _cachedVideoRotation
    )

    // Update the state and persist to preferences
    _videoAspect.value = aspect
    _currentAspectRatio.value = -1.0 // Reset custom ratio when using standard modes
    if (persistToPreferences && playerPreferences.rememberVideoAspect.get()) {
      playerPreferences.defaultVideoAspect.set(aspect)
      playerPreferences.defaultCustomAspectRatio.set(-1.0)
    }

    // Notify the UI
    if (showUpdate) {
      playerUpdate.value = PlayerUpdates.AspectRatio
    }
  }

  fun setCustomAspectRatio(
    ratio: Double,
    resetZoomAndPan: Boolean = true,
    showUpdate: Boolean = true,
    persistToPreferences: Boolean = true,
  ) {
    if (resetZoomAndPan) {
      setVideoZoom(0f)
      setVideoPan(0f, 0f)
    }
    _playbackManager.applyCustomAspectRatio(ratio)
    _currentAspectRatio.value = ratio
    if (persistToPreferences && playerPreferences.rememberVideoAspect.get()) {
      playerPreferences.defaultCustomAspectRatio.set(ratio)
    }
    if (showUpdate) {
      playerUpdate.value = PlayerUpdates.AspectRatio
    }
  }

  // ==================== Screen Rotation ====================

  fun cycleScreenRotations() {
    // Temporarily cycle orientation WITHOUT modifying preferences
    // Preferences remain the single source of truth and will be reapplied on next video
    host.hostRequestedOrientation =
      when (host.hostRequestedOrientation) {
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        -> {
          ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        else -> {
          ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
      }
  }

  // ==================== Lua Invocation Handling ====================

  fun handleLuaInvocation(
    property: String,
    value: String,
  ) {
    val data = value.removeSurrounding("\"").ifEmpty { return }

    when (property.substringAfterLast("/")) {
      "show_text" -> playerUpdate.value = PlayerUpdates.ShowText(data)
      "toggle_ui" -> handleToggleUI(data)
      "show_panel" -> handleShowPanel(data)
      "seek_to_with_text" -> {
        val (seekValue, text) = data.split("|", limit = 2)
        seekToWithText(seekValue.toInt(), text)
      }
      "seek_by_with_text" -> {
        val (seekValue, text) = data.split("|", limit = 2)
        seekByWithText(seekValue.toInt(), text)
      }
      "seek_by" -> seekByWithText(data.toInt(), null)
      "seek_to" -> seekToWithText(data.toInt(), null)
      "software_keyboard" -> handleSoftwareKeyboard(data)
    }

    MPVLib.setPropertyString(property, "")
  }

  private fun handleToggleUI(data: String) {
    when (data) {
      "show" -> showControls()
      "toggle" -> if (controlsShown.value) hideControls() else showControls()
      "hide" -> {
        sheetShown.value = Sheets.None
        panelShown.value = Panels.None
        hideControls()
      }
    }
  }

  private fun handleShowPanel(data: String) {
    when (data) {
      "frame_navigation" -> {
        sheetShown.value = Sheets.FrameNavigation
      }
      else -> {
        panelShown.value =
          when (data) {
            "subtitle_settings" -> Panels.SubtitleSettings
            "subtitle_delay" -> Panels.SubtitleDelay
            "audio_delay" -> Panels.AudioDelay
            "video_filters" -> Panels.VideoFilters
            else -> Panels.None
          }
      }
    }
  }

  private fun handleSoftwareKeyboard(data: String) {
    when (data) {
      "show" -> forceShowSoftwareKeyboard()
      "hide" -> forceHideSoftwareKeyboard()
      "toggle" ->
        if (!inputMethodManager.isActive) {
          forceShowSoftwareKeyboard()
        } else {
          forceHideSoftwareKeyboard()
        }
    }
  }

  @Suppress("DEPRECATION")
  private fun forceShowSoftwareKeyboard() {
    inputMethodManager.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
  }

  @Suppress("DEPRECATION")
  private fun forceHideSoftwareKeyboard() {
    inputMethodManager.toggleSoftInput(InputMethodManager.SHOW_IMPLICIT, 0)
  }

  // ==================== Gesture Handling ====================

  fun executeGestureAction(
    action: SingleActionGesture,
    isLeft: Boolean = false,
    isRight: Boolean = false,
  ) = _gestureManager.executeGestureAction(action, isLeft, isRight)

  fun handleLeftDoubleTap() = _gestureManager.handleLeftDoubleTap()

  fun handleCenterDoubleTap() = _gestureManager.handleCenterDoubleTap()

  fun handleCenterSingleTap() = _gestureManager.handleCenterSingleTap()

  fun handleLeftSingleTap() = _gestureManager.handleLeftSingleTap()

  fun handleRightSingleTap() = _gestureManager.handleRightSingleTap()

  fun handleRightDoubleTap() = _gestureManager.handleRightDoubleTap()

  fun handleMediaPlayPause() = _gestureManager.handleMediaPlayPause()

  fun handleMediaNext() = _gestureManager.handleMediaNext()

  fun handleMediaPrevious() = _gestureManager.handleMediaPrevious()

  // ==================== Video Zoom ====================

  fun setVideoZoom(zoom: Float, persistToPreferences: Boolean = true) {
    _videoZoom.value = zoom
    MPVLib.setPropertyDouble("video-zoom", zoom.toDouble())

    if (persistToPreferences && playerPreferences.rememberVideoAspect.get()) {
      playerPreferences.defaultVideoZoom.set(zoom)
    }
  }

  // Video pan (for pan & zoom feature)
  private val _videoPanX = MutableStateFlow(0f)
  val videoPanX: StateFlow<Float> = _videoPanX.asStateFlow()

  private val _videoPanY = MutableStateFlow(0f)
  val videoPanY: StateFlow<Float> = _videoPanY.asStateFlow()

  fun setVideoPan(x: Float, y: Float) {
    _videoPanX.value = x
    _videoPanY.value = y
    MPVLib.setPropertyDouble("video-pan-x", x.toDouble())
    MPVLib.setPropertyDouble("video-pan-y", y.toDouble())
  }

  fun resetVideoPan() {
    setVideoPan(0f, 0f)
  }

  fun resetVideoZoom() {
    setVideoZoom(0f)
  }

  private val _advancedZoomEnabled = MutableStateFlow(false)
  val advancedZoomEnabled: StateFlow<Boolean> = _advancedZoomEnabled.asStateFlow()

  private val _videoScaleX = MutableStateFlow(1f)
  val videoScaleX: StateFlow<Float> = _videoScaleX.asStateFlow()

  private val _videoScaleY = MutableStateFlow(1f)
  val videoScaleY: StateFlow<Float> = _videoScaleY.asStateFlow()

  fun setAdvancedZoomEnabled(enabled: Boolean) {
    _advancedZoomEnabled.value = enabled
    if (enabled) {
      setVideoZoom(0f)
    } else {
      setVideoScaleX(1f)
      setVideoScaleY(1f)
    }
  }

  fun setVideoScaleX(scale: Float) {
    _videoScaleX.value = scale
    MPVLib.setPropertyDouble("video-scale-x", scale.toDouble())
  }

  fun setVideoScaleY(scale: Float) {
    _videoScaleY.value = scale
    MPVLib.setPropertyDouble("video-scale-y", scale.toDouble())
  }

  fun resetAdvancedZoom() {
    setVideoScaleX(1f)
    setVideoScaleY(1f)
  }

  // ==================== Frame Navigation ====================

  fun updateFrameInfo() {
    _currentFrame.value = MPVLib.getPropertyInt("estimated-frame-number") ?: 0

    val durationValue = MPVLib.getPropertyDouble("duration") ?: 0.0
    val fps =
      MPVLib.getPropertyDouble("container-fps")
        ?: MPVLib.getPropertyDouble("estimated-vf-fps")
        ?: 0.0

    _totalFrames.value =
      if (durationValue > 0 && fps > 0) {
        (durationValue * fps).toInt()
      } else {
        0
      }
  }

  fun toggleFrameNavigationExpanded() {
    val wasExpanded = _isFrameNavigationExpanded.value
    _isFrameNavigationExpanded.update { !it }
    // Update frame info and pause when expanding (going from false to true)
    if (!wasExpanded) {
      // Pause the video if it's playing
      if (paused != true) {
        pauseUnpause()
      }
      updateFrameInfo()
      showFrameInfoOverlay()
    }
  }

  private fun showFrameInfoOverlay() {
    playerUpdate.value = PlayerUpdates.FrameInfo(_currentFrame.value, _totalFrames.value)
  }

  fun frameStepForward() {
    _playbackManager.frameStepForward(
      scope = viewModelScope,
      paused = paused,
      onPauseUnpause = { pauseUnpause() },
      onFrameStepped = {
        updateFrameInfo()
        viewModelScope.launch(Dispatchers.Main) {
          showFrameInfoOverlay()
        }
      }
    )
  }

  fun frameStepBackward() {
    _playbackManager.frameStepBackward(
      scope = viewModelScope,
      paused = paused,
      onPauseUnpause = { pauseUnpause() },
      onFrameStepped = {
        updateFrameInfo()
        viewModelScope.launch(Dispatchers.Main) {
          showFrameInfoOverlay()
        }
      }
    )
  }

  fun takeSnapshot(context: Context) = _snapshotManager.takeSnapshot(context, viewModelScope)

  // ==================== Playlist Management ====================

  fun hasPlaylistSupport(): Boolean {
    return _playlistManager.playlist.value.isNotEmpty()
  }

  fun getPlaylistInfo(): String? {
    if (_playlistManager.playlist.value.isEmpty()) return null

    val totalCount = getPlaylistTotalCount()
    return "${_playlistManager.currentIndex.value + 1}/$totalCount"
  }

  fun isPlaylistM3U(): Boolean {
    return _playlistManager.isM3uPlaylist
  }

  fun getPlaylistTotalCount(): Int {
    val totalCount = _playlistManager.playlistTotalCount
    return if (totalCount > 0) totalCount else _playlistManager.playlist.value.size
  }

  fun getPlaylistData(): List<xyz.mpv.rex.ui.player.controls.components.sheets.PlaylistItem>? {
    val activity = host as? PlayerActivity ?: return null
    if (_playlistManager.playlist.value.isEmpty()) return null

    // Get current video progress
    val currentPos = pos ?: 0
    val currentDuration = duration ?: 0
    val currentProgress = if (currentDuration > 0) {
      ((currentPos.toFloat() / currentDuration.toFloat()) * 100f).coerceIn(0f, 100f)
    } else 0f

    return _playlistManager.playlist.value.mapIndexed { index, uri ->
      val title = _playlistManager.getTitleAt(index) ?: activity.getPlaylistItemTitle(uri)
      // Path is not used for thumbnail loading - thumbnails are loaded directly from URI
      // Keep it for cache key compatibility
      val path = uri.toString()
      val isCurrentlyPlaying = index == _playlistManager.currentIndex.value

      // Try to get from cache first (synchronized access), falling back to playlist duration metadata
      val cacheKey = uri.toString()
      val (cachedDurationStr, cachedResolutionStr) = synchronized(metadataCache) { metadataCache[cacheKey] } ?: ("" to "")
      val playlistDurationMs = _playlistManager.getDurationAt(index)
      val durationStr = cachedDurationStr.ifEmpty {
        if (playlistDurationMs > 0L) formatDuration(playlistDurationMs) else ""
      }
      val resolutionStr = cachedResolutionStr
      
      val watchedThreshold = browserPreferences.watchedThreshold.get().toFloat()

      val pathOrName = uri.path ?: title
      val isAudio = (isCurrentlyPlaying && activity.isCurrentMediaAudio()) ||
        FileTypeUtils.isAudioFile(File(pathOrName)) ||
        FileTypeUtils.isAudioFile(File(title)) ||
        uri.toString().contains("/audio/") ||
        (runCatching { activity.contentResolver.getType(uri)?.startsWith("audio/") == true }.getOrDefault(false))

      xyz.mpv.rex.ui.player.controls.components.sheets.PlaylistItem(
        uri = uri,
        title = title,
        index = index + _playlistManager.playlistWindowOffset,
        isPlaying = isCurrentlyPlaying,
        path = path,
        progressPercent = if (isCurrentlyPlaying) currentProgress else 0f,
        isWatched = isCurrentlyPlaying && currentProgress >= watchedThreshold,
        duration = durationStr,
        resolution = resolutionStr,
        isAudio = isAudio,
      )
    }
  }

  private fun getVideoMetadata(uri: Uri): Pair<String, String> {
    // Skip metadata extraction for network streams and M3U playlists
    if (uri.scheme?.startsWith("http") == true || uri.scheme == "rtmp" || uri.scheme == "ftp" || uri.scheme == "rtsp" || uri.scheme == "mms") {
      return "" to ""
    }

    // Skip M3U/M3U8 files
    val uriString = uri.toString().lowercase()
    if (uriString.contains(".m3u8") || uriString.contains(".m3u")) {
      return "" to ""
    }

    // Try MediaStore first (much faster - uses cached values)
    val mediaStoreMetadata = getVideoMetadataFromMediaStore(uri)
    if (mediaStoreMetadata != null) {
      return mediaStoreMetadata
    }

    // Fallback to MediaMetadataRetriever only if MediaStore fails
    val retriever = android.media.MediaMetadataRetriever()
    return try {
      // For file:// URIs, use the path directly (faster)
      if (uri.scheme == "file") {
        retriever.setDataSource(uri.path)
      } else {
        // For content:// URIs, use context
        retriever.setDataSource(host.context, uri)
      }

      // Get duration
      val durationMs = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
      val durationStr = if (durationMs != null) {
        formatDuration(durationMs.toLong())
      } else ""

      // Get resolution
      val width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
      val height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
      val resolutionStr = if (width != null && height != null) {
        "${width}x${height}"
      } else ""

      durationStr to resolutionStr
    } catch (e: Exception) {
      android.util.Log.e("PlayerViewModel", "Failed to get video metadata for $uri", e)
      "" to ""
    } finally {
      try {
        retriever.release()
      } catch (e: Exception) {
        // Ignore release errors
      }
    }
  }

  /**
   * Get video metadata from MediaStore (fast - uses cached system values).
   * Returns null if the video is not found in MediaStore.
   */
  private fun getVideoMetadataFromMediaStore(uri: Uri): Pair<String, String>? {
    return try {
      val projection = arrayOf(
        android.provider.MediaStore.Video.Media.DURATION,
        android.provider.MediaStore.Video.Media.WIDTH,
        android.provider.MediaStore.Video.Media.HEIGHT,
        android.provider.MediaStore.Video.Media.DATA
      )

      // Determine the query URI based on the input URI scheme
      val queryUri = when (uri.scheme) {
        "content" -> {
          // If it's already a content URI, use it directly
          if (uri.toString().startsWith(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI.toString())) {
            uri
          } else {
            // Try to find by path if available
            null
          }
        }
        "file" -> {
          // For file:// URIs, query by path
          null
        }
        else -> null
      }

      // Query by URI if we have a content URI
      if (queryUri != null) {
        host.context.contentResolver.query(
          queryUri,
          projection,
          null,
          null,
          null
        )?.use { cursor ->
          if (cursor.moveToFirst()) {
            val durationColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.DURATION)
            val widthColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.WIDTH)
            val heightColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.HEIGHT)

            val durationMs = if (durationColumn >= 0) cursor.getLong(durationColumn) else 0L
            val width = if (widthColumn >= 0) cursor.getInt(widthColumn) else 0
            val height = if (heightColumn >= 0) cursor.getInt(heightColumn) else 0

            val durationStr = formatDuration(durationMs)

            val resolutionStr = if (width > 0 && height > 0) {
              "${width}x${height}"
            } else ""

            return durationStr to resolutionStr
          }
        }
      }

      // Query by file path if we have a file:// URI or content URI without direct match
      val filePath = when (uri.scheme) {
        "file" -> uri.path
        "content" -> {
          // Try to get the file path from content URI
          host.context.contentResolver.query(
            uri,
            arrayOf(android.provider.MediaStore.Video.Media.DATA),
            null,
            null,
            null
          )?.use { cursor ->
            if (cursor.moveToFirst()) {
              val dataColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.DATA)
              if (dataColumn >= 0) cursor.getString(dataColumn) else null
            } else null
          }
        }
        else -> null
      }

      if (filePath != null) {
        val selection = "${android.provider.MediaStore.Video.Media.DATA} = ?"
        val selectionArgs = arrayOf(filePath)

        host.context.contentResolver.query(
          android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
          projection,
          selection,
          selectionArgs,
          null
        )?.use { cursor ->
          if (cursor.moveToFirst()) {
            val durationColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.DURATION)
            val widthColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.WIDTH)
            val heightColumn = cursor.getColumnIndex(android.provider.MediaStore.Video.Media.HEIGHT)

            val durationMs = if (durationColumn >= 0) cursor.getLong(durationColumn) else 0L
            val width = if (widthColumn >= 0) cursor.getInt(widthColumn) else 0
            val height = if (heightColumn >= 0) cursor.getInt(heightColumn) else 0

            val durationStr = formatDuration(durationMs)

            val resolutionStr = if (width > 0 && height > 0) {
              "${width}x${height}"
            } else ""

            return durationStr to resolutionStr
          }
        }
      }

      null
    } catch (e: Exception) {
      android.util.Log.w("PlayerViewModel", "Failed to get metadata from MediaStore for $uri, will try MediaMetadataRetriever", e)
      null
    }
  }

  /**
   * Format duration in milliseconds to hh:mm:ss or mm:ss format
   */
  private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0) return ""
    
    val totalSeconds = durationMs / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    
    return if (hours > 0) {
      String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
      String.format("%d:%02d", minutes, seconds)
    }
  }
  
  

  fun playPlaylistItem(index: Int) {
    val activity = host as? PlayerActivity ?: return
    activity.playPlaylistItem(index)
  }

  fun reorderPlaylistItem(fromIndex: Int, toIndex: Int) {
    _playlistManager.reorder(fromIndex, toIndex)
    refreshPlaylistItems()
  }

  fun removePlaylistItem(index: Int) {
    val wasPlaying = index == _playlistManager.currentIndex.value
    _playlistManager.removeAt(index)
    refreshPlaylistItems()
    
    if (wasPlaying) {
      if (_playlistManager.playlist.value.isNotEmpty()) {
        val nextIndex = _playlistManager.currentIndex.value
        playPlaylistItem(nextIndex)
      } else {
        (host as? PlayerActivity)?.finish()
      }
    }
  }

  fun removePlaylistItems(indexes: List<Int>) {
    val currentIdx = _playlistManager.currentIndex.value
    val wasPlayingRemoved = indexes.contains(currentIdx)
    
    val sortedIndexes = indexes.sortedDescending()
    sortedIndexes.forEach { index ->
      _playlistManager.removeAt(index)
    }
    refreshPlaylistItems()
    
    if (wasPlayingRemoved) {
      if (_playlistManager.playlist.value.isNotEmpty()) {
        val nextIndex = _playlistManager.currentIndex.value.coerceIn(0, _playlistManager.playlist.value.size - 1)
        playPlaylistItem(nextIndex)
      } else {
        (host as? PlayerActivity)?.finish()
      }
    }
  }

  /**
   * Refreshes the playlist items to update the currently playing indicator.
   * Called when a new video starts playing to update the playlist UI.
   */
  fun refreshPlaylistItems() {
    viewModelScope.launch(Dispatchers.IO) {
      val updatedItems = getPlaylistData()
      if (updatedItems != null) {
        // Clear cache if playlist size changed
        if (_playlistItems.value.size != updatedItems.size) {
          metadataCache.evictAll()
        }

        _playlistItems.value = updatedItems

        // Load metadata asynchronously in the background
        loadPlaylistMetadataAsync(updatedItems)
      }
    }
  }

  /**
   * Loads metadata for all playlist items asynchronously in the background.
   * Updates the playlist items as metadata becomes available.
   * Uses batched updates to avoid O(n²) complexity with large playlists.
   * Skips metadata extraction for M3U playlists (network streams).
   */
  private fun loadPlaylistMetadataAsync(items: List<xyz.mpv.rex.ui.player.controls.components.sheets.PlaylistItem>) {
    viewModelScope.launch(Dispatchers.IO) {
      // Skip metadata extraction for M3U playlists
      val activity = host as? PlayerActivity
      if (activity?.isCurrentPlaylistM3U() == true) {
        Log.d(TAG, "Skipping metadata extraction for M3U playlist")
        return@launch
      }

      // Limit concurrent metadata extraction to avoid overwhelming resources
      val batchSize = 5
      items.chunked(batchSize).forEach { batch ->
        val updates = mutableMapOf<String, Pair<String, String>>()

        // Extract metadata for the batch (skip remote/YouTube items so their pre-populated duration isn't cleared)
        batch.forEach { item ->
          val cacheKey = item.uri.toString()
          if (xyz.mpv.rex.database.entities.PlaylistItemEntity.isRemotePath(cacheKey)) {
            return@forEach
          }

          // Skip if already in cache (LruCache is thread-safe)
          if (metadataCache.get(cacheKey) == null) {
            // Extract metadata
            val (durationStr, resolutionStr) = getVideoMetadata(item.uri)

            // Update cache and track update
            updateMetadataCache(cacheKey, durationStr to resolutionStr)
            updates[cacheKey] = durationStr to resolutionStr
          }
        }

        // Apply all batched updates at once (single playlist update)
        if (updates.isNotEmpty()) {
          _playlistItems.value = _playlistItems.value.map { currentItem ->
            val cacheKey = currentItem.uri.toString()
            val (durationStr, resolutionStr) = updates[cacheKey] ?: return@map currentItem
            currentItem.copy(duration = durationStr, resolution = resolutionStr)
          }
        }
      }
    }
  }

  fun hasNext(): Boolean = _playlistManager.hasNext(shouldRepeatPlaylist())

  fun hasPrevious(): Boolean = _playlistManager.hasPrevious(shouldRepeatPlaylist())

  fun playNext() {
    val nextIndex = _playlistManager.getNextIndex(shouldRepeatPlaylist())
    if (nextIndex != null) {
      (host as? PlayerActivity)?.loadPlaylistItem(nextIndex)
    }
  }

  fun playPrevious() {
    val prevIndex = _playlistManager.getPreviousIndex(shouldRepeatPlaylist())
    if (prevIndex != null) {
      (host as? PlayerActivity)?.loadPlaylistItem(prevIndex)
    }
  }

  // ==================== Repeat and Shuffle ====================

  fun applyPersistedShuffleState() {
    if (_shuffleEnabled.value) {
      _playlistManager.setShuffleEnabled(true)
    }
  }

  fun cycleRepeatMode() {
    val newMode = _playlistManager.cycleRepeatMode(_repeatMode.value)
    _repeatMode.value = newMode
    // Persist the repeat mode
    playerPreferences.repeatMode.set(newMode)
    // Show overlay update instead of toast
    playerUpdate.value = PlayerUpdates.RepeatMode(newMode)
  }

  fun toggleShuffle() {
    _shuffleEnabled.value = !_shuffleEnabled.value

    // Persist the shuffle state
    playerPreferences.shuffleEnabled.set(_shuffleEnabled.value)

    // Notify manager to handle shuffle state change
    _playlistManager.setShuffleEnabled(_shuffleEnabled.value)

    // Show overlay update instead of toast
    playerUpdate.value = PlayerUpdates.Shuffle(_shuffleEnabled.value)
  }

  fun shouldRepeatCurrentFile(): Boolean =
    _playlistManager.shouldRepeatCurrentFile(_repeatMode.value)

  fun shouldRepeatPlaylist(): Boolean =
    _playlistManager.shouldRepeatPlaylist(_repeatMode.value)

  // ==================== A-B Loop ====================

  fun toggleABLoopExpanded() {
    _isABLoopExpanded.update { !it }
  }

  fun setLoopA() = _playlistManager.setLoopA()

  fun setLoopB() = _playlistManager.setLoopB()

  fun clearABLoop() = _playlistManager.clearABLoop()

  fun cutABLoopClip(context: Context, mode: `is`.xyz.mpv.FastClipper.ClipMode = `is`.xyz.mpv.FastClipper.ClipMode.FAST_COPY) {
    val a = abLoopA.value
    val b = abLoopB.value
    if (a == null || b == null) {
      Toast.makeText(context, context.getString(R.string.ab_loop_set_both_points), Toast.LENGTH_SHORT).show()
      return
    }

    val startMs = (minOf(a, b) * 1000).toLong()
    val endMs = (maxOf(a, b) * 1000).toLong()

    if (endMs <= startMs) {
      Toast.makeText(context, context.getString(R.string.ab_loop_set_both_points), Toast.LENGTH_SHORT).show()
      return
    }

    val path = runCatching { MPVLib.getPropertyString("path") }.getOrNull()
    if (path.isNullOrBlank()) {
      Toast.makeText(context, "No active video source found", Toast.LENGTH_SHORT).show()
      return
    }

    Toast.makeText(context, context.getString(R.string.ab_loop_exporting_clip), Toast.LENGTH_SHORT).show()

    viewModelScope.launch {
      val outputFile = xyz.mpv.rex.utils.media.VideoClipper.getOutputClipFile(path, startMs, endMs, mode)
      val result = xyz.mpv.rex.utils.media.VideoClipper.cutClip(context, path, outputFile, startMs, endMs, mode)

      withContext(Dispatchers.Main) {
        if (result.isSuccess) {
          val savedFile = result.getOrNull() ?: outputFile
          Toast.makeText(
            context,
            context.getString(R.string.ab_loop_clip_saved, savedFile.name),
            Toast.LENGTH_LONG
          ).show()
        } else {
          Toast.makeText(
            context,
            context.getString(R.string.ab_loop_clip_error, result.exceptionOrNull()?.localizedMessage ?: "Unknown error"),
            Toast.LENGTH_LONG
          ).show()
        }
      }
    }
  }

  fun formatTimestamp(seconds: Double): String {
    val totalSec = seconds.toInt()
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
  }

  // ==================== Mirroring ====================

  fun toggleMirroring() {
    val newMirrorState = !_isMirrored.value
    _isMirrored.value = newMirrorState

    updateVideoFlipFilters()
    playerUpdate.value = PlayerUpdates.ShowText(if (newMirrorState) "H-Flip On" else "H-Flip Off")
  }

  fun toggleVerticalFlip() {
    val newState = !_isVerticalFlipped.value
    _isVerticalFlipped.value = newState

    updateVideoFlipFilters()
    playerUpdate.value = PlayerUpdates.ShowText(if (newState) "V-Flip On" else "V-Flip Off")
  }

  private fun updateVideoFlipFilters() {
    videoFlipFilterManager.updateFilters(_isMirrored.value, _isVerticalFlipped.value)
  }

  // ==================== Video Aspect Helper ====================

  fun getVideoOutAspect(): Double? {
    val rawAspect = MPVLib.getPropertyDouble("video-params/aspect")
    val rotate = MPVLib.getPropertyInt("video-params/rotate") ?: 0

    val finalAspect = if (rawAspect == null || rawAspect < 0.001) {
      val width = runCatching {
        MPVLib.getPropertyInt("width") ?: MPVLib.getPropertyInt("video-params/w") ?: 0
      }.getOrDefault(0)

      val height = runCatching {
        MPVLib.getPropertyInt("height") ?: MPVLib.getPropertyInt("video-params/h") ?: 0
      }.getOrDefault(0)

      if (width > 0 && height > 0) {
        width.toDouble() / height.toDouble()
      } else {
        null
      }
    } else {
      rawAspect
    }

    return finalAspect?.let { aspect ->
      if (rotate == 90 || rotate == 270) {
        1.0 / aspect
      } else {
        aspect
      }
    }
  }

  // ==================== Ambient Mode Integration ====================

  fun toggleAmbientMode() = ambientController.toggleAmbientMode()

  fun onOrientationChanged(isPortrait: Boolean) {}

  fun resetAmbientMode() {}

  fun restartAmbientIfActive() {}

  fun updateAmbientStretch() {}

  fun scheduleAmbientUpdate(delayMs: Long = 350) {}

  // ==================== Utility ====================

  fun showToast(message: String) {
    Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
  }

  override fun onCleared() {
    super.onCleared()
    audioEnvelopeScanner.stop()
    subtitleCueScanner.stop()
    skipSilenceManager.teardown()
    skipSilenceTimeTracker.flush(force = true)
    _playbackManager.cancelPendingJobs()
    _bookmarkManager.cancel()
    optimisticStopJob?.cancel()
    pendingStop.value = null
    ambientController.cleanup()
    videoFlipFilterManager.reset()
  }
}

// Extension functions
fun Float.normalize(
  inMin: Float,
  inMax: Float,
  outMin: Float,
  outMax: Float,
): Float = (this - inMin) * (outMax - outMin) / (inMax - inMin) + outMin

fun <T> Flow<T>.collectAsState(
  scope: CoroutineScope,
  initialValue: T? = null,
) = object : ReadOnlyProperty<Any?, T?> {
  private var value: T? = initialValue

  init {
    scope.launch { collect { value = it } }
  }

  override fun getValue(
    thisRef: Any?,
    property: KProperty<*>,
  ) = value
}

/** Merged chapter/bookmark timeline plus the stop the UI should currently highlight. */
data class CurrentStopLineup(
  val items: List<ChapterSheetItem>,
  val active: ChapterSheetItem?,
)
