package net.programmierecke.radiodroid2.tests;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Build;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.UiDevice;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.alarm.AlarmReceiver;
import net.programmierecke.radiodroid2.alarm.RadioAlarmManager;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;
import net.programmierecke.radiodroid2.tests.utils.http.IcyStreamGenerator;
import net.programmierecke.radiodroid2.tests.utils.http.MockHttpDispatcher;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.mockwebserver.MockResponse;
import okio.Buffer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class MediaLibraryPlaybackTest {
    @Rule
    public ActivityTestRule<ActivityMain> activityRule = new ActivityTestRule<>(ActivityMain.class);

    @Test
    public void platformBrowserCanPlayAndControlFavoriteStations() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        onMain(() -> TestUtils.populateFavourites(context, 2));

        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        AtomicBoolean slowResponse = new AtomicBoolean(false);
        runner.setCustomRequestDispatcher(path -> {
            if (!MockHttpDispatcher.isAudioRequest.compatible(path)) return null;
            MockResponse response = IcyStreamGenerator.generateIcyStream(getClass(), "/test.mp3", "Test Artist - Test Track")
                    .throttleBody(4096, 100, TimeUnit.MILLISECONDS);
            if (slowResponse.get()) response.setHeadersDelay(1600, TimeUnit.MILLISECONDS);
            return response;
        });

        MediaBrowser browser = connectBrowser(context);
        try {
            CompletableFuture<List<MediaBrowser.MediaItem>> root = new CompletableFuture<>();
            onMain(() -> subscribe(browser, browser.getRoot(), root));
            String favorites = root.get(10, TimeUnit.SECONDS).stream()
                    .filter(item -> context.getString(R.string.nav_item_starred)
                            .contentEquals(item.getDescription().getTitle()))
                    .findFirst().orElseThrow(AssertionError::new).getMediaId();
            CompletableFuture<List<MediaBrowser.MediaItem>> stations = new CompletableFuture<>();
            onMain(() -> subscribe(browser, favorites, stations));
            List<MediaBrowser.MediaItem> items = stations.get(10, TimeUnit.SECONDS);
            assertEquals(2, items.size());
            assertTrue(items.get(0).isPlayable());

            MediaController controller = new MediaController(context, browser.getSessionToken());
            MediaController.TransportControls controls = controller.getTransportControls();
            String firstStation = items.get(0).getDescription().getTitle().toString();
            String secondStation = items.get(1).getDescription().getTitle().toString();

            controls.playFromMediaId(items.get(0).getMediaId(), null);
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, firstStation);
            assertEquals("Test Track", controller.getMetadata().getString(MediaMetadata.METADATA_KEY_TITLE));
            assertEquals("Test Artist", controller.getMetadata().getString(MediaMetadata.METADATA_KEY_ARTIST));
            awaitForegroundService(context);
            verifyBackgroundPlayback(context, controller, firstStation);
            slowResponse.set(true);
            controls.skipToNext();
            awaitPlayback(controller, PlaybackState.STATE_BUFFERING, firstStation);
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, secondStation);
            slowResponse.set(false);
            controls.pause();
            awaitPlayback(controller, PlaybackState.STATE_PAUSED, secondStation);
            controls.play();
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, secondStation);
            controls.stop();
            awaitPlayback(controller, PlaybackState.STATE_NONE, null);
        } finally {
            runner.setCustomRequestDispatcher(null);
            onMain(browser::disconnect);
        }
        awaitPlaybackServiceStopped(context);
    }

    @Test
    public void brokenStreamReleasesBackgroundService() throws Exception {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        DataRadioStation station = TestUtils.generateFakeRadioStation(47);
        onMain(() -> app.getFavouriteManager().add(station));
        CompletableFuture<Void> attempted = new CompletableFuture<>();
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        runner.setCustomRequestDispatcher(path -> {
            if (MockHttpDispatcher.isStationUrlRequest.compatible(path)) {
                return new MockResponse().setBody("{\"url\":\"http://127.0.0.1/missing.mp3\"}");
            }
            if ("/missing.mp3".equals(path)) {
                attempted.complete(null);
                return new MockResponse().setHeadersDelay(500, TimeUnit.MILLISECONDS).setResponseCode(410);
            }
            return null;
        });
        MediaBrowser browser = connectBrowser(app);
        try {
            MediaController controller = new MediaController(app, browser.getSessionToken());
            controller.getTransportControls().playFromMediaId(station.StationUuid, null);
            attempted.get(10, TimeUnit.SECONDS);
            UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressHome();
            awaitPlayback(controller, PlaybackState.STATE_NONE, null);
        } finally {
            runner.setCustomRequestDispatcher(null);
            onMain(browser::disconnect);
        }
        awaitPlaybackServiceStopped(app);
    }

    private static void awaitPlaybackServiceStopped(Context context) throws InterruptedException {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        do {
            if (manager.getRunningServices(Integer.MAX_VALUE).stream().noneMatch(
                    service -> PlayerService.class.getName().equals(service.service.getClassName()))) return;
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Stopped playback service survived the last controller disconnect");
    }

    private static void verifyBackgroundPlayback(Context context, MediaController controller, String station)
            throws Exception {
        UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        device.pressHome();
        if ("true".equals(InstrumentationRegistry.getArguments().getString("open_maps"))) {
            String launch = device.executeShellCommand("am start -W -a android.intent.action.MAIN "
                    + "-c android.intent.category.LAUNCHER -p com.google.android.apps.maps");
            assertTrue("Google Maps opened: " + launch, launch.contains("Status: ok"));
        }
        awaitPlayback(controller, PlaybackState.STATE_PLAYING, station);
        AudioManager audio = context.getSystemService(AudioManager.class);
        assertTrue("Radio is audible with another app in front", audio.isMusicActive());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            verifyNavigationFocus(audio, controller, station, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                    PlaybackState.STATE_PLAYING);
            verifyNavigationFocus(audio, controller, station, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                    PlaybackState.STATE_PAUSED);
        }
        if ("true".equals(InstrumentationRegistry.getArguments().getString("lock_screen"))) {
            device.sleep();
            try {
                assertTrue("The screen is off", !device.isScreenOn());
                awaitPlayback(controller, PlaybackState.STATE_PLAYING, station);
                assertTrue("Radio is audible with the screen off", audio.isMusicActive());
            } finally {
                device.wakeUp();
                device.executeShellCommand("wm dismiss-keyguard");
            }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private static void verifyNavigationFocus(AudioManager audio, MediaController controller, String station,
                                              int focusGain, int expectedState) throws InterruptedException {
        AudioFocusRequest guidance = new AudioFocusRequest.Builder(focusGain)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setOnAudioFocusChangeListener(change -> {})
                .build();
        assertEquals("The navigation focus request was granted",
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED, audio.requestAudioFocus(guidance));
        try {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            awaitPlayback(controller, expectedState, station);
        } finally {
            audio.abandonAudioFocusRequest(guidance);
        }
        awaitPlayback(controller, PlaybackState.STATE_PLAYING, station);
    }

    @Test
    public void scheduledAlarmStartsForegroundPlaybackWithActivityClosed() throws Exception {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        RadioAlarmManager radioAlarms = app.getAlarmManager();
        AlarmManager systemAlarms = app.getSystemService(AlarmManager.class);
        int[] id = new int[1];
        onMain(() -> {
            radioAlarms.add(TestUtils.generateFakeRadioStation(42), 0, 0);
            id[0] = radioAlarms.getList()[radioAlarms.getList().length - 1].id;
        });
        Intent intent = new Intent(app, AlarmReceiver.class).putExtra("id", id[0]);
        PendingIntent alarm = PendingIntent.getBroadcast(app, id[0], intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        activityRule.finishActivity();

        try {
            systemAlarms.setAlarmClock(new AlarmManager.AlarmClockInfo(
                    System.currentTimeMillis() + 1500, alarm), alarm);
            awaitForegroundService(app);
            MediaBrowser browser = connectBrowser(app);
            try {
                MediaController controller = new MediaController(app, browser.getSessionToken());
                awaitPlayback(controller, PlaybackState.STATE_PLAYING, TestUtils.getFakeRadioStationName(42));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    awaitAudioUsage(app, AudioAttributes.USAGE_ALARM);
                }
                controller.getTransportControls().stop();
                awaitPlayback(controller, PlaybackState.STATE_NONE, null);
            } finally {
                onMain(browser::disconnect);
            }
        } finally {
            onMain(() -> radioAlarms.remove(id[0]));
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private static void awaitAudioUsage(Context context, int usage) throws InterruptedException {
        AudioManager audio = context.getSystemService(AudioManager.class);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            for (AudioPlaybackConfiguration config : audio.getActivePlaybackConfigurations()) {
                if (config.getAudioAttributes().getUsage() == usage) {
                    return;
                }
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Expected active audio with usage " + usage);
    }

    @Test
    public void playsProgressiveAac() throws Exception {
        playTestStream("test.aac", "/test.aac", "audio/aac", false, true);
    }

    @Test
    public void playsHlsWithAacTransportStream() throws Exception {
        playTestStream("test.m3u8", "/test.ts", "video/mp2t", true, true);
    }

    @Test
    public void playsSavedStreamWhenDirectoryFails() throws Exception {
        playTestStream("test.aac", "/test.aac", "audio/aac", false, false);
    }

    private void playTestStream(String urlPath, String audioResource, String contentType,
                                boolean hls, boolean directoryAvailable)
            throws Exception {
        Buffer audio;
        try (InputStream resource = getClass().getResourceAsStream(audioResource)) {
            audio = new Buffer().readFrom(resource);
        }
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        DataRadioStation station = TestUtils.generateFakeRadioStation(37);
        if (!directoryAvailable) {
            station.StreamUrl = "http://127.0.0.1/" + urlPath;
        }
        onMain(() -> app.getFavouriteManager().add(station));
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        runner.setCustomRequestDispatcher(path -> {
            if (MockHttpDispatcher.isStationUrlRequest.compatible(path)) {
                if (!directoryAvailable) {
                    return new MockResponse().setResponseCode(503);
                }
                return new MockResponse().setBody("{\"url\":\"http://127.0.0.1/" + urlPath + "\"}");
            }
            if (hls && path.equals("/" + urlPath)) {
                return new MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl")
                        .setBody("#EXTM3U\n#EXT-X-TARGETDURATION:13\n#EXTINF:12,\ntest.ts\n#EXT-X-ENDLIST\n");
            }
            if (path.equals(audioResource)) {
                return new MockResponse().setHeader("Content-Type", contentType).setBody(audio.clone());
            }
            return null;
        });
        MediaBrowser browser = connectBrowser(app);
        try {
            MediaController controller = new MediaController(app, browser.getSessionToken());
            MediaController.TransportControls controls = controller.getTransportControls();
            controls.playFromMediaId(station.StationUuid, null);
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, station.Name);
            AudioManager audioManager = app.getSystemService(AudioManager.class);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!audioManager.isMusicActive() && System.nanoTime() < deadline) {
                Thread.sleep(100);
            }
            assertTrue("The stream reached the audio output", audioManager.isMusicActive());
            if (hls) {
                // The fixture has an ENDLIST. Let it finish with Antenna in the background.
                UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressHome();
            } else {
                controls.stop();
            }
            awaitPlayback(controller, PlaybackState.STATE_NONE, null);
        } finally {
            runner.setCustomRequestDispatcher(null);
            onMain(() -> {
                browser.disconnect();
                app.getFavouriteManager().remove(station.StationUuid);
            });
        }
        if (hls) awaitPlaybackServiceStopped(app);
    }

    static MediaBrowser connectBrowser(Context context) throws Exception {
        CompletableFuture<Void> connected = new CompletableFuture<>();
        MediaBrowser[] browser = new MediaBrowser[1];
        onMain(() -> {
            browser[0] = new MediaBrowser(context, new ComponentName(context, PlayerService.class),
                    new MediaBrowser.ConnectionCallback() {
                        @Override
                        public void onConnected() {
                            connected.complete(null);
                        }

                        @Override
                        public void onConnectionFailed() {
                            connected.completeExceptionally(new IllegalStateException("Browser connection rejected"));
                        }
                    }, null);
            browser[0].connect();
        });
        connected.get(10, TimeUnit.SECONDS);
        return browser[0];
    }

    static void awaitForegroundService(Context context) throws InterruptedException {
        ActivityManager manager = context.getSystemService(ActivityManager.class);
        ComponentName component = new ComponentName(context, PlayerService.class);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        do {
            for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(10)) {
                if (component.equals(service.service) && service.foreground) {
                    return;
                }
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Playback service did not enter the foreground");
    }

    static void subscribe(MediaBrowser browser, String parentId,
            CompletableFuture<List<MediaBrowser.MediaItem>> result) {
        browser.subscribe(parentId, new MediaBrowser.SubscriptionCallback() {
            @Override
            public void onChildrenLoaded(String parent, List<MediaBrowser.MediaItem> children) {
                result.complete(children);
            }

            @Override
            public void onError(String parent) {
                result.completeExceptionally(new IllegalStateException("Cannot browse " + parent));
            }
        });
    }

    static void awaitPlayback(MediaController controller, int expectedState, String station)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        PlaybackState state;
        MediaMetadata metadata;
        do {
            state = controller.getPlaybackState();
            metadata = controller.getMetadata();
            if (state != null && state.getState() == expectedState
                    && (station == null || metadata != null
                    && station.equals(metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)))) {
                return;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Expected playback state " + expectedState + " for " + station
                + " but got " + state + " with "
                + (metadata == null ? null : metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)));
    }

    static void onMain(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }
}
