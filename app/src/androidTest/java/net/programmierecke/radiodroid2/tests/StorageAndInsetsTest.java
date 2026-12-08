package net.programmierecke.radiodroid2.tests;

import android.net.Uri;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.UiDevice;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.FavouriteManager;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class StorageAndInsetsTest {
    @Rule
    public ActivityTestRule<ActivityMain> activityRule = new ActivityTestRule<>(ActivityMain.class);

    @Test
    public void favoritesPlaylistRoundTripsWithoutDirectoryLookup() throws Exception {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        FavouriteManager favorites = app.getFavouriteManager();
        DataRadioStation station = new DataRadioStation();
        station.StationUuid = UUID.randomUUID().toString();
        station.Name = "Émission de test";
        station.StreamUrl = "https://example.test/radio.mp3";
        station.TagsAll = "";

        File file = File.createTempFile("radiodroid-playlist-", ".m3u", app.getCacheDir());
        Uri uri = Uri.fromFile(file);
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        runner.setCustomRequestDispatcher(path -> {
            if (path.startsWith("/json/stations/byuuid")) {
                throw new AssertionError("A playlist with saved stream URLs should restore locally");
            }
            return null;
        });
        try {
            onMain(() -> {
                favorites.add(station);
                favorites.exportPlaylist(uri);
                favorites.remove(station.StationUuid);
                favorites.importPlaylist(uri);
            });
            AtomicReference<DataRadioStation> restored = new AtomicReference<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (restored.get() == null && System.nanoTime() < deadline) {
                onMain(() -> restored.set(favorites.getById(station.StationUuid)));
                Thread.sleep(100);
            }
            assertNotNull(restored.get());
            assertEquals(station.Name, restored.get().Name);
            assertEquals(station.StreamUrl, restored.get().StreamUrl);
        } finally {
            runner.setCustomRequestDispatcher(null);
            onMain(() -> favorites.remove(station.StationUuid));
            file.delete();
        }
    }

    @Test
    public void playerAndToolbarStayInsideSystemInsets() {
        onMain(() -> {
            ActivityMain activity = activityRule.getActivity();
            View root = activity.findViewById(R.id.main_content);
            WindowInsetsCompat windowInsets = ViewCompat.getRootWindowInsets(root);
            assertNotNull(windowInsets);
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            assertTrue(root.getPaddingTop() >= bars.top);
            assertTrue(root.getPaddingBottom() >= bars.bottom);
            assertTrue(root.getPaddingLeft() >= bars.left);
            assertTrue(root.getPaddingRight() >= bars.right);

            int[] toolbar = new int[2];
            activity.findViewById(R.id.my_awesome_toolbar).getLocationInWindow(toolbar);
            assertTrue(toolbar[1] >= bars.top);
            View navigation = activity.findViewById(R.id.bottom_navigation);
            if (navigation.getVisibility() == View.VISIBLE) {
                int[] position = new int[2];
                navigation.getLocationInWindow(position);
                assertTrue(position[1] + navigation.getHeight() <= root.getHeight() - bars.bottom);
            }
        });
    }

    @Test
    public void systemBackCollapsesExpandedPlayer() throws InterruptedException {
        AtomicInteger state = new AtomicInteger();
        onMain(() -> activityRule.getActivity().toggleBottomSheetState());
        awaitSheetState(state, BottomSheetBehavior.STATE_EXPANDED);
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack();
        awaitSheetState(state, BottomSheetBehavior.STATE_COLLAPSED);
    }

    private void awaitSheetState(AtomicInteger state, int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        do {
            onMain(() -> state.set(BottomSheetBehavior.from(
                    activityRule.getActivity().findViewById(R.id.bottom_sheet)).getState()));
            if (state.get() == expected) {
                return;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        assertEquals(expected, state.get());
    }

    private static void onMain(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }
}
