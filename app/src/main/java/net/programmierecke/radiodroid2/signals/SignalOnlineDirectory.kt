package net.programmierecke.radiodroid2.signals

import android.os.SystemClock
import android.util.LruCache
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.TimeUnit

/** Reads Feedrule's public static topic and search index. Publisher feeds are opened on demand. */
internal class SignalOnlineDirectory(client: OkHttpClient) {
    private val http = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    private val cache = object : LruCache<String, Pair<Long, String>>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Pair<Long, String>): Int = value.second.length * 2
    }

    suspend fun search(query: String): List<SignalSource> = withContext(Dispatchers.IO) {
        val normalized = Normalizer.normalize(query, Normalizer.Form.NFKD).replace(marks, "")
        val words = SignalStore.searchWords(normalized).filter { it.length <= 40 }.distinct()
        if (words.isEmpty()) return@withContext emptyList()

        val topic = words.joinToString("-")
        if (topic.matches(slug)) {
            val xml = download("${OUTPUT}topic/$topic/feeds.opml")
            if (xml != null) {
                val feeds = SignalFeedClient.opmlSources(xml, 500, words.joinToString(" "))
                if (feeds.isNotEmpty()) return@withContext feeds.filter { it.title.isNotBlank() }
            }
        }
        searchIndex(words)
    }

    private suspend fun searchIndex(words: List<String>): List<SignalSource> {
        val starts = JsonParser.parseString(required("${SEARCH}shards.json")).asJsonArray.map { it.asString }
        val ranking = mutableMapOf<Int, Int>()
        var intersection: Set<Int>? = null
        for (word in words) {
            val offset = starts.binarySearch(word)
            val shard = if (offset >= 0) offset else -offset - 2
            if (shard < 0) return emptyList()
            val hit = JsonParser.parseString(required("${SEARCH}words/$shard.json")).asJsonObject.getAsJsonArray(word)
                ?: return emptyList()
            val about = ids(hit[0].asJsonArray.map { it.asInt })
            val mentions = ids(hit[1].asJsonArray.map { it.asInt })
            for (id in about) ranking[id] = (ranking[id] ?: 0) + 1
            val all = about.toHashSet().apply { addAll(mentions) }
            intersection = intersection?.intersect(all) ?: all
            if (intersection.isEmpty()) return emptyList()
        }
        val candidates = intersection.orEmpty().sortedWith(
            compareByDescending<Int> { ranking[it] ?: 0 }.thenBy { it }
        ).take(30)
        val blocks = mutableMapOf<Int, List<String>>()
        val hashes = candidates.mapNotNull { id ->
            val block = id / 1000
            blocks.getOrPut(block) {
                JsonParser.parseString(required("${SEARCH}ids/$block.json")).asJsonArray.map { it.asString }
            }.getOrNull(id % 1000)?.takeIf { it.matches(sha256) }
        }.distinct()
        return buildList {
            for (batch in hashes.chunked(6)) {
                val sources = coroutineScope { batch.map { hash -> async { preview(hash) } }.awaitAll() }
                addAll(sources.filterNotNull())
            }
        }
    }

    private fun ids(deltas: List<Int>): List<Int> = buildList {
        var id = 0L
        for (delta in deltas) {
            id += delta
            if (delta < 0 || id !in 0..999_999) throw IOException("Invalid feed index")
            add(id.toInt())
        }
    }

    private suspend fun preview(hash: String): SignalSource? {
        val payload = download("${OUTPUT}previews/${hash.take(2)}/$hash.json") ?: return null
        val json = JsonParser.parseString(payload).asJsonObject
        if (json.getAsJsonArray("languages")?.any { it.asString == "en" } != true) return null
        val address = SignalFeedClient.url(json.get("url")?.asString.orEmpty())
        if (address.isEmpty()) return null
        val title = json.get("title")?.takeUnless { it.isJsonNull }?.asString.orEmpty().trim().take(200)
        val site = json.get("site")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
        val topic = json.getAsJsonArray("topics")?.take(4).orEmpty()
            .joinToString(", ") { it.asString.replace('-', ' ') }.take(200)
        return SignalSource(address, title.ifBlank { address }, SignalFeedClient.url(site), topic)
    }

    private suspend fun required(url: String): String = download(url) ?: throw IOException("Feed index unavailable")

    private suspend fun download(url: String): String? {
        currentCoroutineContext().ensureActive()
        val now = SystemClock.elapsedRealtime()
        cache.get(url)?.takeIf { now - it.first < TimeUnit.HOURS.toMillis(1) }?.let { return it.second }
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.code == 404) return null
            val body = response.body ?: throw IOException("Empty feed index")
            if (!response.isSuccessful || body.source().request(512 * 1024L + 1)) {
                throw IOException("Feed index unavailable")
            }
            return body.string().also { cache.put(url, now to it) }
        }
    }

    companion object {
        private const val OUTPUT = "https://raw.githubusercontent.com/feedrule/indexer/output/"
        private const val SEARCH = "https://feedrule.github.io/indexer/search/"
        private val marks = Regex("\\p{M}+")
        private val slug = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
        private val sha256 = Regex("[a-f0-9]{64}")
    }
}
