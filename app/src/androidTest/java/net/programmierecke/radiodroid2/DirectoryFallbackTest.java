package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.ContextWrapper;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.Until;

import com.google.android.material.bottomnavigation.BottomNavigationView;

import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationsFilter;
import net.programmierecke.radiodroid2.tests.CustomTestRunner;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.mockwebserver.MockResponse;

import static net.programmierecke.radiodroid2.RadioBrowserDirectory.Source.BACKUP;
import static net.programmierecke.radiodroid2.RadioBrowserDirectory.Source.FRESH;
import static net.programmierecke.radiodroid2.RadioBrowserDirectory.Source.LIVE;
import static net.programmierecke.radiodroid2.RadioBrowserDirectory.Source.SAVED;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class DirectoryFallbackTest {
    private static final String STATION_ID = "78012206-1aa1-11e9-a80b-52543be04c81";
    private static final String PRIMARY = "primary.api.radio-browser.info";
    private static final String MIRROR = "mirror.api.radio-browser.info";
    private static final Map<String, String> HIDE_BROKEN = Collections.singletonMap("hidebroken", "true");

    private RadioDroidApp app;
    private CustomTestRunner runner;
    private String originalServer;
    private String[] originalMirrors;

    @Rule
    public ActivityTestRule<ActivityMain> activityRule =
            new ActivityTestRule<>(ActivityMain.class, false, false);

    @Rule
    public TemporaryFolder temporaryFiles =
            new TemporaryFolder(ApplicationProvider.getApplicationContext().getCacheDir());

    @Before
    public void setUp() {
        app = ApplicationProvider.getApplicationContext();
        runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        originalServer = RadioBrowserServerManager.currentServer;
        originalMirrors = RadioBrowserServerManager.serverList;
        RadioBrowserServerManager.serverList = new String[]{PRIMARY, MIRROR};
        RadioBrowserServerManager.setCurrentServer(PRIMARY);
    }

    @After
    public void tearDown() {
        runner.setCustomRequestDispatcher(null);
        RadioBrowserServerManager.serverList = originalMirrors;
        RadioBrowserServerManager.setCurrentServer(originalServer);
    }

    @Test
    public void savesGoodMirrorResultAndKeepsItWhenMirrorsFail() {
        String path = "json/stations/byname/mangoradio?test=" + UUID.randomUUID();
        DataRadioStation station = TestUtils.generateFakeRadioStation(60);
        String liveBody = new JSONArray().put(station.toJson()).toString();
        List<String> attempts = new ArrayList<>();
        OkHttpClient mirrors = new OkHttpClient.Builder().addInterceptor(chain -> {
            String host = chain.request().url().host();
            attempts.add(host);
            return response(chain.request(), 200, host.equals(PRIMARY) ? "[{}]" : liveBody);
        }).build();

        RadioBrowserDirectory.Result result = app.getDirectory().fetch(mirrors, path, true, HIDE_BROKEN);
        assertEquals(LIVE, result.source);
        assertEquals(Arrays.asList(PRIMARY, MIRROR), attempts);
        assertEquals(MIRROR, RadioBrowserServerManager.getCurrentServer());

        runner.setCustomRequestDispatcher(request -> new MockResponse().setResponseCode(503));
        RadioBrowserDirectory reopened = new RadioBrowserDirectory(app, app.getFallbackStationsManager());
        assertEquals(FRESH, reopened.fetch(app.getHttpClient(), path, false, HIDE_BROKEN).source);
        result = reopened.fetch(app.getHttpClient(), path, true, HIDE_BROKEN);
        assertEquals(SAVED, result.source);
        assertEquals(station.StationUuid, DataRadioStation.DecodeJson(result.body).get(0).StationUuid);

        Map<String, String> showBroken = Collections.singletonMap("hidebroken", "false");
        result = reopened.fetch(app.getHttpClient(), path, true, showBroken);
        assertEquals(BACKUP, result.source);
        assertHasStation(result);
    }

    @Test
    public void acceptsEmptyLiveResultsWithoutReplacingThemWithBackupMatches() {
        String path = "json/stations/byname/mangoradio?test=" + UUID.randomUUID();
        runner.setCustomRequestDispatcher(request -> new MockResponse().setBody("[]"));
        RadioBrowserDirectory.Result result = fetch(path);
        assertEquals(LIVE, result.source);
        assertEquals("[]", result.body);
        runner.setCustomRequestDispatcher(request -> new MockResponse().setResponseCode(503));
        result = fetch(path);
        assertEquals(SAVED, result.source);
        assertEquals("[]", result.body);
    }

    @Test
    public void searchesAndResolvesBundledStationsWithoutLiveDirectory() throws Exception {
        runner.setCustomRequestDispatcher(path -> new MockResponse().setResponseCode(503));
        RadioBrowserDirectory.Result result = fetch("json/stations/byname/MaNgOrAdIo?test=" + UUID.randomUUID());
        assertEquals(BACKUP, result.source);
        assertHasStation(result);
        assertHasStation(fetch("json/stations/bylanguageexact/german?test=" + UUID.randomUUID()));
        assertHasStation(fetch("json/stations/bytagexact/variety?test=" + UUID.randomUUID()));
        assertHasStation(fetch("json/stations/bycountrycodeexact/DE?test=" + UUID.randomUUID()));

        result = fetch("json/countrycodes?test=" + UUID.randomUUID());
        assertEquals(BACKUP, result.source);
        assertTrue(new JSONArray(result.body).length() >= 50);
        result = fetch("json/stations/topvote/10?test=" + UUID.randomUUID());
        assertEquals(BACKUP, result.source);
        assertEquals(10, new JSONArray(result.body).length());

        DataRadioStation station = Utils.getStationByUuid(app.getHttpClient(), app, STATION_ID);
        assertNotNull(station);
        assertEquals(STATION_ID, station.StationUuid);
        assertNotNull(Utils.getPlayableStationLink(app.getHttpClient(), app, station));
        List<String> ids = Arrays.asList(STATION_ID, UUID.randomUUID().toString());
        assertEquals(1, Utils.getStationsByUuid(app.getHttpClient(), app, ids).size());
        assertNull(Utils.getLiveStationsByUuid(app.getHttpClient(), app, ids));
        assertNull(fetch("json/vote/" + STATION_ID));
    }

    @Test
    public void liveRefreshReplacesOfflineDirectoryAndDropsBrokenStations() throws Exception {
        Context context = isolatedFiles();
        FallbackStationsManager backup = new FallbackStationsManager(context);
        RadioBrowserDirectory directory = new RadioBrowserDirectory(context, backup);
        assertNotNull(backup.getById(STATION_ID));

        JSONArray records = snapshotRecords(60);
        serveSnapshot(records);
        assertTrue(directory.refreshBackup(app.getHttpClient()));
        assertNull(backup.getById(STATION_ID));
        assertNotNull(backup.getById(snapshotId(0)));

        records.getJSONObject(0).put("lastcheckok", 0);
        records.getJSONObject(1).put("url", "not a stream URL");
        JSONObject updated = records.getJSONObject(2);
        updated.put("url", "");
        updated.put("url_resolved", "https://radio.example.org/updated");
        records.put(updated);
        serveSnapshot(records);
        assertTrue(directory.refreshBackup(app.getHttpClient()));
        assertNull(backup.getById(snapshotId(0)));

        FallbackStationsManager reopened = new FallbackStationsManager(context);
        RadioBrowserDirectory offline = new RadioBrowserDirectory(context, reopened);
        runner.setCustomRequestDispatcher(path -> new MockResponse().setResponseCode(503));
        RadioBrowserDirectory.Result result = offline.fetch(app.getHttpClient(),
                "json/stations/byname/offline%20refresh", true, HIDE_BROKEN);
        assertEquals(BACKUP, result.source);
        assertEquals(718, new JSONArray(result.body).length());
        assertNull(reopened.getById(snapshotId(0)));
        assertNull(reopened.getById(snapshotId(1)));
        assertEquals("https://radio.example.org/updated", reopened.getById(snapshotId(2)).StreamUrl);
    }

    @Test
    public void offlineSearchIntersectsNameCountryLanguageAndGenre() throws Exception {
        Context context = isolatedFiles();
        FallbackStationsManager backup = new FallbackStationsManager(context);
        RadioBrowserDirectory directory = new RadioBrowserDirectory(context, backup);
        JSONArray records = snapshotRecords(60);
        for (int i = 0; i < 5; i++) {
            records.getJSONObject(i)
                    .put("name", i == 1 ? "Different name" : "Filter probe " + i)
                    .put("countrycode", i == 2 ? "GB" : "US")
                    .put("language", i == 3 ? "french" : "english,spanish")
                    .put("tags", i == 4 ? "jazz fusion" : "jazz,soul");
        }
        serveSnapshot(records);
        assertTrue(directory.refreshBackup(app.getHttpClient()));
        runner.setCustomRequestDispatcher(path -> new MockResponse().setResponseCode(503));
        Map<String, String> filters = new HashMap<>(HIDE_BROKEN);
        filters.put("name", "filter probe");
        filters.put("countrycode", "US");
        filters.put("language", "english");
        filters.put("languageExact", "true");
        filters.put("tag", "jazz");
        filters.put("tagExact", "true");

        RadioBrowserDirectory.Result result =
                directory.fetch(app.getHttpClient(), "json/stations/search", true, filters);
        assertEquals(BACKUP, result.source);
        List<DataRadioStation> stations = DataRadioStation.DecodeJson(result.body);
        assertEquals(1, stations.size());
        assertEquals(snapshotId(0), stations.get(0).StationUuid);
    }

    @Test
    public void failedOrIncompleteRefreshPreservesLastUsableDirectory() throws Exception {
        Context context = isolatedFiles();
        FallbackStationsManager backup = new FallbackStationsManager(context);
        RadioBrowserDirectory directory = new RadioBrowserDirectory(context, backup);
        serveSnapshot(snapshotRecords(60));
        assertTrue(directory.refreshBackup(app.getHttpClient()));

        runner.setCustomRequestDispatcher(path -> new MockResponse().setResponseCode(503));
        assertFalse(directory.refreshBackup(app.getHttpClient()));
        serveSnapshot(new JSONArray());
        assertFalse(directory.refreshBackup(app.getHttpClient()));
        serveSnapshot(snapshotRecords(1));
        assertFalse(directory.refreshBackup(app.getHttpClient()));

        assertNotNull(backup.getById(snapshotId(0)));
        assertNotNull(new FallbackStationsManager(context).getById(snapshotId(0)));
    }

    @Test
    public void searchShowsBundledDirectoryStatus() throws Throwable {
        runner.setCustomRequestDispatcher(path -> new MockResponse().setResponseCode(503));
        UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        ActivityMain activity = activityRule.launchActivity(null);
        activityRule.runOnUiThread(() -> {
            BottomNavigationView navigation = activity.findViewById(R.id.bottom_navigation);
            navigation.setSelectedItemId(R.id.nav_item_stations);
            activity.getSupportFragmentManager().executePendingTransactions();
            navigation.setSelectedItemId(R.id.nav_item_starred);
            activity.getSupportFragmentManager().executePendingTransactions();
            activity.Search(StationsFilter.SearchStyle.ByName, "mangoradi");
        });
        assertTrue(device.wait(Until.hasObject(By.text(app.getString(R.string.directory_backup_results))), 10000));
        assertTrue(device.wait(Until.hasObject(By.text("MANGORADIO")), 10000));
    }

    private RadioBrowserDirectory.Result fetch(String path) {
        return app.getDirectory().fetch(app.getHttpClient(), path, true, HIDE_BROKEN);
    }

    private static void assertHasStation(RadioBrowserDirectory.Result result) {
        assertTrue(DataRadioStation.DecodeJson(result.body).stream()
                .anyMatch(station -> STATION_ID.equals(station.StationUuid)));
    }

    private Context isolatedFiles() throws IOException {
        File files = temporaryFiles.newFolder();
        return new ContextWrapper(app) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getFilesDir() {
                return files;
            }
        };
    }

    private void serveSnapshot(JSONArray records) {
        String json = records.toString();
        runner.setCustomRequestDispatcher(path -> path.equals("/json/stations/search")
                ? new MockResponse().setBody(json)
                : new MockResponse().setResponseCode(503));
    }

    private static JSONArray snapshotRecords(int countries) {
        JSONArray records = new JSONArray();
        for (int i = 0; i < 720; i++) {
            DataRadioStation station = TestUtils.generateFakeRadioStation(i);
            station.StationUuid = snapshotId(i);
            station.Name = "Offline refresh " + i;
            station.StreamUrl = "https://radio.example.org/stream/" + i;
            int country = i % countries;
            station.CountryCode = "" + (char) ('A' + country / 26) + (char) ('A' + country % 26);
            records.put(station.toJson());
        }
        return records;
    }

    private static String snapshotId(int index) {
        return new UUID(173, index).toString();
    }

    private static Response response(okhttp3.Request request, int code, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Test response")
                .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
    }
}
