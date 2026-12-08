package net.programmierecke.radiodroid2.widgets

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.Utils
import net.programmierecke.radiodroid2.podcast.PodcastCatalog
import net.programmierecke.radiodroid2.podcast.PodcastFeed
import net.programmierecke.radiodroid2.podcast.PodcastLibrary
import net.programmierecke.radiodroid2.podcast.PodcastShow
import net.programmierecke.radiodroid2.station.DataRadioStation
import net.programmierecke.radiodroid2.station.StationsFilter
import net.programmierecke.radiodroid2.youtube.YouTubeAudio
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit

class WidgetSetupActivity : AppCompatActivity() {
    private enum class Page { SOURCES, STATION, YOUTUBE_TYPES, VIDEO, MUSIC, EPISODE, SERIES }
    private class Choice(val title: String, val select: () -> Unit) {
        override fun toString(): String = title
    }

    private lateinit var app: RadioDroidApp
    private lateinit var catalog: PodcastCatalog
    private lateinit var library: PodcastLibrary
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var search: SearchView
    private lateinit var loading: View
    private lateinit var choices: ArrayAdapter<Choice>
    private var page = Page.SOURCES
    private var submittedQuery = ""
    private var pageGeneration = 0
    private var currentFeed: PodcastShow? = null
    private var request: Job? = null
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private lateinit var result: Intent

    override fun onCreate(state: Bundle?) {
        setTheme(Utils.getThemeResId(this))
        super.onCreate(state)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        setResult(RESULT_CANCELED, result)
        if (!WidgetPlayers.isManaged(this, widgetId)) {
            finish()
            return
        }

        app = application as RadioDroidApp
        catalog = PodcastCatalog(app.newHttpClient().callTimeout(15, TimeUnit.SECONDS).build())
        library = PodcastLibrary(this)
        setContentView(R.layout.activity_widget_setup)
        val root = findViewById<View>(R.id.widget_setup_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                or WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        title = findViewById(R.id.widget_setup_title)
        status = findViewById(R.id.widget_setup_status)
        search = findViewById(R.id.widget_setup_search)
        loading = findViewById(R.id.widget_setup_loading)
        val list = findViewById<ListView>(R.id.widget_setup_list)
        choices = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        list.adapter = choices
        list.setOnItemClickListener { _, _, position, _ -> choices.getItem(position)?.select?.invoke() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    currentFeed != null -> open(page)
                    page == Page.VIDEO || page == Page.MUSIC -> open(Page.YOUTUBE_TYPES)
                    page != Page.SOURCES -> open(Page.SOURCES)
                    else -> finish()
                }
            }
        })
        open(state?.getString("page")?.let(Page::valueOf) ?: Page.SOURCES)
        val feed = state?.getString("feed")
        if (state != null && feed != null) {
            openFeed(PodcastShow(state.getString("feedTitle").orEmpty(), feed))
        } else if (state != null && search.isVisible) {
            val submitted = state.getString("submittedQuery").orEmpty()
            if (submitted.isNotEmpty()) search.setQuery(submitted, true)
            search.setQuery(state.getString("draftQuery").orEmpty(), false)
        }
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString("page", page.name)
        state.putString("submittedQuery", submittedQuery)
        state.putString("draftQuery", search.query.toString())
        state.putString("feed", currentFeed?.feedUrl)
        state.putString("feedTitle", currentFeed?.title)
    }

    private fun open(next: Page) {
        request?.cancel()
        currentFeed = null
        submittedQuery = ""
        page = next
        pageGeneration++
        loading.isVisible = false
        message(null)
        show(emptyList())
        search.setOnQueryTextListener(null)
        search.setQuery("", false)
        search.clearFocus()
        search.isVisible = next !in setOf(Page.SOURCES, Page.YOUTUBE_TYPES)
        when (next) {
            Page.SOURCES -> {
                title.setText(R.string.widget_configure)
                show(listOf(
                    Choice(getString(R.string.widget_station)) { open(Page.STATION) },
                    Choice(getString(R.string.widget_youtube)) { open(Page.YOUTUBE_TYPES) },
                    Choice(getString(R.string.widget_episode)) { open(Page.EPISODE) },
                    Choice(getString(R.string.widget_series)) { open(Page.SERIES) },
                    Choice(getString(R.string.nav_item_starred)) { save(WidgetSource.Favorites) },
                ))
            }
            Page.YOUTUBE_TYPES -> {
                title.setText(R.string.widget_youtube)
                show(listOf(
                    Choice(getString(R.string.nav_item_youtube)) { open(Page.VIDEO) },
                    Choice(getString(R.string.youtube_music)) { open(Page.MUSIC) },
                ))
            }
            Page.STATION -> configureStationSearch()
            Page.VIDEO, Page.MUSIC -> configureYouTubeSearch(next == Page.MUSIC)
            Page.EPISODE, Page.SERIES -> configurePodcastSearch(next == Page.SERIES)
        }
    }

    private fun configureStationSearch() {
        title.setText(R.string.widget_station)
        val saved = (app.favouriteManager.list + app.historyManager.list)
            .filter { it.Working && !it.DeletedOnServer && !it.isOnDemandAudio }
        show(stationChoices(saved))
        val generation = pageGeneration
        var query = ""
        val filter = StationsFilter(app, StationsFilter.FilterType.GLOBAL, object : StationsFilter.DataProvider {
            override fun getOriginalStationList() = emptyList<DataRadioStation>()
            override fun notifyFilteredStationsChanged(
                result: StationsFilter.SearchStatus, stations: List<DataRadioStation>
            ) {
                if (generation != pageGeneration || query.isEmpty() || isFinishing || isDestroyed) return
                loading.isVisible = false
                val matches = stationChoices(saved.filter { it.Name.orEmpty().contains(query, true) } + stations)
                show(matches)
                message(when {
                    matches.isNotEmpty() -> null
                    result == StationsFilter.SearchStatus.ERROR -> R.string.widget_source_error
                    else -> R.string.widget_source_empty
                })
            }
        })
        onSearch(R.string.widget_search_station) { text ->
            query = text
            message(null)
            loading.isVisible = true
            filter.search(StationsFilter.SearchStyle.ByName, query, false)
        }
    }

    private fun configureYouTubeSearch(music: Boolean) {
        title.setText(if (music) R.string.youtube_music else R.string.nav_item_youtube)
        onSearch(R.string.youtube_search_hint) { query ->
            val direct = YouTubeAudio.fromLink(query)
            if (direct != null) {
                if (music) direct.Name = getString(R.string.youtube_music)
                else direct.Name = getString(R.string.nav_item_youtube)
                load({
                    YouTubeAudio.describe(direct)
                    listOf(direct)
                }) { show(stationChoices(it)) }
            } else {
                val locale = resources.configuration.locales[0]
                load({ YouTubeAudio.search(query, music, locale) }) { stations ->
                    val matches = stationChoices(stations)
                    show(matches)
                    if (matches.isEmpty()) message(R.string.widget_source_empty)
                }
            }
        }
    }

    private fun configurePodcastSearch(series: Boolean) {
        title.setText(if (series) R.string.widget_series else R.string.widget_episode)
        val subscribed = library.subscriptions()
        val downloads = library.downloads()
        show((subscribed + downloads.map { it.episode.show }).distinctBy(PodcastShow::feedUrl)
            .map(::showChoice))
        onSearch(R.string.widget_search_podcasts) { query ->
            val feed = query.toHttpUrlOrNull()
            if (feed != null) {
                openFeed(PodcastShow(feed.host, feed.toString()))
            } else {
                val locale = resources.configuration.locales[0]
                load({ catalog.search(query, locale) }) { results ->
                    show(results.map(::showChoice))
                    if (results.isEmpty()) message(R.string.widget_source_empty)
                }
            }
        }
    }

    private fun showChoice(show: PodcastShow) = Choice(show.title) { openFeed(show) }

    private fun openFeed(show: PodcastShow) {
        currentFeed = show
        search.isVisible = false
        title.text = show.title
        show(emptyList())
        val cached = library.downloads().map { it.episode }.filter { it.show.feedUrl == show.feedUrl }
        load({
            try {
                catalog.load(show)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (cached.isEmpty()) throw error
                PodcastFeed(show, cached)
            }
        }) { feed ->
            title.text = feed.show.title
            if (feed.episodes.isEmpty()) {
                message(R.string.widget_source_empty)
            } else if (page == Page.SERIES) {
                message(R.string.widget_latest_episode)
                show(listOf(Choice(getString(R.string.widget_use_series)) { save(WidgetSource.Series(feed)) }))
            } else {
                message(R.string.widget_choose_episode)
                show(stationChoices(feed.episodes.map { it.station() }))
            }
        }
    }

    private fun stationChoices(stations: List<DataRadioStation>): List<Choice> =
        stations.filter { !it.Name.isNullOrBlank() }
            .distinctBy { it.StationUuid.orEmpty().ifBlank { it.StreamUrl.orEmpty() } }
            .take(100).map { station ->
                Choice(station.Name) { save(WidgetSource.Item(WidgetEntry(station))) }
            }

    private fun onSearch(hint: Int, submit: (String) -> Unit) {
        search.queryHint = getString(hint)
        search.setSubmitButtonEnabled(true)
        search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextChange(text: String?) = false
            override fun onQueryTextSubmit(text: String): Boolean {
                if (text.isNotBlank()) {
                    search.clearFocus()
                    submittedQuery = text.trim()
                    submit(submittedQuery)
                }
                return true
            }
        })
    }

    private fun <T> load(fetch: () -> T, loaded: (T) -> Unit) {
        request?.cancel()
        loading.isVisible = true
        message(null)
        request = lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { fetch() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message(R.string.widget_source_error)
                loading.isVisible = false
                return@launch
            }
            loading.isVisible = false
            loaded(result)
        }
    }

    private fun show(items: List<Choice>) {
        choices.setNotifyOnChange(false)
        choices.clear()
        choices.addAll(items)
        choices.notifyDataSetChanged()
    }

    private fun message(text: Int?) {
        status.isVisible = text != null
        if (text != null) status.setText(text)
    }

    private fun save(source: WidgetSource) {
        if (!WidgetPlayers.isManaged(this, widgetId)) return
        WidgetPlayers.forget(widgetId)
        WidgetSources.write(this, widgetId, source)
        WidgetPlayers.update(this, widgetId)
        WidgetFeedRefresh.schedule(this)
        setResult(RESULT_OK, result)
        finish()
    }
}
