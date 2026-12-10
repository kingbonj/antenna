package net.programmierecke.radiodroid2

import androidx.preference.PreferenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.programmierecke.radiodroid2.podcast.PodcastCatalog
import net.programmierecke.radiodroid2.podcast.PodcastLibrary
import net.programmierecke.radiodroid2.podcast.PodcastShow
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal class SubscriptionScanner(private val app: RadioDroidApp, private val inbox: SubscriptionInbox) {
    data class PodcastCheck(val shows: List<PodcastShow>, val failures: Int, val notified: Boolean)

    private val settings = PreferenceManager.getDefaultSharedPreferences(app)
    private val tokens by lazy { YouTubeAccountTokens(app) }
    private val youtube = YouTubeLibrary()
    private val podcastLock = Mutex()

    fun syncAccount() {
        val account = tokens.linkedAccount()
        val key = account?.let {
            android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(it.toByteArray()),
                android.util.Base64.NO_WRAP)
        }
        inbox.setYouTubeAccount(key)
    }

    suspend fun scan(): Set<UpdateKind> {
        val changed = mutableSetOf<UpdateKind>()
        if (enabled(UpdateKind.PODCAST) && checkPodcasts(alerts = true).notified) changed += UpdateKind.PODCAST

        if (enabled(UpdateKind.VIDEO) || enabled(UpdateKind.MUSIC)) {
            attempt { scanYouTube(changed) }
        }
        return changed
    }

    suspend fun checkPodcasts(alerts: Boolean): PodcastCheck = podcastLock.withLock {
        val catalog = PodcastCatalog(app.httpClient.newBuilder().callTimeout(25, TimeUnit.SECONDS).build())
        val shows = mutableListOf<PodcastShow>()
        var failures = 0
        var notified = false
        for (show in PodcastLibrary(app).subscriptions()) {
            currentCoroutineContext().ensureActive()
            val feed = attempt { catalog.load(show) }
            if (feed == null) {
                failures++
                continue
            }
            currentCoroutineContext().ensureActive()
            shows += feed.show
            if (alerts) {
                val episodes = feed.episodes.map {
                    SubscriptionUpdate(it.id, UpdateKind.PODCAST, it.title, it.show.title, it.show.feedUrl)
                }
                if (inbox.record("podcast:" + show.feedUrl, episodes.map { it.id }, episodes).isNotEmpty()) {
                    notified = true
                }
            }
        }
        PodcastCheck(shows, failures, notified)
    }

    private suspend fun scanYouTube(changed: MutableSet<UpdateKind>) {
        syncAccount()
        val email = tokens.linkedAccount() ?: return
        var token = tokens.token(email)
        val channels = try {
            youtube.subscribedChannels(token)
        } catch (error: LibraryFailure) {
            if (!error.expired) throw error
            tokens.invalidate(token)
            token = tokens.token(email)
            youtube.subscribedChannels(token)
        }
        if (channels.isEmpty()) return

        // Rotate large accounts to limit per-check requests to the shared YouTube quota.
        val cursor = inbox.youtubeCursor
        val start = if (cursor == null) 0 else channels.indexOfFirst { it > cursor }.coerceAtLeast(0)
        val batch = List(minOf(24, channels.size)) { channels[(start + it) % channels.size] }
        val playlists = youtube.uploadPlaylists(batch, token)
        val recent = linkedMapOf<String, List<String>>()
        val newIds = linkedSetOf<String>()
        for ((channel, playlist) in playlists) {
            currentCoroutineContext().ensureActive()
            val ids = try {
                youtube.recentUploads(playlist, token)
            } catch (error: LibraryFailure) {
                if (error.expired || error.messageId == R.string.youtube_library_quota) throw error
                continue
            }
            val key = "yt:" + channel
            recent[key] = ids
            newIds += inbox.unseen(key, ids)
        }
        currentCoroutineContext().ensureActive()
        val details = youtube.uploadDetails(newIds, token).associateBy { it.id }
        currentCoroutineContext().ensureActive()
        if (tokens.linkedAccount() != email) return
        for ((source, ids) in recent) {
            val entries = ids.mapNotNull { id ->
                val item = details[id] ?: return@mapNotNull null
                val kind = if (item.music) UpdateKind.MUSIC else UpdateKind.VIDEO
                if (!enabled(kind)) return@mapNotNull null
                val host = if (item.music) "music.youtube.com" else "www.youtube.com"
                SubscriptionUpdate(item.id, kind, item.title, item.channel, "https://$host/watch?v=${item.id}")
            }
            changed += inbox.record(source, ids, entries)
        }
        inbox.youtubeCursor = batch.last()
    }

    private fun enabled(kind: UpdateKind) = settings.getBoolean(kind.preference, true)

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }
}
