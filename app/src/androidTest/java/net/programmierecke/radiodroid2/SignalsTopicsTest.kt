package net.programmierecke.radiodroid2

import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import net.programmierecke.radiodroid2.signals.PageWatch
import net.programmierecke.radiodroid2.signals.Signals
import net.programmierecke.radiodroid2.tests.CustomTestRunner
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class SignalsTopicsTest {
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java, false, false)
    private val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)
    private val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
    private val ui = UiDevice.getInstance(runner)
    private val model = Signals.get(app)

    @Test
    fun savesSearchFiltersAndSummarizesMatchingArticles() = runBlocking<Unit> {
        val path = "/antenna-topic-test.xml"
        val url = "https://example.org$path"
        val published = AtomicInteger(0)
        val rules = SubscriptionNotifications.get(app)
        runner.setCustomRequestDispatcher { request ->
            if (request != path) null else MockResponse().setHeader("Content-Type", "application/rss+xml")
                .setBody("<rss><channel><title>Signals topic fixture</title>" +
                    article("old", "Linux mixing guide", "Linux audio has a new mixing tool for musicians.") +
                    (if (published.get() > 0) article("new", "Linux recording tools",
                        "Linux audio recording now supports extra inputs.") +
                        article("excluded", "Linux audio game", "This Linux game has an audio update.") else "") +
                    "</channel></rss>")
        }
        prepareSignals()
        try {
            assertTrue(model.subscribe(model.discover(url).single()))
            model.store.configure(url, "Signals topic fixture", -1, "silent", "")
            startSignals()
            control("action_search").click()
            control("search_src_text").text = "Linux audio"
            control("signalsSaveTopic").click()
            control("signalsTopicExclude").text = "game"
            find(By.text(app.getString(R.string.signals_topic_offline))).click()
            find(By.text(app.getString(R.string.signals_topic_alert))).click()
            find(By.res("android", "button1")).click()
            find(By.text("Linux mixing guide"))

            val topic = model.store.topics().single()
            assertEquals("Linux audio", topic.query)
            assertEquals("game", topic.exclude)
            assertTrue(topic.autoSave)
            assertTrue(topic.alerts)
            published.set(1)
            pull()
            find(By.text("Linux recording tools"))
            assertFalse(ui.hasObject(By.text("Linux audio game")))
            val matching = model.store.articles(null, false, "", topic = topic)
            val recent = matching.first { it.title == "Linux recording tools" }
            assertNotNull(model.saved(recent.id))
            assertTrue(rules.inbox.current().any { it.id == recent.id })
            assertFalse(rules.inbox.current().any { it.title == "Linux audio game" })
            find(By.text(recent.title)).click()
            control("signalSummarize").click()
            find(By.text(app.getString(R.string.signals_summary_excerpts)))
            assertTrue(find(By.res("android", "message")).text.contains("extra inputs"))
        } finally {
            model.store.topics().filter { it.query == "Linux audio" }.forEach { model.store.deleteTopic(it.id) }
            model.unsubscribe(url)
            runner.setCustomRequestDispatcher(null)
        }
    }

    @Test
    fun watchesSelectedSectionAndShowsExactChangesWithoutModel() = runBlocking {
        val path = "/antenna-watch-test"
        val version = AtomicInteger(1)
        val outside = AtomicInteger(1)
        runner.setCustomRequestDispatcher { request ->
            if (request != path) null else MockResponse().setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<html><head><title>Widget releases</title></head><body><nav>Menu ${outside.get()}</nav>" +
                    "<main id='releases'><h1>Release notes</h1><div>Version ${version.get()} arrives today.</div></main>" +
                    "<section id='events'><p>Unrelated event ${outside.get()}</p></section></body></html>")
        }
        prepareSignals()
        var source: String? = null
        try {
            startSignals()
            find(By.desc(app.getString(androidx.appcompat.R.string.abc_action_menu_overflow_description))).click()
            find(By.text(app.getString(R.string.signals_watch_page))).click()
            find(By.clazz("android.widget.EditText")).text = "https://example.org$path"
            find(By.res("android", "button1")).click()
            find(By.textContains("Version 1 arrives today")).click()
            find(By.res("android", "button1")).click()
            find(By.res(app.packageName, "signalsChooseFeed")
                .text(Pattern.compile("Widget releases", Pattern.CASE_INSENSITIVE)))
            source = model.store.subscriptions().single { it.source.url.startsWith(PageWatch.PREFIX) }.source.url
            outside.set(2)
            SubscriptionNotifications.get(app).checkSignals(only = source)
            assertTrue(model.store.articles(source, false, "").isEmpty())
            version.set(2)
            pull()
            find(By.text("Widget releases updated")).click()
            control("signalSummarize").click()
            val diff = find(By.res("android", "message")).text
            assertTrue(diff.contains("Version 2 arrives today"))
            assertTrue(diff.contains("Version 1 arrives today"))
            assertFalse(diff.contains("Unrelated event"))
            assertEquals(1, model.store.articles(source, false, "").size)
        } finally {
            val fixtureUrl = "https://example.org$path"
            val watch = source ?: model.store.subscriptions().firstOrNull {
                model.store.pageWatch(it.source.url)?.url == fixtureUrl
            }?.source?.url
            watch?.let { model.unsubscribe(it) }
            runner.setCustomRequestDispatcher(null)
        }
    }

    private fun prepareSignals() {
        prefs.edit().putString("signals_section", "feeds")
            .putString(Signals.INTERVAL, "0").putBoolean(Signals.UNMETERED, false)
            .putBoolean("notify_subscriptions", true).putBoolean("notify_signals", true)
            .putBoolean("signals_local_summary", false).commit()
    }

    private fun startSignals() {
        activity.launchActivity(null)
        control("nav_item_podcasts").click()
        control("signalsList")
    }

    private fun article(id: String, title: String, text: String) =
        "<item><guid>$id</guid><title>$title</title><link>https://example.org/topic-$id</link><description>$text</description></item>"

    private fun control(id: String) = find(By.res(app.packageName, id))
    private fun find(selector: BySelector) = requireNotNull(ui.wait(Until.findObject(selector), 15000)) {
        "Missing control $selector"
    }

    private fun pull() {
        val bounds = control("swiperefresh").visibleBounds
        assertTrue(ui.swipe(bounds.centerX(), bounds.top + bounds.height() / 6,
            bounds.centerX(), bounds.bottom - bounds.height() / 6, 35))
    }
}
