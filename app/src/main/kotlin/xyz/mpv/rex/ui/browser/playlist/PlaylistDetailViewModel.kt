package xyz.mpv.rex.ui.browser.playlist

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import xyz.mpv.rex.R
import xyz.mpv.rex.database.entities.PlaylistEntity
import xyz.mpv.rex.database.entities.PlaylistItemEntity
import xyz.mpv.rex.database.repository.MediaPlayCountRepository
import xyz.mpv.rex.database.repository.PlaylistRepository
import xyz.mpv.rex.database.repository.YoutubePlaylistImportStats
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.repository.MediaFileRepository
import xyz.mpv.rex.ui.browser.base.BaseBrowserViewModel
import xyz.mpv.rex.utils.media.MediaFormatter
import xyz.mpv.rex.utils.storage.VideoScanUtils
import xyz.mpv.rex.utils.media.PlaybackStateIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

data class PlaylistVideoItem(
  val playlistItem: PlaylistItemEntity,
  val video: Video,
)

class PlaylistDetailViewModel(
  application: Application,
  private val playlistId: Int,
) : BaseBrowserViewModel<PlaylistVideoItem>(application),
  KoinComponent {
  private val playlistRepository: PlaylistRepository by inject()
  private val mediaPlayCountRepository: MediaPlayCountRepository by inject()

  private val _playlist = MutableStateFlow<PlaylistEntity?>(null)
  val playlist: StateFlow<PlaylistEntity?> = _playlist.asStateFlow()

  private val _isSyncing = MutableStateFlow(false)
  val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

  private val _autoSyncEvents = MutableSharedFlow<YoutubePlaylistImportStats>(extraBufferCapacity = 1)
  val autoSyncEvents: SharedFlow<YoutubePlaylistImportStats> = _autoSyncEvents.asSharedFlow()

  // Re-add for screen compatibility
  val videoItems: StateFlow<List<PlaylistVideoItem>> = items

  companion object {
    private const val TAG = "PlaylistDetailViewModel"

    fun factory(
      application: Application,
      playlistId: Int,
    ) = object : ViewModelProvider.Factory {
      @Suppress("UNCHECKED_CAST")
      override fun <T : ViewModel> create(modelClass: Class<T>): T =
        PlaylistDetailViewModel(application, playlistId) as T
    }
  }

  init {
    if (playlistId == PlaylistViewModel.ID_RECENTLY_ADDED) {
      _playlist.value = PlaylistEntity(
        id = PlaylistViewModel.ID_RECENTLY_ADDED,
        name = getApplication<Application>().getString(R.string.playlist_recently_added),
        createdAt = 0L,
        updatedAt = System.currentTimeMillis(),
      )
      loadData()
    } else if (playlistId == PlaylistViewModel.ID_MOST_PLAYED) {
      _playlist.value = PlaylistEntity(
        id = PlaylistViewModel.ID_MOST_PLAYED,
        name = getApplication<Application>().getString(R.string.playlist_most_played),
        createdAt = 0L,
        updatedAt = System.currentTimeMillis(),
      )
      loadData()
      viewModelScope.launch(Dispatchers.IO) {
        mediaPlayCountRepository.observeMostPlayedEntities().collectLatest {
          loadData()
        }
      }
    } else {
      // Observe playlist info
      viewModelScope.launch(Dispatchers.IO) {
        playlistRepository.observePlaylistById(playlistId).collectLatest { playlist ->
          _playlist.value = playlist
        }
      }

      // Observe playlist items and load video metadata
      viewModelScope.launch(Dispatchers.IO) {
        playlistRepository.observePlaylistItems(playlistId).collectLatest {
          loadData()
        }
      }
    }
  }

  override fun loadData() {
    viewModelScope.launch(Dispatchers.IO) {
      _isLoading.value = true
      try {
        val playbackStates = playbackStateRepository.getAllPlaybackStates()
        val playbackIndex = PlaybackStateIndex.of(playbackStates)

        if (playlistId == PlaylistViewModel.ID_RECENTLY_ADDED) {
          val videos = VideoScanUtils.getRecentlyAddedVideos(getApplication(), limit = 100)
          val videoItemsList = videos.mapIndexed { index, v ->
            val state = playbackIndex.forVideoPathOrName(v.path, v.displayName)
            val video = if (state?.savedOrientation != null) v.copy(savedOrientation = state.savedOrientation) else v
            PlaylistVideoItem(
              playlistItem = PlaylistItemEntity(
                id = index + 1,
                playlistId = playlistId,
                filePath = video.path,
                fileName = video.displayName,
                position = index,
                addedAt = video.dateAdded,
              ),
              video = video,
            )
          }
          _items.value = videoItemsList
          return@launch
        }

        if (playlistId == PlaylistViewModel.ID_MOST_PLAYED) {
          val videos = mediaPlayCountRepository.getMostPlayedVideos(getApplication(), limit = 100)
          val videoItemsList = videos.mapIndexed { index, v ->
            val state = playbackIndex.forVideoPathOrName(v.path, v.displayName)
            val video = if (state?.savedOrientation != null) v.copy(savedOrientation = state.savedOrientation) else v
            PlaylistVideoItem(
              playlistItem = PlaylistItemEntity(
                id = index + 1,
                playlistId = playlistId,
                filePath = video.path,
                fileName = video.displayName,
                position = index,
                addedAt = video.dateAdded,
              ),
              video = video,
            )
          }
          _items.value = videoItemsList
          return@launch
        }

        val itemsList = playlistRepository.getPlaylistItems(playlistId)
        
        if (itemsList.isEmpty()) {
          _items.value = emptyList()
        } else {
          val playlist = _playlist.value
            ?: playlistRepository.getPlaylistById(playlistId)?.also { _playlist.value = it }

          // Resolve local/offline items via MediaFileRepository even inside YouTube/M3U
          // playlists so offline videos keep their real resolution, size, duration, and thumbnail.
          val localItems = itemsList.filterNot { it.isRemoteItem }
          val localVideosByPath: Map<String, Video> = if (localItems.isNotEmpty()) {
            val bucketIds = localItems.mapNotNull { item -> File(item.filePath).parent }.toSet()
            MediaFileRepository.getVideosForBuckets(getApplication(), bucketIds)
              .associateBy { it.path }
          } else {
            emptyMap()
          }

          val videoItemsList = itemsList.mapNotNull { item ->
            if (item.isRemoteItem) {
              try {
                val durationMs = (item.videoDurationSeconds?.takeIf { it > 0 } ?: 0).toLong() * 1000L
                var video = Video(
                  id = item.id.toLong(),
                  title = item.fileName,
                  displayName = item.fileName,
                  path = item.filePath,
                  uri = android.net.Uri.parse(item.filePath),
                  duration = durationMs,
                  durationFormatted = if (durationMs > 0L) {
                    MediaFormatter.formatDuration(durationMs)
                  } else {
                    "00:00"
                  },
                  size = 0L,
                  sizeFormatted = "0 B",
                  dateModified = 0L,
                  dateAdded = item.addedAt,
                  mimeType = "video/*",
                  bucketId = if (playlist?.isWebPlaylist == true) "web_playlist_$playlistId" else "m3u_playlist_$playlistId",
                  bucketDisplayName = playlist?.name ?: "Playlist",
                  width = 0,
                  height = 0,
                  fps = 0f,
                  resolution = "--",
                )

                val state = playbackIndex.forVideoPathOrName(item.filePath, video.displayName)
                if (state?.savedOrientation != null) {
                  video = video.copy(savedOrientation = state.savedOrientation)
                }

                PlaylistVideoItem(item, video)
              } catch (e: Exception) {
                null
              }
            } else {
              var matchedVideo = localVideosByPath[item.filePath]
                ?: VideoScanUtils.getVideoByPath(getApplication(), item.filePath)
              if (matchedVideo != null) {
                val state = playbackIndex.forVideoPathOrName(matchedVideo.path, matchedVideo.displayName)
                if (state?.savedOrientation != null) {
                  matchedVideo = matchedVideo.copy(savedOrientation = state.savedOrientation)
                }
                PlaylistVideoItem(item, matchedVideo)
              } else {
                null
              }
            }
          }
          _items.value = videoItemsList
        }
      } finally {
        _isLoading.value = false
      }
    }
  }

  override fun refresh(silent: Boolean) {
    loadData()
  }

  // Compatibility method for Screen
  suspend fun refreshNow() {
    loadData()
  }

  suspend fun updatePlaylistName(newName: String) {
    if (playlistId < 0) return
    _playlist.value?.let { playlist ->
      playlistRepository.updatePlaylist(playlist.copy(name = newName))
    }
  }

  suspend fun removeVideoFromPlaylist(item: PlaylistVideoItem) {
    if (playlistId < 0) return
    playlistRepository.removeItemFromPlaylist(item.playlistItem)
  }

  suspend fun removeVideosFromPlaylist(items: List<PlaylistVideoItem>) {
    if (playlistId < 0) return
    playlistRepository.removeItemsFromPlaylist(items.map { it.playlistItem })
  }

  suspend fun updatePlayHistory(filePath: String, position: Long = 0) {
    if (playlistId < 0) return
    playlistRepository.updatePlayHistory(playlistId, filePath, position)
  }

  suspend fun reorderPlaylistItems(fromIndex: Int, toIndex: Int) {
    if (playlistId < 0) return
    val currentItems = _items.value.toMutableList()
    if (fromIndex < 0 || fromIndex >= currentItems.size || toIndex < 0 || toIndex >= currentItems.size) {
      return
    }

    val item = currentItems.removeAt(fromIndex)
    currentItems.add(toIndex, item)
    _items.value = currentItems

    val newOrder = currentItems.map { it.playlistItem.id }
    playlistRepository.reorderPlaylistItems(playlistId, newOrder)
  }

  suspend fun refreshM3UPlaylist(): Result<Unit> {
    if (playlistId < 0) return Result.success(Unit)
    if (_isSyncing.value) return Result.success(Unit)
    return try {
      _isSyncing.value = true
      _isLoading.value = true
      playlistRepository.refreshM3UPlaylist(playlistId)
    } finally {
      _isLoading.value = false
      _isSyncing.value = false
    }
  }

  suspend fun syncYoutubePlaylist(): Result<YoutubePlaylistImportStats> {
    if (playlistId < 0) return Result.success(YoutubePlaylistImportStats(0, 0, 0))
    if (_isSyncing.value) return Result.success(YoutubePlaylistImportStats(playlistId.toLong(), 0, 0))
    return try {
      _isSyncing.value = true
      _isLoading.value = true
      playlistRepository.syncYoutubePlaylist(playlistId)
    } finally {
      _isLoading.value = false
      _isSyncing.value = false
    }
  }

  /**
   * Triggers a background YouTube resync if this playlist has auto-sync enabled
   * and its configured interval has elapsed (or is set to Every time).
   * Keeps existing cached items visible while syncing and fails quietly when offline.
   */
  fun maybeAutoSyncOnOpen() {
    if (playlistId < 0 || _isSyncing.value) return
    viewModelScope.launch(Dispatchers.IO) {
      val current = _playlist.value ?: playlistRepository.getPlaylistById(playlistId) ?: return@launch
      if (!current.isAutoSyncDue()) return@launch
      if (_isSyncing.value) return@launch
      _isSyncing.value = true
      try {
        playlistRepository.syncYoutubePlaylist(playlistId)
          .onSuccess { stats ->
            _autoSyncEvents.tryEmit(stats)
          }
          .onFailure { error ->
            Log.w(TAG, "Auto-sync failed for playlist $playlistId: ${error.message}")
          }
      } finally {
        _isSyncing.value = false
      }
    }
  }

  suspend fun setPlaylistThumbnail(path: String?) {
    if (playlistId < 0) return
    playlistRepository.setPlaylistCustomThumbnail(playlistId, path)
    _playlist.value = playlistRepository.getPlaylistById(playlistId)
  }
}
