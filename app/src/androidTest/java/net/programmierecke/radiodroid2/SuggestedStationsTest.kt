package net.programmierecke.radiodroid2

import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import net.programmierecke.radiodroid2.service.PlayerServiceUtil
import net.programmierecke.radiodroid2.station.StationArtwork
import net.programmierecke.radiodroid2.station.SuggestedStations
import net.programmierecke.radiodroid2.tests.CustomTestRunner
import net.programmierecke.radiodroid2.tests.utils.http.IcyStreamGenerator
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SuggestedStationsTest {
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java, false, false)

    @Test fun expandsTheBundledShelfAndShowsRainwaveScheduleWhenIcyIsEmpty() {
        val runner = InstrumentationRegistry.getInstrumentation() as CustomTestRunner
        val ui = UiDevice.getInstance(runner)
        val stations = SuggestedStations.list()
        assertEquals(15, stations.size)
        assertEquals(stations.size, stations.map { it.StationUuid }.distinct().size)
        assertTrue(stations.all { it.isPrivateStation })
        runner.setCustomRequestDispatcher { path ->
            when (path) {
                "/all.mp3" -> IcyStreamGenerator.generateIcyStream(javaClass, "/test.mp3", "")
                    .throttleBody(8192, 100, TimeUnit.MILLISECONDS)
                "/api4/info" -> MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """{"sched_current":{"end":130,"songs":[{"title":"Antenna fixture song",
                        "artists":[{"name":"Fixture artist"}]}]},"api_info":{"time":100}}"""
                )
                else -> null
            }
        }
        try {
            val host = activity.launchActivity(null)
            val packageName = host.packageName
            assertEquals(stations.size, stations.map { StationArtwork.browserArtworkUri(host, it) }.distinct().size)
            requireNotNull(ui.wait(Until.findObject(By.res(packageName, "nav_item_stations")), 12000)).click()
            runner.runOnMainSync {
                val shelf = host.findViewById<android.view.View>(R.id.stationShelfSuggested)
                assertEquals(stations.size, shelf.findViewById<RecyclerView>(R.id.stationShelfList).adapter?.itemCount)
                shelf.requestRectangleOnScreen(android.graphics.Rect(0, 0, shelf.width, shelf.height), true)
            }
            val shelf = requireNotNull(ui.wait(Until.findObject(By.res(packageName, "stationShelfSuggested")), 12000))
            requireNotNull(shelf.findObject(By.res(packageName, "stationShelfSeeAll"))).click()
            requireNotNull(ui.wait(Until.findObject(By.res(packageName, "textViewTitle").text("Rainwave All")), 12000)).click()
            runner.runOnMainSync {
                assertEquals(stations.size, host.findViewById<RecyclerView>(R.id.recyclerViewStations).adapter?.itemCount)
            }
            assertTrue(ui.wait(Until.hasObject(By.textContains("Antenna fixture song")), 18000))
        } finally {
            runner.runOnMainSync { PlayerServiceUtil.stop() }
            runner.setCustomRequestDispatcher(null)
        }
    }
}
