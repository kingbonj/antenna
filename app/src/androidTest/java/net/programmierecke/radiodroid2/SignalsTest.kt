package net.programmierecke.radiodroid2

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import net.programmierecke.radiodroid2.signals.SignalFeedClient
import net.programmierecke.radiodroid2.signals.Signals
import net.programmierecke.radiodroid2.tests.CustomTestRunner
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SignalsTest {
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java, false, false)

    @Test
    fun supportsAtomArchivesJsonFeedsAndSanitizesArticleMarkup() {
        val atom = SignalFeedClient.parse(
            """<feed xmlns="http://www.w3.org/2005/Atom"><title>Atom journal</title>
            <link rel="next" href="/older"/><entry><id>alpha</id><title>New story</title>
            <link href="/stories/one"/><updated>2026-12-01T11:00:00Z</updated>
            <content type="html">&lt;p onclick="alert(1)"&gt;Readable text&lt;/p&gt;&lt;script&gt;alert(1)&lt;/script&gt;</content>
            </entry></feed>""".trimIndent(), "https://example.org/atom.xml")
        assertEquals("https://example.org/older", atom?.next)
        val story = requireNotNull(atom).entries.single()
        assertEquals("https://example.org/stories/one", story.url)
        assertEquals("Readable text", story.text)
        assertFalse(story.html.contains("onclick"))
        assertFalse(story.html.contains("script"))
        val json = SignalFeedClient.parse(
            """{"version":"https://jsonfeed.org/version/1.1","title":"JSON notes","next_url":"/page/2",
               "items":[{"id":"1","content_text":"Plain text & links","url":"/notes/1"}]}""",
            "https://example.org/news.json")
        assertEquals("JSON notes", json?.source?.title)
        assertEquals("https://example.org/page/2", json?.next)
        assertEquals("Plain text & links", json?.entries?.single()?.text)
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
        val feed = "https://example.org/signals-fixture.xml"
        val published = AtomicInteger(0)
        val emulator = ui.executeShellCommand("getprop ro.kernel.qemu").trim() == "1"
        val wasAirplaneMode = emulator && ui.executeShellCommand("settings get global airplane_mode_on").trim() == "1"
        val hadWifi = emulator && ui.executeShellCommand("settings get global wifi_on").trim() != "0"
        var offline = false
        fun item(id: String, title: String, content: String) =
            "<item><guid>$id</guid><title>$title</title><link>https://example.org/signals/$id</link>" +
                "<description><![CDATA[$content]]></description></item>"
        runner.setCustomRequestDispatcher { path ->
            when (path) {
                "/signals-fixture-site" -> MockResponse().setHeader("Content-Type", "text/html")
                    .setBody("""<html><head><link rel="alternate" type="application/rss+xml" href="/signals-fixture.xml"></head></html>""")
                "/signals-fixture.xml" -> MockResponse().setHeader("Content-Type", "application/rss+xml")
                    .setBody("<rss version='2.0'><channel><title>Signals test journal</title>" +
                        (if (published.get() > 0) item("new", "A new report",
                            "<p>Antenna bluetooth listening test.</p><img src='https://example.org/signals-fixture.png'>") else "") +
                        item("old", "A previous report",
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
                .putBoolean(Signals.UNMETERED, false).commit()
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
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.signals_feeds))), 10000)).click()
            assertTrue(ui.wait(Until.hasObject(By.text("A new report")), 12000))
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
            model.unsubscribe(feed)
        }
    }
}
