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
import net.programmierecke.radiodroid2.podcast.PodcastLibrary
import net.programmierecke.radiodroid2.podcast.PodcastShow
import net.programmierecke.radiodroid2.tests.CustomTestRunner
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(AndroidJUnit4::class)
class SubscriptionNotificationsTest {
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java, false, false)

    @Test
    fun newEpisodeNotifiesOnceAndCanBeReadFromSettings() {
        val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
        val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
        val ui = UiDevice.getInstance(runner)
        val settings = PreferenceManager.getDefaultSharedPreferences(app)
        val feed = PodcastShow("Test subscription", "https://example.org/notify-feed")
        val newEpisode = AtomicBoolean(false)
        val manager = app.getSystemService(NotificationManager::class.java)
        val notifications = SubscriptionNotifications.get(app)
        val library = PodcastLibrary(app)
        val responseEpisode = { id: String, title: String ->
            "<item><guid>$id</guid><title>$title</title>" +
                "<enclosure url='https://example.org/$id.mp3' type='audio/mpeg'/></item>"
        }
        runner.setCustomRequestDispatcher { path ->
            if (path != "/notify-feed") null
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
            assertEquals(listOf("A new episode"), notifications.inbox.current().map { it.title })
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
        }
    }
}
