package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.ContextThemeWrapper;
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
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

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
            checkTabScreens();

            tap(By.res(app.getPackageName(), "nav_item_settings"));
            tap(By.text(app.getString(R.string.settings_appearance)));
            tap(By.text(app.getString(R.string.settings_theme_selection_title)));
            BySelector lightChoice = By.text(app.getString(R.string.theme_gruvbox_light)).checkable(true);
            selectTheme(lightChoice);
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
            checkTabScreens();
        } finally {
            prefs.edit().putString("theme_name", original).commit();
        }
    }

    @Test
    public void everyGruvboxVariantHasReadableTextAndDialogActions() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        String original = prefs.getString("theme_name", null);
        ActivityMain host = activity.launchActivity(null);
        try {
            for (String key : app.getResources().getStringArray(R.array.theme_values)) {
                prefs.edit().putString("theme_name", key).commit();
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    Context theme = new ContextThemeWrapper(host, Utils.getThemeResId(host));
                    int window = color(theme, android.R.attr.colorBackground);
                    int chrome = color(theme, R.attr.antennaToolbarBackground);
                    int surface = color(theme, com.google.android.material.R.attr.colorSurface);
                    int selection = color(theme, R.attr.antennaSelectionColor);
                    int accent = color(theme, com.google.android.material.R.attr.colorPrimary);
                    for (int paper : new int[]{window, chrome, surface, selection}) {
                        assertContrast(key + " primary text", color(theme, android.R.attr.textColorPrimary), paper);
                        assertContrast(key + " secondary text", color(theme, android.R.attr.textColorSecondary), paper);
                    }
                    for (int paper : new int[]{window, chrome, surface}) {
                        assertContrast(key + " action text", accent, paper);
                    }
                    assertContrast(key + " filled button text",
                            color(theme, com.google.android.material.R.attr.colorOnPrimary), accent);
                    assertContrast(key + " notification count",
                            color(theme, com.google.android.material.R.attr.colorOnSecondary),
                            color(theme, com.google.android.material.R.attr.colorSecondary));

                    AlertDialog material = new MaterialAlertDialogBuilder(theme)
                            .setMessage("Unsubscribe from the feed?")
                            .setPositiveButton(R.string.podcast_unsubscribe, null)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setNeutralButton(android.R.string.ok, null).create();
                    assertDialogContrast(key + " Material", material, surface, accent);
                    AlertDialog appCompat = new AlertDialog.Builder(theme)
                            .setMessage("Unsubscribe from the feed?")
                            .setPositiveButton(R.string.podcast_unsubscribe, null)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setNeutralButton(android.R.string.ok, null).create();
                    assertDialogContrast(key + " AppCompat", appCompat, surface, accent);
                });
            }
        } finally {
            prefs.edit().putString("theme_name", original).commit();
        }
    }

    private static void assertDialogContrast(String label, AlertDialog dialog, int background, int accent) {
        dialog.show();
        try {
            TextView body = dialog.findViewById(android.R.id.message);
            assertNotNull(body);
            assertContrast(label + " body", body.getCurrentTextColor(), background);
            for (int type : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
                int ink = dialog.getButton(type).getCurrentTextColor();
                assertEquals(label + " button " + type + " uses the selected accent", accent, ink);
                assertContrast(label + " button " + type, ink, background);
            }
        } finally {
            dialog.dismiss();
        }
    }

    private static int color(Context context, int attribute) {
        return Utils.themeAttributeToColor(attribute, context, Color.TRANSPARENT);
    }

    private static void assertContrast(String label, int ink, int paper) {
        double contrast = ColorUtils.calculateContrast(ink, paper);
        assertTrue(label + " contrast " + contrast, contrast >= 4.5);
    }

    @Test
    public void lightAndDarkThemesRenderReadableMenusSettingsAndTabs() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        String original = prefs.getString("theme_name", null);
        String[] keys = app.getResources().getStringArray(R.array.theme_values);
        String[] names = app.getResources().getStringArray(R.array.theme_entries);
        activity.launchActivity(null);
        try {
            for (String key : new String[]{"light", "dark"}) {
                int index = java.util.Arrays.asList(keys).indexOf(key);
                tap(By.res(app.getPackageName(), "nav_item_settings"));
                tap(By.text(app.getString(R.string.settings_appearance)));
                tap(By.text(app.getString(R.string.settings_theme_selection_title)));
                selectTheme(By.text(names[index]).checkable(true));
                assertTrue(ui.wait(Until.gone(By.text(names[index]).checkable(true)), 6000));
                assertEquals(key, prefs.getString("theme_name", null));
                tap(By.res(app.getPackageName(), "nav_item_stations"));
                boolean dark = key.equals("dark");
                int paper = dark ? 0xff282828 : 0xfffbf1c7;
                int ink = dark ? 0xfffbf1c7 : 0xff282828;
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> assertPalette(resumed(), paper, ink));
                tap(By.desc(app.getString(androidx.appcompat.R.string.abc_action_menu_overflow_description)));
                int[] titles = {R.string.nav_item_add_sleep, R.string.add_station_by_url, R.string.nav_item_history};
                double lowest = Double.POSITIVE_INFINITY;
                for (int title : titles) lowest = Math.min(lowest, assertRenderedContrast(ui, By.text(app.getString(title))));
                Log.i("AntennaPalette", key + " minimum overflow contrast " + lowest);
                ui.pressBack();
                checkTabScreens();
                tap(By.res(app.getPackageName(), "nav_item_settings"));
                assertRenderedContrast(ui, By.text(app.getString(R.string.settings_appearance)));
                tap(By.text(app.getString(R.string.settings_appearance)));
                assertRenderedContrast(ui, By.text(app.getString(R.string.settings_theme_selection_title)));
                tap(By.text(app.getString(R.string.settings_theme_selection_title)));
                assertRenderedContrast(ui, By.text(names[index]).checkable(true));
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
    static double assertRenderedContrast(UiDevice ui, BySelector label) {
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
        tap(By.res(app.getPackageName(), "media_navigation"));
        tap(By.text(app.getString(R.string.youtube_music)));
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

    private void checkTabScreens() {
        for (String page : new String[]{"nav_item_podcasts", "nav_item_youtube"}) {
            tap(By.res(app.getPackageName(), page));
            tap(By.res(app.getPackageName(), "media_navigation"));
            int label = page.equals("nav_item_podcasts") ? R.string.podcast_downloads : R.string.youtube_music;
            assertNotNull(ui.wait(Until.findObject(By.text(app.getString(label))), 5000));
            ui.pressBack();
        }
    }

    private void tap(BySelector selector) {
        UiObject2 view = ui.wait(Until.findObject(selector), 8000);
        assertNotNull("Missing UI control " + selector, view);
        view.click();
    }

    private void selectTheme(BySelector choice) {
        if (ui.wait(Until.hasObject(choice), 1500)) {
            tap(choice);
            return;
        }
        UiObject2 list = ui.wait(Until.findObject(By.clazz("android.widget.ListView")), 8000);
        assertNotNull("Missing theme choices", list);
        while (!ui.hasObject(choice) && list.scroll(Direction.UP, 1.0f)) {
            // The dialog may open scrolled to the current choice.
        }
        tap(choice);
    }
}
