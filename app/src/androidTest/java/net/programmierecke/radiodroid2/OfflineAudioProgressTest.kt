package net.programmierecke.radiodroid2

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.RandomAccessFile

@RunWith(AndroidJUnit4::class)
class OfflineAudioProgressTest {
    @get:Rule val host = ActivityTestRule(ActivityMain::class.java, false, false)

    @Test
    fun showsChangingByteProgressAndCancelsFromTheDownloadsPage() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val scheduler = app.getSystemService(JobScheduler::class.java)
        val job = 973824
        val id = "youtube:aaaaaaaaaaa"
        val prefs = app.getSharedPreferences("offline_youtube", Context.MODE_PRIVATE)
        val formats = app.getSharedPreferences("youtube_formats", Context.MODE_PRIVATE)
        val store = OfflineYouTube(app)
        val partial = store.partial(job)
        val ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        fun statusLabel(text: String) = By.res(app.packageName, "offlineAudioStatus").text(text)
        fun percentage(percent: Int) = statusLabel(app.getString(R.string.offline_audio_percent, percent))
        fun tap(name: String) = requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, name)), 8000)).click()
        try {
            assertEquals(JobScheduler.RESULT_SUCCESS, scheduler.schedule(JobInfo.Builder(job,
                ComponentName(app, YouTubeDownloadService::class.java))
                .setMinimumLatency(600000).build()))
            assertTrue(prefs.edit().putString(id, JSONObject().put("id", job).put("job", job)
                .put("title", "Progress example").put("url", "https://www.youtube.com/watch?v=aaaaaaaaaaa")
                .toString()).commit())
            host.launchActivity(null)
            tap("nav_item_youtube")
            tap("media_navigation")
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.offline_audio_title))), 8000)).click()
            assertTrue(ui.wait(Until.hasObject(statusLabel(app.getString(R.string.offline_audio_waiting))), 8000))

            partial.parentFile!!.mkdirs()
            RandomAccessFile(partial, "rw").use { it.setLength(256) }
            assertTrue(formats.edit().putString(job.toString(), "140/example/1024").commit())
            assertTrue(ui.wait(Until.hasObject(percentage(25)), 8000))
            RandomAccessFile(partial, "rw").use { it.setLength(768) }
            assertTrue(ui.wait(Until.hasObject(percentage(75)), 8000))

            tap("offlineAudioOptions")
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.offline_audio_cancel))), 8000)).click()
            assertTrue(ui.wait(Until.hasObject(By.res(app.packageName, "offlineAudioEmpty")), 8000))
            assertFalse(partial.exists())
            assertFalse(prefs.contains(id))
            assertEquals(null, scheduler.getPendingJob(job))
        } finally {
            scheduler.cancel(job)
            prefs.edit().remove(id).commit()
            formats.edit().remove(job.toString()).commit()
            partial.delete()
        }
    }
}
