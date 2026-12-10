package net.programmierecke.radiodroid2;

import android.content.ClipboardManager;
import android.graphics.Rect;
import android.os.SystemClock;
import android.widget.TextView;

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
import net.programmierecke.radiodroid2.podcast.PodcastLibrary;
import net.programmierecke.radiodroid2.podcast.PodcastShow;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.tests.CustomTestRunner;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class PodcastFlowsTest {
    @Rule
    public ActivityTestRule<ActivityMain> activityRule = new ActivityTestRule<>(ActivityMain.class, false, false);

    private final RadioDroidApp app = ApplicationProvider.getApplicationContext();
    private final UiDevice ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());

    @Test
    public void searchingStatusIsSeparateFromQuery() {
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        AtomicReference<String> title = new AtomicReference<>("Test show");
        runner.setCustomRequestDispatcher(path -> !path.startsWith("/search") ? null
                : new MockResponse().setBodyDelay(5, TimeUnit.SECONDS)
                        .setBody("{\"results\":[{\"collectionName\":\"" + title.get() + "\","
                                + "\"feedUrl\":\"https://example.org/feed\"}]}"));
        try {
            activityRule.launchActivity(null);
            find(control("nav_item_podcasts")).click();
            find(control("media_navigation")).click();
            find(By.text(app.getString(R.string.podcast_downloads))).click();
            assertFalse(ui.hasObject(control("search_src_text")));
            find(control("action_search")).click();
            UiObject2 input = find(control("search_src_text"));
            input.click();
            input.setText("audio");
            ui.pressEnter();
            UiObject2 status = find(label(R.string.podcast_searching));
            assertFalse(Rect.intersects(find(control("my_awesome_toolbar")).getVisibleBounds(),
                    status.getVisibleBounds()));
            assertFalse(ui.hasObject(control("podcastLoading")));
            find(By.text("Test show"));
            assertFalse(ui.hasObject(label(R.string.podcast_searching)));
            assertFalse(ui.hasObject(control("podcastTabs")));
            title.set("Refreshed show");
            pullToRefresh();
            find(By.text("Refreshed show")).click();
            find(control("podcastFeedHeader"));
            assertFalse(ui.hasObject(control("action_search")));
            ui.pressBack();
            find(By.text("Refreshed show"));
            assertEquals("audio", find(control("search_src_text")).getText());
            ui.pressBack();
            assertTrue(ui.wait(Until.gone(control("search_src_text")), 5000));
            find(control("media_navigation")).click();
            find(By.text(app.getString(R.string.podcast_downloads))).click();
        } finally {
            runner.setCustomRequestDispatcher(null);
        }
    }

    private void pullToRefresh() {
        Rect bounds = find(control("swiperefresh")).getVisibleBounds();
        assertTrue(ui.swipe(bounds.centerX(), bounds.top + bounds.height() / 6,
                bounds.centerX(), bounds.bottom - bounds.height() / 6, 35));
    }

    @Test
    public void pullToRefreshReloadsSubscriptionsAndEpisodesWithAlertsOff() {
        String path = "/podcast-pull-test.xml";
        String url = "https://example.org" + path;
        PodcastShow old = new PodcastShow("Before refresh", url, "", "");
        PodcastLibrary library = new PodcastLibrary(app);
        AtomicReference<String> episode = new AtomicReference<>("Before episode refresh");
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();
        var preferences = androidx.preference.PreferenceManager.getDefaultSharedPreferences(app);
        boolean alerts = preferences.getBoolean("notify_podcasts", true);
        String section = preferences.getString("signals_section", null);
        preferences.edit().putBoolean("notify_podcasts", false).putString("signals_section", "podcasts").commit();
        library.subscribe(old);
        runner.setCustomRequestDispatcher(request -> !path.equals(request) ? null
                : new MockResponse().setHeader("Content-Type", "application/rss+xml")
                    .setBody("<rss><channel><title>After refresh</title>"
                            + "<item><guid>1</guid><title>" + episode.get() + "</title>"
                            + "<enclosure url='https://example.org/audio.mp3' type='audio/mpeg'/></item>"
                            + "</channel></rss>"));
        try {
            activityRule.launchActivity(null);
            find(control("nav_item_podcasts")).click();
            find(By.text("Before refresh"));
            pullToRefresh();
            find(By.text("After refresh")).click();
            find(By.text("Before episode refresh"));
            episode.set("After episode refresh");
            pullToRefresh();
            find(By.text("After episode refresh"));
        } finally {
            runner.setCustomRequestDispatcher(null);
            library.unsubscribe(old);
            preferences.edit().putBoolean("notify_podcasts", alerts).putString("signals_section", section).commit();
        }
    }

    @Test
    public void downloadedRssEpisodePlaysWithItsPublisherOffline() throws Exception {
        String token = UUID.randomUUID().toString();
        String feedPath = "/podcast-test/" + token;
        String feedUrl = "https://example.org" + feedPath;
        String showTitle = "Podcast test " + token.substring(0, 6);
        String episodeTitle = "Offline test " + token.substring(0, 6);
        String episodePage = feedUrl + "/episode";
        String secondTitle = "Second offline test " + token.substring(0, 6);
        String videoTitle = "Video-only episode";
        PodcastLibrary library = new PodcastLibrary(app);
        CustomTestRunner runner = (CustomTestRunner) InstrumentationRegistry.getInstrumentation();

        try (MockWebServer publisher = new MockWebServer()) {
            publisher.start(InetAddress.getLoopbackAddress(), 0);
            String audio = publisher.url("/episode.wav").toString();
            publisher.enqueue(new MockResponse().setHeader("Content-Type", "audio/wav")
                    .setBody(new Buffer().write(testAudio())));
            publisher.enqueue(new MockResponse().setHeader("Content-Type", "audio/wav")
                    .setBody(new Buffer().write(testAudio())));
            runner.setCustomRequestDispatcher(path -> !feedPath.equals(path) ? null
                    : new MockResponse().setHeader("Content-Type", "application/rss+xml")
                    .setBody("<rss version='2.0'><channel><title>" + showTitle + "</title>"
                            + "<item><guid>episode-audio</guid><title>" + episodeTitle + "</title>"
                            + "<link>" + episodePage + "</link>"
                            + "<enclosure url='" + audio + "' type='audio/wav'/></item>"
                            + "<item><guid>episode-b</guid><title>" + secondTitle + "</title>"
                            + "<enclosure url='" + audio + "' type='audio/wav'/></item>"
                            + "<item><title>" + videoTitle + "</title>"
                            + "<enclosure url='" + feedUrl + "/video.mp4' type='video/mp4'/></item>"
                            + "</channel></rss>"));

            activityRule.launchActivity(null);
            find(control("nav_item_stations")).click();
            find(control("nav_item_podcasts")).click();
            find(control("media_navigation")).click();
            find(By.text(app.getString(R.string.podcast_add_feed))).click();
            find(control("podcastFeedUrl")).setText(feedUrl);
            find(By.res("android", "button1")).click();
            Rect titleBounds = find(By.text(episodeTitle)).getVisibleBounds();
            assertFalse(ui.hasObject(By.text(videoTitle)));
            find(label(R.string.podcast_unsubscribe));
            onMain(() -> assertNotNull(activityRule.getActivity().findViewById(R.id.podcastCover)));

            UiObject2 episodeMenu = find(By.desc(app.getString(R.string.podcast_row_actions, episodeTitle)));
            Rect menuBounds = episodeMenu.getVisibleBounds();
            assertTrue("The cover menu sits beside the episode title",
                    menuBounds.left >= titleBounds.right
                            && menuBounds.top <= titleBounds.top && menuBounds.bottom > titleBounds.top);
            episodeMenu.click();
            find(label(R.string.podcast_download)).click();
            find(label(R.string.podcast_downloaded));
            assertEquals("/episode.wav", publisher.takeRequest(10, TimeUnit.SECONDS).getPath());
            find(By.desc(app.getString(R.string.podcast_row_actions, secondTitle))).click();
            find(label(R.string.podcast_download)).click();
            assertEquals("/episode.wav", publisher.takeRequest(10, TimeUnit.SECONDS).getPath());
            assertEventually("Both episodes downloaded", () -> library.downloads().stream()
                    .filter(item -> item.getEpisode().getShow().getFeedUrl().equals(feedUrl))
                    .filter(item -> library.localUri(item.getEpisode().station()) != null).count() == 2);

            find(label(R.string.podcast_unsubscribe)).click();
            find(label(R.string.podcast_subscribe));
            publisher.shutdown();
            ui.pressBack();
            find(control("media_navigation")).click();
            find(By.text(app.getString(R.string.podcast_downloads))).click();
            find(By.text(episodeTitle)).click();

            awaitPlayingEpisode();
            ui.executeShellCommand("input keyevent KEYCODE_MEDIA_NEXT");
            assertEventually("Media Next changes the episode", () ->
                    secondTitle.equals(PlayerServiceUtil.getCurrentStation().Name)
                            && PlayerServiceUtil.getPlayerState() == PlayState.Playing);
            ui.executeShellCommand("input keyevent KEYCODE_MEDIA_NEXT");
            assertEventually("Media Next wraps to the first episode", () ->
                    episodeTitle.equals(PlayerServiceUtil.getCurrentStation().Name)
                            && PlayerServiceUtil.getPlayerState() == PlayState.Playing);
            onMain(() -> PlayerServiceUtil.seekEpisode(10_000));
            assertEventually("Episode is past its introduction", () -> PlayerServiceUtil.getEpisodePosition() >= 10_000);
            ui.executeShellCommand("input keyevent KEYCODE_MEDIA_PREVIOUS");
            assertEventually("Media Previous wraps instead of restarting the current episode", () ->
                    secondTitle.equals(PlayerServiceUtil.getCurrentStation().Name)
                            && PlayerServiceUtil.getPlayerState() == PlayState.Playing);
            find(By.desc(app.getString(R.string.podcast_row_actions, episodeTitle))).click();
            find(label(R.string.playback_share)).click();
            find(By.text(episodePage));
            find(label(R.string.playback_copy_link)).click();
            AtomicReference<CharSequence> copied = new AtomicReference<>();
            runner.runOnMainSync(() -> {
                ClipboardManager clipboard = app.getSystemService(ClipboardManager.class);
                if (clipboard != null && clipboard.getPrimaryClip() != null) {
                    copied.set(clipboard.getPrimaryClip().getItemAt(0).getText());
                }
            });
            assertEquals(episodePage, copied.get());

            onMain(() -> PlayerServiceUtil.addTimer(2));
            assertEventually("The sleep timer stops offline playback",
                    () -> PlayerServiceUtil.getPlayerState() == PlayState.Idle);
        } finally {
            runner.setCustomRequestDispatcher(null);
            runner.runOnMainSync(() -> {
                PlayerServiceUtil.stop();
                for (PodcastLibrary.PodcastDownload download : library.downloads()) {
                    if (download.getEpisode().getShow().getFeedUrl().equals(feedUrl)) {
                        library.removeDownload(download);
                    }
                }
                library.subscriptions().stream().filter(show -> show.getFeedUrl().equals(feedUrl))
                        .forEach(library::unsubscribe);
            });
        }
    }

    @Test
    public void streamedEpisodeSeeksResumesAndStopsAtTheEnd() throws Exception {
        byte[] media = testAudio();
        try (MockWebServer publisher = new MockWebServer()) {
            publisher.start(InetAddress.getLoopbackAddress(), 0);
            publisher.setDispatcher(new Dispatcher() {
                @Override
                public MockResponse dispatch(RecordedRequest request) {
                    if (!"/stream.wav".equals(request.getPath())) return new MockResponse().setResponseCode(404);
                    String range = request.getHeader("Range");
                    long offset = range == null ? 0 : Long.parseLong(range.substring("bytes=".length(), range.indexOf('-')));
                    MockResponse response = new MockResponse().setHeader("Content-Type", "audio/wav")
                            .setHeader("Accept-Ranges", "bytes");
                    if (offset >= media.length) return response.setResponseCode(416);
                    if (offset > 0) {
                        response.setResponseCode(206).setHeader("Content-Range",
                                "bytes " + offset + "-" + (media.length - 1) + "/" + media.length);
                    }
                    return response.setBody(new Buffer().write(media, (int) offset, media.length - (int) offset));
                }
            });
            DataRadioStation episode = new DataRadioStation();
            episode.StationUuid = DataRadioStation.PODCAST_PREFIX + UUID.randomUUID();
            episode.Name = "Streaming test episode";
            episode.State = "Playback tests";
            episode.StreamUrl = publisher.url("/stream.wav").toString();

            activityRule.launchActivity(null);
            onMain(() -> PlayerServiceUtil.play(episode));
            awaitPlayingEpisode();
            find(control("playerSheetChevron")).click();
            String initialTime = find(control("podcastElapsed")).getText();
            assertEventually("Visible episode time advances", () -> {
                TextView elapsed = activityRule.getActivity().findViewById(R.id.podcastElapsed);
                return !initialTime.contentEquals(elapsed.getText());
            });
            find(By.desc(app.getString(R.string.detail_pause))).click();
            assertEventually("Playback pauses", () -> PlayerServiceUtil.getPlayerState() == PlayState.Paused);
            UiObject2 resume = find(By.desc(app.getString(R.string.detail_play)));
            Rect slider = find(control("podcastSeek")).getVisibleBounds();
            ui.swipe(slider.left + slider.width() / 8, slider.centerY(),
                    slider.left + 3 * slider.width() / 5, slider.centerY(), 20);
            assertEventually("Paused slider changes the playhead", () ->
                    PlayerServiceUtil.getEpisodePosition() >= 32_000 && PlayerServiceUtil.getEpisodePosition() < 40_000
                            && PlayerServiceUtil.getPlayerState() == PlayState.Paused);
            resume.click();
            awaitPlayingEpisode();
            find(By.desc(app.getString(R.string.detail_pause)));
            assertEventually("Resume keeps the episode position", () -> PlayerServiceUtil.getEpisodePosition() >= 32_000);

            ui.pressHome();
            assertEventually("Episode continues in the background", () -> PlayerServiceUtil.getEpisodePosition() >= 33_000
                    && PlayerServiceUtil.getPlayerState() == PlayState.Playing);
            onMain(() -> PlayerServiceUtil.seekEpisode(58_000));
            assertEventually("Playback stops at the end", () -> PlayerServiceUtil.getPlayerState() == PlayState.Idle);
        } finally {
            onMain(PlayerServiceUtil::stop);
        }
    }

    private static void onMain(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static void assertEventually(String message, BooleanSupplier condition) {
        long deadline = SystemClock.elapsedRealtime() + 10_000;
        AtomicReference<Boolean> met = new AtomicReference<>(false);
        do {
            onMain(() -> met.set(condition.getAsBoolean()));
            if (met.get()) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        assertTrue(message, met.get());
    }

    private void awaitPlayingEpisode() {
        long deadline = SystemClock.elapsedRealtime() + 10_000;
        AtomicReference<PlayState> state = new AtomicReference<>();
        AtomicReference<Long> duration = new AtomicReference<>(0L);
        do {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                state.set(PlayerServiceUtil.getPlayerState());
                duration.set(PlayerServiceUtil.getEpisodeDuration());
            });
            if (state.get() == PlayState.Playing && duration.get() == 60_000L) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        assertEquals(PlayState.Playing, state.get());
        assertEquals(60_000L, duration.get().longValue());
    }

    private static byte[] testAudio() {
        int sampleRate = 8000;
        int dataSize = 60 * sampleRate * Short.BYTES;
        ByteBuffer file = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN);
        file.put(new byte[]{'R','I','F','F'}).putInt(36 + dataSize);
        file.put(new byte[]{'W','A','V','E','f','m','t',' '}).putInt(16);
        file.putShort((short) 1).putShort((short) 1).putInt(sampleRate).putInt(sampleRate * 2);
        file.putShort((short) 2).putShort((short) 16);
        file.put(new byte[]{'d','a','t','a'}).putInt(dataSize);
        return file.array();
    }

    private BySelector label(int text) {
        return By.text(Pattern.compile(Pattern.quote(app.getString(text)), Pattern.CASE_INSENSITIVE));
    }

    private BySelector control(String id) {
        return By.res(app.getPackageName(), id);
    }

    private UiObject2 find(BySelector selector) {
        UiObject2 object = ui.wait(Until.findObject(selector), 15_000);
        assertNotNull("Missing control " + selector, object);
        return object;
    }
}
