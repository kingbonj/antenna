package net.programmierecke.radiodroid2

import android.app.PendingIntent
import android.content.Intent
import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ActivityTestRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import net.programmierecke.radiodroid2.station.DataRadioStation
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.auth.api.identity.AuthorizationResult
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YouTubeLibraryTest {
    @get:Rule val temp = TemporaryFolder()
    @get:Rule val activity = ActivityTestRule(ActivityMain::class.java, false, false)

    @Test fun pullToRefreshRetriesTheCurrentVideoAndMusicSearch() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val previous = prefs.getString("youtube_section", null)
        // Initialize the production downloader before replacing it for this test.
        net.programmierecke.radiodroid2.youtube.YouTubeAudio.fromLink("https://youtu.be/dQw4w9WgXcQ")
        val original = org.schabi.newpipe.extractor.NewPipe.getDownloader()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val text = "refresh test query"
        fun control(id: String) = requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, id)), 12000))
        fun assertSearchFailed(section: String) = assertTrue("$section search should finish with the test error",
            ui.wait(Until.hasObject(By.text(app.getString(R.string.youtube_search_failed))), 12000))
        prefs.edit().putString("youtube_section", "video").commit()
        org.schabi.newpipe.extractor.NewPipe.init(object : org.schabi.newpipe.extractor.downloader.Downloader() {
            override fun execute(request: org.schabi.newpipe.extractor.downloader.Request):
                org.schabi.newpipe.extractor.downloader.Response {
                calls.incrementAndGet()
                throw java.io.IOException("Offline test response")
            }
        })
        try {
            activity.launchActivity(null)
            control("nav_item_youtube").click()
            control("action_search").click()
            control("search_src_text").text = text
            for (section in listOf("video", "music")) {
                if (section == "music") {
                    control("media_navigation").click()
                    requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.youtube_music))), 8000)).click()
                }
                assertSearchFailed(section)
                assertEquals(section, prefs.getString("youtube_section", null))
                val before = calls.get()
                val bounds = control("swiperefresh").visibleBounds
                assertTrue(ui.swipe(bounds.centerX(), bounds.top + bounds.height() / 6,
                    bounds.centerX(), bounds.bottom - bounds.height() / 6, 35))
                val deadline = android.os.SystemClock.elapsedRealtime() + 8000
                while (calls.get() == before && android.os.SystemClock.elapsedRealtime() < deadline) {
                    android.os.SystemClock.sleep(100)
                }
                assertTrue("Swipe should retry the search in $section mode", calls.get() > before)
                assertSearchFailed(section)
                assertEquals(text, control("search_src_text").text)
            }
        } finally {
            org.schabi.newpipe.extractor.NewPipe.init(original)
            prefs.edit().putString("youtube_section", previous).commit()
        }
    }

    @Test fun allYouTubeMixesVideosAndSongsAndShowsSignedOutSearch() {
        fun track(id: String) = DataRadioStation().apply { StationUuid = id }
        val video = track("video")
        val song = track("song")
        val duplicate = track("video")
        val extra = track("extra")
        assertEquals(listOf(video, song, extra), mergeYouTubeResults(listOf(video), listOf(song, duplicate, extra)))
        assertEquals(listOf(song), mergeYouTubeResults(null, listOf(song)))

        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val previous = prefs.getString("youtube_section", null)
        prefs.edit().putString("youtube_section", "video").commit()
        try {
            activity.launchActivity(null)
            val ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            fun tap(id: String) = requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, id)), 15000)).click()
            tap("nav_item_youtube")
            tap("media_navigation")
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.youtube_all))), 10000)).click()
            assertTrue(ui.wait(Until.hasObject(By.text(app.getString(R.string.youtube_all_search_prompt))), 10000))
        } finally {
            prefs.edit().putString("youtube_section", previous).commit()
        }
    }

    @Test fun consentRequiresGrantAndRestoresAccountAndDefaultViews() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testApp = object : Application() {
            init { attachBaseContext(app) }
            override fun getNoBackupFilesDir() = temp.root
        }
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val original = listOf("youtube_start", "youtube_music_start").associateWith { prefs.getString(it, null) }
        val host = activity.launchActivity(null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ui = UiDevice.getInstance(instrumentation)
        fun tap(id: String) = requireNotNull(ui.wait(Until.findObject(By.res(app.packageName, id)), 8000)).click()
        fun heading(text: Int) = assertTrue(ui.wait(Until.hasObject(By.res(app.packageName, "youtubeShelfTitle")
            .text(app.getString(text))), 8000))
        try {
            prefs.edit().remove("youtube_start").remove("youtube_music_start").commit()
            instrumentation.runOnMainSync {
                val saved = SavedStateHandle()
                val model = YouTubeAccountViewModel(testApp, saved)
                val store = ViewModelProvider(host, object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = model as T
                })
                assertSame(model, store[YouTubeAccountViewModel::class.java])
                model.consentFinished(android.app.Activity.RESULT_CANCELED, null)
                assertEquals(R.string.youtube_account_no_result, model.state.value!!.message)
                val email = "listener@example.invalid"
                saved["youtube_pending_account"] = email
                model.handleAuthorization(AuthorizationResult(null, "fixture", null, emptyList(), null, null, null))
                assertNull(model.state.value!!.account)
                assertEquals(R.string.youtube_account_scope_missing, model.state.value!!.message)
                saved["youtube_pending_account"] = email
                model.handleAuthorization(AuthorizationResult(null, "fixture", null,
                    listOf(YouTubeAccountViewModel.YOUTUBE_READ_ONLY), null, null, null))
                assertEquals(email, YouTubeAccountViewModel(testApp, SavedStateHandle()).state.value!!.account)
            }
            tap("nav_item_youtube")
            heading(R.string.youtube_subscriptions)
            tap("media_navigation")
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.youtube_music))), 8000)).click()
            heading(R.string.youtube_library)
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.youtube_liked_music))), 8000)).click()
            heading(R.string.youtube_liked_music)
            ui.pressBack()
            heading(R.string.youtube_library)
            tap("nav_item_settings")
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.youtube_account_title))), 8000)).click()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.youtube_start))), 8000)).click()
            requireNotNull(ui.wait(Until.findObject(By.text(app.getString(R.string.youtube_playlists)).checkable(true)), 8000)).click()
            tap("nav_item_youtube")
            heading(R.string.youtube_playlists)
        } finally {
            val edit = prefs.edit()
            original.forEach { (key, value) -> edit.putString(key, value) }
            edit.commit()
        }
    }

    @Test fun missingConsentResponseChecksOnlyTheSelectedAccountWithoutReopeningConsent() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testApp = object : Application() {
            init { attachBaseContext(app) }
            override fun getNoBackupFilesDir() = temp.root
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val email = "listener@example.invalid"
        val scope = YouTubeAccountViewModel.YOUTUBE_READ_ONLY
        val pending = PendingIntent.getActivity(app, 0, Intent(app, ActivityMain::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        var answer = AuthorizationResult(null, null, null, emptyList(), null, pending, null)
        var calls = 0
        val client = object : AuthorizationClient by Identity.getAuthorizationClient(app) {
            override fun authorize(request: AuthorizationRequest) = Tasks.forResult(answer).also {
                assertEquals(email, request.account!!.name)
                assertEquals(listOf(scope), request.requestedScopes.map { it.scopeUri })
                calls++
            }
        }
        val saved = SavedStateHandle()
        lateinit var model: YouTubeAccountViewModel
        instrumentation.runOnMainSync {
            model = YouTubeAccountViewModel(testApp, saved, client)
            saved["youtube_pending_account"] = email
            model.consentFinished(android.app.Activity.RESULT_CANCELED, null)
        }
        instrumentation.waitForIdleSync()
        assertNull(model.consent.value)
        assertNull(model.state.value!!.account)
        assertEquals(R.string.youtube_account_no_result, model.state.value!!.message)
        instrumentation.runOnMainSync {
            saved["youtube_pending_account"] = email
            answer = AuthorizationResult(null, "fixture", null, listOf(scope), null, null, null)
            model.consentFinished(android.app.Activity.RESULT_CANCELED, null)
        }
        instrumentation.waitForIdleSync()
        assertEquals(2, calls)
        assertEquals(email, model.state.value!!.account)
        assertNull(model.consent.value)
    }

    @Test fun googleRecoveryRetriesOnceAndReportsProviderRejection() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testApp = object : Application() {
            init { attachBaseContext(app) }
            override fun getNoBackupFilesDir() = temp.root
        }
        val pending = PendingIntent.getActivity(app, 0, Intent(app, ActivityMain::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var calls = 0
        val client = object : AuthorizationClient by Identity.getAuthorizationClient(app) {
            override fun authorize(request: AuthorizationRequest): com.google.android.gms.tasks.Task<AuthorizationResult> {
                calls++
                val status = if (calls == 1) com.google.android.gms.common.api.Status(6, "Resolution", pending)
                    else com.google.android.gms.common.api.Status(10)
                return Tasks.forException(if (calls == 1) com.google.android.gms.common.api.ResolvableApiException(status)
                    else com.google.android.gms.common.api.ApiException(status))
            }
        }
        lateinit var model: YouTubeAccountViewModel
        instrumentation.runOnMainSync {
            model = YouTubeAccountViewModel(testApp, SavedStateHandle(), client)
            model.connect("listener@example.invalid")
        }
        instrumentation.waitForIdleSync()
        assertEquals(pending, model.consent.value)
        instrumentation.runOnMainSync {
            model.consentLaunched()
            model.consentFinished(android.app.Activity.RESULT_OK, null)
        }
        instrumentation.waitForIdleSync()
        assertEquals(2, calls)
        assertNull(model.state.value!!.account)
        assertEquals(R.string.youtube_account_setup_needed, model.state.value!!.message)
        assertEquals(10, model.state.value!!.googleStatus)
        assertNull(model.consent.value)
    }

    @Test fun statusEightAfterConsentRecoversExistingGrant() = checkInternalError(true, true)

    @Test fun repeatedStatusEightStopsAfterOneRetry() = checkInternalError(false, false)

    @Test fun statusEightAfterConsentDoesNotReopenPrompt() = checkInternalError(true, false)

    private fun checkInternalError(afterConsent: Boolean, grantOnRetry: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testApp = object : Application() {
            init { attachBaseContext(app) }
            override fun getNoBackupFilesDir() = temp.root
        }
        val email = "listener@example.invalid"
        val scope = YouTubeAccountViewModel.YOUTUBE_READ_ONLY
        val error = ApiException(Status(CommonStatusCodes.INTERNAL_ERROR))
        val pending = PendingIntent.getActivity(app, 0, Intent(app, ActivityMain::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        val client = object : AuthorizationClient by Identity.getAuthorizationClient(app) {
            var calls = 0
            override fun getAuthorizationResultFromIntent(data: Intent?): AuthorizationResult = throw error
            override fun authorize(request: AuthorizationRequest): com.google.android.gms.tasks.Task<AuthorizationResult> {
                assertEquals(email, request.account!!.name)
                assertEquals(listOf(scope), request.requestedScopes.map { it.scopeUri })
                calls++
                return when {
                    !afterConsent -> Tasks.forException(error)
                    calls == 1 || !grantOnRetry -> Tasks.forResult(
                        AuthorizationResult(null, null, null, emptyList(), null, pending, null))
                    else -> Tasks.forResult(AuthorizationResult(null, "fixture", null, listOf(scope), null, null, null))
                }
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        lateinit var model: YouTubeAccountViewModel
        instrumentation.runOnMainSync {
            model = YouTubeAccountViewModel(testApp, SavedStateHandle(), client)
            model.connect(email)
        }
        instrumentation.waitForIdleSync()
        if (afterConsent) {
            assertEquals(pending, model.consent.value)
            instrumentation.runOnMainSync {
                model.consentLaunched()
                model.consentFinished(android.app.Activity.RESULT_OK, Intent())
            }
            instrumentation.waitForIdleSync()
        }
        assertEquals(2, client.calls)
        assertNull(model.consent.value)
        val state = model.state.value!!
        assertFalse(state.busy)
        assertEquals(if (grantOnRetry) email else null, state.account)
        when {
            grantOnRetry -> assertEquals(0, state.message)
            afterConsent -> assertEquals(R.string.youtube_account_no_result, state.message)
            else -> {
                assertEquals(R.string.youtube_account_internal_error, state.message)
                assertEquals(8, state.googleStatus)
            }
        }
    }

    @Test fun readsSubscribedUploadsAndDistinguishesMusicFromVideo() {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.pathSegments.last()) {
                "subscriptions" -> if (request.url.queryParameter("pageToken") == null)
                    """{"items":[{"snippet":{"title":"News","resourceId":{"channelId":"news"}}}],"nextPageToken":"more"}"""
                else """{"items":[{"snippet":{"title":"Artist","resourceId":{"channelId":"music"}}}]}"""
                "channels" -> {
                    assertEquals(setOf("music", "news"), request.url.queryParameter("id")!!.split(",").toSet())
                    """{"items":[{"id":"news","contentDetails":{"relatedPlaylists":{"uploads":"newsUploads"}}}]}"""
                }
                "playlistItems" -> {
                    assertEquals("newsUploads", request.url.queryParameter("playlistId"))
                    """{"items":[{"contentDetails":{"videoId":"aaaaaaaaaaa"}},{"contentDetails":{"videoId":"bbbbbbbbbbb"}}]}"""
                }
                "videos" -> """{"items":[
                    {"id":"aaaaaaaaaaa","snippet":{"title":"Song","channelTitle":"Artist","categoryId":"10"},"status":{"privacyStatus":"public"}},
                    {"id":"bbbbbbbbbbb","snippet":{"title":"News","channelTitle":"News","categoryId":"25"},"status":{"privacyStatus":"public"}},
                    {"id":"ccccccccccc","snippet":{"title":"Private","categoryId":"10"},"status":{"privacyStatus":"private"}}
                ]}"""
                else -> error("Unexpected endpoint")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val library = YouTubeLibrary(http)
        val channels = library.subscribedChannels("test")
        assertEquals(listOf("music", "news"), channels)
        val playlist = library.uploadPlaylists(channels, "test").getValue("news")
        val ids = library.recentUploads(playlist, "test")
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), ids)
        val uploads = library.uploadDetails(ids.toSet(), "test")
        assertEquals(listOf("Song", "News"), uploads.map { it.title })
        assertTrue(uploads[0].music)
        assertFalse(uploads[1].music)
    }

    @Test fun followsChannelsAndPlaylistPagesAndFiltersMusicLikes() {
        val channel = """{"items":[{"snippet":{"title":"Artist","thumbnails":{"high":{"url":"https://example.com/channel.jpg"}},"resourceId":{"channelId":"ch1"}}}]}"""
        val uploads = """{"items":[{"contentDetails":{"relatedPlaylists":{"uploads":"uploads1"}}}]}"""
        val items = """{"items":[{"snippet":{"title":"Song","resourceId":{"videoId":"aaaaaaaaaaa"}}}],"nextPageToken":"next"}"""
        val playlists = """{"items":[{"id":"p1","snippet":{"title":"Mix","thumbnails":{"default":{"url":"https://example.com/playlist.jpg"}}}}]}"""
        val likes = """{"items":[{"id":"aaaaaaaaaaa","snippet":{"title":"Song","categoryId":"10"}},{"id":"bbbbbbbbbbb","snippet":{"title":"Clip","categoryId":"22"}}]}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("www.googleapis.com", request.url.host)
            assertEquals("Bearer test", request.header("Authorization"))
            val body = when (request.url.pathSegments.last()) {
                "subscriptions" -> { assertEquals("true", request.url.queryParameter("mine")); channel }
                "channels" -> { assertEquals("ch1", request.url.queryParameter("id")); uploads }
                "playlists" -> { assertEquals("true", request.url.queryParameter("mine")); playlists }
                "playlistItems" -> {
                    val id = request.url.queryParameter("playlistId")
                    assertTrue(id == "uploads1" || id == "p1" && request.url.queryParameter("pageToken") == "next")
                    items
                }
                "videos" -> { assertEquals("like", request.url.queryParameter("myRating")); likes }
                else -> error("Unexpected endpoint")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = YouTubeLibrary(http)
        val sub = api.load(Shelf("subscriptions", ""), false, null, "test").entries.single() as Shelf
        assertEquals("https://example.com/channel.jpg", sub.artwork)
        val upload = api.load(sub, false, null, "test")
        assertEquals("next", upload.next)
        assertEquals("Song", (upload.entries.single() as LibraryTrack).station.Name)
        val playlist = api.load(Shelf("playlists", ""), true, null, "test").entries.single() as Shelf
        assertEquals("https://example.com/playlist.jpg", playlist.artwork)
        val song = api.load(playlist, true, "next", "test").entries.single() as LibraryTrack
        assertTrue(song.station.StreamUrl.startsWith("https://music.youtube.com/"))
        assertEquals(1, api.load(Shelf("likes", ""), true, null, "test").entries.size)
        assertEquals(2, api.load(Shelf("likes", ""), false, null, "test").entries.size)
    }
}
