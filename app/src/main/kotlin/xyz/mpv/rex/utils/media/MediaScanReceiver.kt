package xyz.mpv.rex.utils.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import xyz.mpv.rex.repository.MediaFileRepository

/**
 * Broadcast receiver that listens for media scanner events
 * Automatically notifies the app when new media files are added to the device
 */
class MediaScanReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "MediaScanReceiver"
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return

        when (intent.action) {
            Intent.ACTION_MEDIA_SCANNER_FINISHED,
            Intent.ACTION_MEDIA_SCANNER_SCAN_FILE -> {
                val data = intent.data
                Log.d(TAG, "Media scan event: ${intent.action}, data: $data")
                
                // Invalidate persisted tree aggregates before notifying observers
                MediaFileRepository.clearCache()
                MediaLibraryEvents.notifyChanged()
            }
        }
    }
}
