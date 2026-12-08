package net.programmierecke.radiodroid2

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.os.PersistableBundle
import java.io.File
import net.programmierecke.radiodroid2.station.DataRadioStation
import net.programmierecke.radiodroid2.youtube.YouTubeAudio
import org.json.JSONObject

class OfflineYouTube(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("offline_youtube", Context.MODE_PRIVATE)
    private val manager = app.getSystemService(DownloadManager::class.java)
    data class Entry(val station: DataRadioStation, val id: Long)

    fun entries(): List<Entry> = prefs.all.values.mapNotNull { value ->
        val record = JSONObject(value as String)
        val station = YouTubeAudio.fromLink(record.getString("url")) ?: return@mapNotNull null
        station.Name = record.getString("title")
        Entry(station, record.getLong("id"))
    }.sortedBy { it.station.Name }

    fun localUri(station: DataRadioStation): Uri? {
        val record = prefs.getString(station.StationUuid, null) ?: return null
        val data = JSONObject(record)
        if (data.has("job")) return completed(data.getInt("job")).takeIf { it.isFile }?.let(Uri::fromFile)
        return manager.getUriForDownloadedFile(data.getLong("id"))
    }

    internal fun completed(job: Int) = File(app.filesDir, "youtube-audio/$job.audio")
    internal fun partial(job: Int) = File(app.filesDir, "youtube-audio/$job.part")

    fun download(station: DataRadioStation) {
        synchronized(OfflineYouTube::class.java) {
            val old = entries().find { it.station.StationUuid == station.StationUuid }
            if (old != null) {
                if (status(old) != DownloadManager.STATUS_FAILED) return
                remove(old)
            }
            val job = java.util.concurrent.ThreadLocalRandom.current().nextInt(100000, Int.MAX_VALUE)
            val args = PersistableBundle().apply { putString("url", station.StreamUrl) }
            val request = JobInfo.Builder(job, ComponentName(app, YouTubeDownloadService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setExtras(args).setPersisted(true).build()
            val record = JSONObject().put("id", job).put("job", job).put("title", station.Name).put("url", station.StreamUrl)
            check(prefs.edit().putString(station.StationUuid, record.toString()).commit())
            if (app.getSystemService(JobScheduler::class.java).schedule(request) != JobScheduler.RESULT_SUCCESS) {
                prefs.edit().remove(station.StationUuid).apply()
                error("Cannot schedule audio download")
            }
        }
    }

    fun status(entry: Entry): Int {
        val json = JSONObject(prefs.getString(entry.station.StationUuid, null) ?: return DownloadManager.STATUS_FAILED)
        if (json.has("job")) {
            val id = json.getInt("job")
            return when {
                completed(id).isFile -> DownloadManager.STATUS_SUCCESSFUL
                app.getSystemService(JobScheduler::class.java).getPendingJob(id) != null -> DownloadManager.STATUS_RUNNING
                else -> DownloadManager.STATUS_FAILED
            }
        }
        return manager.query(DownloadManager.Query().setFilterById(entry.id))?.use {
            if (it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            else DownloadManager.STATUS_FAILED
        } ?: DownloadManager.STATUS_FAILED
    }

    fun remove(entry: Entry) {
        val json = JSONObject(prefs.getString(entry.station.StationUuid, null) ?: return)
        if (json.has("job")) {
            val id = json.getInt("job")
            app.getSystemService(JobScheduler::class.java).cancel(id)
            partial(id).delete()
            completed(id).delete()
        } else manager.remove(entry.id)
        prefs.edit().remove(entry.station.StationUuid).apply()
    }
}
