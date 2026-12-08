package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.UiScrollable;
import androidx.test.uiautomator.UiSelector;
import androidx.test.uiautomator.Until;
import net.programmierecke.radiodroid2.proxy.ProxySettings;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.net.Proxy;
import okhttp3.Authenticator;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class SettingsControlsTest {
    private final Context app = ApplicationProvider.getApplicationContext();
    private final UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
    private final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
    @Rule public ActivityTestRule<ActivityMain> activity = new ActivityTestRule<>(ActivityMain.class, false, false);

    private UiObject2 find(BySelector selector) {
        UiObject2 node = ui.wait(Until.findObject(selector), 5000);
        if (node == null) {
            java.util.List<String> labels = new java.util.ArrayList<>();
            for (UiObject2 item : ui.findObjects(By.text(java.util.regex.Pattern.compile(".+")))) labels.add(item.getText());
            fail(selector + " on screen " + labels);
        }
        return node;
    }

    private void open(int titleId) throws Exception {
        openLabel(app.getString(titleId));
    }

    private void openLabel(String title) throws Exception {
        if (!ui.wait(Until.hasObject(By.text(title)), 700)) {
            new UiScrollable(new UiSelector().scrollable(true)).scrollTextIntoView(title);
        }
        UiObject2 target = find(By.text(title));
        UiObject2 row = target;
        while (!row.isClickable() && row.getParent() != null) row = row.getParent();
        if (row.isClickable()) row.click(); else target.click();
        ui.waitForIdle();
    }

    private void settings() {
        activity.launchActivity(null);
        find(By.res(app.getPackageName(), "nav_item_settings")).click();
    }

    @Test public void cancellingExternalAlarmPlayerLeavesInternalPlaybackSelected() throws Exception {
        prefs.edit().remove("shareapp_package").remove("shareapp_activity").putBoolean("alarm_external", false).commit();
        settings();
        open(R.string.settings_alarm);
        open(R.string.settings_alarm_external);
        find(By.text(app.getString(R.string.alert_select_external_alarm_app)));
        find(By.res("android", "button2")).click();
        assertFalse(prefs.getBoolean("alarm_external", false));
        assertFalse(prefs.contains("shareapp_activity"));
        open(R.string.settings_alarm_sleep_timer);
        find(By.res("android", "button2")).click();
        assertTrue(ui.wait(Until.gone(By.res("android", "button2")), 3000));
        find(By.text(app.getString(R.string.settings_alarm_external)));
    }

    @Test public void connectionEditorsRetainNumbersAndRejectInvalidProxy() throws Exception {
        prefs.edit().putInt("stream_connect_timeout", 37).remove("proxySettings").commit();
        settings();
        open(R.string.settings_advanced);
        open(R.string.settings_connectivity);
        int[] titles = {R.string.settings_connect_timeout, R.string.settings_read_timeout,
                R.string.settings_retry_timeout, R.string.settings_retry_delay, R.string.settings_resume_timeout};
        String[] keys = {"stream_connect_timeout", "stream_read_timeout", "settings_retry_timeout",
                "settings_retry_delay", "settings_resume_within"};
        for (int i = 0; i < titles.length; i++) {
            open(titles[i]);
            UiObject2 editor = find(By.res("android", "edit"));
            if (i == 0) assertEquals("37", editor.getText());
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.edit))
                    .perform(androidx.test.espresso.action.ViewActions.replaceText("24"),
                            androidx.test.espresso.action.ViewActions.closeSoftKeyboard());
            assertEquals("24", find(By.res("android", "edit")).getText());
            find(By.res("android", "button1")).click();
            assertTrue(ui.wait(Until.gone(By.res("android", "edit")), 3000));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(keys[i], 24, prefs.getInt(keys[i], -1));
        }
        open(R.string.settings_proxy);
        find(By.res(app.getPackageName(), "spinner_proxy_type")).click();
        find(By.text("HTTP")).click();
        find(By.res("android", "button1")).click();
        find(By.text(app.getString(R.string.settings_proxy_invalid)));
        assertNull(ProxySettings.fromPreferences(prefs));
        find(By.res("android", "button2")).click();
        open(R.string.settings_proxy);
        find(By.text("DIRECT"));
        find(By.res("android", "button1")).click();
        assertTrue(ui.wait(Until.gone(By.res("android", "button1")), 3000));
        assertEquals(Proxy.Type.DIRECT, ProxySettings.fromPreferences(prefs).type);
    }

    private void toggle(int label, String key) throws Exception {
        open(label);
        boolean first = prefs.getBoolean(key, false);
        open(label);
        assertEquals(key, !first, prefs.getBoolean(key, first));
    }

    @Test public void interactionAndStartupControlsPersistBothStates() throws Exception {
        settings();
        open(R.string.settings_interaction);
        toggle(R.string.settings_load_icons, "load_icons");
        toggle(R.string.settings_auto_favorite, "auto_favorite");
        toggle(R.string.settings_show_broken, "show_broken");
        toggle(R.string.settings_click_trend_icon_visible, "click_trend_icon_visible");
        toggle(R.string.settings_single_use_tags, "single_use_tags");
        ui.pressBack();
        open(R.string.settings_startup_behaviour);
        open(R.string.startup_action_title);
        find(By.res("android", "button2")).click();
        open(R.string.settings_auto_play_on_startup);
        assertTrue(prefs.getBoolean("auto_play_on_startup", false));
        open(R.string.settings_auto_off_on_startup);
        assertTrue(prefs.getBoolean("auto_off_on_startup", false));
        open(R.string.settings_auto_off_sleep_timer);
        find(By.res("android", "button2")).click();
        open(R.string.settings_auto_off_on_startup);
        open(R.string.settings_auto_play_on_startup);
    }

    @Test public void playbackTogglesAndAboutLicenseAreReachable() throws Exception {
        settings();
        open(R.string.settings_playback);
        toggle(R.string.settings_play_external, "play_external");
        toggle(R.string.settings_warn_no_wifi, "warn_no_wifi");
        toggle(R.string.settings_pause_when_noisy, "pause_when_noisy");
        toggle(R.string.settings_auto_resume_on_wired_headset_connected, "auto_resume_on_wired_headset_connection");
        ui.pressBack();
        open(R.string.settings_other);
        open(R.string.settings_about);
        find(By.res(app.getPackageName(), "about_license")).click();
        find(By.text(app.getString(R.string.about_license_title)));
        assertTrue(find(By.res("android", "message")).getText().contains("GNU GENERAL PUBLIC LICENSE"));
        ui.pressBack();
        ui.pressBack();
        open(R.string.settings_statistics);
        ui.pressBack();
        find(By.text(app.getString(R.string.settings_about)));
    }

    @Test public void customFilterListCanBeValidatedDisabledAndRemoved() throws Exception {
        settings();
        open(R.string.ad_blocking_title);
        open(R.string.ad_blocking_add_list);
        UiObject2 url = find(By.clazz("android.widget.EditText"));
        url.setText("not a URL");
        find(By.res("android", "button1")).click();
        assertNotNull(find(By.clazz("android.widget.EditText")));
        url.setText("https://example.invalid/antenna-audit.txt");
        find(By.res("android", "button1")).click();
        String row = "example.invalid/antenna-audit.txt";
        UiScrollable list = new UiScrollable(new UiSelector().scrollable(true));
        if (!ui.wait(Until.hasObject(By.text(row)), 1000)) list.scrollTextIntoView(row);
        openLabel(row);
        open(R.string.ad_blocking_disable_list);
        openLabel(row);
        find(By.text(app.getString(R.string.ad_blocking_enable_list)));
        open(R.string.ad_blocking_remove_list);
        assertTrue(ui.wait(Until.gone(By.text(row)), 3000));
    }

    @Test public void proxyAuthIsScopedToHttpProxyAndStopsAfterRejectedCredentials() throws Exception {
        ProxySettings settings = new ProxySettings();
        settings.type = Proxy.Type.HTTP;
        settings.login = "listener";
        settings.host = "localhost";
        settings.port = 8080;
        OkHttpClient.Builder builder = new OkHttpClient.Builder();
        assertTrue(Utils.setOkHttpProxy(builder, settings));
        OkHttpClient client = builder.build();
        assertSame(Authenticator.NONE, client.authenticator());
        Request request = new Request.Builder().url("http://example.invalid/").build();
        Response challenge = new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(407).message("Proxy authentication required").build();
        Request retry = client.proxyAuthenticator().authenticate(null, challenge);
        assertNotNull(retry);
        assertEquals(okhttp3.Credentials.basic("listener", ""), retry.header("Proxy-Authorization"));
        assertNull(retry.header("Authorization"));
        assertNull(client.proxyAuthenticator().authenticate(null, challenge.newBuilder().request(retry).build()));
        settings.type = Proxy.Type.SOCKS;
        builder = new OkHttpClient.Builder();
        assertTrue(Utils.setOkHttpProxy(builder, settings));
        assertSame(Authenticator.NONE, builder.build().proxyAuthenticator());
    }
}
