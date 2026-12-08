package net.programmierecke.radiodroid2

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.*
import net.programmierecke.radiodroid2.station.StationArtwork
import net.programmierecke.radiodroid2.station.StationArtworkDialog
import net.programmierecke.radiodroid2.tests.utils.TestUtils
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArtworkControlsTest {
    private val app = ApplicationProvider.getApplicationContext<RadioDroidApp>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ui = UiDevice.getInstance(instrumentation)
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java)
    private val station = TestUtils.generateFakeRadioStation(65)
    private fun open() = instrumentation.runOnMainSync { StationArtworkDialog.open(activity.activity, station) }
    private fun find(selector: BySelector): UiObject2 =
        requireNotNull(ui.wait(Until.findObject(selector), 5000)) { selector.toString() }
    private fun id(name: String) = By.res(app.packageName, name)

    private fun tapSystem(selector: BySelector) {
        val end = android.os.SystemClock.elapsedRealtime() + 6000
        while (android.os.SystemClock.elapsedRealtime() < end) {
            val node = ui.findObject(selector)
            if (node != null) {
                try {
                    val bounds = node.visibleBounds
                    if (!bounds.isEmpty && ui.click(bounds.centerX(), bounds.centerY())) return
                } catch (_: StaleObjectException) {
                    // DocumentsUI replaces accessibility nodes as its drawer and album grid animate.
                }
            }
            android.os.SystemClock.sleep(100)
        }
        error("Missing document picker control $selector")
    }

    @Test fun customColorSurvivesReopeningAndReset() {
        open()
        val field = find(id("artworkColor"))
        field.text = "zz"
        assertFalse(find(By.res("android", "button1")).isEnabled)
        field.text = "#335577"
        find(By.res("android", "button1")).click()
        assertTrue(ui.wait(Until.gone(id("artworkColor")), 5000))
        assertEquals(Color.rgb(51, 85, 119), (StationArtwork.choice(app, station) as StationArtwork.Choice.Symbol).color)
        open()
        assertEquals("#335577", find(id("artworkColor")).text)
        find(id("artworkReset")).click()
        assertTrue(ui.wait(Until.gone(id("artworkColor")), 5000))
        assertNull(StationArtwork.choice(app, station))
    }

    @Test fun importsDeviceImageThroughDocumentsPicker() {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val stem = "antenna-art-" + java.util.UUID.randomUUID().toString().take(8)
        val folder = "AntennaTestAlbum-" + java.util.UUID.randomUUID().toString().take(8)
        val name = "$stem.png"
        val imageLabel = By.text(name)
        val uri = requireNotNull(app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/$folder")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }))
        try {
            app.contentResolver.openOutputStream(uri)!!.use { out ->
                Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
                    .compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            open()
            find(id("artworkImport")).click()
            ui.waitForIdle()
            if (!ui.hasObject(imageLabel)) {
                tapSystem(By.desc("Show roots"))
                ui.waitForIdle()
                tapSystem(By.text("Images"))
                ui.waitForIdle()
                if (!ui.wait(Until.hasObject(imageLabel), 1200)) {
                    tapSystem(By.text(folder))
                    ui.waitForIdle()
                }
            }
            val tile = ui.wait(Until.findObject(imageLabel), 3000)
                ?: ui.wait(Until.findObject(By.text(stem)), 1000)
                ?: ui.wait(Until.findObject(By.descContains(stem)), 1000)
                ?: run {
                    // This album contains the one image published by this test.
                    val tiles = ui.findObjects(By.res(ui.currentPackageName, "icon_thumb"))
                    require(tiles.size == 1) { ui.findObjects(By.pkg(ui.currentPackageName)).map {
                        listOf(it.resourceName, it.text, it.contentDescription) }.toString() }
                    tiles.single()
                }
            val pickerPackage = ui.currentPackageName
            // Select the document and confirm. Tapping its thumbnail can open an external preview.
            tile.longClick()
            val confirm = ui.wait(Until.findObject(By.res(pickerPackage, "action_menu_select")), 3000)
                ?: ui.findObject(By.res(pickerPackage, "container_save"))?.findObject(By.clickable(true))
                ?: ui.findObject(By.text("Open"))
                ?: error("No selection action in " + ui.currentPackageName + ": " +
                    ui.findObjects(By.pkg(pickerPackage)).map { listOf(it.resourceName, it.text, it.contentDescription) })
            confirm.click()
            val deadline = android.os.SystemClock.elapsedRealtime() + 5000
            while (StationArtwork.choice(app, station) !is StationArtwork.Choice.Image &&
                android.os.SystemClock.elapsedRealtime() < deadline) android.os.SystemClock.sleep(100)
            assertTrue("After choosing $name, " + ui.currentPackageName + " shows " +
                ui.findObjects(By.text(java.util.regex.Pattern.compile(".+"))).map { it.text },
                StationArtwork.choice(app, station) is StationArtwork.Choice.Image)
        } finally {
            app.contentResolver.delete(uri, null, null)
            StationArtwork.reset(app, station)
        }
    }
}
