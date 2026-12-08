package net.programmierecke.radiodroid2.tests;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.hasDescendant;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static net.programmierecke.radiodroid2.tests.utils.RecyclerDragAndDropAction.recyclerDragAndDrop;
import static net.programmierecke.radiodroid2.tests.utils.RecyclerRecyclingMatcher.recyclerRecycles;
import static net.programmierecke.radiodroid2.tests.utils.RecyclerViewMatcher.withRecyclerView;
import static net.programmierecke.radiodroid2.tests.utils.ScrollToRecyclerItemAction.scrollToRecyclerItem;
import static net.programmierecke.radiodroid2.tests.utils.TestUtils.getFakeRadioStationName;
import static net.programmierecke.radiodroid2.tests.utils.conditionwatcher.ViewMatchWaiter.waitForView;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.assertEquals;

import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.SystemClock;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.espresso.action.ViewActions;
import androidx.test.espresso.matcher.ViewMatchers;
import androidx.test.filters.LargeTest;
import androidx.test.filters.SdkSuppress;
import androidx.test.rule.ActivityTestRule;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.FavouriteManager;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.tests.utils.FirstViewMatcher;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;

@LargeTest
@RunWith(Parameterized.class)
public class UIFavouritesFragmentTest {

    @Parameterized.Parameter(value = 0)
    public int orientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;

    @Parameterized.Parameters(name = "orientation={0}")
    public static Iterable<Object[]> initParameters() {
        return Arrays.asList(new Object[][]{
                {ActivityInfo.SCREEN_ORIENTATION_PORTRAIT},
                {ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE}
        });
    }

    @Rule
    public ActivityTestRule<ActivityMain> activityRule
            = new ActivityTestRule<>(ActivityMain.class);

    private static final int STATIONS_COUNT = 20;

    private FavouriteManager favouriteManager;

    @Before
    public void setUp() {
        onView(androidx.test.espresso.matcher.ViewMatchers.isRoot()).perform(
                orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    ? net.programmierecke.radiodroid2.tests.utils.OrientationChangeAction.orientationLandscape()
                    : net.programmierecke.radiodroid2.tests.utils.OrientationChangeAction.orientationPortrait());
        TestUtils.populateFavourites(ApplicationProvider.getApplicationContext(), STATIONS_COUNT);

        RadioDroidApp app = ApplicationProvider.getApplicationContext();
        favouriteManager = app.getFavouriteManager();
    }

    private void openFavorites() {
        androidx.test.uiautomator.UiDevice device = androidx.test.uiautomator.UiDevice.getInstance(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation());
        device.waitForIdle();
        onView(withId(R.id.nav_item_starred)).perform(ViewActions.click());
        org.junit.Assert.assertTrue("Favorites list appears", device.wait(androidx.test.uiautomator.Until.hasObject(
                androidx.test.uiautomator.By.res(activityRule.getActivity().getPackageName(), "recyclerViewStations")), 5000));
    }

    @Test
    public void stationsRecyclerFavourites_ShouldRecycleItems() {
        openFavorites();

        onView(withId(R.id.recyclerViewStations)).check(matches(recyclerRecycles()));
    }

    @Test
    public void stationInFavourites_ShouldBeReordered_WithDragAndDrop() {
        openFavorites();
        // 0 1 2 3 4

        TestUtils.dragStation(activityRule.getActivity(), 4, 0);
        // 4 0 1 2 3
        onView(withRecyclerView(R.id.recyclerViewStations).atPosition(0))
                .check(matches(hasDescendant(withText(getFakeRadioStationName(4)))));
        assertEquals(getFakeRadioStationName(4), favouriteManager.getList().get(0).Name);

        TestUtils.dragStation(activityRule.getActivity(), 4, 3);
        // 4 0 1 3 2
        onView(withRecyclerView(R.id.recyclerViewStations).atPosition(3))
                .check(matches(hasDescendant(withText(getFakeRadioStationName(3)))));
        assertEquals(getFakeRadioStationName(3), favouriteManager.getList().get(3).Name);
        onView(withRecyclerView(R.id.recyclerViewStations).atPosition(4))
                .check(matches(hasDescendant(withText(getFakeRadioStationName(2)))));
        assertEquals(getFakeRadioStationName(2), favouriteManager.getList().get(4).Name);

        TestUtils.dragStation(activityRule.getActivity(), 3, 1);
        // 4 3 0 1 2
        onView(withRecyclerView(R.id.recyclerViewStations).atPosition(1))
                .check(matches(hasDescendant(withText(getFakeRadioStationName(3)))));
        assertEquals(getFakeRadioStationName(3), favouriteManager.getList().get(1).Name);
        onView(withRecyclerView(R.id.recyclerViewStations).atPosition(2))
                .check(matches(hasDescendant(withText(getFakeRadioStationName(0)))));
        assertEquals(getFakeRadioStationName(0), favouriteManager.getList().get(2).Name);
    }

    @Test
    public void stationInFavourites_ShouldBeReordered_WithSimpleDragAndDrop() {
        openFavorites();
        // 0 1

        onView(withId(R.id.recyclerViewStations)).perform(scrollToRecyclerItem(0));
        TestUtils.dragStation(activityRule.getActivity(), 1, 0);
        // 1 0
        onView(withRecyclerView(R.id.recyclerViewStations).atPosition(0))
                .check(matches(hasDescendant(withText(getFakeRadioStationName(1)))));
        assertEquals(getFakeRadioStationName(1), favouriteManager.getList().get(0).Name);
        onView(withRecyclerView(R.id.recyclerViewStations).atPosition(1))
                .check(matches(hasDescendant(withText(getFakeRadioStationName(0)))));
        assertEquals(getFakeRadioStationName(0), favouriteManager.getList().get(1).Name);
    }

    @Test
    public void stationInFavourites_ShouldBeDeleted_WithSwipeRight() {
        openFavorites();

        TestUtils.swipeStation(activityRule.getActivity(), 0);
        assertEquals(STATIONS_COUNT - 1, favouriteManager.getList().size());

        TestUtils.swipeStation(activityRule.getActivity(), 1);
        assertEquals(STATIONS_COUNT - 2, favouriteManager.getList().size());

        TestUtils.swipeStation(activityRule.getActivity(), 2);
        assertEquals(STATIONS_COUNT - 3, favouriteManager.getList().size());

        // Snackbar with undo action
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.LOLLIPOP) {
            // for whatever reason this often does not work on API 21 emulators
            onView(withId(com.google.android.material.R.id.snackbar_action)).perform(ViewActions.click());

            assertEquals(STATIONS_COUNT - 2, favouriteManager.getList().size());
            onView(withId(R.id.recyclerViewStations)).perform(scrollToRecyclerItem(2));
            onView(withRecyclerView(R.id.recyclerViewStations).atPosition(2))
                    .check(matches(hasDescendant(withText(getFakeRadioStationName(4)))));
        }
    }
}
