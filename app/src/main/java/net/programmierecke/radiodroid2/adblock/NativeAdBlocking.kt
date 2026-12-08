package net.programmierecke.radiodroid2.adblock

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Settings and cached network filters shared by both Android builds and all native YouTube clients. */
object NativeAdBlocking {
    private const val ENABLED = "enabled"
    private const val AUTOMATIC = "automatic"
    private const val CUSTOM = "custom"
    private const val MAX_CUSTOM_LISTS = 12
    private const val MAX_BYTES = 24L * 1024 * 1024
    private const val MAX_CUSTOM_BYTES = 8L * 1024 * 1024
    private val updateInterval = TimeUnit.DAYS.toMillis(1)

    internal enum class BuiltIn(val url: String, val defaultEnabled: Boolean) {
        EASY_LIST("https://easylist.to/easylist/easylist.txt", true),
        EASY_PRIVACY("https://easylist.to/easylist/easyprivacy.txt", false),
        ACCEPTABLE_ADS("https://easylist-downloads.adblockplus.org/exceptionrules.txt", false)
    }

    internal data class Subscription(val url: String, val builtIn: BuiltIn?, val enabled: Boolean)
    internal data class ListStatus(val subscription: Subscription, val lastUpdated: Long, val failed: Boolean)
    internal data class State(
        val enabled: Boolean = true,
        val automatic: Boolean = true,
        val refreshing: Boolean = false,
        val lists: List<ListStatus> = emptyList()
    )

    private val starter = NetworkFilters.compile(StringReader("""
        ||doubleclick.net^
        ||googlesyndication.com^
        ||googleadservices.com^
        ||youtube.com/pagead^
        ||youtube.com/api/stats/ads^
    """.trimIndent()))
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(State())
    internal val state = mutableState.asStateFlow()
    private val blocked = AtomicLong()
    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private val cache = HashMap<String, NetworkFilters>()
    @Volatile private var active = emptyMap<String, NetworkFilters>()
    @Volatile private var selected = emptySet<String>()
    @Volatile private var enabled = true

    private val updateClient = OkHttpClient.Builder()
        .followSslRedirects(false)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    @JvmStatic
    fun initialize(app: Context) {
        context = app.applicationContext
        prefs = context.getSharedPreferences("native_ad_blocking", Context.MODE_PRIVATE)
        enabled = prefs.getBoolean(ENABLED, true)
        publish()
        rebuild()
        AdListUpdateJob.schedule(context, automatic, needsInitialUpdate())
    }

    internal val automatic: Boolean get() = enabled && prefs.getBoolean(AUTOMATIC, true)
    internal fun blockedRequests(): Long = blocked.get()

    internal fun setEnabled(value: Boolean) {
        enabled = value
        prefs.edit().putBoolean(ENABLED, value).apply()
        publish()
        rebuild()
        AdListUpdateJob.schedule(context, automatic, needsInitialUpdate())
    }

    internal fun setAutomatic(value: Boolean) {
        prefs.edit().putBoolean(AUTOMATIC, value).apply()
        publish()
        AdListUpdateJob.schedule(context, automatic, needsInitialUpdate())
    }

    internal fun setListEnabled(url: String, value: Boolean) {
        prefs.edit().putBoolean("list.$url", value).apply()
        publish()
        rebuild()
        if (value && automatic) AdListUpdateJob.schedule(context, true, needsInitialUpdate())
    }

    internal fun addList(input: String): Boolean {
        val url = input.trim().toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.fragment == null
        }?.toString() ?: return false
        val custom = customLists()
        if (subscriptions().any { it.url == url } || custom.size >= MAX_CUSTOM_LISTS) return false
        prefs.edit().putString(CUSTOM, JSONArray(custom + url).toString())
            .putBoolean("list.$url", true).apply()
        publish()
        refreshNow()
        return true
    }

    internal fun removeList(url: String) {
        if (url !in customLists()) return
        prefs.edit().putString(CUSTOM, JSONArray(customLists() - url).toString())
            .remove("list.$url").remove("updated.$url").remove("etag.$url").apply()
        publish()
        worker.launch {
            mutex.withLock {
                if (url !in customLists()) {
                    cache.remove(url)
                    file(url).delete()
                    prefs.edit().remove("updated.$url").remove("etag.$url").apply()
                    activate()
                }
            }
        }
    }

    internal fun refreshNow() {
        worker.launch { refresh(false) }
    }

    internal suspend fun refresh(staleOnly: Boolean): Boolean = mutex.withLock {
        if (staleOnly && !automatic) return@withLock true
        val failed = mutableSetOf<String>()
        val lists = subscriptions().filter { it.enabled && (!staleOnly || isStale(it.url)) }
        if (lists.isEmpty()) return@withLock true
        publish(refreshing = true)
        try {
            for (list in lists) {
                try {
                    download(list)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    failed.add(list.url)
                }
            }
        } finally {
            activate()
            publish(refreshing = false, failed = failed)
        }
        failed.isEmpty()
    }

    private fun rebuild() {
        worker.launch { mutex.withLock { activate() } }
    }

    private fun activate() {
        if (!enabled) {
            active = emptyMap()
            cache.clear()
            return
        }
        val enabledLists = subscriptions().filter(Subscription::enabled)
        cache.keys.retainAll(enabledLists.mapTo(HashSet(), Subscription::url))
        val loaded = enabledLists.mapNotNull { item ->
            val cached = cache[item.url] ?: try {
                val filters = file(item.url).openRead().bufferedReader(Charsets.UTF_8)
                    .use { NetworkFilters.compile(it, item.builtIn == BuiltIn.ACCEPTABLE_ADS) }
                if (filters.size == 0) null else filters.also { cache[item.url] = it }
            } catch (_: IOException) {
                null
            }
            cached?.let { item.url to it }
        }
        active = loaded.toMap()
    }

    private fun download(list: Subscription) {
        val destination = file(list.url)
        val maxBytes = if (list.builtIn == null) MAX_CUSTOM_BYTES else MAX_BYTES
        val request = Request.Builder().url(list.url)
        if (destination.baseFile.isFile) {
            prefs.getString("etag.${list.url}", null)?.let { request.header("If-None-Match", it) }
        }
        updateClient.newCall(request.build()).execute().use { response ->
            if (response.code == 304 && destination.baseFile.isFile) {
                markUpdated(list.url, prefs.getString("etag.${list.url}", null))
                return
            }
            if (!response.isSuccessful) throw IOException("Filter subscription request failed")
            val body = response.body ?: throw IOException("Empty filter subscription")
            if (body.contentType()?.subtype == "html" || body.contentLength() > maxBytes) {
                throw IOException("Invalid filter subscription")
            }
            val source = body.source()
            if (source.request(maxBytes + 1)) throw IOException("Filter subscription exceeds size limit")
            val bytes = source.readByteArray()
            val text = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\n', '\r')
            if (text.startsWith('<') || text.startsWith('{') ||
                list.builtIn != null && !text.startsWith("[Adblock", ignoreCase = true)) {
                throw IOException("Expected a text filter list")
            }
            val filters = NetworkFilters.compile(StringReader(text), list.builtIn == BuiltIn.ACCEPTABLE_ADS)
            if (filters.size == 0) throw IOException("No usable YouTube network filters")
            if (subscriptions().none { it.url == list.url }) return
            val stream = destination.startWrite()
            try {
                stream.write(bytes)
                destination.finishWrite(stream)
            } catch (error: IOException) {
                destination.failWrite(stream)
                throw error
            }
            cache[list.url] = filters
            markUpdated(list.url, response.header("ETag"))
        }
    }

    private fun markUpdated(url: String, etag: String?) {
        prefs.edit().putLong("updated.$url", System.currentTimeMillis()).putString("etag.$url", etag).apply()
    }

    private fun subscriptions() = BuiltIn.entries.map {
        Subscription(it.url, it, prefs.getBoolean("list.${it.url}", it.defaultEnabled))
    } + customLists().map { Subscription(it, null, prefs.getBoolean("list.$it", true)) }

    private fun customLists(): List<String> = try {
        val json = JSONArray(prefs.getString(CUSTOM, "[]"))
        (0 until json.length()).map(json::getString)
    } catch (_: JSONException) {
        emptyList()
    }

    private fun file(url: String): AtomicFile {
        val key = url.encodeUtf8().sha256().hex()
        return AtomicFile(File(context.filesDir, "native-ad-filters/$key.txt"))
    }

    private fun needsInitialUpdate() = subscriptions().any { it.enabled && !file(it.url).baseFile.isFile }
    private fun isStale(url: String) =
        !file(url).baseFile.isFile || System.currentTimeMillis() - prefs.getLong("updated.$url", 0) >= updateInterval

    @Synchronized
    private fun publish(
        refreshing: Boolean = mutableState.value.refreshing,
        failed: Set<String> = mutableState.value.lists.filter { it.failed }.mapTo(HashSet()) { it.subscription.url }
    ) {
        val lists = subscriptions()
        selected = lists.filter(Subscription::enabled).mapTo(HashSet(), Subscription::url)
        mutableState.value = State(enabled, prefs.getBoolean(AUTOMATIC, true), refreshing, lists.map {
            ListStatus(it, prefs.getLong("updated.${it.url}", 0), it.url in failed)
        })
    }

    internal fun decision(url: HttpUrl, request: YouTubeRequest): NetworkFilters.Decision {
        if (!enabled) return NetworkFilters.Decision.NONE
        var result = starter.decide(url, request)
        val enabledLists = selected
        for ((list, filters) in active) {
            if (list !in enabledLists) continue
            val decision = filters.decide(url, request)
            if (decision.ordinal > result.ordinal) result = decision
            if (result == NetworkFilters.Decision.IMPORTANT) break
        }
        return result
    }

    internal fun rejectBlocked(url: HttpUrl, request: YouTubeRequest) {
        when (decision(url, request)) {
            NetworkFilters.Decision.BLOCK, NetworkFilters.Decision.IMPORTANT -> {
                blocked.incrementAndGet()
                throw IOException("Blocked by Antenna’s YouTube ad filters")
            }
            else -> Unit
        }
    }
}
