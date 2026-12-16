package net.programmierecke.radiodroid2.podcast

import android.util.Xml
import net.programmierecke.radiodroid2.station.DataRadioStation
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

data class PodcastShow(val title: String, val feedUrl: String, val publisher: String = "",
                       val imageUrl: String = "")

data class PodcastEpisode(val id: String, val title: String, val show: PodcastShow,
                          val audioUrl: String, val pageUrl: String, val date: String) {
    fun station() = DataRadioStation().apply {
        StationUuid = DataRadioStation.PODCAST_PREFIX + id
        Name = title
        StreamUrl = audioUrl
        HomePageUrl = pageUrl
        IconUrl = show.imageUrl
        TagsAll = "podcast"
        State = show.title
    }
}

data class PodcastFeed(val show: PodcastShow, val episodes: List<PodcastEpisode>)

internal class PodcastCatalog(private val client: OkHttpClient) {
    data class Refresh(val feed: PodcastFeed, val etag: String?, val modified: String?)

    fun search(query: String, language: Locale): List<PodcastShow> {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", query)
            .addQueryParameter("media", "podcast")
            .addQueryParameter("entity", "podcast")
            .addQueryParameter("country", language.country.ifEmpty { "US" })
            .addQueryParameter("limit", "30")
            .build()
        val results = JSONObject(String(requireNotNull(fetch(url)).bytes, Charsets.UTF_8)).getJSONArray("results")
        return (0 until results.length()).mapNotNull { index ->
            val item = results.getJSONObject(index)
            val feed = item.optString("feedUrl").toHttpUrlOrNull() ?: return@mapNotNull null
            PodcastShow(item.optString("collectionName").ifBlank { feed.host }, feed.toString(),
                item.optString("artistName"))
        }.distinctBy(PodcastShow::feedUrl)
    }

    fun load(show: PodcastShow): PodcastFeed =
        refresh(show, null, null)?.feed ?: throw IOException("Podcast response had no content")

    fun refresh(show: PodcastShow, etag: String?, modified: String?): Refresh? {
        val url = show.feedUrl.toHttpUrlOrNull() ?: throw IOException("Invalid feed URL")
        val response = fetch(url, etag, modified) ?: return null
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(ByteArrayInputStream(response.bytes), null)
        }
        val entries = ArrayList<FeedEntry>()
        var entry: FeedEntry? = null
        var entryDepth = 0
        var title = ""
        var artwork = ""
        var feedDepth = 0
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val tag = parser.name.substringAfter(':')
                val depth = parser.depth
                when {
                    tag == "channel" && depth == 2 || tag == "feed" && depth == 1 -> feedDepth = depth
                    feedDepth > 0 && depth == feedDepth + 1 && (tag == "item" || tag == "entry") -> {
                        entry = FeedEntry()
                        entryDepth = depth
                    }
                    entry != null && depth == entryDepth + 1 -> when (tag) {
                        "title" -> entry.title = parser.readText()
                        "guid", "id" -> entry.guid = parser.readText()
                        "pubDate", "published", "updated" -> if (entry.date.isEmpty()) entry.date = parser.readText()
                        "enclosure" -> entry.setAudio(response.url, parser.attribute("url"), parser.attribute("type"))
                        "link" -> {
                            val rel = parser.attribute("rel")
                            val href = parser.attribute("href")
                            if (rel == "enclosure") entry.setAudio(response.url, href, parser.attribute("type"))
                            else if (rel.isEmpty() || rel == "alternate") {
                                entry.page = resolve(response.url, href.ifEmpty { parser.readText() })
                            }
                        }
                    }
                    feedDepth > 0 && depth == feedDepth + 1 && tag == "title" -> title = parser.readText()
                    feedDepth > 0 && depth == feedDepth + 1 && tag == "image" ->
                        artwork = resolve(response.url, parser.attribute("href")).ifEmpty { artwork }
                    feedDepth > 0 && depth == feedDepth + 2 && tag == "url" && artwork.isEmpty() && entry == null ->
                        artwork = resolve(response.url, parser.readText())
                }
            } else if (event == XmlPullParser.END_TAG && entry != null && parser.depth == entryDepth) {
                if (entry.audio.isNotEmpty() && entries.size < 1000) entries.add(entry)
                entry = null
            }
            event = parser.next()
        }
        if (feedDepth == 0 || title.isBlank() && entries.isEmpty()) throw IOException("Invalid podcast feed")
        val resolvedShow = show.copy(title = title.ifBlank { show.title }, imageUrl = artwork.ifEmpty { show.imageUrl })
        val episodes = entries.map {
            PodcastEpisode(episodeId(show.feedUrl, it.guid.ifEmpty { it.audio }),
                it.title.ifBlank { it.audio.toHttpUrlOrNull()?.pathSegments?.lastOrNull() ?: resolvedShow.title },
                resolvedShow, it.audio, it.page, it.date)
        }.distinctBy(PodcastEpisode::id)
        return Refresh(PodcastFeed(resolvedShow, episodes), response.etag, response.modified)
    }

    private fun fetch(url: HttpUrl, etag: String? = null, modified: String? = null): FeedResponse? {
        val request = Request.Builder().url(url).apply {
            if (etag != null) header("If-None-Match", etag)
            if (modified != null) header("If-Modified-Since", modified)
        }.build()
        client.newCall(request).execute().use { response ->
            if (response.code == 304) return null
            val body = response.body
            if (!response.isSuccessful || body == null) throw IOException("Podcast request failed")
            val source = body.source()
            if (source.request(12L * 1024 * 1024 + 1)) throw IOException("Podcast response is too large")
            return FeedResponse(response.request.url, source.readByteArray(), response.header("ETag"),
                response.header("Last-Modified"))
        }
    }

    private data class FeedResponse(val url: HttpUrl, val bytes: ByteArray, val etag: String?, val modified: String?)

    private class FeedEntry {
        var title = ""
        var guid = ""
        var date = ""
        var audio = ""
        var page = ""

        fun setAudio(base: HttpUrl, url: String, mime: String) {
            val type = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
            if (audio.isEmpty() && (type.isEmpty() || type.startsWith("audio/") ||
                    type == "application/octet-stream" || type == "application/ogg")) {
                audio = resolve(base, url)
            }
        }
    }

    companion object {
        private fun resolve(base: HttpUrl, url: String): String =
            if (url.isBlank()) "" else base.resolve(url.trim())?.toString().orEmpty()

        private fun XmlPullParser.attribute(name: String): String = getAttributeValue(null, name).orEmpty()

        private fun XmlPullParser.readText(): String {
            val start = depth
            val text = StringBuilder()
            while (true) {
                when (next()) {
                    XmlPullParser.END_DOCUMENT -> throw IOException("Incomplete podcast feed")
                    XmlPullParser.END_TAG -> if (depth == start) return text.toString().trim()
                    XmlPullParser.TEXT -> if (text.length < 4096) text.append(this.text)
                }
            }
        }

        private fun episodeId(feed: String, key: String): String =
            MessageDigest.getInstance("SHA-256").digest("$feed\n$key".toByteArray())
                .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
}
