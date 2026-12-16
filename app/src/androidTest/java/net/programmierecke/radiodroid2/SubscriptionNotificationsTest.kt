package net.programmierecke.radiodroid2

import android.Manifest
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager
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
import net.programmierecke.radiodroid2.service.PlayerServiceUtil
import net.programmierecke.radiodroid2.signals.SignalFeed
import net.programmierecke.radiodroid2.signals.SignalSource
import net.programmierecke.radiodroid2.signals.Signals
import net.programmierecke.radiodroid2.tests.CustomTestRunner
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SubscriptionNotificationsTest {
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java, false, false)

    @Test
    fun backgroundChecksFeedSignalsAndOpeningAnEpisodeOnlyMarksItSeen() {
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
        val ui = UiDevice.getInstance(runner)
        val settings = PreferenceManager.getDefaultSharedPreferences(app)
        val notifications = SubscriptionNotifications.get(app)
        val library = PodcastLibrary(app)
        val scheduler = app.getSystemService(JobScheduler::class.java)
        val path = "/background-podcast-" + UUID.randomUUID()
        val show = PodcastShow("Background podcast", "https://example.org$path")
        val source = SignalSource(show.feedUrl + "-articles", "Background articles")
        val newEpisode = AtomicBoolean(false)
        val episodeTitle = "Episode checked in background"
        val articleTitle = "Article in the combined timeline"
        runner.setCustomRequestDispatcher { request ->
            if (request == "$path-articles") {
                MockResponse().setHeader("Content-Type", "application/rss+xml").setBody(
                    """<rss version="2.0"><channel><title>${source.title}</title><item><guid>background-article</guid>
                        <title>$articleTitle</title><link>${source.url}/article</link>
                        <description>Article text</description></item></channel></rss>""")
            } else if (request == path) {
                val fresh = if (newEpisode.get()) """<item><guid>new</guid><title>$episodeTitle</title>
                    <enclosure url="https://example.org/new.mp3" type="audio/mpeg"/></item>""" else ""
                MockResponse().setBody("""<rss version="2.0"><channel><title>${show.title}</title>$fresh
                    <item><guid>old</guid><title>Earlier episode</title>
                    <enclosure url="https://example.org/old.mp3" type="audio/mpeg"/></item></channel></rss>""")
            } else null
        }
        runner.runOnMainSync {
            PlayerServiceUtil.stop()
            library.subscribe(show)
            settings.edit().putBoolean("notify_subscriptions", false).putBoolean("notify_podcasts", false)
                .putBoolean("notify_youtube", false).putBoolean("notify_youtube_music", false).putBoolean("notify_signals", true)
                .putString(SubscriptionNotifications.INTERVAL, "60").putString(Signals.INTERVAL, "60")
                .putString("signals_section", "all").commit()
        }
        try {
            runBlocking { notifications.refreshPodcasts() }
            val store = Signals.get(app).store
            store.subscribe(SignalFeed(source, emptyList()))
            store.writableDatabase.execSQL("UPDATE feeds SET lastSuccess=? WHERE url=?",
                arrayOf<Any>(System.currentTimeMillis() - 2 * 60 * 60_000L, source.url))
            val host = activity.launchActivity(null)
            val signalsNav = By.res(app.packageName, "nav_item_podcasts")
            assertTrue(ui.wait(Until.hasObject(signalsNav), 8000))
            ui.pressHome()
            fun stopped(): Boolean {
                var stopped = false
                runner.runOnMainSync { stopped = !host.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
                return stopped
            }
            await(::stopped)

            newEpisode.set(true)
            runner.runOnMainSync { settings.edit().putBoolean("notify_subscriptions", true).commit() }
            await { scheduler.getPendingJob(SubscriptionUpdateJob.JOB_ID) != null }
            val job = requireNotNull(scheduler.getPendingJob(SubscriptionUpdateJob.JOB_ID))
            assertTrue(job.isPersisted)
            if (Build.VERSION.SDK_INT >= 26) assertTrue(job.isRequireBatteryNotLow)
            ui.executeShellCommand("cmd jobscheduler run -f ${app.packageName} ${SubscriptionUpdateJob.JOB_ID}")
            await { notifications.inbox.podcastEpisodes().any { it.url == show.feedUrl && it.title == episodeTitle } }
            await { notifications.inbox.current().any { it.kind == UpdateKind.ARTICLE && it.url == source.url + "/article" } }
            assertTrue(stopped())
            assertTrue(notifications.inbox.current().none { it.url == show.feedUrl })
            await { (scheduler.getPendingJob(SubscriptionUpdateJob.JOB_ID)?.minLatencyMillis ?: 0) > 0 }

            ui.executeShellCommand("am start -W -n ${app.packageName}/.ActivityMain")
            requireNotNull(ui.wait(Until.findObject(signalsNav), 8000)).click()
            val articles = By.res(app.packageName, "signalRowTitle").text(app.getString(R.string.signals_articles))
            val podcasts = By.res(app.packageName, "signalRowTitle").text(app.getString(R.string.podcasts))
            val episode = By.res(app.packageName, "signalRowTitle").text(episodeTitle)
            val article = By.res(app.packageName, "signalRowTitle").text(articleTitle)
            assertTrue(ui.wait(Until.hasObject(article), 8000))
            requireNotNull(ui.findObject(articles)).click()
            assertTrue(ui.wait(Until.gone(article), 8000))
            val heading = requireNotNull(ui.wait(Until.findObject(podcasts), 8000))
            assertTrue(requireNotNull(ui.findObject(articles)).visibleBounds.top < heading.visibleBounds.top)
            assertTrue(ui.wait(Until.hasObject(episode), 8000))
            heading.click()
            assertTrue(ui.wait(Until.gone(episode), 8000))
            requireNotNull(ui.findObject(podcasts)).click()
            requireNotNull(ui.wait(Until.findObject(episode), 8000)).click()
            assertTrue(ui.wait(Until.hasObject(By.res(app.packageName, "podcastFeedTitle").text(show.title)), 8000))
            runner.runOnMainSync { assertTrue(!PlayerServiceUtil.isPlaying()) }
            assertTrue(notifications.inbox.podcastEpisodes().single { it.url == show.feedUrl }.read)
            ui.pressBack()
            assertTrue(ui.wait(Until.gone(episode), 8000))
            requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, "signalsUnread")), 8000)).click()
            assertTrue(ui.wait(Until.hasObject(episode), 8000))
        } finally {
            runner.runOnMainSync {
                settings.edit().putBoolean("notify_subscriptions", false).putBoolean("notify_podcasts", true).commit()
                library.unsubscribe(show)
            }
            runBlocking { Signals.get(app).unsubscribe(source.url) }
            notifications.inbox.remove(notifications.inbox.podcastEpisodes().filter { it.url == show.feedUrl }.map { it.id }.toSet())
            runner.setCustomRequestDispatcher(null)
        }
    }

    @Test
    fun newEpisodeNotifiesOnceAndCanBeReadFromSettings() {
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
        val ui = UiDevice.getInstance(runner)
        val settings = PreferenceManager.getDefaultSharedPreferences(app)
        val path = "/notify-feed-" + UUID.randomUUID()
        val feed = PodcastShow("Test subscription", "https://example.org$path")
        val newEpisode = AtomicBoolean(false)
        val manager = app.getSystemService(NotificationManager::class.java)
        val notifications = SubscriptionNotifications.get(app)
        val library = PodcastLibrary(app)
        val responseEpisode = { id: String, title: String ->
            "<item><guid>$id</guid><title>$title</title>" +
                "<enclosure url='https://example.org/$id.mp3' type='audio/mpeg'/></item>"
        }
        runner.setCustomRequestDispatcher { request ->
            if (request != path) null
            else MockResponse().setHeader("Content-Type", "application/rss+xml").setBody(
                "<rss version='2.0'><channel><title>Test subscription</title>" +
                    (if (newEpisode.get()) responseEpisode("new", "A new episode") else "") +
                    responseEpisode("old", "An earlier episode") + "</channel></rss>")
        }
        if (Build.VERSION.SDK_INT >= 33) runner.uiAutomation.grantRuntimePermission(
            app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        runner.runOnMainSync {
            library.subscribe(feed)
            settings.edit().putBoolean("notify_subscriptions", false).putBoolean("notify_youtube", false)
                .putBoolean("notify_youtube_music", false).remove("notify_subscription_last_check").commit()
        }
        try {
            activity.launchActivity(null)
            requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, "nav_item_settings")), 8000)).click()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.settings_notifications))), 8000)).click()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.notify_interval))), 8000))
            fun toggle() = requireNotNull(ui.wait(
                Until.findObject(By.text(app.getString(R.string.notify_check_enabled))), 8000)).click()
            toggle()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.notify_interval))), 8000)).click()
            val shortestInterval = app.resources.getStringArray(R.array.notify_interval_labels).first()
            val dialogChoice = By.res("android", "text1").text(shortestInterval)
            requireNotNull(ui.wait(Until.findObject(dialogChoice), 8000)).click()
            assertTrue(ui.wait(Until.gone(dialogChoice), 8000))
            runner.waitForIdleSync()
            assertEquals("15", settings.getString(SubscriptionNotifications.INTERVAL, "60"))
            var attempts = 0
            while (!settings.contains("notify_subscription_last_check") && attempts++ < 80) Thread.sleep(100)
            assertTrue(settings.contains("notify_subscription_last_check"))
            assertEquals(0, notifications.unreadCount)
            assertTrue(manager.activeNotifications.none { it.id == 4720 })

            toggle()
            newEpisode.set(true)
            toggle()
            val label = app.getString(R.string.notify_bell_label,
                app.resources.getQuantityString(R.plurals.notification_unread, 1, 1))
            val bell = By.desc(label)
            assertTrue(ui.wait(Until.hasObject(bell), 10000))
            assertEquals(1, notifications.unreadCount)
            var posted = manager.activeNotifications.firstOrNull { it.id == 4720 }
            repeat(20) {
                if (posted == null) {
                    Thread.sleep(100)
                    posted = manager.activeNotifications.firstOrNull { it.id == 4720 }
                }
            }
            assertEquals(1, requireNotNull(posted).notification.number)
            requireNotNull(ui.findObject(bell)).click()
            assertTrue(ui.wait(Until.hasObject(By.text("A new episode")), 8000))
            assertEquals(listOf("A new episode"), notifications.inbox.current().filter { it.url == feed.feedUrl }.map { it.title })
            requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, "subscriptionMarkAllRead")), 8000)).click()
            assertTrue(ui.wait(Until.gone(By.res(app.packageName, "subscriptionMarkAllRead")), 8000))
            assertEquals(0, notifications.unreadCount)
            assertTrue(manager.activeNotifications.none { it.id == 4720 })
            ui.pressBack()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.notify_android_settings))), 8000)).click()
            assertTrue(ui.wait(Until.hasObject(By.pkg("com.android.settings")), 8000))
            ui.pressBack()
        } finally {
            runner.setCustomRequestDispatcher(null)
            runner.runOnMainSync {
                library.unsubscribe(feed)
                settings.edit().putBoolean("notify_subscriptions", false).commit()
            }
            notifications.inbox.remove(notifications.inbox.podcastEpisodes().filter { it.url == feed.feedUrl }.map { it.id }.toSet())
        }
    }

    private fun await(condition: () -> Boolean) {
        repeat(120) {
            if (condition()) return
            Thread.sleep(100)
        }
        assertTrue(condition())
    }
}
