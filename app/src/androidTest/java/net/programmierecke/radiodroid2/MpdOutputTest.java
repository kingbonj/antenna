package net.programmierecke.radiodroid2;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.preference.PreferenceManager;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.players.mpd.MPDServerData;
import net.programmierecke.radiodroid2.players.selector.AudioOutputs;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationsFilter;
import net.programmierecke.radiodroid2.tests.CustomTestRunner;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;

import org.json.JSONArray;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.mockwebserver.MockResponse;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class MpdOutputTest {
    @Rule
    public ActivityTestRule<ActivityMain> activity = new ActivityTestRule<>(ActivityMain.class);

    @Test
    public void pickerReportsRejectionAndSkipsWithinDirectorySearch() throws Exception {
        verifySkipping(false);
    }

    @Test
    public void skipsWithinFavorites() throws Exception {
        verifySkipping(true);
    }

    private void verifySkipping(boolean favorites) throws Exception {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        net.programmierecke.radiodroid2.tests.utils.TestUtils.grantReceiverDiscovery(app);
        MPDClient client = app.getMpdClient();
        boolean wasEnabled = client.isMpdEnabled();
        UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        boolean grid = prefs.getBoolean("icons_only_favorites_style", false);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (ServerSocket socket = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            AtomicBoolean reject = new AtomicBoolean(true);
            AtomicBoolean playing = new AtomicBoolean();
            worker.execute(() -> runServer(socket, reject, playing));
            MPDServerData receiver = new MPDServerData("MPD Test Receiver", "127.0.0.1", socket.getLocalPort(), "");
            String token = "MPD" + UUID.randomUUID().toString().substring(0, 6);
            DataRadioStation station = station(85, token + " First", "first");
            DataRadioStation unavailable = station(86, token + " Unavailable", "unavailable");
            DataRadioStation next = station(87, token + " Next", "next");
            String searchResults = new JSONArray().put(station.toJson()).put(unavailable.toJson())
                    .put(next.toJson()).toString();
            runner.setCustomRequestDispatcher(path -> path.equals("/json/stations/byname/" + token.toLowerCase(Locale.ROOT))
                    ? new MockResponse().setBody(searchResults) : null);

            try {
                onMain(() -> {
                    client.setMPDEnabled(true);
                    client.getMpdServersRepository().addServer(receiver);
                    if (favorites) {
                        prefs.edit().putBoolean("icons_only_favorites_style", false).apply();
                        app.getFavouriteManager().addMultiple(Arrays.asList(station, unavailable, next));
                    }
                });
                if (favorites) {
                    UiObject2 favoriteTab = ui.wait(Until.findObject(By.res(
                            app.getPackageName(), "nav_item_starred")), 8000);
                    assertNotNull(favoriteTab);
                    favoriteTab.click();
                    onMain(() -> {
                        activity.getActivity().getSupportFragmentManager().executePendingTransactions();
                        activity.getActivity().SearchStations(token);
                    });
                } else {
                    onMain(() -> activity.getActivity().Search(StationsFilter.SearchStyle.ByName, token));
                }
                UiObject2 first = ui.wait(Until.findObject(By.text(station.Name)), 8000);
                assertNotNull(first);
                first.click();
                tapReceiver(ui, receiver.name);
                assertTrue(ui.wait(Until.hasObject(By.text("Could not play on " + receiver.name + ".")), 8000));
                assertTrue(ui.hasObject(By.text("Active output · This device")));
                reject.set(false);
                tapReceiver(ui, receiver.name);
                assertTrue(ui.wait(Until.hasObject(By.text("Active output · " + receiver.name)), 8000));
                assertTrue(playing.get());
                ui.pressBack();
                UiObject2 mini = ui.wait(Until.findObject(By.res(app.getPackageName(),
                        "textViewStationName").text(station.Name)), 8000);
                assertNotNull(mini);
                mini.click();
                UiObject2 nextButton = ui.wait(Until.findObject(By.res(app.getPackageName(),
                        "buttonNext").enabled(true)), 8000);
                assertNotNull(nextButton);
                nextButton.click();
                assertTrue(ui.wait(Until.hasObject(By.res(app.getPackageName(),
                        "nowPlayingStation").text(next.Name)), 8000));
                UiObject2 prevButton = ui.wait(Until.findObject(By.res(app.getPackageName(),
                        "buttonPrev").enabled(true)), 8000);
                assertNotNull(prevButton);
                prevButton.click();
                assertTrue(ui.wait(Until.hasObject(By.res(app.getPackageName(),
                        "nowPlayingStation").text(station.Name)), 8000));
            } finally {
                onMain(() -> {
                    AudioOutputs.stopActiveMpd(app);
                    client.getMpdServersRepository().removeServer(receiver);
                    app.getHistoryManager().remove(station.StationUuid);
                    app.getHistoryManager().remove(next.StationUuid);
                    app.getFavouriteManager().remove(station.StationUuid);
                    app.getFavouriteManager().remove(unavailable.StationUuid);
                    app.getFavouriteManager().remove(next.StationUuid);
                    client.setMPDEnabled(wasEnabled);
                    prefs.edit().putBoolean("icons_only_favorites_style", grid).apply();
                });
                runner.setCustomRequestDispatcher(null);
            }
        } finally {
            worker.shutdownNow();
        }
    }

    private static DataRadioStation station(int number, String name, String path) {
        DataRadioStation station = TestUtils.generateFakeRadioStation(number);
        station.StationUuid = DataRadioStation.LOCAL_STATION_PREFIX + UUID.randomUUID();
        station.Name = name;
        station.StreamUrl = "https://example.org/" + path + ".mp3";
        return station;
    }

    private static void tapReceiver(UiDevice ui, String name) {
        UiObject2 button = ui.wait(Until.findObject(By.desc("Play on " + name).enabled(true)), 8000);
        assertNotNull(button);
        button.click();
    }

    private static void runServer(ServerSocket server, AtomicBoolean reject, AtomicBoolean playing) {
        while (!server.isClosed()) {
            try (Socket client = server.accept();
                 BufferedReader input = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
                 BufferedWriter output = new BufferedWriter(new OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8))) {
                client.setSoTimeout(3000);
                respond(output, "OK MPD 0.23.0\n");
                boolean grouped = false;
                String command;
                while ((command = input.readLine()) != null) {
                    if (command.equals("command_list_begin")) {
                        grouped = true;
                    } else if (command.equals("command_list_end")) {
                        grouped = false;
                        respond(output, status(playing.get()));
                    } else if (command.startsWith("addid ")) {
                        boolean rejected = reject.get() || command.contains("/unavailable.mp3");
                        respond(output, rejected ? "ACK [50@0] {addid} Rejected URL\n" : "Id: 1\nOK\n");
                    } else if (command.startsWith("playid ")) {
                        playing.set(true);
                    } else if (command.equals("stop")) {
                        playing.set(false);
                    } else if (!grouped) {
                        respond(output, command.equals("status") ? status(playing.get()) : "OK\n");
                    }
                }
            } catch (IOException ignored) {
                // Status checks and user commands reconnect independently.
            }
        }
    }

    private static String status(boolean playing) {
        return "volume: 40\nstate: " + (playing ? "play" : "stop") + "\nOK\n";
    }

    private static void respond(BufferedWriter writer, String reply) throws IOException {
        writer.write(reply);
        writer.flush();
    }

    private static void onMain(Runnable block) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block);
    }
}
