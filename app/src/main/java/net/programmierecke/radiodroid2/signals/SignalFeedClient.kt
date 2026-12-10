package net.programmierecke.radiodroid2.signals

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import org.jsoup.safety.Safelist
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class SignalSource(val url: String, val title: String, val site: String = "", val topic: String = "")

internal data class SignalEntry(
    val key: String,
    val title: String,
    val url: String,
    val date: Long,
    val html: String,
    val text: String,
    val image: String = ""
)

internal data class SignalFeed(
    val source: SignalSource,
    val entries: List<SignalEntry>,
    val next: String = "",
    val etag: String = "",
    val modified: String = ""
)

internal class FeedHttpError(val status: Int, val retryAfterMs: Long) : IOException("HTTP $status")

internal class SignalFeedClient(client: OkHttpClient) {
    private val http = client.newBuilder().callTimeout(18, TimeUnit.SECONDS).build()

    fun fetch(url: String, etag: String = "", modified: String = ""): SignalFeed? {
        return request(url, etag, modified) { page, address, tag, time ->
            parse(page, address)?.copy(etag = tag, modified = time) ?: throw IOException("Unsupported feed")
        }
    }

    fun discover(url: String): List<SignalFeed> {
        return request(url) { page, address, tag, time ->
            val feed = parse(page, address)
            if (feed != null) return@request listOf(feed.copy(etag = tag, modified = time))
            val types = setOf("application/rss+xml", "application/atom+xml", "application/feed+json")
            val document = Jsoup.parse(page, address)
            document.select("link[rel~=alternate][href]").mapNotNull { link ->
                val type = link.attr("type").substringBefore(';').lowercase(Locale.ROOT).trim()
                if (type in types) url(link.absUrl("href")).takeIf(String::isNotEmpty) else null
            }.distinct().take(6).mapNotNull { candidate ->
                runCatching { fetch(candidate) }.getOrNull()
            }
        }.orEmpty()
    }

    fun previewPage(url: String): PagePreview? = request(url) { page, address, tag, time ->
        SignalPageWatch.preview(page, address, tag, time)
    }

    fun fetchPage(watch: PageWatch, etag: String, modified: String): PageSnapshot? =
        request(watch.url, etag, modified) { page, address, tag, time ->
            PageSnapshot(SignalPageWatch.snapshot(page, address, watch.selector), tag, time)
        }

    fun fullArticle(url: String): Pair<String, String>? = request(url) { page, base, _, _ ->
        val document = Jsoup.parse(page, base)
        document.select("nav, footer, aside, form, dialog, script, style, iframe, [role=navigation]").remove()
        val main = document.select("article, main, [role=main]")
            .maxByOrNull { it.text().length } ?: document.body()
        if (main.text().length < 200) return@request null
        val cleaned = clean(main.html(), base)
        cleaned to Jsoup.parseBodyFragment(cleaned).text()
    }

    fun image(url: String): Pair<String, ByteArray>? {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            val body = response.body ?: return null
            val type = body.contentType()?.toString()?.substringBefore(';')
            if (!response.isSuccessful || type !in IMAGE_TYPES) return null
            return requireNotNull(type) to body.bytesLimited(2 * 1024 * 1024)
        }
    }

    private fun <T> request(
        url: String, etag: String = "", modified: String = "",
        read: (String, String, String, String) -> T
    ): T? {
        val request = Request.Builder().url(url).apply {
            if (etag.isNotEmpty()) header("If-None-Match", etag)
            if (modified.isNotEmpty()) header("If-Modified-Since", modified)
        }.build()
        http.newCall(request).execute().use { response ->
            if (response.code == 304) return null
            if (!response.isSuccessful) {
                val retry = response.header("Retry-After").orEmpty()
                val delay = retry.toLongOrNull()?.coerceIn(0, 86400)?.times(1000)
                    ?: (date(retry) - System.currentTimeMillis()).coerceAtLeast(0)
                throw FeedHttpError(response.code, delay)
            }
            val body = response.body ?: throw IOException("Empty feed")
            val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
            return read(body.bytesLimited(3 * 1024 * 1024).toString(charset), response.request.url.toString(),
                response.header("ETag").orEmpty(), response.header("Last-Modified").orEmpty())
        }
    }

    private fun ResponseBody.bytesLimited(limit: Int): ByteArray {
        val input = source()
        if (contentLength() > limit || input.request(limit + 1L)) throw IOException("Response exceeds size limit")
        return input.readByteArray()
    }

    companion object {
        private const val ARTICLE_INPUT_LIMIT = 220_000
        private val IMAGE_TYPES = setOf("image/jpeg", "image/jpg", "image/png", "image/webp", "image/gif", "image/avif")
        private val IMAGE_SUFFIXES = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")
        private val paragraphBreak = Regex("\\n(?:[ \\t]*\\n)++")
        private val markup = Safelist.relaxed().removeTags("table", "tbody", "td", "tfoot", "th", "thead", "tr")
            .addTags("figure", "figcaption", "hr")
            .addProtocols("img", "src", "http", "https")
            .removeProtocols("a", "href", "ftp", "mailto")

        fun url(value: String, base: String = ""): String {
            val address = value.trim()
            if (address.isEmpty()) return ""
            val parsed = address.toHttpUrlOrNull() ?: base.toHttpUrlOrNull()?.resolve(address) ?: return ""
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return ""
            return parsed.newBuilder().fragment(null).build().toString()
        }

        fun address(input: String): String = url(input.trim()).ifEmpty {
            val domain = input.trim()
            if (domain.contains('.') && domain.none(Char::isWhitespace) && !domain.contains("://"))
                url("https://$domain") else ""
        }

        fun directoryKey(value: String): String {
            val address = value.toHttpUrlOrNull() ?: return value
            return address.newBuilder()
                .scheme("https")
                .host(address.host.removePrefix("www."))
                .encodedPath(address.encodedPath.trimEnd('/').ifEmpty { "/" })
                .fragment(null)
                .build().toString()
        }

        fun opmlSources(xml: String, limit: Int, topic: String = ""): List<SignalSource> {
            val root = Jsoup.parse(xml, "", Parser.xmlParser()).selectFirst("opml")
                ?: throw IOException("Invalid OPML")
            return root.select("outline").take(limit).mapNotNull { element ->
                val url = url(element.attr("xmlUrl"))
                if (url.isEmpty()) return@mapNotNull null
                val title = element.attr("title").ifBlank { element.attr("text") }.take(200)
                SignalSource(url, title, url(element.attr("htmlUrl")), topic)
            }
        }

        fun articleKey(link: String): String {
            val parsed = link.toHttpUrlOrNull() ?: return ""
            return parsed.newBuilder().apply {
                parsed.queryParameterNames.filter {
                    it.startsWith("utm_", ignoreCase = true) || it in setOf("fbclid", "gclid", "mc_cid", "mc_eid")
                }.forEach { removeAllQueryParameters(it) }
            }.build().toString()
        }

        fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray()).joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }

        fun parse(payload: String, base: String): SignalFeed? {
            val document = payload.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            if (document.startsWith('{')) return runCatching { json(JsonParser.parseString(document).asJsonObject, base) }
                .getOrNull()
            val root = Jsoup.parse(document, base, Parser.xmlParser()).children().firstOrNull() ?: return null
            return when (root.normalName()) {
                "rss", "rdf:rdf" -> {
                    val channel = root.child("channel") ?: return null
                    val items = if (root.normalName() == "rss") channel else root
                    val channelBase = channel.xmlBase(base)
                    SignalFeed(SignalSource(base, channel.childText("title"), url(channel.childText("link"), channelBase)),
                        items.children().asSequence().filter { it.normalName() == "item" }.take(200).mapNotNull { item ->
                            val entryBase = item.xmlBase(base)
                            val link = url(item.childText("link"), entryBase)
                            entry(item.childText("guid").ifBlank { item.attr("rdf:about") }, item.childText("title"), link,
                                date(item.childText("pubdate").ifBlank { item.childText("dc:date") }),
                                item.content("content:encoded").ifBlank { item.content("description") }, entryBase,
                                item.feedImage(base))
                        }.toList(), channel.link("next", channelBase))
                }
                "feed" -> SignalFeed(SignalSource(base, root.childText("title"), root.link("alternate", root.xmlBase(base))),
                    root.children().asSequence().filter { it.normalName() == "entry" }.take(200).mapNotNull { item ->
                        val entryBase = item.xmlBase(base)
                        val content = item.child("content") ?: item.child("summary")
                        val html = when (content?.attr("type")) {
                            null -> ""
                            "", "text" -> plainTextMarkup(content.wholeText())
                            else -> content.raw()
                        }
                        entry(item.childText("id"), item.childText("title"), item.link("alternate", entryBase),
                            date(item.childText("published").ifBlank { item.childText("updated") }), html, entryBase,
                            item.feedImage(base), content?.xmlBase(base) ?: entryBase)
                    }.toList(), root.link("next", root.xmlBase(base)))
                else -> null
            }
        }

        private fun json(feed: JsonObject, base: String): SignalFeed? {
            if (!feed.string("version").startsWith("https://jsonfeed.org/version/1")) return null
            val items = feed.getAsJsonArray("items") ?: return null
            return SignalFeed(SignalSource(base, feed.string("title"), url(feed.string("home_page_url"), base)),
                items.take(200).filter { it.isJsonObject }.mapNotNull {
                    val item = it.asJsonObject
                    val text = item.string("content_text").ifBlank { item.string("summary") }
                    entry(item.string("id"), item.string("title"), url(item.string("url").ifBlank {
                        item.string("external_url")
                    }, base), date(item.string("date_published").ifBlank { item.string("date_modified") }),
                        item.string("content_html").ifBlank { plainTextMarkup(text) }, base,
                        item.feedImage(base))
                }, url(feed.string("next_url"), base))
        }

        private fun JsonObject.string(key: String) = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString.orEmpty()

        private fun JsonObject.feedImage(base: String): String {
            for (field in listOf("image", "banner_image")) {
                url(string(field), base).takeIf(String::isNotEmpty)?.let { return it }
            }
            return get("attachments")?.takeIf { it.isJsonArray }?.asJsonArray?.asSequence()
                ?.filter { it.isJsonObject }?.map { it.asJsonObject }?.firstNotNullOfOrNull {
                    val address = url(it.string("url"), base)
                    address.takeIf { value -> isImage(value, it.string("mime_type")) }
                }.orEmpty()
        }

        private fun Element.feedImage(base: String): String {
            val media = allElements.asSequence().filter { it.isMediaTag("thumbnail") || it.isMediaTag("content") }.toList()
            return media.firstNotNullOfOrNull {
                if (it.isMediaTag("thumbnail")) url(it.attr("url"), it.xmlBase(base)).takeIf(String::isNotEmpty)
                else null
            } ?: media.firstNotNullOfOrNull { element ->
                if (!element.isMediaTag("content")) return@firstNotNullOfOrNull null
                val address = url(element.attr("url"), element.xmlBase(base))
                address.takeIf { isImage(it, element.attr("type"), element.attr("medium")) }
            } ?: children().firstNotNullOfOrNull { element ->
                val attribute = when {
                    element.normalName() == "enclosure" -> "url"
                    element.normalName() in setOf("link", "atom:link") &&
                        element.attr("rel").equals("enclosure", true) -> "href"
                    else -> return@firstNotNullOfOrNull null
                }
                val address = url(element.attr(attribute), element.xmlBase(base))
                address.takeIf { isImage(it, element.attr("type")) }
            }.orEmpty()
        }

        private fun Element.isMediaTag(localName: String): Boolean {
            val name = normalName()
            if (name.substringAfter(':') != localName) return false
            val prefix = name.substringBefore(':', "")
            val namespace = if (prefix.isEmpty()) "xmlns" else "xmlns:$prefix"
            val declared = (sequenceOf(this) + parents().asSequence()).firstOrNull { it.hasAttr(namespace) }
                ?.attr(namespace).orEmpty().trimEnd('/')
            return declared == "http://search.yahoo.com/mrss" || (prefix == "media" && declared.isEmpty())
        }

        private fun isImage(address: String, type: String, medium: String = ""): Boolean {
            if (address.isEmpty()) return false
            val mime = type.substringBefore(';').trim().lowercase(Locale.ROOT)
            if (medium.equals("image", true) || mime.startsWith("image/")) return true
            if (medium.isNotBlank() || mime.isNotEmpty() && mime != "application/octet-stream") return false
            return address.toHttpUrlOrNull()?.pathSegments?.lastOrNull()
                ?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) in IMAGE_SUFFIXES
        }

        private fun entry(key: String, title: String, link: String, date: Long, body: String, base: String,
                          image: String = "", bodyBase: String = link.ifBlank { base }): SignalEntry? {
            val html = clean(body, bodyBase)
            val document = Jsoup.parseBodyFragment(html)
            val text = document.text().take(160_000)
            val headline = Jsoup.parse(title).text().ifBlank { text.take(88) }.take(400)
            if (headline.isBlank()) return null
            val id = key.ifBlank { articleKey(link) }.ifBlank { hash("$headline\n$date") }
            return SignalEntry(id, headline, link, date, html, text,
                url(image, base).ifBlank { document.selectFirst("img[src]")?.attr("src").orEmpty() })
        }

        fun clean(html: String, base: String): String {
            val document = Jsoup.parseBodyFragment(html.take(ARTICLE_INPUT_LIMIT), base)
            val body = document.body()
            if (body.childrenSize() == 0) {
                val text = body.wholeText().trim()
                if ('\n' in text || '\r' in text) return plainTextMarkup(text).take(240_000)
            }
            for (image in document.select("img")) {
                val sources = sequenceOf(image.attr("data-src"), image.attr("data-original"), image.attr("data-lazy-src")) +
                    srcset(image.attr("data-srcset")) + sequenceOf(image.attr("src")) + srcset(image.attr("srcset")) +
                    image.parent()?.takeIf { it.normalName() == "picture" }?.children().orEmpty().asSequence()
                        .filter { it.normalName() == "source" }.flatMap { srcset(it.attr("srcset")) }
                val address = sources.firstNotNullOfOrNull { url(it, base).takeIf(String::isNotEmpty) }
                val small = image.attr("width").toIntOrNull()?.let { it <= 2 } == true &&
                    image.attr("height").toIntOrNull()?.let { it <= 2 } == true
                if (address == null || small) image.remove()
                else image.attr("src", address)
            }
            return Jsoup.clean(body.html(), base, markup,
                org.jsoup.nodes.Document.OutputSettings().prettyPrint(false)).take(240_000)
        }

        private fun plainTextMarkup(text: String): String {
            val body = Element("body")
            val normalized = text.take(ARTICLE_INPUT_LIMIT).replace("\r\n", "\n").replace('\r', '\n').trim()
            for (paragraph in paragraphBreak.split(normalized)) {
                val block = body.appendElement("p")
                paragraph.split('\n').forEachIndexed { index, line ->
                    if (index > 0) block.appendElement("br")
                    block.appendText(line)
                }
            }
            return body.html()
        }

        private fun srcset(value: String) = sequence {
            var index = 0
            while (index < value.length) {
                while (index < value.length && (value[index].isWhitespace() || value[index] == ',')) index++
                val start = index
                while (index < value.length && !value[index].isWhitespace()) index++
                val candidate = value.substring(start, index)
                if (candidate.isNotEmpty()) yield(candidate.trimEnd(','))
                if (!candidate.endsWith(',')) {
                    while (index < value.length && value[index] != ',') index++
                }
            }
        }

        fun articleImages(html: String, lead: String): List<String> =
            (sequenceOf(lead) + Jsoup.parseBodyFragment(html).select("img[src]").asSequence().map { it.attr("src") })
                .map { url(it) }.filter(String::isNotEmpty).distinct().take(4).toList()

        private fun date(value: String): Long = sequenceOf(
            { Instant.parse(value).toEpochMilli() },
            { OffsetDateTime.parse(value).toInstant().toEpochMilli() },
            { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() },
            { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).parse(value)?.time ?: 0L }
        ).firstNotNullOfOrNull { runCatching(it).getOrNull() } ?: 0

        private fun Element.child(tag: String) = children().firstOrNull { it.normalName() == tag }
        private fun Element.childText(tag: String) = child(tag)?.text().orEmpty()
        private fun Element.content(tag: String) = child(tag)?.raw().orEmpty()
        private fun Element.raw() = childNodes().joinToString("") { if (it is TextNode) it.wholeText else it.outerHtml() }
        private fun Element.xmlBase(base: String): String =
            (parents().asReversed().asSequence() + sequenceOf(this)).fold(base) { address, element ->
                url(element.attr("xml:base"), address).ifBlank { address }
            }
        private fun Element.link(rel: String, base: String) = children().firstNotNullOfOrNull {
            val name = it.normalName()
            val relation = it.attr("rel").ifEmpty { "alternate" }
            if ((name == "link" || name == "atom:link") && relation == rel)
                url(it.attr("href"), base).takeIf(String::isNotEmpty) else null
        }.orEmpty()
    }
}
