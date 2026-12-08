package net.programmierecke.radiodroid2

import android.appwidget.*
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.util.SizeF
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.*
import net.programmierecke.radiodroid2.widgets.*
import net.programmierecke.radiodroid2.tests.utils.TestUtils
import net.programmierecke.radiodroid2.service.PlayerServiceUtil
import net.programmierecke.radiodroid2.players.PlayState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetHostControlsTest {
    private val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ui = UiDevice.getInstance(instrumentation)
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java)

    private fun tap(title: Int) {
        requireNotNull(ui.wait(Until.findObject(By.text(app.getString(title))), 5000)).click()
    }

    @Test fun allProvidersConfigureAndResizeThroughAndroidWidgetHost() {
        val stations = listOf(71, 72).map { index -> TestUtils.generateFakeRadioStation(index).apply {
            StreamUrl = "http://example.invalid/$index/audio.mp3"
        } }
        instrumentation.runOnMainSync { app.favouriteManager.addMultiple(stations) }
        val manager = AppWidgetManager.getInstance(app)
        val host = AppWidgetHost(app, 7321)
        val providers = listOf(CompactWidgetProvider::class.java, MediumWidgetProvider::class.java, LargeWidgetProvider::class.java)
        try {
            instrumentation.runOnMainSync { host.startListening() }
            for (provider in providers) {
                val id = host.allocateAppWidgetId()
                val component = ComponentName(app, provider)
                val automation = instrumentation.uiAutomation
                automation.adoptShellPermissionIdentity(android.Manifest.permission.BIND_APPWIDGET)
                try {
                    assertTrue(manager.bindAppWidgetIdIfAllowed(id, component))
                } finally {
                    automation.dropShellPermissionIdentity()
                }
                val info = requireNotNull(manager.getAppWidgetInfo(id))
                assertEquals(AppWidgetProviderInfo.RESIZE_BOTH, info.resizeMode)
                val configure = Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).setComponent(info.configure)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                instrumentation.runOnMainSync { activity.activity.startActivity(configure) }
                tap(R.string.widget_youtube)
                tap(R.string.youtube_music)
                ui.pressBack()
                ui.pressBack()
                tap(R.string.widget_episode)
                ui.pressBack()
                tap(R.string.widget_series)
                ui.pressBack()
                tap(R.string.widget_station)
                ui.pressBack()
                tap(R.string.nav_item_starred)
                assertTrue(ui.wait(Until.gone(By.res(app.packageName, "widget_setup_list")), 5000))
                assertEquals(WidgetSource.Favorites, WidgetSources.read(app, id))
                lateinit var view: AppWidgetHostView
                instrumentation.runOnMainSync {
                    view = host.createView(activity.activity, id, info)
                    activity.activity.findViewById<android.view.ViewGroup>(android.R.id.content).addView(view)
                    for (size in listOf(SizeF(160f, 52f), SizeF(210f, 130f), SizeF(345f, 265f))) {
                        if (android.os.Build.VERSION.SDK_INT >= 31) {
                            view.updateAppWidgetSize(Bundle(), listOf(size))
                        } else {
                            view.updateAppWidgetSize(Bundle(), size.width.toInt(), size.height.toInt(),
                                size.width.toInt(), size.height.toInt())
                        }
                        val density = app.resources.displayMetrics.density
                        val width = (size.width * density).toInt()
                        val height = (size.height * density).toInt()
                        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                        view.layout(0, 0, width, height)
                        assertNotNull(view.findViewById<View>(R.id.widget_toggle))
                        assertTrue(view.findViewById<View>(R.id.widget_artwork).isClickable)
                    }
                }
                if (provider == MediumWidgetProvider::class.java) {
                    fun click(button: Int) = instrumentation.runOnMainSync {
                        assertTrue(view.findViewById<View>(button).performClick())
                    }
                    fun await(label: String, check: () -> Boolean) {
                        val deadline = android.os.SystemClock.elapsedRealtime() + 12000
                        while (!check() && android.os.SystemClock.elapsedRealtime() < deadline) android.os.SystemClock.sleep(100)
                        assertTrue(label, check())
                    }
                    click(R.id.widget_toggle)
                    await("Widget starts first station") { PlayerServiceUtil.getStationId() == stations[0].StationUuid &&
                        PlayerServiceUtil.getPlayerState() == PlayState.Playing }
                    click(R.id.widget_next)
                    await("Widget advances the queue") { PlayerServiceUtil.getStationId() == stations[1].StationUuid }
                    click(R.id.widget_previous)
                    await("Widget returns to first station") { PlayerServiceUtil.getStationId() == stations[0].StationUuid &&
                        PlayerServiceUtil.getPlayerState() == PlayState.Playing }
                    click(R.id.widget_toggle)
                    await("Widget stops or pauses audio") { PlayerServiceUtil.getPlayerState() !in setOf(PlayState.Playing, PlayState.PrePlaying) }
                }
                instrumentation.runOnMainSync { (view.parent as android.view.ViewGroup).removeView(view) }
                host.deleteAppWidgetId(id)
            }
        } finally {
            instrumentation.runOnMainSync { host.stopListening() }
            host.deleteHost()
        }
    }
}
