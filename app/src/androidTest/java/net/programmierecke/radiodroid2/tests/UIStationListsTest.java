package net.programmierecke.radiodroid2.tests;

import android.content.pm.ActivityInfo;
import android.graphics.Rect;
import android.os.SystemClock;

import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.R;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.hasDescendant;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isRoot;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static net.programmierecke.radiodroid2.tests.utils.conditionwatcher.ViewMatchWaiter.waitForView;
import static net.programmierecke.radiodroid2.tests.utils.OrientationChangeAction.orientationLandscape;
import static net.programmierecke.radiodroid2.tests.utils.OrientationChangeAction.orientationPortrait;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;

@LargeTest
@RunWith(Parameterized.class)
public class UIStationListsTest {
    @Parameterized.Parameter
    public int orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;

    @Parameterized.Parameters(name = "orientation={0}")
    public static Iterable<Object[]> initParameters() {
        return Arrays.asList(new Object[][]{
                {ActivityInfo.SCREEN_ORIENTATION_PORTRAIT},
                {ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
        });
    }

    @Rule
    public ActivityTestRule<ActivityMain> activityRule = new ActivityTestRule<>(ActivityMain.class);

    @Test
    public void mainActivity_ShouldNotCrash_WhenLaunched() {
        openStations();
    }

    @Test
    public void stationShelfScrollsHorizontallyWithStationsToolbarStillVisible() {
        openStations();
        UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        ActivityMain activity = activityRule.getActivity();
        Rect rowBounds = new Rect();
        AtomicBoolean loaded = new AtomicBoolean();
        boolean landscape = orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (!loaded.get() && SystemClock.elapsedRealtime() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                RecyclerView row = popularRow();
                if (row == null || row.getAdapter() == null || row.getAdapter().getItemCount() < 2) return;
                NestedScrollView scroll = activity.findViewById(R.id.stationShelfScroll);
                scroll.scrollTo(0, activity.findViewById(R.id.stationShelfPopular).getTop());
                loaded.set(row.getGlobalVisibleRect(rowBounds)
                        && (landscape ? rowBounds.height() == row.getHeight() : rowBounds.height() > 40));
            });
            if (!loaded.get()) SystemClock.sleep(100);
        }
        assertTrue("The Popular row has visible cards", loaded.get());
        int inset = rowBounds.width() / 6;
        assertTrue(ui.swipe(rowBounds.right - inset, rowBounds.centerY(),
                rowBounds.left + inset, rowBounds.centerY(), 28));

        AtomicBoolean moved = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            RecyclerView row = popularRow();
            moved.set(row != null && row.computeHorizontalScrollOffset() > 0);
        });
        assertTrue("Horizontal swipe advances the Popular row", moved.get());
        onView(withId(R.id.my_awesome_toolbar)).check(matches(hasDescendant(withText(R.string.nav_item_stations))));
        if (landscape) onView(withId(R.id.action_station_filters)).check(matches(isDisplayed()));
    }

    private void openStations() {
        onView(isRoot()).perform(orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                ? orientationLandscape() : orientationPortrait());
        UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        UiObject2 stations = ui.wait(Until.findObject(By.res(activityRule.getActivity().getPackageName(),
                "nav_item_stations")), 8000);
        assertNotNull(stations);
        Rect button = stations.getVisibleBounds();
        assertTrue(ui.click(button.centerX(), button.centerY()));
        waitForView(withId(R.id.stationShelfScroll)).toMatch(isDisplayed());
        waitForView(withId(R.id.my_awesome_toolbar)).toMatch(hasDescendant(withText(R.string.nav_item_stations)));
    }

    private RecyclerView popularRow() {
        return activityRule.getActivity().findViewById(R.id.stationShelfPopular).findViewById(R.id.stationShelfList);
    }
}
