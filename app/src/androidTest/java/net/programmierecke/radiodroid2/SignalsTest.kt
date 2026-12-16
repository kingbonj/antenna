package net.programmierecke.radiodroid2

import android.Manifest
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import net.programmierecke.radiodroid2.podcast.PodcastLibrary
import net.programmierecke.radiodroid2.podcast.PodcastShow
import net.programmierecke.radiodroid2.signals.SignalArticleText
import net.programmierecke.radiodroid2.signals.SignalArticleCursor
import net.programmierecke.radiodroid2.signals.SignalEntry
import net.programmierecke.radiodroid2.signals.SignalFeed
import net.programmierecke.radiodroid2.signals.SignalFeedClient
import net.programmierecke.radiodroid2.signals.SignalSource
import net.programmierecke.radiodroid2.signals.SignalStore
import net.programmierecke.radiodroid2.signals.Signals
import net.programmierecke.radiodroid2.tests.CustomTestRunner
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SignalsTest {
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java, false, false)

    @Test
    fun pagesLargeUnreadTimelineAndMarksUnloadedArticlesInScope(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val oldSection = prefs.getString("signals_section", null)
        val oldInterval = prefs.getString(Signals.INTERVAL, null)
        val runner = InstrumentationRegistry.getInstrumentation()
        val ui = UiDevice.getInstance(runner)
        val model = Signals.get(app)
        val store = model.store
        val inbox = SubscriptionNotifications.get(app).inbox
        val sources = (1..10).map { SignalSource("https://example.org/paging-$it.xml", "Paging feed $it") }
        val podcastId = "paging-test-podcast-alert"
        val total = 1200
        val date = System.currentTimeMillis()
        fun control(id: String) = requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, id)), 10000))
        prefs.edit().putString("signals_section", "feeds").putString(Signals.INTERVAL, "0").commit()
        try {
            for ((feed, source) in sources.withIndex()) {
                assertTrue(model.subscribe(SignalFeed(source, List(total / sources.size) { index ->
                    val number = feed * (total / sources.size) + index
                    SignalEntry("$number", "Batch $number", "https://example.org/item/$number", date, "", "Article $number")
                })))
            }
            val seen = mutableListOf<String>()
            var next: SignalArticleCursor? = null
            do {
                val page = store.timeline(null, unread = true, includeUnfollowedSaved = false, after = next)
                assertTrue(page.articles.size <= SignalStore.PAGE_SIZE)
                seen.addAll(page.articles.map { it.id })
                next = page.next
            } while (next != null)
            assertEquals(total, seen.size)
            assertEquals(seen.sortedDescending(), seen)
            assertEquals(total, seen.toSet().size)
            val saved = requireNotNull(store.article(seen.last()))
            assertTrue(store.storeOffline(saved.id, 0L, pin = true))
            val remaining = store.timeline(sources.last().url, true, false).articles.first()
            val firstFeedArticle = store.timeline(sources.first().url, true, false).articles.first()
            inbox.add(listOf(firstFeedArticle, remaining).map {
                SubscriptionUpdate(it.id, UpdateKind.ARTICLE, it.title, it.publisher, it.url)
            } + SubscriptionUpdate(podcastId, UpdateKind.PODCAST, "Show", "Test", "https://example.org/podcast"))

            activity.launchActivity(null)
            control("nav_item_podcasts").click()
            assertEquals(app.getString(R.string.signals_unread_only).uppercase(), control("signalsUnread").text.uppercase())
            val host = activity.activity
            val list = host.findViewById<RecyclerView>(R.id.signalsList)
            fun waitForCount(expected: Int) {
                val deadline = SystemClock.elapsedRealtime() + 8000
                var actual = 0
                do {
                    runner.runOnMainSync { actual = list.adapter?.itemCount ?: 0 }
                    if (actual == expected) return
                    SystemClock.sleep(50)
                } while (SystemClock.elapsedRealtime() < deadline)
                assertEquals(expected, actual)
            }
            waitForCount(SignalStore.PAGE_SIZE + 1)
            runner.runOnMainSync { list.smoothScrollToPosition(SignalStore.PAGE_SIZE - 2) }
            waitForCount(SignalStore.PAGE_SIZE * 2 + 1)

            control("signalsChooseFeed").click()
            requireNotNull(ui.wait(Until.findObject(By.text(sources.first().title)), 8000)).click()
            waitForCount(SignalStore.PAGE_SIZE + 1)
            control("signalMarkAllRead").click()
            assertTrue(ui.wait(Until.hasObject(By.text(app.getString(R.string.signals_no_unread))), 8000))
            assertTrue(store.timeline(sources.first().url, true, false).articles.isEmpty())
            assertTrue(inbox.current().first { it.id == firstFeedArticle.id }.read)
            assertFalse(requireNotNull(store.article(remaining.id)).read)
            assertFalse(inbox.current().first { it.id == remaining.id }.read)

            control("signalsChooseFeed").click()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.signals_all_feeds))), 8000)).click()
            waitForCount(SignalStore.PAGE_SIZE + 1)
            control("signalMarkAllRead").click()
            waitForCount(0)
            assertTrue(store.timeline(null, true, false).articles.isEmpty())
            assertTrue(requireNotNull(store.article(saved.id)).let { it.pinned && it.read })
            assertFalse(inbox.current().first { it.id == podcastId }.read)
            control("signalsUnread").click()
            waitForCount(SignalStore.PAGE_SIZE + 1)
            store.storeOffline(saved.id, 0L, pin = false)
        } finally {
            val saved = store.articles(null, true, "").filter { item -> sources.any { it.url == item.feed } }
            for (article in saved) store.storeOffline(article.id, 0L, pin = false)
            model.unsubscribe(sources.map { it.url })
            inbox.remove(setOf(podcastId))
            prefs.edit().putString("signals_section", oldSection).putString(Signals.INTERVAL, oldInterval).commit()
        }
    }

    @Test
    fun signalsMarkAccentsItsArcsOnlyWhenTheTabIsSelected() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val ui = UiDevice.getInstance(runner)
        val host = activity.launchActivity(null)
        fun tap(id: String) = requireNotNull(ui.wait(
            Until.findObject(By.res(host.packageName, id)), 15000)).click()
        fun iconColors(item: Int): Set<Int> {
            var colors = emptySet<Int>()
            runner.runOnMainSync {
                val icon = host.findViewById<android.view.View>(item)
                    .findViewById<ImageView>(com.google.android.material.R.id.navigation_bar_item_icon_view)
                val bitmap = Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888)
                icon.draw(Canvas(bitmap))
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                colors = pixels.toSet()
                bitmap.recycle()
            }
            return colors
        }
        val accent = Utils.themeAttributeToColor(com.google.android.material.R.attr.colorSecondary, host, 0)
        val muted = Utils.themeAttributeToColor(R.attr.menuBottomTextColorDefault, host, 0)
        val active = Utils.themeAttributeToColor(R.attr.menuBottomTextColorSelected, host, 0)

        tap("nav_item_stations")
        assertTrue("The inactive Antenna mark uses the navigation ink", muted in iconColors(R.id.nav_item_podcasts))
        assertFalse("The inactive arcs use the same ink as the mark", accent in iconColors(R.id.nav_item_podcasts))
        assertTrue("The selected Stations icon uses the existing tint", active in iconColors(R.id.nav_item_stations))
        tap("nav_item_podcasts")
        val selectedColors = iconColors(R.id.nav_item_podcasts)
        assertTrue("The selected A uses the navigation ink", active in selectedColors)
        assertTrue("The selected arcs use the theme accent", accent in selectedColors)
        assertTrue("The inactive Stations icon uses the existing tint", muted in iconColors(R.id.nav_item_stations))
    }

    @Test
    fun supportsAtomArchivesJsonFeedsAndSanitizesArticleMarkup() {
        val atom = SignalFeedClient.parse(
            """<feed xmlns="http://www.w3.org/2005/Atom" xml:base="/journal/"><title>Atom journal</title>
            <link rel="next" href="/older"/><entry xml:base="issue/"><id>alpha</id><title>New story</title>
            <link href="/stories/one"/><updated>2026-12-01T11:00:00Z</updated>
            <link rel="enclosure" type="image/webp" href="cover.webp"/>
            <content type="html" xml:base="../photos/">&lt;p onclick="alert(1)"&gt;Readable text&lt;/p&gt;&lt;script&gt;alert(1)&lt;/script&gt;
            &lt;img src="https://example.org/placeholder.png" data-srcset="image.webp 480w, wide.webp 960w"&gt;</content>
            </entry></feed>""".trimIndent(), "https://example.org/atom.xml")
        assertEquals("https://example.org/older", atom?.next)
        val story = requireNotNull(atom).entries.single()
        assertEquals("https://example.org/stories/one", story.url)
        assertEquals("Readable text", story.text)
        assertEquals("https://example.org/journal/issue/cover.webp", story.image)
        assertTrue(story.html.contains("https://example.org/journal/photos/image.webp"))
        assertFalse(story.html.contains("placeholder.png"))
        assertFalse(story.html.contains("onclick"))
        assertFalse(story.html.contains("script"))
        val json = SignalFeedClient.parse(
            """{"version":"https://jsonfeed.org/version/1.1","title":"JSON notes","next_url":"/page/2",
               "items":[{"id":"1","content_text":"Plain text & links","url":"/notes/1",
                 "attachments":[{"url":"/clip.mp3","mime_type":"audio/mpeg"},
                                {"url":"/images/notes.jpg","mime_type":"image/jpeg"}]}]}""",
            "https://example.org/news.json")
        assertEquals("JSON notes", json?.source?.title)
        assertEquals("https://example.org/page/2", json?.next)
        assertEquals("Plain text & links", json?.entries?.single()?.text)
        assertEquals("https://example.org/images/notes.jpg", json?.entries?.single()?.image)

        val rss = requireNotNull(SignalFeedClient.parse(
            """<rss xmlns:m="http://search.yahoo.com/mrss/"><channel><title>Art</title>
                <item><title>Thumbnail</title><m:group>
                    <m:content url="/movie.mp4" medium="video">
                        <m:thumbnail url="/thumb.jpg"/>
                    </m:content>
                </m:group></item>
                <item><title>Media photo</title><m:content url="/photo-web" type="image/png"/></item>
                <item><title>RSS enclosure</title><enclosure url="/cover.jpeg" /></item>
                <item><title>Audio enclosure</title><enclosure url="/audio.mp3" type="audio/mpeg"/></item>
            </channel></rss>""", "https://example.org/rss.xml"))
        assertEquals(listOf("https://example.org/thumb.jpg", "https://example.org/photo-web",
            "https://example.org/cover.jpeg", ""), rss.entries.map { it.image })
    }

    @Test
    fun discoversEnglishFeedsByTopicAndByKeywordBeyondTheLocalDirectory() = runBlocking<Unit> {
        val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val model = Signals.get(app)
        val english = "a".repeat(64)
        val french = "b".repeat(64)
        val onlyOneWord = "c".repeat(64)
        val requests = AtomicInteger()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val previousSection = prefs.getString("signals_section", null)
        runner.setCustomRequestDispatcher { path ->
            requests.incrementAndGet()
            when (path) {
                "/feedrule/indexer/output/topic/retro-gaming/feeds.opml" -> MockResponse().setBody(
                    """<opml version="2.0"><body><outline text="Console Repair Journal"
                        xmlUrl="https://example.org/console.xml" htmlUrl="https://example.org/" /></body></opml>"""
                )
                "/feedrule/indexer/output/topic/book-binding/feeds.opml" -> MockResponse().setResponseCode(404)
                "/indexer/search/shards.json" -> MockResponse().setBody("""["a"]""")
                "/indexer/search/words/0.json" -> MockResponse().setBody(
                    """{"binding":[[0,1],[]],"book":[[0,1,1],[]]}"""
                )
                "/indexer/search/ids/0.json" -> MockResponse().setBody("""["$english","$french","$onlyOneWord"]""")
                "/feedrule/indexer/output/previews/aa/$english.json" -> MockResponse().setBody(
                    """{"title":"The Bookbinding Desk","url":"https://example.org/binding.xml","site":null,
                        "languages":["en"],"topics":["book-arts"]}"""
                )
                "/feedrule/indexer/output/previews/bb/$french.json" -> MockResponse().setBody(
                    """{"title":"Reliure","url":"https://example.org/reliure.xml","languages":["fr"],"topics":[]}"""
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        try {
            val byTopic = model.searchOnlineDirectory("retro gaming").single()
            assertEquals("Console Repair Journal", byTopic.title)
            assertEquals("retro gaming", byTopic.topic)
            val afterFirst = requests.get()
            assertEquals(byTopic, model.searchOnlineDirectory("Retro Gaming").single())
            assertEquals(afterFirst, requests.get())
            val byKeyword = model.searchOnlineDirectory("Book-binding").single()
            assertEquals("The Bookbinding Desk", byKeyword.title)
            assertEquals("book arts", byKeyword.topic)
            assertEquals("https://example.org/binding.xml", byKeyword.url)
            assertEquals(SignalFeedClient.directoryKey("https://example.org/feed"),
                SignalFeedClient.directoryKey("http://www.example.org/feed/"))

            prefs.edit().putString("signals_section", "feeds").commit()
            val ui = UiDevice.getInstance(runner)
            fun control(id: String) = requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, id)), 15000))
            activity.launchActivity(null)
            control("nav_item_podcasts").click()
            control("action_search").click()
            control("search_src_text").text = "retro gaming"
            val tabs = control("signalsSearchTabs")
            requireNotNull(tabs.findObject(By.desc(app.getString(R.string.signals_feeds)))).click()
            assertFalse(ui.hasObject(By.text(byTopic.title)))
            control("signalsSearchOnline").click()
            assertTrue(ui.wait(Until.hasObject(By.text(byTopic.title)), 12000))
            control("search_src_text").text = "Book-binding"
            assertTrue(ui.wait(Until.gone(By.text(byTopic.title)), 5000))
            control("signalsSearchOnline").click()
            assertTrue(ui.wait(Until.hasObject(By.text(byKeyword.title)), 12000))
        } finally {
            runner.setCustomRequestDispatcher(null)
            prefs.edit().putString("signals_section", previousSection).commit()
        }
    }

    @Test
    fun preservesParagraphsInPlainTextFeedEntries() {
        val rss = """<rss><channel><title>RSS notes</title><item><title>Entry</title>
            <description><![CDATA[First line.
            Continuation.

            Second paragraph.]]></description></item></channel></rss>""".trimIndent()
        val atom = """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atom notes</title><entry><title>Entry</title>
            <content type="text">First line.
            Continuation.

            Second paragraph.</content></entry></feed>""".trimIndent()
        val json = """{"version":"https://jsonfeed.org/version/1","items":[
            {"title":"Entry","content_text":"First line.\r\nContinuation.\r\n \r\nSecond paragraph."}]}"""
        for (feed in listOf(rss, atom, json)) {
            val article = requireNotNull(SignalFeedClient.parse(feed, "https://example.org/notes")).entries.single()
            assertEquals("First line.\nContinuation.\n\nSecond paragraph.", SignalArticleText.plain(article.html))
        }
    }

    @Test
    fun loadsPublisherArtworkAndUsesTheSavedImagesOffline() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
        val ui = UiDevice.getInstance(runner)
        val model = Signals.get(app)
        val url = "https://example.org/signal-art-fixture.xml"
        val leadUrl = "https://example.org/lead-art.png"
        val inlineUrl = "https://example.org/inline-art.png"
        val showLead = AtomicInteger(0)
        val leadColour = AtomicInteger(Color.BLUE)
        val spacedBody = "The article text.\nContinued on a new line.\n\nA second paragraph."
        fun png(color: Int) = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888).let { image ->
            image.eraseColor(color)
            ByteArrayOutputStream().use { output ->
                image.compress(Bitmap.CompressFormat.PNG, 100, output)
                image.recycle()
                MockResponse().setHeader("Content-Type", "image/png").setHeader("Cache-Control", "no-store")
                    .setBody(Buffer().write(output.toByteArray()))
            }
        }
        runner.setCustomRequestDispatcher { path ->
            when (path) {
                "/signal-art-fixture.xml" -> MockResponse().setHeader("Content-Type", "application/rss+xml")
                    .setBody("""<rss xmlns:media="http://search.yahoo.com/mrss/"><channel><title>Artwork fixture</title>
                        <item><guid>art-1</guid><title>News with artwork</title>
                        <description><![CDATA[<p>The article text.<br>Continued on a new line.</p><p>A second paragraph.</p><img data-src="$inlineUrl">]]></description>
                        ${if (showLead.get() != 0) "<media:group><media:thumbnail url='$leadUrl'/></media:group>" else ""}
                        </item></channel></rss>""".trimIndent())
                "/lead-art.png" -> png(leadColour.get())
                "/inline-art.png" -> png(Color.GREEN)
                else -> null
            }
        }
        val oldInterval = prefs.getString(Signals.INTERVAL, null)
        val oldSection = prefs.getString("signals_section", null)
        val oldImages = prefs.getBoolean(Signals.IMAGES, false)
        val oldUnmetered = prefs.getBoolean(Signals.UNMETERED, true)
        val oldFormat = prefs.getString(Signals.FORMAT, null)
        val emulator = ui.executeShellCommand("getprop ro.kernel.qemu").trim() == "1"
        val airplaneMode = emulator && ui.executeShellCommand("settings get global airplane_mode_on").trim() == "1"
        val wifiEnabled = emulator && ui.executeShellCommand("settings get global wifi_on").trim() != "0"
        var offline = false
        prefs.edit().putString(Signals.INTERVAL, "0").putString("signals_section", "feeds")
            .putBoolean(Signals.IMAGES, true).putBoolean(Signals.UNMETERED, false)
            .putString(Signals.FORMAT, "text").commit()
        var offlineId: String? = null
        fun control(id: String) = requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, id)), 12000))
        fun assertDisplayed(id: Int, expected: Int, gallery: Boolean = false) {
            var actual: Int? = null
            val deadline = SystemClock.elapsedRealtime() + 12000
            do {
                runner.runOnMainSync {
                    val node = activity.activity.findViewById<android.view.View>(id)
                    val image = (if (gallery) (node as? ViewGroup)?.getChildAt(0) else node) as? ImageView
                    val bitmap = (image?.drawable as? BitmapDrawable)?.bitmap
                    actual = bitmap?.getPixel(bitmap.width / 2, bitmap.height / 2)
                }
                if (actual != expected) SystemClock.sleep(80)
            } while (actual != expected && SystemClock.elapsedRealtime() < deadline)
            assertEquals(expected, actual)
        }
        fun assertArticleBody() {
            runner.runOnMainSync {
                val body = activity.activity.findViewById<TextView>(R.id.signalArticleBody)
                assertEquals(spacedBody, body.text.toString().trim())
            }
        }
        try {
            assertTrue(model.subscribe(model.discover(url).single()))
            assertEquals(inlineUrl, model.store.articles(url, false, "").single().image)
            showLead.set(1)
            SubscriptionNotifications.get(app).checkSignals(only = url)
            val article = model.store.articles(url, false, "").single()
            assertEquals(leadUrl, article.image)
            activity.launchActivity(null)
            control("nav_item_podcasts").click()
            assertDisplayed(R.id.signalRowArtwork, Color.BLUE)
            requireNotNull(ui.wait(Until.findObject(By.text(article.title)), 12000)).click()
            assertDisplayed(R.id.signalArticleLead, Color.BLUE)
            assertDisplayed(R.id.signalArticleImages, Color.GREEN, gallery = true)
            assertArticleBody()

            leadColour.set(Color.RED)
            assertTrue(model.save(article.id, true))
            offlineId = article.id
            val archived = requireNotNull(model.saved(article.id))
            assertEquals(setOf(leadUrl, inlineUrl), archived.images.keys)
            assertEquals(spacedBody, archived.text)
            if (emulator) {
                offline = true
                ui.executeShellCommand("cmd connectivity airplane-mode enable")
                ui.executeShellCommand("svc wifi disable")
            }
            ui.pressBack()
            control("signalsUnread").click()
            assertDisplayed(R.id.signalRowArtwork, Color.RED)
            requireNotNull(ui.wait(Until.findObject(By.text(article.title)), 12000)).click()
            assertDisplayed(R.id.signalArticleLead, Color.RED)
            assertDisplayed(R.id.signalArticleImages, Color.GREEN, gallery = true)
            assertArticleBody()
        } finally {
            if (offline) {
                if (!airplaneMode) ui.executeShellCommand("cmd connectivity airplane-mode disable")
                if (wifiEnabled) ui.executeShellCommand("svc wifi enable")
            }
            offlineId?.let { model.removeOffline(it) }
            model.unsubscribe(url)
            runner.setCustomRequestDispatcher(null)
            prefs.edit().putString(Signals.INTERVAL, oldInterval).putString("signals_section", oldSection)
                .putBoolean(Signals.IMAGES, oldImages).putBoolean(Signals.UNMETERED, oldUnmetered)
                .putString(Signals.FORMAT, oldFormat).commit()
        }
    }

    @Test
    fun expiresSubscriptionsWithChecksOffAndKeepsOfflineArticles() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val previous = prefs.getString(Signals.INTERVAL, null)
        val model = Signals.get(app)
        val url = "https://example.org/expiry.xml"
        try {
            prefs.edit().putString(Signals.INTERVAL, "0").commit()
            val preview = requireNotNull(SignalFeedClient.parse(
                """<rss version="2.0"><channel><title>Expiry journal</title>
                <item><guid>saved</guid><title>Saved report</title><description>Use offline.</description></item>
                <item><guid>unsaved</guid><title>Unsaved report</title></item></channel></rss>""", url))
            assertTrue(model.subscribe(preview))
            val saved = model.store.articles(url, false, "").first { it.title == "Saved report" }
            assertTrue(model.save(saved.id, true))
            model.store.configure(url, preview.source.title, -1, "immediate", "", System.currentTimeMillis() - 1)
            val result = SubscriptionNotifications.get(app).checkSignals(automatic = true)
            assertTrue(result.expiredFeeds)
            assertNull(model.store.subscription(url))
            assertEquals(listOf(saved.id), model.store.articles(url, true, "").map { it.id })
            assertEquals("Use offline.", model.saved(saved.id)?.text)
            assertTrue(model.store.articles(url, false, "").isEmpty())
            assertTrue(model.subscribe(preview))
            assertEquals(0L, model.store.subscription(url)?.expiresAt)
            model.removeOffline(saved.id)
        } finally {
            prefs.edit().putString(Signals.INTERVAL, previous).commit()
            model.unsubscribe(url)
        }
    }

    @Test
    fun discoversReadsNotifiesAndSavesWithoutAnAccount() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
        val model = Signals.get(app)
        val notifications = SubscriptionNotifications.get(app)
        val manager = app.getSystemService(NotificationManager::class.java)
        val ui = UiDevice.getInstance(runner)
        val feedPath = "/signals-fixture-${UUID.randomUUID()}.xml"
        val feed = "https://example.org$feedPath"
        val podcasts = PodcastLibrary(app)
        val show = PodcastShow("Followed podcast", "https://example.org/signals-test-podcast.xml")
        val previousTheme = prefs.getString("theme_name", null)
        val published = AtomicInteger(0)
        val emulator = ui.executeShellCommand("getprop ro.kernel.qemu").trim() == "1"
        val wasAirplaneMode = emulator && ui.executeShellCommand("settings get global airplane_mode_on").trim() == "1"
        val hadWifi = emulator && ui.executeShellCommand("settings get global wifi_on").trim() != "0"
        var offline = false
        var savedId: String? = null
        fun item(id: String, title: String, content: String) =
            "<item><guid>$id</guid><title>$title</title><link>https://example.org/signals/$id</link>" +
                "<description><![CDATA[$content]]></description></item>"
        runner.setCustomRequestDispatcher { path ->
            when (path) {
                "/signals-fixture-site" -> MockResponse().setHeader("Content-Type", "text/html")
                    .setBody("""<html><head><link rel="alternate" type="application/rss+xml" href="$feedPath"></head></html>""")
                feedPath -> MockResponse().setHeader("Content-Type", "application/rss+xml")
                    .setBody("<rss version='2.0'><channel><title>Signals test journal</title>" +
                        (if (published.get() > 0) item("new", "A new report",
                            "<p>Antenna Linux bluetooth listening test.</p><img src='https://example.org/signals-fixture.png'>") else "") +
                        item("old", if (published.get() > 2) "Updated during refresh" else "A previous report",
                            if (published.get() > 1) "<p>Updated original article.</p>" else "<p>Original article.</p>") +
                        "</channel></rss>")
                "/signals-fixture.png" -> MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(
                    android.util.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aSFcAAAAASUVORK5CYII=", 0)))
                else -> null
            }
        }
        if (Build.VERSION.SDK_INT >= 33) runner.uiAutomation.grantRuntimePermission(
            app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        runner.runOnMainSync {
            prefs.edit().putString(Signals.INTERVAL, "0").putBoolean("notify_subscriptions", true)
                .putBoolean("notify_signals", true).putBoolean("notify_podcasts", false)
                .putBoolean("notify_youtube", false).putBoolean("notify_youtube_music", false)
                .putString(Signals.FORMAT, "html").putBoolean(Signals.IMAGES, true)
                .putBoolean(Signals.UNMETERED, false).putString("signals_section", "podcasts")
                .putString("theme_name", "dark_red").commit()
            podcasts.subscribe(show)
        }
        try {
            assertTrue(model.searchDirectory("linux").isNotEmpty())
            val preview = model.discover("https://example.org/signals-fixture-site").single()
            assertEquals(feed, preview.source.url)
            assertTrue(model.subscribe(preview))
            assertEquals(0, notifications.unreadCount)

            published.set(1)
            val first = notifications.checkSignals(only = feed)
            assertTrue(first.notified)
            assertEquals(1, notifications.unreadCount)
            val article = model.store.articles(feed, false, "bluetooth").single()
            assertEquals("A new report", article.title)
            repeat(30) {
                if (manager.activeNotifications.none { it.notification.number == 1 }) Thread.sleep(100)
            }
            val alert = manager.activeNotifications.firstOrNull { it.notification.number == 1 }
            assertNotNull(alert)
            assertTrue(model.save(article.id, true))
            savedId = article.id
            val saved = requireNotNull(model.saved(article.id))
            assertTrue(saved.html.contains("bluetooth listening"))
            assertTrue(saved.images.containsKey("https://example.org/signals-fixture.png"))

            published.set(2)
            assertFalse(notifications.checkSignals(only = feed).notified)
            val edited = model.store.articles(feed, false, "previous").single()
            assertEquals("Original article.", model.store.article(edited.id)?.previous)
            assertEquals(1, notifications.unreadCount)

            activity.launchActivity(null)
            fun control(name: String) = requireNotNull(ui.wait(
                Until.findObject(By.res(app.packageName, name)), 15000))
            control("nav_item_podcasts").click()
            control("media_navigation").click()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.signals_all))), 10000)).click()
            assertTrue(ui.wait(Until.hasObject(By.text("A new report")), 12000))
            assertTrue(ui.hasObject(By.res(app.packageName, "signalRowTitle").text(app.getString(R.string.podcasts))))
            assertFalse(ui.hasObject(By.text("Followed podcast")))
            published.set(3)
            val timeline = control("swiperefresh").visibleBounds
            assertTrue(ui.swipe(timeline.centerX(), timeline.top + timeline.height() / 6,
                timeline.centerX(), timeline.bottom - timeline.height() / 6, 35))
            assertTrue(ui.wait(Until.hasObject(By.text("Updated during refresh")), 15000))
            control("signalsManageFeeds").click()
            assertTrue(ui.wait(Until.hasObject(By.text("Signals test journal")), 10000))
            val remove = By.desc(app.getString(R.string.signals_remove_feed_action, "Signals test journal"))
            requireNotNull(ui.wait(Until.findObject(remove), 8000)).click()
            ThemeAppearanceTest.assertRenderedContrast(ui, By.res("android", "button1"))
            ThemeAppearanceTest.assertRenderedContrast(ui, By.res("android", "button2"))
            ThemeAppearanceTest.assertRenderedContrast(ui, By.text(
                app.getString(R.string.signals_remove_feed, "Signals test journal")))
            ui.pressBack()
            control("signalsManageRemove").click()
            assertTrue(ui.wait(Until.hasObject(By.res("android", "button1")), 8000))
            ui.pressBack()
            ui.pressBack()
            control("action_search").click()
            control("search_src_text").text = "Linux"
            val tabs = control("signalsSearchTabs")
            assertTrue(ui.wait(Until.hasObject(By.text("A new report")), 10000))
            assertFalse(ui.hasObject(By.text("Linux kernel releases")))
            requireNotNull(tabs.findObject(By.desc(app.getString(R.string.signals_feeds)))).click()
            control("search_src_text").text = "Linux kernel releases"
            assertTrue(ui.wait(Until.hasObject(By.text("Linux kernel releases")), 10000))
            assertFalse(ui.hasObject(By.text("A new report")))
            if (emulator) {
                offline = true
                ui.executeShellCommand("cmd connectivity airplane-mode enable")
                ui.executeShellCommand("svc wifi disable")
            }
            requireNotNull(alert).notification.contentIntent.send()
            assertTrue(ui.wait(Until.hasObject(By.text("A new report")), 12000))
            assertTrue(ui.wait(Until.hasObject(By.res(app.packageName, "signalArticleBody")), 12000))
            assertTrue(ui.hasObject(By.desc(app.getString(R.string.signals_open_browser))))
            assertTrue(ui.hasObject(By.desc(app.getString(R.string.playback_share))))
            assertEquals(0, notifications.unreadCount)
        } finally {
            if (offline) {
                if (!wasAirplaneMode) ui.executeShellCommand("cmd connectivity airplane-mode disable")
                if (hadWifi) ui.executeShellCommand("svc wifi enable")
            }
            runner.setCustomRequestDispatcher(null)
            runner.runOnMainSync {
                podcasts.unsubscribe(show)
                prefs.edit().remove("signals_section").putString("theme_name", previousTheme).apply()
            }
            savedId?.let { model.removeOffline(it) }
            model.unsubscribe(feed)
        }
    }
}
