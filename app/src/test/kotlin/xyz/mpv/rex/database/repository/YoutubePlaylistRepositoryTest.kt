package xyz.mpv.rex.database.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.mpv.rex.database.dao.PlaylistDao
import xyz.mpv.rex.database.entities.PlaylistAutoSyncPeriod
import xyz.mpv.rex.database.entities.PlaylistEntity
import xyz.mpv.rex.database.entities.PlaylistItemEntity
import xyz.mpv.rex.domain.ytdl.model.ResolvedPlaylist
import xyz.mpv.rex.domain.ytdl.model.ResolvedPlaylistEntry
import java.io.File

class YoutubePlaylistRepositoryTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  private class FakePlaylistDao : PlaylistDao {
    private var nextPlaylistId = 1
    private var nextItemId = 1
    val playlists = MutableStateFlow<List<PlaylistEntity>>(emptyList())
    val items = MutableStateFlow<List<PlaylistItemEntity>>(emptyList())

    override suspend fun insertPlaylist(playlist: PlaylistEntity): Long {
      val id = if (playlist.id > 0) playlist.id else nextPlaylistId++
      val stored = playlist.copy(id = id)
      playlists.value = playlists.value.filterNot { it.id == id } + stored
      return id.toLong()
    }

    override suspend fun updatePlaylist(playlist: PlaylistEntity) {
      playlists.value = playlists.value.map { if (it.id == playlist.id) playlist else it }
    }

    override suspend fun deletePlaylist(playlist: PlaylistEntity) {
      playlists.value = playlists.value.filterNot { it.id == playlist.id }
      items.value = items.value.filterNot { it.playlistId == playlist.id }
    }

    override fun observeAllPlaylists(): Flow<List<PlaylistEntity>> = playlists
    override suspend fun getAllPlaylists(): List<PlaylistEntity> = playlists.value
    override suspend fun getPlaylistById(playlistId: Int): PlaylistEntity? =
      playlists.value.find { it.id == playlistId }
    override fun observePlaylistById(playlistId: Int): Flow<PlaylistEntity?> =
      playlists.map { list -> list.find { it.id == playlistId } }

    override suspend fun insertPlaylistItem(item: PlaylistItemEntity) {
      val id = if (item.id > 0) item.id else nextItemId++
      items.value = items.value + item.copy(id = id)
    }

    override suspend fun insertPlaylistItems(items: List<PlaylistItemEntity>) {
      items.forEach { insertPlaylistItem(it) }
    }

    override suspend fun updatePlaylistItem(item: PlaylistItemEntity) {
      items.value = items.value.map { if (it.id == item.id) item else it }
    }

    override suspend fun deletePlaylistItem(item: PlaylistItemEntity) {
      items.value = items.value.filterNot { it.id == item.id }
    }

    override suspend fun deletePlaylistItems(items: List<PlaylistItemEntity>) {
      val ids = items.map { it.id }.toSet()
      this.items.value = this.items.value.filterNot { it.id in ids }
    }

    override suspend fun deletePlaylistItemById(itemId: Int) {
      items.value = items.value.filterNot { it.id == itemId }
    }

    override suspend fun deletePlaylistItemsByIds(itemIds: List<Int>) {
      val ids = itemIds.toSet()
      items.value = items.value.filterNot { it.id in ids }
    }

    override fun observePlaylistItems(playlistId: Int): Flow<List<PlaylistItemEntity>> =
      items.map { list -> list.filter { it.playlistId == playlistId }.sortedBy { it.position } }

    override suspend fun getPlaylistItems(playlistId: Int): List<PlaylistItemEntity> =
      items.value.filter { it.playlistId == playlistId }.sortedBy { it.position }

    override suspend fun getPlaylistItemCount(playlistId: Int): Int = getPlaylistItems(playlistId).size
    override fun observePlaylistItemCount(playlistId: Int): Flow<Int> =
      observePlaylistItems(playlistId).map { it.size }

    override suspend fun deleteAllItemsFromPlaylist(playlistId: Int) {
      items.value = items.value.filterNot { it.playlistId == playlistId }
    }

    override suspend fun updateItemPosition(itemId: Int, newPosition: Int) {
      items.value = items.value.map { if (it.id == itemId) it.copy(position = newPosition) else it }
    }

    override suspend fun getMaxPosition(playlistId: Int): Int? =
      getPlaylistItems(playlistId).maxOfOrNull { it.position }

    override suspend fun getFirstPlaylistItemPath(playlistId: Int): String? =
      getPlaylistItems(playlistId).firstOrNull()?.filePath

    override suspend fun updateCustomThumbnailPath(playlistId: Int, path: String?) {
      playlists.value = playlists.value.map {
        if (it.id == playlistId) it.copy(customThumbnailPath = path) else it
      }
    }

    override suspend fun getEffectiveThumbnailPath(playlistId: Int): String? =
      getPlaylistById(playlistId)?.customThumbnailPath ?: getFirstPlaylistItemPath(playlistId)

    override suspend fun updatePlayHistory(playlistId: Int, filePath: String, timestamp: Long, position: Long) {
      items.value = items.value.map {
        if (it.playlistId == playlistId && it.filePath == filePath) {
          it.copy(lastPlayedAt = timestamp, playCount = it.playCount + 1, lastPosition = position)
        } else it
      }
    }

    override suspend fun getRecentlyPlayedInPlaylist(playlistId: Int, limit: Int): List<PlaylistItemEntity> =
      getPlaylistItems(playlistId).sortedByDescending { it.lastPlayedAt }.take(limit)

    override fun observeRecentlyPlayedInPlaylist(playlistId: Int, limit: Int): Flow<List<PlaylistItemEntity>> =
      observePlaylistItems(playlistId).map { list -> list.sortedByDescending { it.lastPlayedAt }.take(limit) }

    override suspend fun getPlaylistItemByPath(playlistId: Int, filePath: String): PlaylistItemEntity? =
      getPlaylistItems(playlistId).find { it.filePath == filePath }

    override suspend fun getPlaylistItemsWindow(playlistId: Int, offset: Int, limit: Int): List<PlaylistItemEntity> =
      getPlaylistItems(playlistId).drop(offset).take(limit)

    override suspend fun getPlaylistItemsInRange(
      playlistId: Int,
      startPosition: Int,
      endPosition: Int,
    ): List<PlaylistItemEntity> =
      getPlaylistItems(playlistId).filter { it.position in startPosition until endPosition }
  }

  @Test
  fun `PlaylistEntity flags classify local, M3U, and web playlists accurately`() {
    val local = PlaylistEntity(name = "Local", createdAt = 0, updatedAt = 0)
    assertFalse(local.isRemotePlaylist)
    assertFalse(local.isWebPlaylist)
    assertFalse(local.canSyncFromSource)

    val m3uUrl = PlaylistEntity(
      name = "IPTV",
      createdAt = 0,
      updatedAt = 0,
      m3uSourceUrl = "https://example.com/list.m3u",
      isM3uPlaylist = true,
      sourceType = PlaylistEntity.SOURCE_TYPE_M3U,
    )
    assertTrue(m3uUrl.isRemotePlaylist)
    assertFalse(m3uUrl.isWebPlaylist)
    assertTrue(m3uUrl.canSyncFromSource)

    val m3uFile = m3uUrl.copy(m3uSourceUrl = null)
    assertTrue(m3uFile.isRemotePlaylist)
    assertFalse(m3uFile.canSyncFromSource)

    val web = PlaylistEntity(
      name = "YT",
      createdAt = 0,
      updatedAt = 0,
      m3uSourceUrl = "https://www.youtube.com/playlist?list=PL123",
      sourceType = PlaylistEntity.SOURCE_TYPE_WEB,
    )
    assertTrue(web.isRemotePlaylist)
    assertTrue(web.isWebPlaylist)
    assertTrue(web.canSyncFromSource)
  }

  @Test
  fun `createYoutubePlaylist validates URL, saves items with duration, cover, and truncation stats`() = runTest {
    val dao = FakePlaylistDao()
    val coversDir = File(tempFolder.root, "playlist_covers")
    var requestedLimit = -1

    val repo = PlaylistRepository(
      playlistDao = dao,
      extractPlaylist = { url, limit ->
        requestedLimit = limit
        ResolvedPlaylist(
          isSuccess = true,
          sourceUrl = url,
          title = "Remote Mix",
          entries = listOf(
            ResolvedPlaylistEntry(
              id = "dQw4w9WgXcQ",
              url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
              title = "Track One",
              artist = "Artist",
              thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
              durationSeconds = 212,
            ),
            ResolvedPlaylistEntry(
              id = "9bZkp7q19f0",
              url = "https://www.youtube.com/watch?v=9bZkp7q19f0",
              title = "",
              artist = null,
              thumbnailUrl = null,
              durationSeconds = 0,
            ),
          ),
          totalCount = 1500,
        )
      },
      coversDirProvider = { coversDir },
      fetchImageBytes = { byteArrayOf(1, 2, 3, 4) },
    )

    // Invalid URL rejected before extractor is touched
    val bad = repo.createYoutubePlaylist("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
    assertTrue(bad.isFailure)
    assertEquals(-1, requestedLimit)

    val result = repo.createYoutubePlaylist("https://www.youtube.com/playlist?list=PL123")
    assertTrue(result.isSuccess)
    val stats = result.getOrThrow()
    assertEquals(PlaylistRepository.YT_IMPORT_ENTRY_LIMIT, requestedLimit)
    assertEquals(2, stats.importedEntries)
    assertEquals(1500, stats.availableEntries)

    val stored = dao.getPlaylistById(stats.playlistId.toInt())
    assertNotNull(stored)
    assertEquals("Remote Mix", stored!!.name)
    assertEquals(PlaylistEntity.SOURCE_TYPE_WEB, stored.sourceType)
    assertTrue(stored.isWebPlaylist)
    assertNotNull(stored.customThumbnailPath)
    assertTrue(File(stored.customThumbnailPath!!).exists())

    val storedItems = dao.getPlaylistItems(stored.id)
    assertEquals(2, storedItems.size)
    assertEquals(212, storedItems[0].videoDurationSeconds)
    assertEquals("Video 2", storedItems[1].fileName)
    assertNull(storedItems[1].videoDurationSeconds)

    // Deleting the playlist cleans up the generated cover file
    val coverFile = File(stored.customThumbnailPath)
    repo.deletePlaylist(stored)
    assertFalse(coverFile.exists())
  }

  @Test
  fun `syncYoutubePlaylist preserves user title, user custom cover, and playback history`() = runTest {
    val dao = FakePlaylistDao()
    val coversDir = File(tempFolder.root, "playlist_covers")
    var syncRound = 0

    val repo = PlaylistRepository(
      playlistDao = dao,
      extractPlaylist = { url, _ ->
        syncRound++
        val entries = if (syncRound == 1) {
          listOf(
            ResolvedPlaylistEntry("dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "One", null, null, 120),
          )
        } else {
          listOf(
            ResolvedPlaylistEntry("dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "One (Updated)", null, null, 125),
            ResolvedPlaylistEntry("9bZkp7q19f0", "https://www.youtube.com/watch?v=9bZkp7q19f0", "Two", null, null, 240),
          )
        }
        ResolvedPlaylist(isSuccess = true, sourceUrl = url, title = "Remote Title $syncRound", entries = entries, totalCount = entries.size)
      },
      coversDirProvider = { coversDir },
      fetchImageBytes = { byteArrayOf(9, 8, 7) },
    )

    val created = repo.createYoutubePlaylist("https://www.youtube.com/playlist?list=PL123", customName = "My Favorites").getOrThrow()
    val pid = created.playlistId.toInt()

    // User sets a custom cover and plays item 1
    repo.setPlaylistCustomThumbnail(pid, "/storage/emulated/0/custom_cover.jpg")
    repo.updatePlayHistory(pid, "https://www.youtube.com/watch?v=dQw4w9WgXcQ", position = 45_000L)

    // Sync re-fetches playlist
    val synced = repo.syncYoutubePlaylist(pid).getOrThrow()
    assertEquals(2, synced.importedEntries)

    val updatedPlaylist = dao.getPlaylistById(pid)!!
    assertEquals("My Favorites", updatedPlaylist.name)
    assertEquals("/storage/emulated/0/custom_cover.jpg", updatedPlaylist.customThumbnailPath)

    val syncedItems = dao.getPlaylistItems(pid)
    assertEquals(2, syncedItems.size)
    assertEquals("One (Updated)", syncedItems[0].fileName)
    assertEquals(125, syncedItems[0].videoDurationSeconds)
    assertEquals(1, syncedItems[0].playCount)
    assertEquals(45_000L, syncedItems[0].lastPosition)
    assertTrue(syncedItems[0].lastPlayedAt > 0L)
    assertEquals(0, syncedItems[1].playCount)
  }

  @Test
  fun `syncYoutubePlaylist preserves user-added offline videos untouched`() = runTest {
    val dao = FakePlaylistDao()
    val coversDir = File(tempFolder.root, "playlist_covers")
    var syncRound = 0

    val repo = PlaylistRepository(
      playlistDao = dao,
      extractPlaylist = { url, _ ->
        syncRound++
        val entries = if (syncRound == 1) {
          listOf(
            ResolvedPlaylistEntry("dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Remote 1", null, null, 120),
          )
        } else {
          listOf(
            ResolvedPlaylistEntry("dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Remote 1", null, null, 120),
            ResolvedPlaylistEntry("9bZkp7q19f0", "https://www.youtube.com/watch?v=9bZkp7q19f0", "Remote 2", null, null, 200),
          )
        }
        ResolvedPlaylist(isSuccess = true, sourceUrl = url, title = "YT Mix", entries = entries, totalCount = entries.size)
      },
      coversDirProvider = { coversDir },
      fetchImageBytes = { null },
    )

    val pid = repo.createYoutubePlaylist("https://www.youtube.com/playlist?list=PL123").getOrThrow().playlistId.toInt()

    // User adds two offline local videos and plays one of them
    repo.addItemToPlaylist(pid, "/storage/emulated/0/Movies/offline_a.mkv", "offline_a.mkv")
    repo.addItemToPlaylist(pid, "/storage/emulated/0/Movies/offline_b.mp4", "offline_b.mp4")
    repo.updatePlayHistory(pid, "/storage/emulated/0/Movies/offline_a.mkv", position = 90_000L)

    // Sync playlist from YouTube
    val stats = repo.syncYoutubePlaylist(pid).getOrThrow()
    assertEquals(2, stats.importedEntries)

    val allItems = dao.getPlaylistItems(pid)
    assertEquals(4, allItems.size)
    assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", allItems[0].filePath)
    assertEquals("https://www.youtube.com/watch?v=9bZkp7q19f0", allItems[1].filePath)
    assertEquals("/storage/emulated/0/Movies/offline_a.mkv", allItems[2].filePath)
    assertEquals(2, allItems[2].position)
    assertEquals(1, allItems[2].playCount)
    assertEquals(90_000L, allItems[2].lastPosition)
    assertEquals("/storage/emulated/0/Movies/offline_b.mp4", allItems[3].filePath)
    assertEquals(3, allItems[3].position)
    assertFalse(allItems[2].isRemoteItem)
    assertTrue(allItems[0].isRemoteItem)
  }

  @Test
  fun `PlaylistEntity isAutoSyncDue respects off, every_time, daily, 3 days, and weekly intervals`() {
    val t0 = 1_700_000_000_000L
    val hour = 60L * 60L * 1000L
    val day = 24L * hour

    val base = PlaylistEntity(
      name = "YT",
      createdAt = t0,
      updatedAt = t0,
      m3uSourceUrl = "https://www.youtube.com/playlist?list=PL123",
      sourceType = PlaylistEntity.SOURCE_TYPE_WEB,
      lastSyncedAt = t0,
    )

    // Disabled -> never due
    assertFalse(base.isAutoSyncEnabled)
    assertFalse(base.isAutoSyncDue(t0 + 30 * day))

    // Every time -> always due even 1ms later
    val everyTime = base.copy(autoSyncPeriod = PlaylistAutoSyncPeriod.EVERY_TIME.storageKey)
    assertTrue(everyTime.isAutoSyncEnabled)
    assertTrue(everyTime.isAutoSyncDue(t0))
    assertTrue(everyTime.isAutoSyncDue(t0 + 1))

    // Daily -> due at >= 24h
    val daily = base.copy(autoSyncPeriod = PlaylistAutoSyncPeriod.DAILY.storageKey)
    assertFalse(daily.isAutoSyncDue(t0 + 23 * hour))
    assertTrue(daily.isAutoSyncDue(t0 + day))

    // 3 days -> due at >= 72h
    val threeDays = base.copy(autoSyncPeriod = PlaylistAutoSyncPeriod.THREE_DAYS.storageKey)
    assertFalse(threeDays.isAutoSyncDue(t0 + 2 * day + 23 * hour))
    assertTrue(threeDays.isAutoSyncDue(t0 + 3 * day))

    // Weekly -> due at >= 7d
    val weekly = base.copy(autoSyncPeriod = PlaylistAutoSyncPeriod.WEEKLY.storageKey)
    assertFalse(weekly.isAutoSyncDue(t0 + 6 * day + 23 * hour))
    assertTrue(weekly.isAutoSyncDue(t0 + 7 * day))

    // Never synced before (lastSyncedAt == 0) -> due immediately
    assertTrue(weekly.copy(lastSyncedAt = 0L).isAutoSyncDue(t0))

    // Non-web playlist -> never due
    val local = base.copy(sourceType = null, autoSyncPeriod = PlaylistAutoSyncPeriod.EVERY_TIME.storageKey)
    assertFalse(local.isAutoSyncDue(t0 + day))
  }

  @Test
  fun `createYoutubePlaylist and updateYoutubePlaylistSettings persist auto-sync period and lastSyncedAt`() = runTest {
    val dao = FakePlaylistDao()
    val coversDir = File(tempFolder.root, "playlist_covers")

    val repo = PlaylistRepository(
      playlistDao = dao,
      extractPlaylist = { url, _ ->
        ResolvedPlaylist(
          isSuccess = true,
          sourceUrl = url,
          title = "YT",
          entries = listOf(
            ResolvedPlaylistEntry("dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "One", null, null, 100),
          ),
          totalCount = 1,
        )
      },
      coversDirProvider = { coversDir },
      fetchImageBytes = { null },
    )

    val pid = repo.createYoutubePlaylist(
      url = "https://www.youtube.com/playlist?list=PL123",
      autoSyncPeriod = PlaylistAutoSyncPeriod.DAILY,
    ).getOrThrow().playlistId.toInt()

    val created = dao.getPlaylistById(pid)!!
    assertEquals(PlaylistAutoSyncPeriod.DAILY, created.parsedAutoSyncPeriod)
    assertTrue(created.lastSyncedAt > 0L)
    val initialSyncTs = created.lastSyncedAt

    // Edit name and switch period to WEEKLY; lastSyncedAt must be preserved
    repo.updateYoutubePlaylistSettings(
      playlistId = pid,
      name = "Renamed YT",
      autoSyncPeriod = PlaylistAutoSyncPeriod.WEEKLY,
    )
    val edited = dao.getPlaylistById(pid)!!
    assertEquals("Renamed YT", edited.name)
    assertEquals(PlaylistAutoSyncPeriod.WEEKLY, edited.parsedAutoSyncPeriod)
    assertEquals(initialSyncTs, edited.lastSyncedAt)

    // Disable auto-sync
    repo.updateYoutubePlaylistSettings(
      playlistId = pid,
      name = "Renamed YT",
      autoSyncPeriod = null,
    )
    val disabled = dao.getPlaylistById(pid)!!
    assertFalse(disabled.isAutoSyncEnabled)
    assertNull(disabled.autoSyncPeriod)
  }
}
