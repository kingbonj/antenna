package net.programmierecke.radiodroid2;

import android.content.ComponentName;
import android.media.AudioManager;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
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
import net.programmierecke.radiodroid2.players.dlna.DlnaDiscovery;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.tests.CustomTestRunner;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;
import net.programmierecke.radiodroid2.tests.utils.http.IcyStreamGenerator;
import net.programmierecke.radiodroid2.tests.utils.http.MockHttpDispatcher;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class DlnaOutputTest {
    private static final String RECEIVER = "Living Room Renderer";
    private static final String ID = "uuid:9c957996-a190-4cb8-b038-982c67b806fd";
    private static final String TEST_STATION_ID = "b6ff84d2-06a3-4972-8a32-e3493763c69d";

    @Rule
    public ActivityTestRule<ActivityMain> activity = new ActivityTestRule<>(ActivityMain.class);

    @Test
    public void transfersThroughOutputPickerAndReturnsToPhone() throws Exception {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        net.programmierecke.radiodroid2.tests.utils.TestUtils.grantReceiverDiscovery(app);
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        UiDevice ui = UiDevice.getInstance(runner);
        DlnaDiscovery originalDiscovery = app.getDlnaDiscovery();
        ExecutorService discoveryThread = Executors.newSingleThreadExecutor();
        DataRadioStation station = TestUtils.generateFakeRadioStation(89);
        station.StationUuid = TEST_STATION_ID;
        station.Name = "DLNA Test Station";
        AtomicReference<MediaBrowser> browser = new AtomicReference<>();
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        try (MockWebServer receiver = new MockWebServer();
             DatagramSocket ssdp = new DatagramSocket(0, loopback)) {
            receiver.start(loopback, 0);
            String receiverUrl = "http://" + loopback.getHostAddress() + ":" + receiver.getPort();
            String streamUrl = receiverUrl + "/audio.mp3";
            FakeRenderer fake = new FakeRenderer(streamUrl);
            receiver.setDispatcher(fake);
            CompletableFuture<String> search = new CompletableFuture<>();
            discoveryThread.execute(() -> respondToSearch(ssdp, receiverUrl + "/device.xml", search));
            app.setDlnaDiscoveryForTests(new DlnaDiscovery(new InetSocketAddress(loopback, ssdp.getLocalPort())));
            runner.setCustomRequestDispatcher(path -> MockHttpDispatcher.isStationUrlRequest.compatible(path)
                    ? new MockResponse().setBody("{\"url\":\"" + streamUrl + "\"}") : null);

            await("local playback service", PlayerServiceUtil::isServiceBound);
            onMain(() -> {
                app.getFavouriteManager().add(station);
                PlayerServiceUtil.play(station);
            });
            AudioManager audio = app.getSystemService(AudioManager.class);
            await("phone starts playing", () -> PlayerServiceUtil.getPlayerState() == PlayState.Playing
                    && audio.isMusicActive());

            UiObject2 output = ui.findObject(By.res(app.getPackageName(), "action_mpd"));
            if (output == null) {
                click(ui, By.desc("More options"));
                click(ui, By.text("Audio output"));
            } else {
                output.click();
            }
            assertTrue(search.get(8, TimeUnit.SECONDS).contains("urn:schemas-upnp-org:device:MediaRenderer:1"));
            assertNotNull("The discovered renderer appears in Audio output",
                    ui.wait(Until.findObject(By.text(RECEIVER)), 10000));
            assertNotNull(ui.wait(Until.findObject(By.text("Active output · This device")), 5000));

            fake.rejectPlay.set(true);
            click(ui, By.desc("Play on " + RECEIVER));
            fake.awaitAction("Stop");
            assertTrue("A rejected transfer leaves the phone playing", audio.isMusicActive());
            assertNull(PlayerServiceUtil.getDlnaRenderer());
            assertNotNull(ui.wait(Until.findObject(By.text("Could not play on " + RECEIVER + ".")), 5000));

            fake.rejectPlay.set(false);
            click(ui, By.desc("Play on " + RECEIVER));
            await("DLNA playback", () -> PlayerServiceUtil.getDlnaRenderer() != null
                    && PlayerServiceUtil.getPlayerState() == PlayState.Playing);
            assertEquals(ID, PlayerServiceUtil.getDlnaRenderer().id);
            assertNotNull(ui.wait(Until.findObject(By.text("Active output · " + RECEIVER)), 5000));
            assertTrue(fake.receivedStream.get());
            await("phone audio stops after renderer starts", () -> !audio.isMusicActive());

            MediaController controller = connectController(app, browser);
            await("media session is remote", () -> controller.getPlaybackInfo() != null
                    && controller.getPlaybackInfo().getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE);
            controller.getTransportControls().pause();
            fake.awaitAction("Pause");
            await("remote pause", () -> PlayerServiceUtil.getPlayerState() == PlayState.Paused);
            controller.getTransportControls().play();
            fake.awaitAction("Play");
            await("remote resume", () -> PlayerServiceUtil.getPlayerState() == PlayState.Playing);
            controller.setVolumeTo(64, 0);
            fake.awaitAction("SetVolume");

            UiObject2 phone = ui.wait(Until.findObject(By.text("This device")), 10000);
            assertNotNull(phone);
            UiObject2 play = phone.getParent().findObject(By.desc("Play"));
            assertNotNull(play);
            play.click();
            fake.awaitAction("Stop");
            await("playback returns to the phone", () -> PlayerServiceUtil.getDlnaRenderer() == null
                    && PlayerServiceUtil.getPlayerState() == PlayState.Playing && audio.isMusicActive());
            assertNotNull(ui.wait(Until.findObject(By.text("Active output · This device")), 5000));
        } finally {
            app.setDlnaDiscoveryForTests(originalDiscovery);
            discoveryThread.shutdownNow();
            runner.setCustomRequestDispatcher(null);
            onMain(() -> {
                PlayerServiceUtil.stop();
                if (browser.get() != null) browser.get().disconnect();
                app.getFavouriteManager().remove(station.StationUuid);
            });
        }
    }

    private static void respondToSearch(DatagramSocket socket, String location, CompletableFuture<String> search) {
        try {
            while (!socket.isClosed()) {
                byte[] query = new byte[2048];
                DatagramPacket packet = new DatagramPacket(query, query.length);
                socket.receive(packet);
                String message = new String(query, 0, packet.getLength(), StandardCharsets.US_ASCII);
                if (!message.startsWith("M-SEARCH * HTTP/1.1")) continue;
                search.complete(message);
                byte[] reply = ("HTTP/1.1 200 OK\r\nLOCATION: " + location + "\r\n"
                        + "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\nUSN: " + ID + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII);
                socket.send(new DatagramPacket(reply, reply.length, packet.getSocketAddress()));
            }
        } catch (IOException e) {
            if (!socket.isClosed()) search.completeExceptionally(e);
        }
    }

    private static final class FakeRenderer extends Dispatcher {
        private final String streamUrl;
        final AtomicBoolean rejectPlay = new AtomicBoolean();
        final AtomicBoolean receivedStream = new AtomicBoolean();
        final AtomicReference<String> state = new AtomicReference<>("STOPPED");
        final BlockingQueue<String> commands = new LinkedBlockingQueue<>();
        final OkHttpClient client = new OkHttpClient();

        FakeRenderer(String streamUrl) {
            this.streamUrl = streamUrl;
        }

        @Override
        public MockResponse dispatch(RecordedRequest request) {
            String path = request.getPath();
            if ("/device.xml".equals(path)) {
                return new MockResponse().setBody("<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>"
                        + "<deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>"
                        + "<friendlyName>" + RECEIVER + "</friendlyName><UDN>" + ID + "</UDN>"
                        + "<serviceList>" + service("AVTransport", "/transport")
                        + service("RenderingControl", "/rendering") + "</serviceList></device></root>");
            }
            if ("/audio.mp3".equals(path)) {
                return IcyStreamGenerator.generateIcyStream(getClass(), "/test.mp3", "DLNA");
            }
            String header = request.getHeader("SOAPACTION");
            if (header == null) return new MockResponse().setResponseCode(404);
            String action = header.substring(header.indexOf('#') + 1).replace("\"", "");
            switch (action) {
                case "SetAVTransportURI":
                    if (!request.getBody().readUtf8().contains("<CurrentURI>" + streamUrl + "</CurrentURI>")) {
                        return new MockResponse().setResponseCode(500);
                    }
                    break;
                case "Play":
                    if (rejectPlay.get()) return new MockResponse().setResponseCode(500);
                    try (Response response = client.newCall(new Request.Builder().url(streamUrl).build()).execute()) {
                        receivedStream.set(response.isSuccessful() && response.body().byteStream().read() >= 0);
                    } catch (IOException e) {
                        return new MockResponse().setResponseCode(500);
                    }
                    state.set("PLAYING");
                    break;
                case "Pause":
                    state.set("PAUSED_PLAYBACK");
                    break;
                case "Stop":
                    state.set("STOPPED");
                    break;
                case "GetTransportInfo":
                    return soap(action, "<CurrentTransportState>" + state.get() + "</CurrentTransportState>");
                case "GetVolume":
                    return soap(action, "<CurrentVolume>50</CurrentVolume>");
                case "GetMute":
                    return soap(action, "<CurrentMute>0</CurrentMute>");
                case "SetVolume":
                    if (!request.getBody().readUtf8().contains("<DesiredVolume>64</DesiredVolume>")) {
                        return new MockResponse().setResponseCode(500);
                    }
                    break;
                default:
                    return new MockResponse().setResponseCode(500);
            }
            commands.add(action);
            return soap(action, "");
        }

        void awaitAction(String expected) throws InterruptedException {
            long deadline = SystemClock.elapsedRealtime() + 10000;
            do {
                String action = commands.poll(500, TimeUnit.MILLISECONDS);
                if (expected.equals(action)) return;
            } while (SystemClock.elapsedRealtime() < deadline);
            throw new AssertionError("The renderer did not receive " + expected);
        }

        private static String service(String name, String path) {
            return "<service><serviceType>urn:schemas-upnp-org:service:" + name + ":1</serviceType>"
                    + "<controlURL>" + path + "</controlURL></service>";
        }

        private static MockResponse soap(String action, String payload) {
            return new MockResponse().setBody("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\">"
                    + "<s:Body><" + action + "Response>" + payload + "</" + action + "Response></s:Body></s:Envelope>");
        }
    }

    private static MediaController connectController(RadioDroidApp app, AtomicReference<MediaBrowser> browser)
            throws Exception {
        CompletableFuture<Void> connected = new CompletableFuture<>();
        onMain(() -> {
            MediaBrowser connection = new MediaBrowser(app, new ComponentName(app, PlayerService.class),
                    new MediaBrowser.ConnectionCallback() {
                        @Override
                        public void onConnected() {
                            connected.complete(null);
                        }
                    }, null);
            browser.set(connection);
            connection.connect();
        });
        connected.get(10, TimeUnit.SECONDS);
        return new MediaController(app, browser.get().getSessionToken());
    }

    private static void click(UiDevice ui, BySelector selector) {
        UiObject2 item = ui.wait(Until.findObject(selector), 10000);
        assertNotNull("Could not find " + selector, item);
        item.click();
    }

    private static void await(String description, BooleanSupplier condition) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 12000;
        while (!condition.getAsBoolean()) {
            if (SystemClock.elapsedRealtime() >= deadline) throw new AssertionError(description);
            Thread.sleep(100);
        }
    }

    private static void onMain(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }
}
