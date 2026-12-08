package net.programmierecke.radiodroid2;

import android.widget.TimePicker;

import androidx.fragment.app.DialogFragment;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import net.programmierecke.radiodroid2.alarm.DataRadioStationAlarm;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.Calendar;
import java.util.UUID;
import java.util.regex.Pattern;

import static androidx.test.espresso.Espresso.closeSoftKeyboard;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class UiAuditFlowsTest {
    @Rule
    public ActivityTestRule<ActivityMain> activityRule = new ActivityTestRule<>(ActivityMain.class, false, false);

    private final RadioDroidApp app = ApplicationProvider.getApplicationContext();
    private final UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());

    @Test
    public void discoveryKeepsAllThreeSelectionsAndClearsOneAtATime() {
        activityRule.launchActivity(null);
        tap(control("nav_item_stations"));
        String country = selectDiscoveryCategory("filterCountry", R.string.discovery_choose_country,
                R.string.discovery_country);
        String language = selectDiscoveryCategory("filterLanguage", R.string.discovery_choose_language,
                R.string.discovery_language);
        String genre = selectDiscoveryCategory("filterGenre", R.string.discovery_choose_genre,
                R.string.discovery_genre);
        find(control("discoverySelection").text(country + "\n" + language + "\n" + genre));
        tap(control("action_station_filters"));
        tap(By.text(language));
        tap(control("clearDiscoveryFilters").text(
                app.getString(R.string.clear_discovery_filter, app.getString(R.string.discovery_language))));
        find(control("discoverySelection").text(country + "\n" + genre));
        tap(control("clearDiscoveryFilters").text(app.getString(R.string.clear_discovery_filters)));
        assertTrue(ui.wait(Until.gone(control("discoverySelection")), 8000));
    }

    private String selectDiscoveryCategory(String controlId, int heading, int category) {
        tap(control("action_station_filters"));
        tap(By.text(app.getString(category)));
        find(control("discoverySelection").text(app.getString(heading)));
        UiObject2 first = find(control("textViewTop"));
        String selection = app.getString(R.string.discovery_filter_selection, app.getString(category), first.getText());
        first.click();
        find(control("discoverySelection").text(Pattern.compile("(?s).*" + Pattern.quote(selection) + ".*")));
        return selection;
    }

    @Test
    public void privateStationCanBeTestedEditedAndFoundInBothFavoritesViews() throws Throwable {
        String token = "Private" + UUID.randomUUID().toString().substring(0, 6);
        String url = "https://example.org/audio.mp3";
        String editedUrl = "https://example.org/edited-audio.mp3";
        android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        boolean icons = prefs.getBoolean("load_icons", false);
        boolean grid = prefs.getBoolean("icons_only_favorites_style", false);
        prefs.edit().putBoolean("load_icons", true).putBoolean("icons_only_favorites_style", false).apply();
        try {
            activityRule.launchActivity(null);
            tap(control("nav_item_starred"));
            tap(By.desc("More options"));
            tap(By.text(app.getString(R.string.add_station_by_url)));
            find(control("stationEditorName")).setText(token);
            find(control("stationEditorUrl")).setText("https://example.org/unavailable");
            tap(control("stationEditorTest"));
            find(By.text(app.getString(R.string.station_editor_test_failed)));
            find(control("stationEditorUrl")).setText(url);
            tap(control("stationEditorTest"));
            find(By.text(app.getString(R.string.station_editor_test_ready)));
            tap(By.res("android", "button1").enabled(true));
            DataRadioStation[] saved = new DataRadioStation[1];
            activityRule.runOnUiThread(() -> {
                saved[0] = app.getFavouriteManager().getList().stream()
                        .filter(station -> token.equals(station.Name)).findFirst().orElseThrow(AssertionError::new);
                assertTrue(saved[0].isPrivateStation());
            });
            searchFavorites(token);
            find(By.text(token));
            tap(control("buttonMore"));
            tap(control("buttonEditPrivateStation"));
            find(control("stationEditorName")).setText(token + " Edited");
            find(control("stationEditorUrl")).setText(editedUrl);
            find(control("stationEditorGenre")).setText("jazz");
            tap(By.res("android", "button1").enabled(true));
            find(By.text(token + " Edited"));
            activityRule.runOnUiThread(() -> {
                DataRadioStation edited = app.getFavouriteManager().getById(saved[0].StationUuid);
                assertEquals(token + " Edited", edited.Name);
                assertEquals("jazz", edited.TagsAll);
                assertEquals(editedUrl, edited.StreamUrl);
            });
            tap(control("action_icons_view"));
            find(control("action_list_view"));
            searchFavorites(token + " jazz");
            find(control("gridSearchStationName").text(token + " Edited"));
            find(control("search_src_text")).setText(token + " rock");
            find(By.text(app.getString(R.string.favorites_no_search_results)));
            assertFalse(ui.hasObject(By.text(token + " Edited")));
            tap(By.text(app.getString(R.string.clear_station_search)));
            find(control("action_search"));
        } finally {
            prefs.edit().putBoolean("load_icons", icons).putBoolean("icons_only_favorites_style", grid).apply();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                for (DataRadioStation station : app.getFavouriteManager().getList()) {
                    if (station.Name.startsWith(token)) {
                        app.getFavouriteManager().remove(station.StationUuid);
                        break;
                    }
                }
            });
        }
    }

    private BySelector control(String id) {
        return By.res(app.getPackageName(), id);
    }

    private void searchFavorites(String query) {
        if (!ui.hasObject(control("search_src_text"))) tap(control("action_search"));
        UiObject2 field = find(control("search_src_text"));
        field.click();
        field.setText(query);
        closeSoftKeyboard();
    }

    @Test
    public void alarmUsesExplicitStationTimeAndRepeatDay() throws Throwable {
        ActivityMain activity = activityRule.launchActivity(null);
        DataRadioStation station = TestUtils.generateFakeRadioStation(81);
        station.Name = "Alarm Schedule Fixture";
        station.StationUuid = DataRadioStation.LOCAL_STATION_PREFIX + UUID.randomUUID();
        activityRule.runOnUiThread(() -> app.getFavouriteManager().add(station));

        try {
            tap(control("nav_item_settings"));
            tap(By.text(app.getString(R.string.settings_manage_alarms)));
            tap(By.res(app.getPackageName(), "action_add_alarm"));
            tap(By.res(app.getPackageName(), "alarmStation"));
            tap(By.text(station.Name));
            activityRule.runOnUiThread(() -> {
                DialogFragment editor = (DialogFragment) activity.getSupportFragmentManager().findFragmentByTag("alarm_editor");
                assertNotNull(editor);
                TimePicker time = editor.requireDialog().findViewById(R.id.alarmTime);
                time.setHour(7);
                time.setMinute(41);
            });
            tap(By.desc("Wednesday"));
            tap(By.res("android", "button1"));

            activityRule.runOnUiThread(() -> {
                DataRadioStationAlarm alarm = Arrays.stream(app.getAlarmManager().getList())
                        .filter(item -> station.StationUuid.equals(item.station.StationUuid))
                        .findFirst().orElseThrow(AssertionError::new);
                assertEquals(7, alarm.hour);
                assertEquals(41, alarm.minute);
                assertEquals(Arrays.asList(Calendar.WEDNESDAY - 1), alarm.weekDays);
                assertTrue(alarm.repeating);
                assertTrue(alarm.enabled);
            });
        } finally {
            activityRule.runOnUiThread(() -> {
                for (DataRadioStationAlarm alarm : app.getAlarmManager().getList()) {
                    if (station.StationUuid.equals(alarm.station.StationUuid)) app.getAlarmManager().remove(alarm.id);
                }
                app.getFavouriteManager().remove(station.StationUuid);
            });
        }
    }

    private UiObject2 find(BySelector selector) {
        UiObject2 object = ui.wait(Until.findObject(selector), 8000);
        assertNotNull("Missing control " + selector, object);
        return object;
    }

    private void tap(BySelector selector) {
        find(selector).click();
    }
}
