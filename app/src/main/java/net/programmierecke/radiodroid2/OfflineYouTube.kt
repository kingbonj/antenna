package net.programmierecke.radiodroid2

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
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
        return manager.getUriForDownloadedFile(JSONObject(record).getLong("id"))
    }

    fun download(station: DataRadioStation) {
        val url = YouTubeAudio.resolvePlayableUrl(station, false) ?: error("Audio unavailable")
        synchronized(OfflineYouTube::class.java) {
            if (prefs.contains(station.StationUuid)) return
            val request = DownloadManager.Request(Uri.parse(url)).setTitle(station.Name)
                .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_MUSIC, java.util.UUID.randomUUID().toString())
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            val id = manager.enqueue(request)
            val record = JSONObject().put("id", id).put("title", station.Name).put("url", station.StreamUrl)
            if (!prefs.edit().putString(station.StationUuid, record.toString()).commit()) {
                manager.remove(id)
                error("Could not save download")
            }
        }
    }

    fun status(entry: Entry): Int = manager.query(DownloadManager.Query().setFilterById(entry.id))?.use {
        if (it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        else DownloadManager.STATUS_FAILED
    } ?: DownloadManager.STATUS_FAILED

    fun remove(entry: Entry) {
        manager.remove(entry.id)
        prefs.edit().remove(entry.station.StationUuid).apply()
    }
}
