package xyz.mpv.rex.ui.player.managers

import android.net.Uri
import android.util.Log
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import xyz.mpv.rex.ui.player.RepeatMode

/**
 * Manages the playback playlist, including index tracking, shuffling, 
 * and windowed loading for large playlists.
 */
class PlaylistManager {
    companion object {
        private const val TAG = "PlaylistManager"
    }

    // ==================== State ====================

    private val _playlist = MutableStateFlow<List<Uri>>(emptyList())
    val playlist: StateFlow<List<Uri>> = _playlist.asStateFlow()

    private val _playlistTitles = MutableStateFlow<List<String>>(emptyList())
    val playlistTitles: StateFlow<List<String>> = _playlistTitles.asStateFlow()

    private val _playlistDurations = MutableStateFlow<List<Long>>(emptyList())
    val playlistDurations: StateFlow<List<Long>> = _playlistDurations.asStateFlow()

    private val _currentIndex = MutableStateFlow(0)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _shuffledIndices = MutableStateFlow<List<Int>>(emptyList())
    val shuffledIndices: StateFlow<List<Int>> = _shuffledIndices.asStateFlow()

    private val _shuffledPosition = MutableStateFlow(0)
    val shuffledPosition: StateFlow<Int> = _shuffledPosition.asStateFlow()

    private val _shuffleEnabled = MutableStateFlow(false)
    val shuffleEnabled: StateFlow<Boolean> = _shuffleEnabled.asStateFlow()

    private val _abLoopA = MutableStateFlow<Double?>(null)
    val abLoopA: StateFlow<Double?> = _abLoopA.asStateFlow()

    private val _abLoopB = MutableStateFlow<Double?>(null)
    val abLoopB: StateFlow<Double?> = _abLoopB.asStateFlow()

    private var _playlistId: Int? = null
    val playlistId: Int? get() = _playlistId

    private var _playlistWindowOffset: Int = 0
    val playlistWindowOffset: Int get() = _playlistWindowOffset

    private var _playlistTotalCount: Int = -1
    val playlistTotalCount: Int get() = _playlistTotalCount

    private var _isM3uPlaylist: Boolean = false
    val isM3uPlaylist: Boolean get() = _isM3uPlaylist

    // ==================== Public Methods ====================

    fun setPlaylist(
        items: List<Uri>,
        index: Int = 0,
        id: Int? = null,
        totalCount: Int = -1,
        windowOffset: Int = 0,
        isM3u: Boolean = false,
        titles: List<String> = emptyList(),
        durations: List<Long> = emptyList()
    ) {
        _playlist.value = items
        _playlistTitles.value = titles
        _playlistDurations.value = durations
        _currentIndex.value = index
        _playlistId = id
        _playlistTotalCount = totalCount
        _playlistWindowOffset = windowOffset
        _isM3uPlaylist = isM3u

        if (_shuffleEnabled.value) {
            generateShuffledIndices()
        }
    }

    fun getTitleAt(index: Int): String? {
        val list = _playlistTitles.value
        return if (index >= 0 && index < list.size) list[index] else null
    }

    fun getDurationAt(index: Int): Long {
        val list = _playlistDurations.value
        return if (index >= 0 && index < list.size) list[index] else 0L
    }

    fun updateIndex(index: Int) {
        _currentIndex.value = index
        if (_shuffleEnabled.value) {
            val sPos = _shuffledIndices.value.indexOf(index)
            if (sPos != -1) {
                _shuffledPosition.value = sPos
            } else {
                // Current index not in shuffled list (shouldn't happen usually)
                generateShuffledIndices()
            }
        }
    }

    fun getCurrentUri(): Uri? {
        val index = _currentIndex.value
        val list = _playlist.value
        return if (index >= 0 && index < list.size) list[index] else null
    }

    fun setShuffleEnabled(enabled: Boolean) {
        if (_shuffleEnabled.value == enabled) return
        _shuffleEnabled.value = enabled
        if (enabled && _playlist.value.isNotEmpty()) {
            generateShuffledIndices()
        } else {
            _shuffledIndices.value = emptyList()
            _shuffledPosition.value = 0
        }
    }

    fun hasNext(repeatAll: Boolean): Boolean {
        if (_playlist.value.isEmpty()) return false
        
        val effectiveSize = if (_playlistTotalCount > 0) _playlistTotalCount else _playlist.value.size
        
        return if (_shuffleEnabled.value) {
            _shuffledPosition.value < _shuffledIndices.value.size - 1 || repeatAll
        } else {
            _currentIndex.value < effectiveSize - 1 || repeatAll
        }
    }

    fun hasPrevious(repeatAll: Boolean): Boolean {
        if (_playlist.value.isEmpty()) return false
        
        return if (_shuffleEnabled.value) {
            _shuffledPosition.value > 0 || repeatAll
        } else {
            _currentIndex.value > 0 || repeatAll
        }
    }

    /**
     * Returns the index of the next item to play, or null if there is no next item.
     */
    fun getNextIndex(repeatAll: Boolean): Int? {
        if (_playlist.value.isEmpty()) return null
        
        val effectiveSize = if (_playlistTotalCount > 0) _playlistTotalCount else _playlist.value.size
        
        return if (_shuffleEnabled.value) {
            if (_shuffledPosition.value < _shuffledIndices.value.size - 1) {
                _shuffledIndices.value[_shuffledPosition.value + 1]
            } else if (repeatAll) {
                generateShuffledIndices()
                _shuffledIndices.value[0]
            } else {
                null
            }
        } else {
            if (_currentIndex.value < effectiveSize - 1) {
                _currentIndex.value + 1
            } else if (repeatAll) {
                0
            } else {
                null
            }
        }
    }

    /**
     * Returns the index of the previous item to play, or null if there is no previous item.
     */
    fun getPreviousIndex(repeatAll: Boolean): Int? {
        if (_playlist.value.isEmpty()) return null
        
        val effectiveSize = if (_playlistTotalCount > 0) _playlistTotalCount else _playlist.value.size
        
        return if (_shuffleEnabled.value) {
            if (_shuffledPosition.value > 0) {
                _shuffledIndices.value[_shuffledPosition.value - 1]
            } else if (repeatAll) {
                _shuffledIndices.value.last()
            } else {
                null
            }
        } else {
            if (_currentIndex.value > 0) {
                _currentIndex.value - 1
            } else if (repeatAll) {
                effectiveSize - 1
            } else {
                null
            }
        }
    }

    fun reorder(fromIndex: Int, toIndex: Int) {
        val list = _playlist.value.toMutableList()
        val titles = _playlistTitles.value.toMutableList()
        val durations = _playlistDurations.value.toMutableList()

        if (fromIndex in list.indices && toIndex in list.indices) {
            val currentUri = getCurrentUri()
            
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)

            if (fromIndex in titles.indices && toIndex in titles.indices) {
                val title = titles.removeAt(fromIndex)
                titles.add(toIndex, title)
            }

            if (fromIndex in durations.indices && toIndex in durations.indices) {
                val duration = durations.removeAt(fromIndex)
                durations.add(toIndex, duration)
            }

            _playlist.value = list
            _playlistTitles.value = titles
            _playlistDurations.value = durations

            if (currentUri != null) {
                val newIndex = list.indexOf(currentUri)
                if (newIndex != -1) {
                    _currentIndex.value = newIndex
                }
            }

            if (_shuffleEnabled.value) {
                generateShuffledIndices()
            }
        }
    }

    fun removeAt(index: Int) {
        val list = _playlist.value.toMutableList()
        val titles = _playlistTitles.value.toMutableList()
        val durations = _playlistDurations.value.toMutableList()

        if (index in list.indices) {
            val currentUri = getCurrentUri()
            val wasPlaying = index == _currentIndex.value

            list.removeAt(index)
            if (index in titles.indices) {
                titles.removeAt(index)
            }
            if (index in durations.indices) {
                durations.removeAt(index)
            }

            _playlist.value = list
            _playlistTitles.value = titles
            _playlistDurations.value = durations

            if (list.isEmpty()) {
                _currentIndex.value = 0
            } else if (wasPlaying) {
                // Point to next index (or clamp if we removed last item)
                val nextIndex = if (index >= list.size) list.size - 1 else index
                _currentIndex.value = nextIndex
            } else {
                if (currentUri != null) {
                    val newIndex = list.indexOf(currentUri)
                    if (newIndex != -1) {
                        _currentIndex.value = newIndex
                    }
                }
            }

            if (_shuffleEnabled.value) {
                generateShuffledIndices()
            }
        }
    }

    fun moveNext() {
        val next = getNextIndex(true) // We handle repeatAll logic at caller usually or use moveNext with flag
        // This is a bit simplified, actual movement usually involves loading the item
    }

    private fun generateShuffledIndices() {
        val size = _playlist.value.size
        if (size == 0) return

        val currentIdx = _currentIndex.value
        // Create a list of all indices except the current one
        val indices = (0 until size).filter { it != currentIdx }.toMutableList()
        indices.shuffle()

        // Put current index at the beginning
        _shuffledIndices.value = listOf(currentIdx) + indices
        _shuffledPosition.value = 0
    }

    fun setLoopA() {
        if (_abLoopA.value != null) {
            _abLoopA.value = null
            MPVLib.setPropertyString("ab-loop-a", "no")
            return
        }
        val currentPos = MPVLib.getPropertyDouble("time-pos") ?: return
        _abLoopA.value = currentPos
        MPVLib.setPropertyDouble("ab-loop-a", currentPos)
    }

    fun setLoopB() {
        if (_abLoopB.value != null) {
            _abLoopB.value = null
            MPVLib.setPropertyString("ab-loop-b", "no")
            return
        }
        val currentPos = MPVLib.getPropertyDouble("time-pos") ?: return
        _abLoopB.value = currentPos
        MPVLib.setPropertyDouble("ab-loop-b", currentPos)
    }

    fun clearABLoop() {
        _abLoopA.value = null
        _abLoopB.value = null
        MPVLib.setPropertyString("ab-loop-a", "no")
        MPVLib.setPropertyString("ab-loop-b", "no")
    }

    fun cycleRepeatMode(current: RepeatMode): RepeatMode {
        val hasPlaylist = _playlist.value.isNotEmpty()
        return when (current) {
            RepeatMode.OFF -> RepeatMode.ONE
            RepeatMode.ONE -> if (hasPlaylist) RepeatMode.ALL else RepeatMode.OFF
            RepeatMode.ALL -> RepeatMode.OFF
        }
    }

    fun shouldRepeatCurrentFile(repeatMode: RepeatMode): Boolean {
        return repeatMode == RepeatMode.ONE ||
            (repeatMode == RepeatMode.ALL && _playlist.value.isEmpty())
    }

    fun shouldRepeatPlaylist(repeatMode: RepeatMode): Boolean {
        return repeatMode == RepeatMode.ALL && _playlist.value.isNotEmpty()
    }
}
