package net.programmierecke.radiodroid2

import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.station.DataRadioStation

object OfflineAudioActions {
    @JvmStatic
    fun canDownload(station: DataRadioStation?): Boolean =
        station != null && station.isYouTube && station.youtubeLiveSegmentSeconds == 0

    @JvmStatic
    fun enqueue(activity: FragmentActivity, station: DataRadioStation?) {
        if (station == null || !canDownload(station)) return
        val store = OfflineYouTube(activity)
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { store.download(station) } }
            val message = when (result.getOrNull()) {
                OfflineYouTube.DownloadResult.QUEUED -> R.string.offline_audio_queued
                OfflineYouTube.DownloadResult.IN_PROGRESS -> R.string.offline_audio_already_queued
                OfflineYouTube.DownloadResult.SAVED -> R.string.offline_audio_already_saved
                null -> R.string.offline_audio_queue_failed
            }
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }
}
