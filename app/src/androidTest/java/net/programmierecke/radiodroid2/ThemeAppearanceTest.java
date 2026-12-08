package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import com.google.android.material.tabs.TabLayout;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class ThemeAppearanceTest {
    private final Context app = ApplicationProvider.getApplicationContext();
    private final UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());

    @Rule
    public ActivityTestRule<ActivityMain> activity = new ActivityTestRule<>(ActivityMain.class, false, false);

    @Test
    public void switchesGruvboxThemesAndPreservesALegacyDarkSelection() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        String original = prefs.getString("theme_name", null);
        prefs.edit().putString("theme_name", "Dunkel").commit();
        try {
            ActivityMain initial = activity.launchActivity(null);
            assertEquals("dark", prefs.getString("theme_name", null));
            InstrumentationRegistry.getInstrumentation().runOnMainSync(
                    () -> assertPalette(initial, 0xff282828, 0xfffbf1c7));
            checkTabScreens(0xfffbf1c7);

            tap(By.res(app.getPackageName(), "nav_item_settings"));
            tap(By.text(app.getString(R.string.settings_appearance)));
            tap(By.text(app.getString(R.string.settings_theme_selection_title)));
            BySelector lightChoice = By.text(app.getString(R.string.theme_gruvbox_light)).checkable(true);
            tap(lightChoice);
            assertTrue(ui.wait(Until.gone(lightChoice), 5000));
            assertTrue(ui.wait(Until.hasObject(By.res(app.getPackageName(), "bottom_navigation")), 5000));
            assertEquals("light", prefs.getString("theme_name", null));
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                ActivityMain themed = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED).stream()
                        .filter(ActivityMain.class::isInstance).map(ActivityMain.class::cast)
                        .findFirst().orElseThrow(() -> new AssertionError("Themed activity did not resume"));
                assertPalette(themed, 0xfffbf1c7, 0xff282828);
            });
            checkTabScreens(0xff282828);
        } finally {
            prefs.edit().putString("theme_name", original).commit();
        }
    }

    @Test
    public void everyGruvboxVariantHasReadableMenusSettingsAndTabs() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        String original = prefs.getString("theme_name", null);
        String[] keys = app.getResources().getStringArray(R.array.theme_values);
        String[] names = app.getResources().getStringArray(R.array.theme_entries);
        int[] backgrounds = {0xfffbf1c7, 0xfff2e5bc, 0xfff9f5d7, 0xff282828, 0xff32302f, 0xff1d2021};
        assertEquals(backgrounds.length, keys.length);
        activity.launchActivity(null);
        try {
            for (int i = 0; i < keys.length; i++) {
                tap(By.res(app.getPackageName(), "nav_item_settings"));
                tap(By.text(app.getString(R.string.settings_appearance)));
                tap(By.text(app.getString(R.string.settings_theme_selection_title)));
                tap(By.text(names[i]).checkable(true));
                assertTrue(ui.wait(Until.gone(By.text(names[i]).checkable(true)), 6000));
                assertEquals(keys[i], prefs.getString("theme_name", null));
                tap(By.res(app.getPackageName(), "nav_item_stations"));
                final int paper = backgrounds[i];
                boolean dark = keys[i].startsWith("dark");
                int ink = dark ? 0xfffbf1c7 : 0xff282828;
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> assertPalette(resumed(), paper, ink));
                tap(By.desc(app.getString(androidx.appcompat.R.string.abc_action_menu_overflow_description)));
                int[] titles = {R.string.nav_item_add_sleep, R.string.add_station_by_url, R.string.nav_item_history};
                double lowest = Double.POSITIVE_INFINITY;
                for (int title : titles) lowest = Math.min(lowest, renderedContrast(By.text(app.getString(title))));
                Log.i("AntennaPalette", keys[i] + " minimum overflow contrast " + lowest);
                ui.pressBack();
                checkTabScreens(ink);
                tap(By.res(app.getPackageName(), "nav_item_settings"));
                renderedContrast(By.text(app.getString(R.string.settings_appearance)));
                tap(By.text(app.getString(R.string.settings_appearance)));
                renderedContrast(By.text(app.getString(R.string.settings_theme_selection_title)));
                tap(By.text(app.getString(R.string.settings_theme_selection_title)));
                for (String name : names) renderedContrast(By.text(name).checkable(true));
                ui.pressBack();
                ui.pressBack();
                tap(By.res(app.getPackageName(), "nav_item_stations"));
            }
        } finally {
            prefs.edit().putString("theme_name", original).commit();
        }
    }

    private ActivityMain resumed() {
        return ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .stream().filter(ActivityMain.class::isInstance).map(ActivityMain.class::cast)
                .findFirst().orElseThrow(AssertionError::new);
    }

    // Sample the painted glyphs and the dominant background inside the label's screen bounds.
    private double renderedContrast(BySelector label) {
        UiObject2 text = ui.wait(Until.findObject(label), 8000);
        assertNotNull("Missing label " + label, text);
        ui.waitForIdle();
        Rect bounds = text.getVisibleBounds();
        Bitmap screen = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screen);
        try {
            bounds.inset(2, bounds.height() / 4);
            java.util.HashMap<Integer, Integer> counts = new java.util.HashMap<>();
            for (int y = bounds.top; y < bounds.bottom; y++) {
                for (int x = bounds.left; x < bounds.right; x++) {
                    counts.merge(screen.getPixel(x, y), 1, Integer::sum);
                }
            }
            int background = java.util.Collections.max(counts.entrySet(), java.util.Map.Entry.comparingByValue()).getKey();
            double ratio = counts.entrySet().stream().filter(entry -> entry.getValue() >= 8)
                    .mapToDouble(entry -> ColorUtils.calculateContrast(entry.getKey(), background)).max().orElse(1.0);
            assertTrue(label + " rendered contrast " + ratio, ratio >= 4.5);
            return ratio;
        } finally {
            screen.recycle();
        }
    }

    @Test
    public void backClosesStationSearchAndReturnsToNavigation() {
        activity.launchActivity(null);
        tap(By.res(app.getPackageName(), "nav_item_stations"));
        tap(By.res(app.getPackageName(), "action_search"));
        BySelector field = By.res(app.getPackageName(), "search_src_text");
        UiObject2 input = ui.wait(Until.findObject(field), 5000);
        assertNotNull(input);
        input.setText("BBC");
        ui.pressBack();
        if (ui.hasObject(field)) ui.pressBack();
        assertTrue(ui.wait(Until.gone(field), 5000));
        assertTrue(ui.hasObject(By.res(app.getPackageName(), "nav_item_stations")));
    }

    @Test
    public void youtubeModesShareTheToolbarQuery() {
        activity.launchActivity(null);
        tap(By.res(app.getPackageName(), "nav_item_youtube"));
        BySelector field = By.res(app.getPackageName(), "search_src_text");
        assertTrue(ui.wait(Until.gone(field), 5000));
        tap(By.res(app.getPackageName(), "action_search"));
        UiObject2 input = ui.wait(Until.findObject(field), 5000);
        assertNotNull(input);
        String link = "https://youtu.be/dQw4w9WgXcQ";
        input.setText(link);
        BySelector prompt = By.text(app.getString(R.string.youtube_submit_link));
        assertTrue(ui.wait(Until.hasObject(prompt), 5000));
        tap(By.desc(app.getString(R.string.youtube_music)));
        assertEquals(link, ui.findObject(field).getText());
        assertTrue(ui.hasObject(prompt));
        ui.pressBack();
        if (ui.hasObject(field)) ui.pressBack();
        assertTrue(ui.wait(Until.gone(field), 5000));
        assertTrue(ui.hasObject(By.text(app.getString(R.string.youtube_search_prompt))));
    }

    private static void assertPalette(ActivityMain activity, int paper, int ink) {
        assertEquals(paper, Utils.themeAttributeToColor(android.R.attr.colorBackground, activity, Color.TRANSPARENT));
        assertEquals(ink, Utils.themeAttributeToColor(android.R.attr.textColorPrimary, activity, Color.TRANSPARENT));
        View play = activity.findViewById(R.id.fragment_player_small).findViewById(R.id.buttonPlay);
        assertTrue(play.getLayoutParams().height >= 48 * activity.getResources().getDisplayMetrics().density);
    }

    private void checkTabScreens(int selectedInk) {
        checkTabs("nav_item_podcasts", "podcastTabs", R.id.podcastTabs, selectedInk);
        checkTabs("nav_item_youtube", "youtubeModes", R.id.youtubeModes, selectedInk);
    }

    private void checkTabs(String destination, String strip, int id, int selectedInk) {
        tap(By.res(app.getPackageName(), destination));
        assertNotNull(ui.wait(Until.findObject(By.res(app.getPackageName(), strip)), 5000));
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            ActivityMain host = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .stream().filter(ActivityMain.class::isInstance).map(ActivityMain.class::cast)
                    .findFirst().orElseThrow(AssertionError::new);
            TabLayout tabs = host.findViewById(id);
            Bitmap bitmap = Bitmap.createBitmap(tabs.getWidth(), tabs.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    TabLayout.Tab current = tabs.getTabAt(i);
                    current.select();
                    tabs.draw(new Canvas(bitmap));
                    int background = bitmap.getPixel(current.view.getLeft() + 2, 2);
                    for (int j = 0; j < tabs.getTabCount(); j++) {
                        TabLayout.Tab tab = tabs.getTabAt(j);
                        ArrayList<View> labels = new ArrayList<>();
                        tab.view.findViewsWithText(labels, tab.getText(), View.FIND_VIEWS_WITH_TEXT);
                        TextView label = (TextView) labels.stream().filter(TextView.class::isInstance)
                                .findFirst().orElseThrow(AssertionError::new);
                        int ink = label.getCurrentTextColor();
                        if (i == j) assertEquals(selectedInk, ink);
                        assertTrue(tab.getText() + " contrast", ColorUtils.calculateContrast(ink, background) >= 4.5);
                    }
                }
            } finally {
                bitmap.recycle();
            }
        });
    }

    private void tap(BySelector selector) {
        UiObject2 view = ui.wait(Until.findObject(selector), 8000);
        assertNotNull("Missing UI control " + selector, view);
        view.click();
    }
}
