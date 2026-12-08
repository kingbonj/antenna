package net.programmierecke.radiodroid2.tests;

import android.content.Context;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.View;

import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.espresso.action.ViewActions;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.ActivityTestRule;
import androidx.test.uiautomator.UiDevice;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.tests.utils.TestUtils;
import net.programmierecke.radiodroid2.tests.utils.conditionwatcher.ConditionWatcher;
import net.programmierecke.radiodroid2.tests.utils.conditionwatcher.IsMusicPlayingCondition;

import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static net.programmierecke.radiodroid2.tests.utils.conditionwatcher.ViewMatchWaiter.waitForView;
import static org.hamcrest.core.AllOf.allOf;
import static org.junit.Assert.assertTrue;

@LargeTest
@RunWith(AndroidJUnit4.class)
public class UISmallPlayerTest {

    @Rule
    public ActivityTestRule<ActivityMain> activityRule
            = new ActivityTestRule<>(ActivityMain.class);

    @Before
    public void setUp() {
        TestUtils.populateHistory(ApplicationProvider.getApplicationContext(), 1);
    }

    private Matcher<View> getPlayButton() {
        return allOf(withId(R.id.buttonPlay), isDisplayingAtLeast(80));
    }

    private boolean isMusicPlaying() {
        AudioManager manager = (AudioManager) ApplicationProvider.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
        return manager.isMusicActive();
    }

    @Test
    public void stationListItem_ShouldStartPlayBack_WhenClicked() {
        onView(withId(R.id.nav_item_stations)).perform(ViewActions.click());
        waitForView(withId(R.id.stationShelfScroll)).toMatch(isDisplayed());
        UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        Rect card = new Rect();
        long deadline = SystemClock.elapsedRealtime() + 10000;
        while (card.isEmpty() && SystemClock.elapsedRealtime() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                ActivityMain activity = activityRule.getActivity();
                View section = activity.findViewById(R.id.stationShelfPopular);
                RecyclerView row = section.findViewById(R.id.stationShelfList);
                NestedScrollView scroll = activity.findViewById(R.id.stationShelfScroll);
                scroll.scrollTo(0, section.getTop());
                RecyclerView.ViewHolder first = row.findViewHolderForAdapterPosition(0);
                if (first != null) first.itemView.getGlobalVisibleRect(card);
            });
            if (card.isEmpty()) SystemClock.sleep(100);
        }
        assertTrue("Popular stations loaded", !card.isEmpty());
        assertTrue(ui.click(card.centerX(), card.centerY()));

        waitForView(getPlayButton()).toMatch(withContentDescription(R.string.detail_pause));

        ConditionWatcher.waitForCondition(new IsMusicPlayingCondition(true), ConditionWatcher.SHORT_WAIT_POLICY);
    }

    @SdkSuppress(maxSdkVersion = 32)
    @Test
    public void playBackState_ShouldBeCorrect_AfterRapidToggling() {
        // TODO: Make clicking more rapid. there is a visible delay as of now.

        Matcher<View> btnPlay = getPlayButton();
        for (int i = 0; i < 7; i++) {
            onView(btnPlay).perform(ViewActions.click());
        }

        waitForView(btnPlay).toMatch(withContentDescription(R.string.detail_pause));

        ConditionWatcher.waitForCondition(new IsMusicPlayingCondition(true), ConditionWatcher.SHORT_WAIT_POLICY);

        for (int i = 0; i < 7; i++) {
            onView(btnPlay).perform(ViewActions.click());
        }

        ConditionWatcher.waitForCondition(new IsMusicPlayingCondition(false), ConditionWatcher.SHORT_WAIT_POLICY);
    }
}
