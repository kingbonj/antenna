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
    private val formats = app.getSharedPreferences("youtube_formats", Context.MODE_PRIVATE)
    private val scheduler = app.getSystemService(JobScheduler::class.java)

    data class Entry(val station: DataRadioStation, val id: Long)
    data class Progress(val status: Int, val percent: Int? = null)
    enum class DownloadResult { QUEUED, IN_PROGRESS, SAVED }

    fun entries(): List<Entry> = prefs.all.values.mapNotNull { value ->
        val record = JSONObject(value as String)
        val station = YouTubeAudio.fromLink(record.getString("url")) ?: return@mapNotNull null
        station.Name = record.getString("title")
        station.IconUrl = record.optString("artwork")
        station.State = record.optString("artist")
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

    fun download(station: DataRadioStation): DownloadResult =
        synchronized(OfflineYouTube::class.java) {
            val old = entries().find { it.station.StationUuid == station.StationUuid }
            if (old != null) {
                when (progress(old).status) {
                    DownloadManager.STATUS_SUCCESSFUL -> return@synchronized DownloadResult.SAVED
                    DownloadManager.STATUS_FAILED -> remove(old)
                    else -> return@synchronized DownloadResult.IN_PROGRESS
                }
            }
            val job = java.util.concurrent.ThreadLocalRandom.current().nextInt(100000, Int.MAX_VALUE)
            val args = PersistableBundle().apply { putString("url", station.StreamUrl) }
            val request = JobInfo.Builder(job, ComponentName(app, YouTubeDownloadService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setExtras(args).setPersisted(true).build()
            val record = JSONObject().put("id", job).put("job", job)
                .put("title", station.Name).put("url", station.StreamUrl)
                .put("artwork", station.IconUrl).put("artist", station.State)
            check(prefs.edit().putString(station.StationUuid, record.toString()).commit())
            if (scheduler.schedule(request) != JobScheduler.RESULT_SUCCESS) {
                prefs.edit().remove(station.StationUuid).apply()
                error("Cannot schedule audio download")
            }
            DownloadResult.QUEUED
        }

    fun progress(entry: Entry): Progress {
        val record = prefs.getString(entry.station.StationUuid, null)
            ?: return Progress(DownloadManager.STATUS_FAILED)
        val data = JSONObject(record)
        if (data.has("job")) {
            val id = data.getInt("job")
            if (completed(id).isFile) return Progress(DownloadManager.STATUS_SUCCESSFUL, 100)
            if (scheduler.getPendingJob(id) == null) return Progress(DownloadManager.STATUS_FAILED)
            val total = formats.getString(id.toString(), null)?.substringAfterLast('/')?.toLongOrNull()
            val percentage = if (total != null) percentage(partial(id).length(), total) else null
            return Progress(DownloadManager.STATUS_RUNNING, percentage)
        }
        return manager.query(DownloadManager.Query().setFilterById(entry.id))?.use { cursor ->
            if (!cursor.moveToFirst()) return@use Progress(DownloadManager.STATUS_FAILED)
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val bytes = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            Progress(status, if (status == DownloadManager.STATUS_SUCCESSFUL) 100 else percentage(bytes, total))
        } ?: Progress(DownloadManager.STATUS_FAILED)
    }

    private fun percentage(bytes: Long, total: Long): Int? =
        if (total <= 0 || bytes < 0) null else (bytes.toDouble() / total * 100).toInt().coerceIn(0, 99)

    fun remove(entry: Entry) {
        synchronized(OfflineYouTube::class.java) {
            val record = prefs.getString(entry.station.StationUuid, null) ?: return
            val data = JSONObject(record)
            if (data.getLong("id") != entry.id) return
            check(prefs.edit().remove(entry.station.StationUuid).commit())
            if (data.has("job")) {
                val id = data.getInt("job")
                scheduler.cancel(id)
                formats.edit().remove(id.toString()).apply()
                partial(id).delete()
                completed(id).delete()
            } else manager.remove(entry.id)
        }
    }

    internal fun updateJob(station: DataRadioStation, job: Int, update: () -> Unit) {
        synchronized(OfflineYouTube::class.java) {
            val record = prefs.getString(station.StationUuid, null)
            if (record == null || JSONObject(record).optInt("job") != job) {
                throw kotlinx.coroutines.CancellationException("Download removed")
            }
            update()
        }
    }
}
