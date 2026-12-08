package net.programmierecke.radiodroid2;

import android.graphics.Rect;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.Configurator;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.tests.CustomTestRunner;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;
import net.programmierecke.radiodroid2.tests.utils.http.IcyStreamGenerator;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class PictureInPicturePlaybackTest {
    @Rule
    public ActivityTestRule<ActivityMain> activityRule = new ActivityTestRule<>(ActivityMain.class);

    private final CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
    private final UiDevice ui = UiDevice.getInstance(runner);

    @Test
    public void floatingPlayerUsesSystemControlsAndKeepsPlayingWhenClosed() throws Exception {
        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        ActivityMain activity = activityRule.getActivity();
        assumeTrue(PictureInPicturePlayer.isSupported(app));
        DataRadioStation first = createStation("First floating station", "floating-first");
        DataRadioStation second = createStation("Second floating station", "floating-second");
        StationSaveManager queue = new StationSaveManager(app);
        queue.addAll(java.util.Arrays.asList(first, second));
        runner.setCustomRequestDispatcher(path -> {
            if (path.equals("/floating-first.mp3")) {
                return IcyStreamGenerator.generateIcyStream(getClass(), "/test.mp3", "First artist - First track");
            }
            if (path.equals("/floating-second.mp3")) {
                return IcyStreamGenerator.generateIcyStream(getClass(), "/test.mp3", "Second artist - Second track");
            }
            return null;
        });
        AudioManager audio = app.getSystemService(AudioManager.class);
        Configurator uiConfig = Configurator.getInstance();
        long previousIdleTimeout = uiConfig.getWaitForIdleTimeout();
        uiConfig.setWaitForIdleTimeout(250);

        try {
            await("Player service binds", PlayerServiceUtil::isServiceBound);
            onMain(() -> PlayerServiceUtil.play(first));
            await("The first station plays on the phone", audio::isMusicActive);
            onMain(activity::toggleBottomSheetState);
            await("Full player expands", () -> onMainCheck(() -> BottomSheetBehavior.from(
                    activity.findViewById(R.id.bottom_sheet)).getState() == BottomSheetBehavior.STATE_EXPANDED));
            click(By.res(app.getPackageName(), "buttonPictureInPicture"));
            await("Android enters picture-in-picture", () -> onMainCheck(activity::isInPictureInPictureMode));
            awaitCardText(activity, R.id.pip_station, first.Name);
            awaitCardText(activity, R.id.pip_detail, "First artist - First track");
            assertTrue(onMainCheck(() -> activity.findViewById(R.id.main_content).getVisibility() == View.INVISIBLE));

            if ("true".equals(InstrumentationRegistry.getArguments().getString("open_maps"))) {
                String launch = ui.executeShellCommand("am start -W -a android.intent.action.MAIN "
                        + "-c android.intent.category.LAUNCHER -p com.google.android.apps.maps");
                assertTrue(launch, launch.contains("Status: ok"));
            }
            assertTrue(onMainCheck(activity::isInPictureInPictureMode));
            assertTrue(audio.isMusicActive());

            clickPipControl(activity, "(?i)pause");
            await("Pause from the PiP menu", () -> PlayerServiceUtil.getPlayerState() == PlayState.Paused);
            awaitCardText(activity, R.id.pip_detail, app.getString(R.string.pip_paused));
            clickPipControl(activity, "(?i)play");
            await("Resume from the PiP menu", audio::isMusicActive);
            clickPipControl(activity, "(?i)(skip to )?next( station)?");
            awaitCardText(activity, R.id.pip_station, second.Name);
            awaitCardText(activity, R.id.pip_detail, "Second artist - Second track");

            clickPipControl(activity, "(?i)(expand.*|full.?screen|return to full.?screen)");
            await("The full player is restored", () -> onMainCheck(() -> !activity.isInPictureInPictureMode()
                    && activity.findViewById(R.id.main_content).isShown()));
            click(By.res(app.getPackageName(), "buttonPictureInPicture"));
            await("Re-entered picture-in-picture", () -> onMainCheck(activity::isInPictureInPictureMode));
            clickPipControl(activity, "(?i)(close|dismiss)( .*)?");
            await("PiP closes", () -> onMainCheck(() -> !activity.isInPictureInPictureMode() || activity.isDestroyed()));
            assertTrue("Closing PiP leaves radio audio playing", audio.isMusicActive());
            assertEquals(second.StationUuid, PlayerServiceUtil.getStationId());
        } finally {
            uiConfig.setWaitForIdleTimeout(previousIdleTimeout);
            runner.setCustomRequestDispatcher(null);
            onMain(PlayerServiceUtil::stop);
        }
    }

    private static DataRadioStation createStation(String name, String path) {
        DataRadioStation station = TestUtils.generateFakeRadioStation(99);
        station.Name = name;
        station.StationUuid = "local:" + UUID.randomUUID();
        station.StreamUrl = "http://127.0.0.1/" + path + ".mp3";
        return station;
    }

    private void click(BySelector selector) {
        UiObject2 item = ui.wait(Until.findObject(selector), 8000);
        assertNotNull("Missing UI control " + selector, item);
        item.click();
    }

    private void clickPipControl(ActivityMain activity, String description) throws IOException {
        BySelector selector = By.desc(Pattern.compile(description));
        UiObject2 item = ui.findObject(selector);
        for (int attempt = 0; item == null && attempt < 3; attempt++) {
            UiObject2 card = ui.wait(Until.findObject(By.res(activity.getPackageName(), "pip_now_playing")), 5000);
            assertNotNull("The floating player is visible on screen", card);
            Rect bounds = card.getVisibleBounds();
            ui.executeShellCommand("input tap " + bounds.centerX() + " " + bounds.centerY());
            item = ui.wait(Until.findObject(selector), 1200);
        }
        if (item == null) {
            ByteArrayOutputStream hierarchy = new ByteArrayOutputStream();
            ui.dumpWindowHierarchy(hierarchy);
            throw new AssertionError("Missing PiP control " + description + "\n"
                    + new String(hierarchy.toByteArray(), StandardCharsets.UTF_8));
        }
        item.click();
    }

    private static void awaitCardText(ActivityMain activity, int id, String expected) throws InterruptedException {
        await("PiP shows " + expected, () -> onMainCheck(() -> {
            TextView view = activity.findViewById(id);
            return view != null && expected.contentEquals(view.getText());
        }));
    }

    private static void await(String message, BooleanSupplier condition) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 12000;
        while (!condition.getAsBoolean()) {
            if (SystemClock.elapsedRealtime() >= deadline) throw new AssertionError(message);
            Thread.sleep(100);
        }
    }

    private static boolean onMainCheck(BooleanSupplier check) {
        AtomicBoolean result = new AtomicBoolean();
        onMain(() -> result.set(check.getAsBoolean()));
        return result.get();
    }

    private static void onMain(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }
}
