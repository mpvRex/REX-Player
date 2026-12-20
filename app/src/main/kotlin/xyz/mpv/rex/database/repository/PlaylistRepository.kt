package xyz.mpv.rex.database.repository

import android.content.Context
import android.net.Uri
import xyz.mpv.rex.database.dao.PlaylistDao
import xyz.mpv.rex.database.entities.PlaylistAutoSyncPeriod
import xyz.mpv.rex.database.entities.PlaylistEntity
import xyz.mpv.rex.database.entities.PlaylistItemEntity
import xyz.mpv.rex.domain.ytdl.YtDlClient
import xyz.mpv.rex.domain.ytdl.model.ResolvedPlaylist
import xyz.mpv.rex.preferences.YtdlPreferences
import xyz.mpv.rex.utils.media.M3UParser
import xyz.mpv.rex.utils.media.M3UParseResult
import xyz.mpv.rex.utils.media.M3UPlaylistItem
import xyz.mpv.rex.utils.media.YouTubeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Outcome stats for a YouTube/web playlist import or sync — consumed by the UI
 * to surface truncation notices when the remote playlist holds more entries
 * than were imported.
 */
data class YoutubePlaylistImportStats(
  val playlistId: Long,
  val importedEntries: Int,
  val availableEntries: Int,
)

/**
 * Result of checking candidate `(filePath, fileName)` items against the items
 * already stored in a target playlist.
 */
data class PlaylistDuplicateCheck(
  val newItems: List<Pair<String, String>>,
  val duplicateItems: List<Pair<String, String>>,
) {
  val hasDuplicates: Boolean get() = duplicateItems.isNotEmpty()
  val allDuplicates: Boolean get() = newItems.isEmpty() && duplicateItems.isNotEmpty()

  companion object {
    fun partition(
      existingPaths: Set<String>,
      candidates: List<Pair<String, String>>,
    ): PlaylistDuplicateCheck {
      val seenNew = HashSet<String>()
      val newItems = mutableListOf<Pair<String, String>>()
      val duplicateItems = mutableListOf<Pair<String, String>>()
      for (item in candidates) {
        if (item.first in existingPaths || !seenNew.add(item.first)) {
          duplicateItems += item
        } else {
          newItems += item
        }
      }
      return PlaylistDuplicateCheck(
        newItems = newItems,
        duplicateItems = duplicateItems,
      )
    }
  }
}

class PlaylistRepository internal constructor(
  private val playlistDao: PlaylistDao,
  private val extractPlaylist: suspend (url: String, limit: Int) -> ResolvedPlaylist,
  private val coversDirProvider: () -> File,
  private val fetchImageBytes: (List<String>) -> ByteArray? = YouTubeUtils::fetchFirstImageBytes,
) {
  constructor(
    playlistDao: PlaylistDao,
    ytDlClient: YtDlClient,
    ytdlPreferences: YtdlPreferences,
    appContext: Context,
  ) : this(
    playlistDao = playlistDao,
    extractPlaylist = { url, limit ->
      val baseOptions = ytdlPreferences.buildExtractionOptions()
      val options = baseOptions.copy(
        playlistLimit = limit,
        // Drop mobile UAs for YouTube playlist extraction so YouTube serves the
        // desktop twoColumn layout that yt-dlp's YoutubeTabIE expects.
        userAgent = baseOptions.userAgent?.takeUnless(YouTubeUtils::isMobileUserAgent),
      )
      ytDlClient.extractPlaylist(url, options)
    },
    coversDirProvider = { File(appContext.filesDir, "playlist_covers") },
  )
  // Playlist operations
  suspend fun createPlaylist(name: String): Long {
    val now = System.currentTimeMillis()
    return playlistDao.insertPlaylist(
      PlaylistEntity(
        name = name,
        createdAt = now,
        updatedAt = now,
      ),
    )
  }

  suspend fun updatePlaylist(playlist: PlaylistEntity) {
    playlistDao.updatePlaylist(playlist.copy(updatedAt = System.currentTimeMillis()))
  }

  suspend fun deletePlaylist(playlist: PlaylistEntity) {
    playlistDao.deletePlaylist(playlist)
    runCatching {
      val generatedCover = coverFileFor(playlist.id.toLong())
      if (generatedCover.exists()) {
        generatedCover.delete()
      }
    }
  }

  fun observeAllPlaylists(): Flow<List<PlaylistEntity>> = playlistDao.observeAllPlaylists()

  suspend fun getAllPlaylists(): List<PlaylistEntity> = playlistDao.getAllPlaylists()

  suspend fun getPlaylistById(playlistId: Int): PlaylistEntity? = playlistDao.getPlaylistById(playlistId)

  fun observePlaylistById(playlistId: Int): Flow<PlaylistEntity?> = playlistDao.observePlaylistById(playlistId)

  // Playlist item operations
  suspend fun addItemToPlaylist(playlistId: Int, filePath: String, fileName: String) {
    val maxPosition = playlistDao.getMaxPosition(playlistId) ?: -1
    playlistDao.insertPlaylistItem(
      PlaylistItemEntity(
        playlistId = playlistId,
        filePath = filePath,
        fileName = fileName,
        position = maxPosition + 1,
        addedAt = System.currentTimeMillis(),
      ),
    )
    // Update playlist's updatedAt timestamp
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun partitionPlaylistDuplicates(
    playlistId: Int,
    items: List<Pair<String, String>>,
  ): PlaylistDuplicateCheck {
    val existingPaths = playlistDao.getPlaylistItems(playlistId)
      .mapTo(HashSet()) { it.filePath }
    return PlaylistDuplicateCheck.partition(existingPaths, items)
  }

  suspend fun addItemsToPlaylist(playlistId: Int, items: List<Pair<String, String>>) {
    val maxPosition = playlistDao.getMaxPosition(playlistId) ?: -1
    val now = System.currentTimeMillis()
    val playlistItems = items.mapIndexed { index, (filePath, fileName) ->
      PlaylistItemEntity(
        playlistId = playlistId,
        filePath = filePath,
        fileName = fileName,
        position = maxPosition + 1 + index,
        addedAt = now,
      )
    }
    playlistDao.insertPlaylistItems(playlistItems)
    // Update playlist's updatedAt timestamp
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun removeItemFromPlaylist(item: PlaylistItemEntity) {
    playlistDao.deletePlaylistItem(item)
    // Update playlist's updatedAt timestamp
    getPlaylistById(item.playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun removeItemsFromPlaylist(items: List<PlaylistItemEntity>) {
    if (items.isEmpty()) return
    // Use batch delete for better performance and to avoid race conditions
    playlistDao.deletePlaylistItems(items)
    // Update playlist's updatedAt timestamp
    getPlaylistById(items.first().playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun removeItemById(itemId: Int) {
    playlistDao.deletePlaylistItemById(itemId)
  }

  suspend fun clearPlaylist(playlistId: Int) {
    playlistDao.deleteAllItemsFromPlaylist(playlistId)
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  fun observePlaylistItems(playlistId: Int): Flow<List<PlaylistItemEntity>> =
    playlistDao.observePlaylistItems(playlistId)

  suspend fun getPlaylistItems(playlistId: Int): List<PlaylistItemEntity> =
    playlistDao.getPlaylistItems(playlistId)

  fun observePlaylistItemCount(playlistId: Int): Flow<Int> =
    playlistDao.observePlaylistItemCount(playlistId)

  suspend fun getPlaylistItemCount(playlistId: Int): Int =
    playlistDao.getPlaylistItemCount(playlistId)

  suspend fun getFirstPlaylistItemPath(playlistId: Int): String? =
    playlistDao.getFirstPlaylistItemPath(playlistId)

  suspend fun setPlaylistCustomThumbnail(playlistId: Int, path: String?) {
    playlistDao.updateCustomThumbnailPath(playlistId, path)
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  suspend fun getEffectiveThumbnailPath(playlistId: Int): String? =
    playlistDao.getEffectiveThumbnailPath(playlistId)

  suspend fun reorderPlaylistItems(playlistId: Int, newOrder: List<Int>) {
    playlistDao.reorderPlaylistItems(playlistId, newOrder)
    getPlaylistById(playlistId)?.let { playlist ->
      updatePlaylist(playlist)
    }
  }

  // Helper to get playlist items as URIs for playback
  suspend fun getPlaylistItemsAsUris(playlistId: Int): List<Uri> {
    return getPlaylistItems(playlistId).map { item ->
      if (item.filePath.startsWith("/") || item.filePath.startsWith("file://")) {
        val path = if (item.filePath.startsWith("file://")) item.filePath.removePrefix("file://") else item.filePath
        Uri.fromFile(java.io.File(path))
      } else {
        Uri.parse(item.filePath)
      }
    }
  }

  /**
   * Get a windowed subset of playlist items as URIs to avoid loading huge playlists at once.
   * This prevents ANR issues and TransactionTooLargeException with large M3U playlists.
   * 
   * @param playlistId The playlist ID
   * @param centerIndex The index to center the window around (typically current playing position)
   * @param windowSize Total number of items to load (default 100)
   * @return List of URIs in the windowed range
   */
  suspend fun getPlaylistItemsWindowAsUris(
    playlistId: Int, 
    centerIndex: Int = 0, 
    windowSize: Int = 100
  ): List<Uri> {
    val totalCount = getPlaylistItemCount(playlistId)
    if (totalCount == 0) return emptyList()
    
    // If playlist is small enough, return all items
    if (totalCount <= windowSize) {
      return getPlaylistItemsAsUris(playlistId)
    }
    
    // Calculate window boundaries
    val halfWindow = windowSize / 2
    val startPosition = (centerIndex - halfWindow).coerceAtLeast(0)
    val endPosition = (startPosition + windowSize).coerceAtMost(totalCount)
    
    // Get items in range
    return playlistDao.getPlaylistItemsInRange(playlistId, startPosition, endPosition)
      .map { item ->
        if (item.filePath.startsWith("/") || item.filePath.startsWith("file://")) {
          val path = if (item.filePath.startsWith("file://")) item.filePath.removePrefix("file://") else item.filePath
          Uri.fromFile(java.io.File(path))
        } else {
          Uri.parse(item.filePath)
        }
      }
  }

  // Play history operations
  suspend fun updatePlayHistory(playlistId: Int, filePath: String, position: Long = 0) {
    playlistDao.updatePlayHistory(playlistId, filePath, System.currentTimeMillis(), position)
  }

  suspend fun getRecentlyPlayedInPlaylist(playlistId: Int, limit: Int = 20): List<PlaylistItemEntity> {
    return playlistDao.getRecentlyPlayedInPlaylist(playlistId, limit)
  }

  fun observeRecentlyPlayedInPlaylist(playlistId: Int, limit: Int = 20): Flow<List<PlaylistItemEntity>> {
    return playlistDao.observeRecentlyPlayedInPlaylist(playlistId, limit)
  }

  suspend fun getPlaylistItemByPath(playlistId: Int, filePath: String): PlaylistItemEntity? {
    return playlistDao.getPlaylistItemByPath(playlistId, filePath)
  }

  // M3U Playlist operations
  suspend fun createM3UPlaylist(url: String): Result<Long> {
    return try {
      val parseResult = M3UParser.parseFromUrl(url)
      
      when (parseResult) {
        is M3UParseResult.Success -> {
          val now = System.currentTimeMillis()
          val playlistId = playlistDao.insertPlaylist(
            PlaylistEntity(
              name = parseResult.playlistName,
              createdAt = now,
              updatedAt = now,
              m3uSourceUrl = url,
              isM3uPlaylist = true,
              sourceType = PlaylistEntity.SOURCE_TYPE_M3U,
            )
          )
          
          // Add all items from the M3U playlist
          val items = parseResult.items.mapIndexed { index, m3uItem ->
            PlaylistItemEntity(
              playlistId = playlistId.toInt(),
              filePath = m3uItem.url,
              fileName = m3uItem.title ?: "Item ${index + 1}",
              position = index,
              addedAt = now
            )
          }
          
          playlistDao.insertPlaylistItems(items)
          
          Result.success(playlistId)
        }
        is M3UParseResult.Error -> {
          Result.failure(Exception(parseResult.message, parseResult.exception))
        }
      }
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun createM3UPlaylistFromFile(context: Context, uri: Uri): Result<Long> {
    return try {
      val parseResult = M3UParser.parseFromUri(context, uri)
      
      when (parseResult) {
        is M3UParseResult.Success -> {
          val now = System.currentTimeMillis()
          val playlistId = playlistDao.insertPlaylist(
            PlaylistEntity(
              name = parseResult.playlistName,
              createdAt = now,
              updatedAt = now,
              m3uSourceUrl = null, // Local file, no URL to refresh from
              isM3uPlaylist = true,
              sourceType = PlaylistEntity.SOURCE_TYPE_M3U,
            )
          )
          
          // Add all items from the M3U playlist
          val items = parseResult.items.mapIndexed { index, m3uItem ->
            PlaylistItemEntity(
              playlistId = playlistId.toInt(),
              filePath = m3uItem.url,
              fileName = m3uItem.title ?: "Item ${index + 1}",
              position = index,
              addedAt = now
            )
          }
          
          playlistDao.insertPlaylistItems(items)
          
          Result.success(playlistId)
        }
        is M3UParseResult.Error -> {
          Result.failure(Exception(parseResult.message, parseResult.exception))
        }
      }
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun refreshM3UPlaylist(playlistId: Int): Result<Unit> {
    return try {
      val playlist = getPlaylistById(playlistId)
        ?: return Result.failure(Exception("Playlist not found"))
      
      if (!playlist.isM3uPlaylist || playlist.m3uSourceUrl == null) {
        return Result.failure(Exception("Not an M3U playlist or no source URL available"))
      }
      
      val parseResult = M3UParser.parseFromUrl(playlist.m3uSourceUrl)
      
      when (parseResult) {
        is M3UParseResult.Success -> {
          val existingItems = playlistDao.getPlaylistItems(playlistId)
          val offlineItems = existingItems.filterNot { it.isRemoteItem }
          val previousHistoryByUrl = existingItems
            .filter { it.isRemoteItem }
            .associateBy { it.filePath }

          // Clear existing items
          playlistDao.deleteAllItemsFromPlaylist(playlistId)
          
          // Add refreshed remote items, followed by any user-added offline items untouched
          val now = System.currentTimeMillis()
          val refreshedRemote = parseResult.items.mapIndexed { index, m3uItem ->
            val prev = previousHistoryByUrl[m3uItem.url]
            PlaylistItemEntity(
              playlistId = playlistId,
              filePath = m3uItem.url,
              fileName = m3uItem.title ?: "Item ${index + 1}",
              position = index,
              addedAt = prev?.addedAt ?: now,
              lastPlayedAt = prev?.lastPlayedAt ?: 0L,
              playCount = prev?.playCount ?: 0,
              lastPosition = prev?.lastPosition ?: 0L,
            )
          }
          val preservedOffline = offlineItems.mapIndexed { offset, offlineItem ->
            offlineItem.copy(
              id = 0,
              playlistId = playlistId,
              position = refreshedRemote.size + offset,
            )
          }
          
          playlistDao.insertPlaylistItems(refreshedRemote + preservedOffline)
          updatePlaylist(playlist)
          
          Result.success(Unit)
        }
        is M3UParseResult.Error -> {
          Result.failure(Exception(parseResult.message, parseResult.exception))
        }
      }
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  // YouTube (yt-dlp web) Playlist operations

  companion object {
    /** Caps fetched entries per import/sync — keeps the AIDL result Bundle far below the ~1 MB Binder limit. */
    internal const val YT_IMPORT_ENTRY_LIMIT = 1000
  }

  /** True when [url] is a valid http(s) YouTube playlist/collection URL. */
  fun isYoutubePlaylistUrl(url: String): Boolean = YouTubeUtils.isYoutubePlaylistUrl(url)

  /**
   * Imports a YouTube playlist through the REX Ytdlp add-on and stores it as a
   * "web" playlist whose items are the playable watch URLs.
   *
   * When [customName] is blank the remote playlist title is used, then "Playlist".
   */
  suspend fun createYoutubePlaylist(
    url: String,
    customName: String? = null,
    autoSyncPeriod: PlaylistAutoSyncPeriod? = null,
  ): Result<YoutubePlaylistImportStats> {
    if (!isYoutubePlaylistUrl(url)) {
      return Result.failure(IllegalArgumentException("Not a valid YouTube playlist URL"))
    }
    return webPlaylistUpsert(
      sourceUrl = url.trim(),
      existing = null,
      customName = customName,
      autoSyncPeriod = autoSyncPeriod,
    )
  }

  /**
   * Re-fetches a "web" playlist from its stored source URL and replaces all items.
   * The playlist keeps its current name (user renames survive a sync), auto-sync
   * configuration, any user-set custom thumbnail, and per-item playback history
   * for surviving URLs.
   */
  suspend fun syncYoutubePlaylist(playlistId: Int): Result<YoutubePlaylistImportStats> {
    val playlist = getPlaylistById(playlistId)
      ?: return Result.failure(Exception("Playlist not found"))
    if (!playlist.isWebPlaylist || playlist.m3uSourceUrl.isNullOrBlank()) {
      return Result.failure(Exception("Not a YouTube playlist or no source URL available"))
    }
    // Keep the user-visible name and auto-sync period unchanged on sync
    return webPlaylistUpsert(
      sourceUrl = playlist.m3uSourceUrl,
      existing = playlist,
      customName = playlist.name,
      autoSyncPeriod = playlist.parsedAutoSyncPeriod,
    )
  }

  /**
   * Updates editable settings (name and auto-sync period) on an existing YouTube playlist
   * without altering its items, source URL, cover art, or last-synced timestamp.
   */
  suspend fun updateYoutubePlaylistSettings(
    playlistId: Int,
    name: String,
    autoSyncPeriod: PlaylistAutoSyncPeriod?,
  ) {
    val playlist = getPlaylistById(playlistId) ?: return
    val trimmedName = name.trim().ifBlank { playlist.name }
    playlistDao.updatePlaylist(
      playlist.copy(
        name = trimmedName,
        autoSyncPeriod = autoSyncPeriod?.storageKey,
        updatedAt = System.currentTimeMillis(),
      ),
    )
  }

  private suspend fun webPlaylistUpsert(
    sourceUrl: String,
    existing: PlaylistEntity?,
    customName: String?,
    autoSyncPeriod: PlaylistAutoSyncPeriod?,
  ): Result<YoutubePlaylistImportStats> {
    return try {
      val resolved = extractPlaylist(sourceUrl, YT_IMPORT_ENTRY_LIMIT)

      when {
        !resolved.isSuccess ->
          Result.failure(Exception(resolved.errorMessage ?: "Playlist extraction failed"))
        resolved.entries.isEmpty() ->
          Result.failure(Exception("No playlist items found"))
        else -> {
          val now = System.currentTimeMillis()
          val name = customName?.trim()?.takeIf { it.isNotBlank() }
            ?: resolved.title?.takeIf { it.isNotBlank() }
            ?: "Playlist"

          val existingItems = if (existing != null) {
            playlistDao.getPlaylistItems(existing.id)
          } else {
            emptyList()
          }
          val offlineItems = existingItems.filterNot { it.isRemoteItem }
          val previousHistoryByUrl: Map<String, PlaylistItemEntity> =
            existingItems
              .filter { it.isRemoteItem }
              .associateBy { it.filePath }

          val playlistId: Long =
            if (existing != null) {
              playlistDao.updatePlaylist(
                existing.copy(
                  name = name,
                  updatedAt = now,
                  lastSyncedAt = now,
                ),
              )
              existing.id.toLong()
            } else {
              playlistDao.insertPlaylist(
                PlaylistEntity(
                  name = name,
                  createdAt = now,
                  updatedAt = now,
                  m3uSourceUrl = sourceUrl, // shared source-url column: M3U and web playlists both use it
                  sourceType = PlaylistEntity.SOURCE_TYPE_WEB,
                  autoSyncPeriod = autoSyncPeriod?.storageKey,
                  lastSyncedAt = now,
                ),
              )
            }

          if (existing != null) {
            playlistDao.deleteAllItemsFromPlaylist(existing.id)
          }

          val refreshedRemoteItems = resolved.entries.mapIndexed { index, entry ->
            val prev = previousHistoryByUrl[entry.url]
            PlaylistItemEntity(
              playlistId = playlistId.toInt(),
              filePath = entry.url,
              fileName = entry.title.ifBlank { "Video ${index + 1}" },
              position = index,
              addedAt = prev?.addedAt ?: now,
              lastPlayedAt = prev?.lastPlayedAt ?: 0L,
              playCount = prev?.playCount ?: 0,
              lastPosition = prev?.lastPosition ?: 0L,
              videoDurationSeconds = entry.durationSeconds.takeIf { it > 0 },
            )
          }

          // Preserve any offline/local videos the user manually added to this YouTube playlist
          val preservedOfflineItems = offlineItems.mapIndexed { offset, offlineItem ->
            offlineItem.copy(
              id = 0,
              playlistId = playlistId.toInt(),
              position = refreshedRemoteItems.size + offset,
            )
          }

          playlistDao.insertPlaylistItems(refreshedRemoteItems + preservedOfflineItems)

          val firstEntry = resolved.entries.firstOrNull()
          updatePlaylistCover(
            playlistId = playlistId,
            firstVideoUrl = firstEntry?.url,
            thumbnailUrl = firstEntry?.thumbnailUrl,
            existing = existing,
          )

          val available = resolved.totalCount.takeIf { it > resolved.entries.size }
            ?: resolved.entries.size
          Result.success(
            YoutubePlaylistImportStats(
              playlistId = playlistId,
              importedEntries = resolved.entries.size,
              availableEntries = available,
            ),
          )
        }
      }
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  /**
   * Downloads the first entry's artwork as the playlist cover (best-effort).
   * On sync, only replaces the file we generated ourselves — a user-picked
   * thumbnail is never overwritten.
   */
  private suspend fun updatePlaylistCover(
    playlistId: Long,
    firstVideoUrl: String?,
    thumbnailUrl: String?,
    existing: PlaylistEntity?,
  ) {
    if (firstVideoUrl.isNullOrBlank() && thumbnailUrl.isNullOrBlank()) return
    withContext(Dispatchers.IO) {
      runCatching {
        val coverFile = coverFileFor(playlistId)
        val userSetCover = existing?.customThumbnailPath
          ?.let { userPath -> userPath != coverFile.absolutePath }
          ?: false
        if (existing != null && userSetCover) return@runCatching

        val videoId = firstVideoUrl?.let(YouTubeUtils::videoIdFromUrl)
          ?: thumbnailUrl?.let(YouTubeUtils::videoIdFromUrl)
        val candidates = buildList {
          if (videoId != null) {
            addAll(YouTubeUtils.thumbnailUrlCandidates(videoId, preferHighRes = true))
          }
          thumbnailUrl?.takeIf { it.isNotBlank() }?.let(::add)
        }.distinct()
        val bytes = fetchImageBytes(candidates) ?: return@runCatching

        coverFile.parentFile?.mkdirs()
        FileOutputStream(coverFile).use { out ->
          out.write(bytes)
          out.flush()
        }
        setPlaylistCustomThumbnail(playlistId.toInt(), coverFile.absolutePath)
      }.onFailure {
        // Cover is decorative — never fail the import because of it
        android.util.Log.w("PlaylistRepository", "Playlist cover download failed", it)
      }
    }
  }

  private fun coverFileFor(playlistId: Long): File =
    File(coversDirProvider(), "playlist_$playlistId.jpg")
}
