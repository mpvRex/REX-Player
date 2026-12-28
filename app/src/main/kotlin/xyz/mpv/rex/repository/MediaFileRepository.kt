package xyz.mpv.rex.repository

import android.content.Context
import xyz.mpv.rex.domain.browser.FileSystemItem
import xyz.mpv.rex.domain.browser.PathComponent
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.domain.media.model.VideoFolder
import xyz.mpv.rex.utils.storage.CoreMediaScanner
import xyz.mpv.rex.utils.storage.FileFilterUtils
import xyz.mpv.rex.utils.storage.VideoScanUtils
import xyz.mpv.rex.utils.storage.FileSystemOps
import xyz.mpv.rex.utils.storage.MediaScanPolicy
import xyz.mpv.rex.utils.storage.isPathExcluded
import xyz.mpv.rex.utils.media.MediaMetadataOps
import xyz.mpv.rex.domain.playbackstate.repository.PlaybackStateRepository
import xyz.mpv.rex.database.repository.HybridMediaIndexRepository
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.BrowserPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.io.File

/**
 * Unified repository for ALL media file operations.
 * Now refactored to delegate to specialized logic classes (Ops).
 */
object MediaFileRepository {

  /**
   * Clears all caches
   */
  fun clearCache() {
    CoreMediaScanner.clearCache()
  }

  // ==================== FOLDER OPERATIONS ====================

  suspend fun getAllVideoFolders(context: Context): List<VideoFolder> =
    MediaMetadataOps.getAllMediaFolders(context)

  suspend fun getAllVideoFoldersFast(context: Context, onProgress: ((Int) -> Unit)? = null): List<VideoFolder> = 
    getAllVideoFolders(context)

  // ==================== VIDEO FILE OPERATIONS ====================

  data class FolderVideosUpdate(
    val videos: List<Video>,
    val isFinal: Boolean,
  )

  suspend fun getVideosInFolder(context: Context, bucketId: String): List<Video> =
    withContext(Dispatchers.IO) {
      val koin = GlobalContext.get()
      val browserPreferences = koin.get<BrowserPreferences>()
      val showAudio = browserPreferences.showAudioFiles.get()
      val policy = MediaScanPolicy(
        includeNoMediaContent = browserPreferences.includeNoMediaContent.get(),
        showHiddenFiles = browserPreferences.showHiddenFiles.get(),
      )
      val direct = runCatching {
        VideoScanUtils.scanFolder(context, bucketId, policy, includeAudio = showAudio)
      }.getOrNull()?.takeIf { it.access == VideoScanUtils.FolderAccess.READABLE }?.videos.orEmpty()
      val indexed = koin.get<HybridMediaIndexRepository>().getVideosInFolder(bucketId, policy.includeNoMediaContent)
      mergeFolderVideos(direct, indexed)
    }

  /**
   * Progressive folder video stream for Album View:
   * emits MediaStore fast-pass + persisted index rows immediately before disk reconciliation
   * and external subtitle matching finish, then emits the authoritative final merged list.
   */
  fun getVideosInFolderFlow(
    context: Context,
    bucketId: String,
  ): Flow<FolderVideosUpdate> = channelFlow {
    val koin = GlobalContext.get()
    val browserPreferences = koin.get<BrowserPreferences>()
    val showAudio = browserPreferences.showAudioFiles.get()
    val policy = MediaScanPolicy(
      includeNoMediaContent = browserPreferences.includeNoMediaContent.get(),
      showHiddenFiles = browserPreferences.showHiddenFiles.get(),
    )
    val hybridIndex = koin.get<HybridMediaIndexRepository>()
    val indexed = runCatching { hybridIndex.getVideosInFolder(bucketId, policy.includeNoMediaContent) }.getOrElse { emptyList() }
    if (indexed.isNotEmpty()) {
      send(FolderVideosUpdate(videos = indexed, isFinal = false))
    }

    val direct = runCatching {
      VideoScanUtils.scanFolder(
        context = context,
        folderPath = bucketId,
        policy = policy,
        includeAudio = showAudio,
        onFastPass = { fastVideos ->
          val mergedFast = mergeFolderVideos(fastVideos, indexed)
          if (mergedFast.isNotEmpty()) {
            send(FolderVideosUpdate(videos = mergedFast, isFinal = false))
          }
        },
      )
    }.getOrNull()?.takeIf { it.access == VideoScanUtils.FolderAccess.READABLE }?.videos.orEmpty()

    send(FolderVideosUpdate(videos = mergeFolderVideos(direct, indexed), isFinal = true))
  }.flowOn(Dispatchers.IO)

  /**
   * Merges direct filesystem/MediaStore results with the persistent index.
   *
   * The direct scan may contain derived, non-persisted metadata such as matching
   * same-folder external subtitle formats. The persistent index does not currently
   * store that field, so blindly using associateBy(direct + indexed) lets the indexed
   * copy overwrite the richer direct copy and drops the external subtitle indicators.
   *
   * Keep the indexed record as the base for its persisted metadata, but carry over
   * subtitle-source metadata from the direct scan whenever the same media path exists
   * in both sources. Embedded subtitle metadata is merged conservatively as well.
   */
  internal fun mergeFolderVideos(
    direct: List<Video>,
    indexed: List<Video>,
  ): List<Video> {
    val merged = indexed
      .associateBy { video -> video.path.ifBlank { video.uri.toString() } }
      .toMutableMap()

    direct.forEach { directVideo ->
      val key = directVideo.path.ifBlank { directVideo.uri.toString() }
      val indexedVideo = merged[key]

      merged[key] = if (indexedVideo == null) {
        directVideo
      } else {
        indexedVideo.copy(
          hasEmbeddedSubtitles =
            directVideo.hasEmbeddedSubtitles || indexedVideo.hasEmbeddedSubtitles,
          subtitleCodec =
            directVideo.subtitleCodec.ifBlank { indexedVideo.subtitleCodec },
          matchingExternalSubtitleFormats = directVideo.matchingExternalSubtitleFormats,
          subtitleIndicatorReady = directVideo.subtitleIndicatorReady || indexedVideo.subtitleIndicatorReady,
        )
      }
    }

    return merged.values
      .sortedBy { it.displayName.lowercase() }
  }

  suspend fun getVideosForBuckets(context: Context, bucketIds: Set<String>): List<Video> =
    withContext(Dispatchers.IO) {
      if (bucketIds.isEmpty()) return@withContext emptyList()
      if (bucketIds.size == 1) {
        return@withContext getVideosInFolder(context, bucketIds.first())
      }
      val koin = GlobalContext.get()
      val browserPreferences = koin.get<BrowserPreferences>()
      val showAudio = browserPreferences.showAudioFiles.get()
      val includeNoMedia = browserPreferences.includeNoMediaContent.get()
      val hybridIndex = koin.get<HybridMediaIndexRepository>()
      hybridIndex.ensureFreshIfEmpty()
      val indexed = hybridIndex.getVideosInFolders(
        parentIdentities = bucketIds,
        includeAudio = showAudio,
        includeNoMedia = includeNoMedia,
      )
      if (indexed.isNotEmpty()) {
        indexed
      } else {
        bucketIds
          .flatMap { id -> getVideosInFolder(context, id) }
          .associateBy { it.path.ifBlank { it.uri.toString() } }
          .values
          .toList()
      }
    }

  suspend fun getAllVideos(context: Context): List<Video> =
    withContext(Dispatchers.IO) {
      val koin = GlobalContext.get()
      val browserPreferences = koin.get<BrowserPreferences>()
      val showAudio = browserPreferences.showAudioFiles.get()
      val includeNoMedia = browserPreferences.includeNoMediaContent.get()
      val hybridIndex = koin.get<HybridMediaIndexRepository>()
      hybridIndex.ensureFreshIfEmpty()
      hybridIndex.getAllMedia(
        includeAudio = showAudio,
        includeNoMedia = includeNoMedia,
      )
    }

  /**
   * Progressive all-media stream for Library View:
   * reads all visible videos & audio in a single Room query for instant first paint,
   * then optionally attaches same-folder external subtitle indicators in a lightweight
   * background pass when subtitle chips are enabled.
   */
  fun getAllVideosFlow(
    context: Context,
  ): Flow<FolderVideosUpdate> = channelFlow {
    val koin = GlobalContext.get()
    val browserPreferences = koin.get<BrowserPreferences>()
    val showAudio = browserPreferences.showAudioFiles.get()
    val includeNoMedia = browserPreferences.includeNoMediaContent.get()
    val showSubtitleIndicator = browserPreferences.showSubtitleIndicator.get()
    val hybridIndex = koin.get<HybridMediaIndexRepository>()
    hybridIndex.ensureFreshIfEmpty()

    val indexed = hybridIndex.getAllMedia(
      includeAudio = showAudio,
      includeNoMedia = includeNoMedia,
    )

    val hasLocalVideos = showSubtitleIndicator && indexed.any { !it.isAudio && it.path.startsWith("/") }
    if (!hasLocalVideos) {
      send(FolderVideosUpdate(videos = indexed, isFinal = true))
      return@channelFlow
    }

    // Emit Room-backed list immediately so UI paints on frame 1 without any disk I/O
    send(FolderVideosUpdate(videos = indexed, isFinal = false))

    val withSubtitles = attachExternalSubtitles(indexed)
    send(FolderVideosUpdate(videos = withSubtitles, isFinal = true))
  }.flowOn(Dispatchers.IO)

  internal fun attachExternalSubtitles(videos: List<Video>): List<Video> {
    if (videos.isEmpty()) return videos
    val subtitlesByFolder = HashMap<String, Map<String, List<String>>>()
    var anyChanged = false

    val updated = videos.map { video ->
      if (video.isAudio || !video.path.startsWith("/")) {
        return@map video
      }
      val file = File(video.path)
      val parentPath = file.parent ?: return@map video
      val folderSubs = subtitlesByFolder.getOrPut(parentPath) {
        val children = runCatching { File(parentPath).listFiles() }.getOrNull()
        if (children.isNullOrEmpty()) {
          emptyMap()
        } else {
          VideoScanUtils.buildMatchingExternalSubtitleFormats(children.asIterable())
        }
      }
      if (folderSubs.isEmpty()) return@map video
      val baseName = file.nameWithoutExtension.trim().lowercase(java.util.Locale.ROOT)
      val formats = folderSubs[baseName].orEmpty()
      if (formats.isEmpty() || formats == video.matchingExternalSubtitleFormats) {
        video
      } else {
        anyChanged = true
        video.copy(matchingExternalSubtitleFormats = formats)
      }
    }

    return if (anyChanged) updated else videos
  }

  // ==================== FILE SYSTEM BROWSING ====================

  /**
   * Progressive emission from [scanDirectoryFlow].
   * A null half means that branch has not emitted yet and callers should preserve
   * any cached items for that half until it arrives. [isFinal] is true once both
   * folders and full disk-reconciled videos have completed.
   */
  data class DirectoryScanUpdate(
    val folders: List<FileSystemItem.Folder>? = null,
    val videos: List<FileSystemItem.VideoFile>? = null,
    val isFinal: Boolean = false,
  )

  fun getPathComponents(path: String): List<PathComponent> =
    FileSystemOps.getPathComponents(path)

  /**
   * Streams directory contents as soon as each independent source finishes:
   * - Folder tree rows emit immediately when ready (not blocked by video scanning).
   * - MediaStore videos emit in a fast pass before disk reconciliation + subtitle matching finish.
   * - A final emission ([DirectoryScanUpdate.isFinal] == true) delivers the authoritative merged state.
   */
  fun scanDirectoryFlow(
    context: Context,
    path: String,
    showAllFileTypes: Boolean = false,
  ): Flow<Result<DirectoryScanUpdate>> = channelFlow {
    try {
      val directory = File(path)
      if (!directory.exists() || !directory.canRead() || !directory.isDirectory) {
        send(Result.failure(Exception("Invalid directory: $path")))
        return@channelFlow
      }

      val koin = GlobalContext.get()
      val browserPreferences = koin.get<BrowserPreferences>()
      val appearancePreferences = koin.get<AppearancePreferences>()
      val playbackStateRepository = koin.get<PlaybackStateRepository>()
      val foldersPreferences = koin.get<xyz.mpv.rex.preferences.FoldersPreferences>()

      val isAudioEnabled = browserPreferences.showAudioFiles.get()
      val scanPolicy = MediaScanPolicy(
        includeNoMediaContent = browserPreferences.includeNoMediaContent.get(),
        showHiddenFiles = browserPreferences.showHiddenFiles.get(),
      )
      val playbackStates = playbackStateRepository.getAllPlaybackStates()
      val thresholdDays = appearancePreferences.unplayedOldVideoDays.get()
      val blacklistedFolders = foldersPreferences.blacklistedFolders.get()

      val stateMutex = Mutex()
      var latestFolders: List<FileSystemItem.Folder>? = null
      var latestVideos: List<FileSystemItem.VideoFile>? = null
      var foldersDone = false
      var videosDone = false
      var failure: Throwable? = null

      suspend fun emitCurrent() {
        val update = stateMutex.withLock {
          if (failure != null) return
          DirectoryScanUpdate(
            folders = latestFolders,
            videos = latestVideos,
            isFinal = foldersDone && videosDone,
          )
        }
        send(Result.success(update))
      }

      fun List<Video>.toVideoItems(): List<FileSystemItem.VideoFile> =
        filter { video -> isAudioEnabled || !video.isAudio }
          .map { video ->
            FileSystemItem.VideoFile(
              name = video.displayName,
              path = video.path,
              lastModified = if (video.dateModified > 0) video.dateModified * 1000L else File(video.path).lastModified(),
              video = video,
            )
          }

      coroutineScope {
        val foldersJob = launch {
          val folders = if (scanPolicy.includeNoMediaContent || scanPolicy.showHiddenFiles) {
            val hybridIndex = koin.get<HybridMediaIndexRepository>()
            hybridIndex.ensureFreshIfEmpty()
            hybridIndex.getFoldersInDirectory(
              parentPath = path,
              playbackStates = playbackStates,
              thresholdDays = thresholdDays,
              watchedThreshold = browserPreferences.watchedThreshold.get(),
            )
          } else {
            CoreMediaScanner.getFoldersInDirectory(
              context = context,
              parentPath = path,
              playbackStates = playbackStates,
              thresholdDays = thresholdDays,
              blacklistedFolders = blacklistedFolders,
              policy = scanPolicy,
            )
          }
          val folderItems = folders
            .filter { data ->
              !isPathExcluded(data.path, blacklistedFolders) &&
                data.activeCount(isAudioEnabled) > 0 &&
                (scanPolicy.includeNoMediaContent || !FileFilterUtils.isWithinNoMediaBoundary(File(data.path)))
            }
            .map { folderData ->
              FileSystemItem.Folder(
                name = folderData.name,
                path = folderData.path,
                lastModified = folderData.lastModified,
                videoCount = folderData.videoCount,
                audioCount = folderData.audioCount,
                totalSize = folderData.totalSize,
                totalDuration = folderData.totalDuration,
                videoSize = folderData.videoSize,
                audioSize = folderData.audioSize,
                videoDuration = folderData.videoDuration,
                audioDuration = folderData.audioDuration,
                hasSubfolders = folderData.hasSubfolders,
                newCount = folderData.newCount,
                unwatchedVideoCount = folderData.unwatchedVideoCount,
              )
            }
          stateMutex.withLock {
            latestFolders = folderItems
            foldersDone = true
          }
          emitCurrent()
        }

        launch {
          if (isPathExcluded(path, blacklistedFolders)) {
            stateMutex.withLock {
              latestVideos = emptyList()
              videosDone = true
            }
            emitCurrent()
            return@launch
          }

          val folderScan = VideoScanUtils.scanFolder(
            context = context,
            folderPath = path,
            policy = scanPolicy,
            includeAudio = isAudioEnabled,
            onFastPass = { fastVideos ->
              val fastItems = fastVideos.toVideoItems()
              if (fastItems.isNotEmpty()) {
                stateMutex.withLock {
                  latestVideos = fastItems
                }
                emitCurrent()
              }
            },
          )

          if (folderScan.access == VideoScanUtils.FolderAccess.INACCESSIBLE) {
            val err = Exception("Directory is not accessible: $path")
            stateMutex.withLock {
              failure = err
            }
            foldersJob.cancel()
            send(Result.failure(err))
            return@launch
          }

          val finalVideoItems = folderScan.videos.toVideoItems()
          stateMutex.withLock {
            latestVideos = finalVideoItems
            videosDone = true
          }
          emitCurrent()
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      android.util.Log.e("MediaFileRepository", "Error scanning directory: $path", e)
      send(Result.failure(e))
    }
  }.flowOn(Dispatchers.IO)

  suspend fun scanDirectory(
    context: Context,
    path: String,
    showAllFileTypes: Boolean = false,
    useFastCount: Boolean = false,
  ): Result<List<FileSystemItem>> =
    withContext(Dispatchers.IO) {
      try {
        val directory = File(path)
        if (!directory.exists() || !directory.canRead() || !directory.isDirectory) {
          return@withContext Result.failure(Exception("Invalid directory: $path"))
        }

        val items = mutableListOf<FileSystemItem>()
        val koin = GlobalContext.get()
        val browserPreferences = koin.get<BrowserPreferences>()
        val appearancePreferences = koin.get<AppearancePreferences>()
        val playbackStateRepository = koin.get<PlaybackStateRepository>()
        
        val isAudioEnabled = browserPreferences.showAudioFiles.get()
        val scanPolicy = MediaScanPolicy(
          includeNoMediaContent = browserPreferences.includeNoMediaContent.get(),
          showHiddenFiles = browserPreferences.showHiddenFiles.get(),
        )
        val playbackStates = playbackStateRepository.getAllPlaybackStates()
        val thresholdDays = appearancePreferences.unplayedOldVideoDays.get()
        
        // Get blacklisted folders
        val foldersPreferences = koin.get<xyz.mpv.rex.preferences.FoldersPreferences>()
        val blacklistedFolders = foldersPreferences.blacklistedFolders.get()

        coroutineScope {
          val foldersDeferred = async {
            val folders = if (scanPolicy.includeNoMediaContent || scanPolicy.showHiddenFiles) {
              val hybridIndex = koin.get<HybridMediaIndexRepository>()
              hybridIndex.ensureFreshIfEmpty()
              hybridIndex.getFoldersInDirectory(
                parentPath = path,
                playbackStates = playbackStates,
                thresholdDays = thresholdDays,
                watchedThreshold = browserPreferences.watchedThreshold.get(),
              )
            } else {
              CoreMediaScanner.getFoldersInDirectory(
                context = context,
                parentPath = path,
                playbackStates = playbackStates,
                thresholdDays = thresholdDays,
                blacklistedFolders = blacklistedFolders,
                policy = scanPolicy,
              )
            }
            folders.filter { data ->
              !isPathExcluded(data.path, blacklistedFolders) &&
                data.activeCount(isAudioEnabled) > 0 &&
                (scanPolicy.includeNoMediaContent || !FileFilterUtils.isWithinNoMediaBoundary(File(data.path)))
            }
          }

          val videosDeferred = async {
            if (!isPathExcluded(path, blacklistedFolders)) {
              val folderScan = VideoScanUtils.scanFolder(context, path, scanPolicy, includeAudio = isAudioEnabled)
              if (folderScan.access == VideoScanUtils.FolderAccess.INACCESSIBLE) {
                return@async Result.failure<List<FileSystemItem.VideoFile>>(Exception("Directory is not accessible: $path"))
              }
              val videoItems = folderScan.videos
                .filter { video -> isAudioEnabled || !video.isAudio }
                .map { video ->
                  FileSystemItem.VideoFile(
                    name = video.displayName,
                    path = video.path,
                    lastModified = if (video.dateModified > 0) video.dateModified * 1000L else File(video.path).lastModified(),
                    video = video,
                  )
                }
              Result.success(videoItems)
            } else {
              Result.success(emptyList())
            }
          }

          val folderList = foldersDeferred.await()
          val videoResult = videosDeferred.await()

          if (videoResult.isFailure) {
            return@coroutineScope Result.failure(videoResult.exceptionOrNull() ?: Exception("Unknown error"))
          }

          folderList.forEach { folderData ->
            items.add(
              FileSystemItem.Folder(
                name = folderData.name,
                path = folderData.path,
                lastModified = folderData.lastModified,
                videoCount = folderData.videoCount,
                audioCount = folderData.audioCount,
                totalSize = folderData.totalSize,
                totalDuration = folderData.totalDuration,
                videoSize = folderData.videoSize,
                audioSize = folderData.audioSize,
                videoDuration = folderData.videoDuration,
                audioDuration = folderData.audioDuration,
                hasSubfolders = folderData.hasSubfolders,
                newCount = folderData.newCount,
                unwatchedVideoCount = folderData.unwatchedVideoCount
              ),
            )
          }

          items.addAll(videoResult.getOrDefault(emptyList()))
          Result.success(items)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        android.util.Log.e("MediaFileRepository", "Error scanning directory: $path", e)
        Result.failure(e)
      }
    }

  suspend fun getStorageRoots(context: Context): List<FileSystemItem.Folder> =
    FileSystemOps.getStorageRoots(context)
}
