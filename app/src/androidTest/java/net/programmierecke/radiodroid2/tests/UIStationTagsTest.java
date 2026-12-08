package net.programmierecke.radiodroid2.tests;

import androidx.test.espresso.action.ViewActions;
import androidx.test.ext.junit.runners.AndroidJUnit4;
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

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast;
import static androidx.test.espresso.matcher.ViewMatchers.isRoot;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static net.programmierecke.radiodroid2.tests.utils.ClickableSpanViewAction.clickClickableSpan;
import static net.programmierecke.radiodroid2.tests.utils.OrientationChangeAction.orientationPortrait;
import static net.programmierecke.radiodroid2.tests.utils.RecyclerViewItemCountAssertion.withItemCount;
import static net.programmierecke.radiodroid2.tests.utils.RecyclerViewMatcher.withRecyclerView;
import static net.programmierecke.radiodroid2.tests.utils.conditionwatcher.ViewMatchWaiter.waitForView;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.core.AllOf.allOf;
import static org.junit.Assert.assertNotNull;

@LargeTest
@RunWith(AndroidJUnit4.class)
public class UIStationTagsTest {

    @Rule
    public ActivityTestRule<ActivityMain> activityRule
            = new ActivityTestRule<>(ActivityMain.class);

    @Test
    public void stationTag_ShouldSearchStationsByTag_WhenClicked() {
        onView(isRoot()).perform(orientationPortrait());
        onView(withId(R.id.nav_item_stations)).perform(ViewActions.click());
        String seePopular = activityRule.getActivity().getString(R.string.station_shelf_see_all_named,
                activityRule.getActivity().getString(R.string.discovery_popular));
        UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        UiObject2 seeAll = ui.wait(Until.findObject(By.desc(seePopular)), 8000);
        assertNotNull(seeAll);
        seeAll.click();
        waitForView(withId(R.id.recyclerViewStations)).toCheck(withItemCount(greaterThan(0)));

        onView(allOf(withId(R.id.buttonMore), isDescendantOfA(withRecyclerView(R.id.recyclerViewStations).atPosition(0)))).perform(ViewActions.click());
        onView(allOf(withId(R.id.viewTags), isDescendantOfA(withRecyclerView(R.id.recyclerViewStations).atPosition(0)))).perform(clickClickableSpan(0));

        waitForView(allOf(withId(R.id.recyclerViewStations), isDisplayingAtLeast(90)))
                .toCheck(withItemCount(greaterThan(0)));
    }
}
