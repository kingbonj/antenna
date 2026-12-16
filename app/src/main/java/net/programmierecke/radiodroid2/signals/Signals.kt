package net.programmierecke.radiodroid2.signals

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import android.text.TextUtils
import android.util.AtomicFile
import android.util.Base64
import android.util.Xml
import androidx.preference.PreferenceManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.SubscriptionInbox
import net.programmierecke.radiodroid2.SubscriptionNotifications
import net.programmierecke.radiodroid2.SubscriptionUpdate
import net.programmierecke.radiodroid2.UpdateKind
import okhttp3.Request
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class OfflineArticle(val html: String, val text: String, val images: Map<String, String>, val full: Boolean)

internal data class SignalCheck(val notified: Boolean, val failures: Int, val expiredFeeds: Boolean)

internal class Signals private constructor(private val app: RadioDroidApp) {
    val store = SignalStore(app)
    val changes = MutableStateFlow(0L)
    private val client by lazy { SignalFeedClient(app.httpClient) }
    private val onlineDirectory by lazy { SignalOnlineDirectory(app.httpClient) }
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val refreshLock = Mutex()
    private val articleAlertsLock = Mutex()
    private val archiveLock = Mutex()
    private val directoryLock = Mutex()
    private val gson = Gson()
    private val directory = AtomicFile(File(app.filesDir, "signals-directory.json"))
    private val offline = File(app.filesDir, "signals-offline")
    private val directoryType = object : TypeToken<List<SignalSource>>() {}.type
    @Volatile private var index: List<SignalSource>? = null

    fun changed() = changes.update { it + 1 }

    suspend fun discover(url: String) = withContext(Dispatchers.IO) { client.discover(url) }
    suspend fun searchOnlineDirectory(query: String) = onlineDirectory.search(query)

    suspend fun previewPage(url: String) = withContext(Dispatchers.IO) { client.previewPage(url) }

    suspend fun subscribePage(preview: PagePreview, choice: PageChoice, title: String): String =
        withContext(Dispatchers.IO) {
            store.subscribePage(preview, choice, title, defaultExpiry()).also { changed() }
        }

    suspend fun subscribe(feed: SignalFeed): Boolean = withContext(Dispatchers.IO) {
        store.subscribe(feed, expiresAt = defaultExpiry()).also { if (it) changed() }
    }

    suspend fun unsubscribe(url: String) = unsubscribe(listOf(url))

    suspend fun unsubscribe(urls: Collection<String>) = withContext(Dispatchers.IO) {
        val ids = archiveLock.withLock { store.unsubscribe(urls) }
        val notifications = SubscriptionNotifications.get(app)
        notifications.inbox.remove(ids.toSet())
        withContext(Dispatchers.Main) { notifications.refreshDeviceNotifications() }
        changed()
    }

    suspend fun older(url: String) = withContext(Dispatchers.IO) {
        val next = store.subscription(url)?.next.orEmpty()
        if (next.isNotEmpty() && next != url) {
            val page = client.fetch(next) ?: throw IOException("Archive unavailable")
            store.archive(url, next, page)
            changed()
        }
    }

    suspend fun markAllRead(feed: String?, inbox: SubscriptionInbox): Int = withContext(Dispatchers.IO) {
        articleAlertsLock.withLock {
            val unreadAlerts = inbox.current().filter { it.kind == UpdateKind.ARTICLE && !it.read }.map { it.id }
            val (count, alertIds) = store.markAllRead(feed, unreadAlerts)
            inbox.markRead(alertIds)
            changed()
            count
        }
    }

    suspend fun check(inbox: SubscriptionInbox, automatic: Boolean, only: String?, alerts: Boolean): SignalCheck =
        withContext(Dispatchers.IO) {
            refreshLock.withLock {
                val now = System.currentTimeMillis()
                val expired = archiveLock.withLock { store.expireSubscriptions(now) }
                if (expired != null) {
                    inbox.remove(expired.toSet())
                    changed()
                }
                val interval = prefs.getString(INTERVAL, "60")?.toIntOrNull() ?: 60
                val feeds = store.subscriptions()
                val due = feeds.filter {
                    if (automatic) nextCheck(it, interval) <= now else only == null || it.source.url == only
                }
                var failures = 0
                for (source in due) {
                    currentCoroutineContext().ensureActive()
                    val url = source.source.url
                    val result = try {
                        fetch(source, now)
                    } catch (error: IOException) {
                        failures++
                        store.failed(source, (error as? FeedHttpError)?.retryAfterMs ?: 0)
                        continue
                    }
                    currentCoroutineContext().ensureActive()
                    val (added, topicSaves) = store.checked(url, result.feed, alerts, result.snapshot)
                    val automaticSaves = if (prefs.getBoolean(AUTO_SAVE, false)) added.take(3) else emptyList()
                    val toSave = topicSaves + automaticSaves
                    if (toSave.isNotEmpty() && canDownload()) {
                        for (id in toSave) {
                            currentCoroutineContext().ensureActive()
                            save(id, pin = null)
                        }
                    }
                }
                val notified = articleAlertsLock.withLock checkAlerts@{
                    val pending = if (alerts) store.pending(now) else emptyList()
                    if (pending.isEmpty()) return@checkAlerts false
                    val active = mutableListOf<SignalArticle>()
                    val unread = inbox.current().asSequence().filter { it.kind == UpdateKind.ARTICLE && !it.read }
                        .take(50).mapNotNull { store.article(it.id) }.toList()
                    for (story in pending) {
                        if ((active + unread).none { SignalStore.sameStory(it, story) }) active += story
                    }
                    inbox.add(active.map {
                        SubscriptionUpdate(it.id, UpdateKind.ARTICLE, it.title, it.publisher, it.url)
                    }).also { store.delivered(pending, now) }
                }
                if (due.isNotEmpty()) {
                    store.prune()
                    changed()
                }
                SignalCheck(notified, failures, expired != null)
            }
        }

    private fun nextCheck(feed: SignalSubscription, interval: Int): Long {
        if (interval <= 0 || feed.interval == 0) return Long.MAX_VALUE
        val minutes = if (feed.interval > 0) feed.interval else interval
        return maxOf(feed.retryAt, feed.lastSuccess + TimeUnit.MINUTES.toMillis(minutes.toLong()))
    }

    fun nextAutomaticCheck(): Long {
        val interval = prefs.getString(INTERVAL, "60")?.toIntOrNull() ?: 60
        return store.subscriptions().minOfOrNull { feed ->
            minOf(nextCheck(feed, interval), feed.expiresAt.takeIf { it > 0 } ?: Long.MAX_VALUE)
        } ?: Long.MAX_VALUE
    }

    private data class RefreshResult(val feed: SignalFeed?, val snapshot: String? = null)

    private fun fetch(subscription: SignalSubscription, now: Long): RefreshResult {
        val source = subscription.source
        if (!source.url.startsWith(PageWatch.PREFIX)) {
            return RefreshResult(client.fetch(source.url, subscription.etag, subscription.modified))
        }
        val watch = store.pageWatch(source.url) ?: throw IOException("Missing page watch")
        val page = client.fetchPage(watch, subscription.etag, subscription.modified) ?: return RefreshResult(null)
        val changes = SignalPageWatch.diff(watch.text, page.text)
        val entries = if (changes.changed) listOf(pageUpdate(source, watch, page, changes, now)) else emptyList()
        return RefreshResult(SignalFeed(source, entries, etag = page.etag, modified = page.modified), page.text)
    }

    private fun pageUpdate(source: SignalSource, watch: PageWatch, page: PageSnapshot, changes: PageDiff, now: Long): SignalEntry {
        val sections = listOf(
            app.getString(R.string.signals_watch_added) to changes.added,
            app.getString(R.string.signals_watch_removed) to changes.removed
        ).filter { it.second.isNotEmpty() }
        val html = sections.joinToString("") { (heading, lines) ->
            "<h3>${TextUtils.htmlEncode(heading)}</h3><ul>" +
                lines.joinToString("") { "<li>${TextUtils.htmlEncode(it)}</li>" } + "</ul>"
        }
        val text = sections.joinToString("\n\n") { (heading, lines) -> "$heading\n${lines.joinToString("\n")}" }
        return SignalEntry(SignalFeedClient.hash("$now\n${watch.text}\n${page.text}"),
            app.getString(R.string.signals_watch_update, source.title), watch.url, now, html, text)
    }

    suspend fun saved(id: String): OfflineArticle? = withContext(Dispatchers.IO) {
        archiveLock.withLock {
            runCatching { gson.fromJson(offlineFile(id).readFully().decodeToString(), OfflineArticle::class.java) }.getOrNull()
        }
    }

    suspend fun save(id: String, pin: Boolean?): Boolean = withContext(Dispatchers.IO) {
        val article = store.article(id) ?: return@withContext false
        val network = canDownload()
        val full = if (network && !article.isPageUpdate && article.url.isNotEmpty() && prefs.getBoolean(FULL_ARTICLE, false)) {
            runCatching { client.fullArticle(article.url) }.getOrNull()?.takeIf { it.second.length > article.text.length }
        } else null
        val plain = prefs.getString(FORMAT, "text") == "text"
        val html = full?.first ?: article.html
        val fallbackText = full?.second ?: article.text
        val text = if (plain && html.isNotBlank() && !article.isPageUpdate) {
            SignalArticleText.plain(html).ifBlank { fallbackText }
        } else fallbackText
        val images = linkedMapOf<String, String>()
        if (network && prefs.getBoolean(IMAGES, false)) {
            val urls = SignalFeedClient.articleImages(html, article.image)
            for (url in urls) {
                currentCoroutineContext().ensureActive()
                val image = runCatching { client.image(url) }.getOrNull() ?: continue
                images[url] = Base64.encodeToString(image.second, Base64.NO_WRAP)
            }
        }
        val bytes = gson.toJson(OfflineArticle(if (plain) "" else html, text, images, full != null)).encodeToByteArray()
        archiveLock.withLock {
            if (store.article(id) == null) return@withLock false
            offline.mkdirs()
            val file = offlineFile(id)
            try {
                val stream = file.startWrite()
                try {
                    stream.write(bytes)
                    file.finishWrite(stream)
                } catch (error: IOException) {
                    file.failWrite(stream)
                    throw error
                }
                if (!store.storeOffline(id, bytes.size.toLong(), pin)) {
                    file.delete()
                    return@withLock false
                }
                trimOffline()
                changed()
                store.article(id)?.offlineBytes?.let { it > 0 } == true
            } catch (_: IOException) {
                false
            }
        }
    }

    suspend fun removeOffline(id: String) = withContext(Dispatchers.IO) {
        archiveLock.withLock {
            offlineFile(id).delete()
            store.storeOffline(id, 0, false)
        }
        changed()
    }

    suspend fun trim() = withContext(Dispatchers.IO) {
        archiveLock.withLock { trimOffline() }
        changed()
    }

    private fun trimOffline() {
        val cap = (prefs.getString(STORAGE, "64")?.toLongOrNull() ?: 64) * 1024 * 1024
        var total = 0L
        for ((id, size) in store.offlineEntries()) {
            if (total + size > cap) {
                offlineFile(id).delete()
                store.storeOffline(id, 0, null)
            } else total += size
        }
    }

    private fun offlineFile(id: String): AtomicFile {
        require(id.length == 64 && id.all { it in "0123456789abcdef" })
        return AtomicFile(File(offline, "$id.json"))
    }

    private fun canDownload(): Boolean {
        val network = app.getSystemService(ConnectivityManager::class.java)
        return !prefs.getBoolean(UNMETERED, true) || !network.isActiveNetworkMetered
    }

    suspend fun searchDirectory(query: String): List<SignalSource> = withContext(Dispatchers.IO) {
        val words = SignalStore.searchWords(query)
        if (words.isEmpty()) return@withContext emptyList()
        directory().asSequence().filter { source ->
            val text = "${source.title} ${source.topic} ${source.site} ${source.url}".lowercase(Locale.ROOT)
            words.all { it in text }
        }.sortedByDescending { it.title.contains(query.trim(), true) }.take(100).toList()
    }

    fun directory(): List<SignalSource> {
        index?.let { return it }
        val entries = runCatching { readDirectory(directory.readFully().decodeToString()) }.getOrNull()
            ?: app.assets.open(DIRECTORY_FILE).bufferedReader().use { readDirectory(it.readText()) }
        return entries.also { index = it }
    }

    suspend fun refreshDirectory(force: Boolean): Boolean = withContext(Dispatchers.IO) {
        directoryLock.withLock {
            val now = System.currentTimeMillis()
            if (!force && now - prefs.getLong("signals_directory_attempt", 0) < SignalStore.DAY) return@withLock true
            prefs.edit().putLong("signals_directory_attempt", now).apply()
            try {
                val request = Request.Builder().url(DIRECTORY_URL).build()
                app.httpClient.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
                    .newCall(request).execute().use { response ->
                        val body = response.body ?: return@withLock false
                        if (!response.isSuccessful || body.source().request(512 * 1024L)) return@withLock false
                        val data = body.string()
                        val parsed = readDirectory(data)
                        val stream = directory.startWrite()
                        try {
                            stream.write(data.encodeToByteArray())
                            directory.finishWrite(stream)
                        } catch (error: IOException) {
                            directory.failWrite(stream)
                            throw error
                        }
                        index = parsed
                        changed()
                        true
                    }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                false
            }
        }
    }

    private fun readDirectory(json: String): List<SignalSource> =
        gson.fromJson<List<SignalSource>>(json, directoryType).mapNotNull {
            val url = SignalFeedClient.url(it.url.orEmpty())
            if (url.isEmpty() || it.title.isNullOrBlank()) null
            else SignalSource(url, it.title.take(200), it.site.orEmpty(), it.topic.orEmpty().take(200))
        }.distinctBy { it.url }.also { require(it.size >= 25) }

    suspend fun importOpml(uri: Uri): Int = withContext(Dispatchers.IO) {
        val xml = app.contentResolver.openInputStream(uri)?.source()?.buffer()?.use { input ->
            if (input.request(512 * 1024L + 1)) throw IOException("OPML exceeds size limit")
            input.readUtf8()
        } ?: throw IOException("OPML unavailable")
        val count = SignalFeedClient.opmlSources(xml, 1000).count { source ->
            store.subscribe(SignalFeed(source, emptyList()), previewed = false, expiresAt = defaultExpiry())
        }
        changed()
        count
    }

    suspend fun exportOpml(uri: Uri) = withContext(Dispatchers.IO) {
        val output = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("OPML unavailable")
        output.use {
            val writer = Xml.newSerializer()
            writer.setOutput(it, "UTF-8")
            writer.startDocument("UTF-8", true)
            writer.startTag(null, "opml").attribute(null, "version", "2.0")
            writer.startTag(null, "head").startTag(null, "title").text("Antenna Signals").endTag(null, "title").endTag(null, "head")
            writer.startTag(null, "body")
            for (feed in store.subscriptions()) {
                val source = feed.source
                if (source.url.startsWith(PageWatch.PREFIX)) continue
                writer.startTag(null, "outline").attribute(null, "type", "rss").attribute(null, "text", source.title)
                    .attribute(null, "title", source.title).attribute(null, "xmlUrl", source.url)
                if (source.site.isNotEmpty()) writer.attribute(null, "htmlUrl", source.site)
                writer.endTag(null, "outline")
            }
            writer.endTag(null, "body").endTag(null, "opml")
            writer.endDocument()
        }
    }

    private fun defaultExpiry() = expiresAfter(prefs.getString(DEFAULT_LIFETIME, "0")?.toIntOrNull() ?: 0)

    companion object {
        const val INTERVAL = "signals_interval"
        const val FORMAT = "signals_format"
        const val AUTO_SAVE = "signals_auto_save"
        const val FULL_ARTICLE = "signals_full_article"
        const val IMAGES = "signals_images"
        const val UNMETERED = "signals_unmetered"
        const val STORAGE = "signals_storage"
        const val DEFAULT_LIFETIME = "signals_default_lifetime"
        private const val DIRECTORY_FILE = "signals_directory.json"
        private const val DIRECTORY_URL = "https://raw.githubusercontent.com/kingbonj/antenna/main/app/src/main/assets/signals_directory.json"
        @Volatile private var instance: Signals? = null

        fun expiresAfter(days: Int): Long = if (days <= 0) 0L
            else System.currentTimeMillis() + TimeUnit.DAYS.toMillis(days.coerceAtMost(3650).toLong())

        fun get(context: Context): Signals = instance ?: synchronized(this) {
            instance ?: Signals(context.applicationContext as RadioDroidApp).also { instance = it }
        }
    }
}
