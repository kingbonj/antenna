package net.programmierecke.radiodroid2.tests;

import android.content.ComponentName;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.KeyEvent;

import androidx.media3.common.Player;
import androidx.media3.session.SessionToken;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;
import net.programmierecke.radiodroid2.tests.utils.http.IcyStreamGenerator;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.google.common.util.concurrent.ListenableFuture;

import static net.programmierecke.radiodroid2.tests.MediaLibraryPlaybackTest.awaitForegroundService;
import static net.programmierecke.radiodroid2.tests.MediaLibraryPlaybackTest.awaitPlayback;
import static net.programmierecke.radiodroid2.tests.MediaLibraryPlaybackTest.connectBrowser;
import static net.programmierecke.radiodroid2.tests.MediaLibraryPlaybackTest.onMain;
import static net.programmierecke.radiodroid2.tests.MediaLibraryPlaybackTest.subscribe;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class CarMediaServiceTest {
    @Test
    public void browsesAndPlaysVoiceRequestsBeforeOpeningThePhoneUi() throws Exception {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        List<DataRadioStation> savedFavourites = new ArrayList<>();
        List<DataRadioStation> savedHistory = new ArrayList<>();
        DataRadioStation first = station("Car Test Alpha", "car-alpha");
        DataRadioStation second = station("Car Test Bravo", "car-bravo");
        runner.setCustomRequestDispatcher(path -> path.equals("/car-alpha.mp3") || path.equals("/car-bravo.mp3")
                ? IcyStreamGenerator.generateIcyStream(getClass(), "/test.mp3", "Car test stream") : null);

        onMain(() -> {
            PlayerServiceUtil.shutdownService();
            assertFalse(PlayerServiceUtil.isServiceBound());
            assertPhoneUiClosed();
            savedFavourites.addAll(app.getFavouriteManager().getList());
            savedHistory.addAll(app.getHistoryManager().getList());
            app.getFavouriteManager().clear();
            app.getHistoryManager().clear();
            app.getFavouriteManager().add(first);
            app.getFavouriteManager().add(second);
        });
        MediaBrowser browser = null;
        try {
            final MediaBrowser connected = connectBrowser(app);
            browser = connected;
            CompletableFuture<List<MediaBrowser.MediaItem>> root = new CompletableFuture<>();
            onMain(() -> subscribe(connected, connected.getRoot(), root));
            List<MediaBrowser.MediaItem> folders = root.get(10, TimeUnit.SECONDS);
            assertEquals(2, folders.size());
            assertTrue(folders.stream().allMatch(MediaBrowser.MediaItem::isBrowsable));
            String favourites = folders.stream().filter(item -> app.getString(R.string.nav_item_starred)
                    .contentEquals(item.getDescription().getTitle())).findFirst().orElseThrow(AssertionError::new).getMediaId();
            CompletableFuture<List<MediaBrowser.MediaItem>> stations = new CompletableFuture<>();
            onMain(() -> subscribe(connected, favourites, stations));
            assertEquals(2, stations.get(10, TimeUnit.SECONDS).size());

            MediaController controller = new MediaController(app, connected.getSessionToken());
            MediaController.TransportControls controls = controller.getTransportControls();
            controls.playFromSearch("", null);
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, first.Name);
            awaitForegroundService(app);

            Bundle queryExtras = new Bundle();
            queryExtras.putString(MediaStore.EXTRA_MEDIA_TITLE, second.Name);
            controls.playFromSearch("play the station", queryExtras);
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, second.Name);
            assertTrue((controller.getPlaybackState().getActions() & PlaybackState.ACTION_SKIP_TO_NEXT) != 0);
            assertTrue((controller.getPlaybackState().getActions() & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0);
            assertEquals(2, controller.getQueue().size());
            controls.skipToNext();
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, first.Name);
            controls.skipToPrevious();
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, second.Name);

            controller.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT));
            controller.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT));
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, first.Name);
            controller.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS));
            controller.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS));
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, second.Name);

            AtomicReference<ListenableFuture<androidx.media3.session.MediaController>> future = new AtomicReference<>();
            onMain(() -> future.set(new androidx.media3.session.MediaController.Builder(app,
                    new SessionToken(app, new ComponentName(app, PlayerService.class))).buildAsync()));
            try {
                androidx.media3.session.MediaController modern = future.get().get(10, TimeUnit.SECONDS);
                onMain(() -> {
                    assertEquals(2, modern.getMediaItemCount());
                    assertTrue(modern.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT));
                    assertTrue(modern.hasNextMediaItem());
                    modern.seekToNext();
                });
                awaitPlayback(controller, PlaybackState.STATE_PLAYING, first.Name);
                onMain(() -> {
                    assertTrue(modern.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS));
                    assertTrue(modern.hasPreviousMediaItem());
                    modern.seekToPrevious();
                });
                awaitPlayback(controller, PlaybackState.STATE_PLAYING, second.Name);
            } finally {
                onMain(() -> androidx.media3.session.MediaController.releaseFuture(future.get()));
            }

            controls.playFromSearch(second.Name + " on Antenna", null);
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, second.Name);
            controls.pause();
            awaitPlayback(controller, PlaybackState.STATE_PAUSED, second.Name);
            controls.play();
            awaitPlayback(controller, PlaybackState.STATE_PLAYING, second.Name);
            controls.stop();
            awaitPlayback(controller, PlaybackState.STATE_NONE, null);
            onMain(CarMediaServiceTest::assertPhoneUiClosed);
        } finally {
            if (browser != null) onMain(browser::disconnect);
            runner.setCustomRequestDispatcher(null);
            onMain(() -> {
                PlayerServiceUtil.stop();
                PlayerServiceUtil.shutdownService();
                app.getFavouriteManager().clear();
                app.getFavouriteManager().addMultiple(savedFavourites);
                app.getHistoryManager().clear();
                app.getHistoryManager().addMultiple(savedHistory);
            });
        }
    }

    private static DataRadioStation station(String name, String stream) {
        DataRadioStation station = TestUtils.generateFakeRadioStation(18);
        station.StationUuid = DataRadioStation.LOCAL_STATION_PREFIX + UUID.randomUUID();
        station.Name = name;
        station.StreamUrl = "http://127.0.0.1/" + stream + ".mp3";
        return station;
    }

    private static void assertPhoneUiClosed() {
        for (Stage stage : Stage.values()) {
            if (stage == Stage.DESTROYED) continue;
            assertTrue(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).stream()
                    .noneMatch(ActivityMain.class::isInstance));
        }
    }
}
