package net.programmierecke.radiodroid2.podcast

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import com.google.gson.Gson
import com.google.gson.JsonParseException
import net.programmierecke.radiodroid2.station.DataRadioStation

internal class PodcastLibrary(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("podcast_library", Context.MODE_PRIVATE)
    private val manager = app.getSystemService(DownloadManager::class.java)
    private val gson = Gson()

    private data class Library(
        val subscriptions: Map<String, PodcastShow> = emptyMap(),
        val downloads: Map<String, PodcastDownload> = emptyMap()
    )

    data class PodcastDownload(val episode: PodcastEpisode, val requestId: Long)
    enum class DownloadState { QUEUED, DOWNLOADING, COMPLETE, FAILED }

    fun subscriptions(): List<PodcastShow> =
        read().subscriptions.values.sortedBy { it.title.lowercase() }

    fun isSubscribed(show: PodcastShow) = read().subscriptions.containsKey(show.feedUrl)

    fun subscribe(show: PodcastShow) = synchronized(libraryLock) {
        val library = read()
        write(library.copy(subscriptions = library.subscriptions + (show.feedUrl to show)))
    }

    fun unsubscribe(show: PodcastShow) = synchronized(libraryLock) {
        val library = read()
        write(library.copy(subscriptions = library.subscriptions - show.feedUrl))
    }

    fun updateSubscriptions(refreshed: List<PodcastShow>) = synchronized(libraryLock) {
        val library = read()
        val updates = refreshed.filter { it.feedUrl in library.subscriptions }.associateBy { it.feedUrl }
        val subscriptions = library.subscriptions + updates
        if (subscriptions != library.subscriptions) write(library.copy(subscriptions = subscriptions))
    }

    fun downloads() = read().downloads.values.toList().asReversed()

    fun download(episode: PodcastEpisode) = synchronized(libraryLock) {
        val library = read()
        val previous = library.downloads[episode.id]
        if (previous != null) {
            if (state(previous) != DownloadState.FAILED) return@synchronized
            manager.remove(previous.requestId)
        }
        val request = DownloadManager.Request(Uri.parse(episode.audioUrl))
            .setTitle(episode.title)
            .setDescription(episode.show.title)
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_PODCASTS, episode.id)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val id = manager.enqueue(request)
        write(library.copy(downloads = library.downloads + (episode.id to PodcastDownload(episode, id))))
    }

    fun removeDownload(download: PodcastDownload) = synchronized(libraryLock) {
        manager.remove(download.requestId)
        val library = read()
        write(library.copy(downloads = library.downloads - download.episode.id))
    }

    fun states(): Map<String, DownloadState> {
        val downloads = read().downloads
        if (downloads.isEmpty()) return emptyMap()
        val byRequest = downloads.values.associate { it.requestId to it.episode.id }
        val states = downloads.mapValues { DownloadState.FAILED }.toMutableMap()
        manager.query(DownloadManager.Query().setFilterById(*byRequest.keys.toLongArray()))?.use { rows ->
            val id = rows.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val status = rows.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            while (rows.moveToNext()) {
                val episode = byRequest[rows.getLong(id)] ?: continue
                states[episode] = translate(rows.getInt(status))
            }
        }
        return states
    }

    fun localUri(station: DataRadioStation): Uri? {
        if (!station.isPodcast) return null
        val key = station.StationUuid.removePrefix(DataRadioStation.PODCAST_PREFIX)
        val download = read().downloads[key] ?: return null
        return manager.getUriForDownloadedFile(download.requestId)
    }

    private fun state(download: PodcastDownload) =
        states()[download.episode.id] ?: DownloadState.FAILED

    private fun translate(status: Int) = when (status) {
        DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED -> DownloadState.QUEUED
        DownloadManager.STATUS_RUNNING -> DownloadState.DOWNLOADING
        DownloadManager.STATUS_SUCCESSFUL -> DownloadState.COMPLETE
        else -> DownloadState.FAILED
    }

    private fun read(): Library {
        val json = prefs.getString("library", null) ?: return Library()
        return try {
            gson.fromJson(json, Library::class.java) ?: Library()
        } catch (_: JsonParseException) {
            Library()
        }
    }

    private fun write(library: Library) {
        prefs.edit().putString("library", gson.toJson(library)).apply()
    }

    companion object {
        private val libraryLock = Any()
    }
}
