package net.programmierecke.radiodroid2;

import android.os.SystemClock;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.tests.CustomTestRunner;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;
import net.programmierecke.radiodroid2.tests.utils.http.IcyStreamGenerator;

import org.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.SocketPolicy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class FavouritesRecoveryTest {
    @Rule
    public ActivityTestRule<ActivityMain> activity = new ActivityTestRule<>(ActivityMain.class);

    private final CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
    private final UiDevice ui = UiDevice.getInstance(runner);
    private FavouriteManager favourites;
    private List<DataRadioStation> originalFavourites;
    private String originalMirror;
    private String[] originalMirrors;

    @Before
    public void isolateFavourites() {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        favourites = app.getFavouriteManager();
        originalMirror = RadioBrowserServerManager.currentServer;
        originalMirrors = RadioBrowserServerManager.serverList;
        RadioBrowserServerManager.serverList = new String[]{"first.api.radio-browser.info", "second.api.radio-browser.info"};
        RadioBrowserServerManager.setCurrentServer(RadioBrowserServerManager.serverList[0]);
        onMain(() -> {
            originalFavourites = new ArrayList<>(favourites.getList());
            favourites.clear();
        });
    }

    @After
    public void restoreFavourites() {
        runner.setCustomRequestDispatcher(null);
        RadioBrowserServerManager.serverList = originalMirrors;
        RadioBrowserServerManager.setCurrentServer(originalMirror);
        onMain(() -> {
            PlayerServiceUtil.stop();
            favourites.clear();
            favourites.addMultiple(originalFavourites);
        });
    }

    @Test
    public void skipsMissingAndBrokenStreamsInBothDirectionsAndRestoresWhenNonePlay() throws Exception {
        DataRadioStation first = station("First working favourite", "http://127.0.0.1/first.mp3", true);
        DataRadioStation missing = station("Favourite with no stream", "", true);
        DataRadioStation broken = station("Favourite with HTTP 410", "http://127.0.0.1/gone.mp3", true);
        DataRadioStation privateStation = station("Private working favourite", "http://127.0.0.1/private.mp3", false);
        DataRadioStation stalled = station("Unresponsive stream", "http://127.0.0.1/stalled.mp3", false);
        AtomicInteger goneRequests = new AtomicInteger();
        AtomicInteger stalledRequests = new AtomicInteger();

        runner.setCustomRequestDispatcher(path -> {
            if (path.startsWith("/json/url/")) {
                return new MockResponse().setBody("{\"ok\":\"false\"}");
            }
            if (path.equals("/gone.mp3")) {
                goneRequests.incrementAndGet();
                return new MockResponse().setResponseCode(410);
            }
            if (path.equals("/stalled.mp3")) {
                stalledRequests.incrementAndGet();
                return new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE);
            }
            if (path.equals("/first.mp3") || path.equals("/private.mp3")) {
                return IcyStreamGenerator.generateIcyStream(getClass(), "/test.mp3", "Favourite radio");
            }
            return null;
        });

        onMain(() -> {
            for (DataRadioStation station : Arrays.asList(first, missing, broken, privateStation)) favourites.add(station);
        });
        await("Playback service binds", PlayerServiceUtil::isServiceBound);
        onMain(() -> PlayerServiceUtil.play(first));
        awaitPlaying(first);
        onMain(PlayerServiceUtil::skipToNext);
        awaitPlaying(privateStation);
        onMain(PlayerServiceUtil::skipToPrevious);
        awaitPlaying(first);
        assertTrue("The player attempted the stale stream in both directions", goneRequests.get() >= 2);

        int before = goneRequests.get();
        onMain(() -> {
            favourites.remove(privateStation.StationUuid);
            PlayerServiceUtil.skipToNext();
        });
        await("The stale stream was attempted again", () -> goneRequests.get() > before);
        awaitPlaying(first);

        onMain(() -> {
            favourites.add(stalled);
            favourites.add(privateStation);
            PlayerServiceUtil.skipToNext();
        });
        awaitPlaying(privateStation);
        assertTrue("The next station played after a stalled stream", stalledRequests.get() > 0);
        onMain(PlayerServiceUtil::stop);
        await("Stop still responds after recovery", () -> PlayerServiceUtil.getPlayerState() == PlayState.Idle);
    }

    @Test
    public void offersConfirmedMissingDirectoryFavouritesAndKeepsPrivateAndUnverifiedEntries() throws Exception {
        DataRadioStation missing = station("Missing public favourite", "http://127.0.0.1/public.mp3", true);
        DataRadioStation available = station("Directory favourite still listed", "http://127.0.0.1/available.mp3", true);
        DataRadioStation privateStation = new DataRadioStation();
        privateStation.Name = "Imported private favourite";
        privateStation.StationUuid = "local:" + UUID.randomUUID();
        privateStation.StreamUrl = "http://127.0.0.1/private.mp3";
        DataRadioStation unverified = station("Imported station with a UUID", "http://127.0.0.1/unverified.mp3", false);
        unverified.StationUuid = UUID.randomUUID().toString();
        privateStation.DeletedOnServer = true;
        DataRadioStation restoredPrivateStation = DataRadioStation.DecodeJson(
                new JSONArray().put(privateStation.toJson()).toString()).get(0);
        assertEquals(privateStation.StreamUrl, restoredPrivateStation.StreamUrl);
        assertFalse("Discard a legacy missing label on a private station", restoredPrivateStation.DeletedOnServer);

        onMain(() -> {
            for (DataRadioStation station : Arrays.asList(missing, available, restoredPrivateStation, unverified)) favourites.add(station);
        });
        AtomicBoolean mirrorReady = new AtomicBoolean(false);
        AtomicInteger checks = new AtomicInteger();
        String availableResult = new JSONArray().put(available.toJson()).toString();
        runner.setCustomRequestDispatcher(path -> {
            if (!path.equals("/json/stations/byuuid")) return null;
            if (checks.getAndIncrement() % 2 == 0) return new MockResponse().setBody(availableResult);
            return mirrorReady.get() ? new MockResponse().setBody("[]") : new MockResponse().setResponseCode(503);
        });

        checkDirectory();
        assertFalse(missing.DeletedOnServer);
        assertTrue(favourites.getMissingFavourites().getValue().isEmpty());

        mirrorReady.set(true);
        checkDirectory();
        assertEquals(Arrays.asList(missing), favourites.getMissingFavourites().getValue());
        assertTrue(favourites.has(missing.StationUuid));
        click(By.res("android", "button2"));
        await("The review was closed", () -> favourites.getMissingFavourites().getValue().isEmpty());
        assertTrue(favourites.has(missing.StationUuid));

        checkDirectory();
        UiObject2 remove = ui.wait(Until.findObject(By.res("android", "button1")), 6000);
        assertNotNull(remove);
        assertFalse("Removal requires explicitly selecting a station", remove.isEnabled());
        click(By.text(missing.Name));
        click(By.res("android", "button1"));
        await("The selected directory entry is removed", () -> !favourites.has(missing.StationUuid));
        assertTrue(favourites.has(available.StationUuid));
        assertTrue(favourites.has(privateStation.StationUuid));
        assertTrue(favourites.has(unverified.StationUuid));
        assertFalse(restoredPrivateStation.DeletedOnServer);
        assertFalse(unverified.DeletedOnServer);
    }

    private DataRadioStation station(String name, String url, boolean directoryStation) {
        DataRadioStation station = TestUtils.generateFakeRadioStation(95);
        station.Name = name;
        station.StationUuid = (directoryStation ? "" : "local:") + UUID.randomUUID();
        station.ChangeUuid = directoryStation ? UUID.randomUUID().toString() : "";
        station.StreamUrl = url;
        return station;
    }

    private void checkDirectory() throws InterruptedException {
        onMain(() -> favourites.checkDirectory(true));
        await("The live directory check completed", () -> !favourites.isCheckingDirectory().getValue());
    }

    private void click(BySelector selector) {
        UiObject2 item = ui.wait(Until.findObject(selector), 6000);
        assertNotNull("Missing control: " + selector, item);
        item.click();
    }

    private static void awaitPlaying(DataRadioStation station) throws InterruptedException {
        await(station.Name + " is playing", () -> station.StationUuid.equals(PlayerServiceUtil.getStationId())
                && PlayerServiceUtil.getPlayerState() == PlayState.Playing);
    }

    private static void await(String description, BooleanSupplier condition) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 20000;
        while (!condition.getAsBoolean()) {
            if (SystemClock.elapsedRealtime() >= deadline) throw new AssertionError(description);
            Thread.sleep(50);
        }
    }

    private void onMain(Runnable action) {
        runner.runOnMainSync(action);
    }
}
