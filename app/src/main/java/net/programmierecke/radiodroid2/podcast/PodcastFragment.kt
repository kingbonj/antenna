package net.programmierecke.radiodroid2.podcast

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.ActivityMain
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.StationSaveManager
import net.programmierecke.radiodroid2.SubscriptionNotifications
import net.programmierecke.radiodroid2.station.DataRadioStation
import net.programmierecke.radiodroid2.ToolbarSearch
import net.programmierecke.radiodroid2.Utils
import net.programmierecke.radiodroid2.players.selector.AudioOutputs
import net.programmierecke.radiodroid2.sharing.PlaybackShare
import net.programmierecke.radiodroid2.utils.refreshAtTopOf
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit

class PodcastFragment : Fragment(R.layout.fragment_podcasts), ToolbarSearch, net.programmierecke.radiodroid2.MediaView {
    private enum class Pane { SUBSCRIPTIONS, DOWNLOADS }

    private lateinit var library: PodcastLibrary
    private lateinit var catalog: PodcastCatalog
    private lateinit var list: RecyclerView
    private lateinit var status: TextView
    private lateinit var loading: View
    private lateinit var attribution: View
    private lateinit var subscribe: TextView
    private lateinit var feedHeader: View
    private lateinit var rows: RowAdapter
    private lateinit var swipe: SwipeRefreshLayout
    private var episodeQueue: StationSaveManager? = null
    private var pane = Pane.SUBSCRIPTIONS
    private var results = emptyList<PodcastShow>()
    private var query = ""
    private var searchError = false
    private var feedError = false
    private var feed: PodcastFeed? = null
    private var networkJob: Job? = null
    private var downloadStates = emptyMap<String, PodcastLibrary.DownloadState>()

    private val requestedShow: PodcastShow?
        get() = arguments?.getString(FEED_URL)?.let {
            PodcastShow(requireArguments().getString(FEED_TITLE, ""), it,
                requireArguments().getString(FEED_PUBLISHER, ""))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        library = PodcastLibrary(requireContext())
        val app = requireActivity().application as RadioDroidApp
        catalog = PodcastCatalog(app.newHttpClient().callTimeout(20, TimeUnit.SECONDS).build())
        if (arguments?.getBoolean(DOWNLOADS) == true) pane = Pane.DOWNLOADS
        if (savedInstanceState != null) {
            pane = if (savedInstanceState.getBoolean("downloads", savedInstanceState.getInt("pane") == 2))
                Pane.DOWNLOADS else Pane.SUBSCRIPTIONS
            query = savedInstanceState.getString("query", "")
        }
    }

    override fun coversEnabled() = androidx.preference.PreferenceManager
        .getDefaultSharedPreferences(requireContext()).getBoolean("podcast_cover", true)

    override fun setCovers(enabled: Boolean) {
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(requireContext())
            .edit().putBoolean("podcast_cover", enabled).apply()
        applyView(enabled)
        requireActivity().invalidateOptionsMenu()
    }

    private fun applyView(cover: Boolean) {
        val adapter = list.adapter
        list.adapter = null
        list.recycledViewPool.clear()
        list.layoutManager = if (cover) androidx.recyclerview.widget.GridLayoutManager(requireContext(),
            (resources.configuration.screenWidthDp / 156).coerceAtLeast(2)) else LinearLayoutManager(requireContext())
        list.adapter = adapter
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        list = view.findViewById(R.id.podcastList)
        status = view.findViewById(R.id.podcastStatus)
        loading = view.findViewById(R.id.podcastLoading)
        attribution = view.findViewById(R.id.podcastSearchCredit)
        subscribe = view.findViewById(R.id.podcastSubscribe)
        feedHeader = view.findViewById(R.id.podcastFeedHeader)
        swipe = view.findViewById(R.id.swiperefresh)
        rows = RowAdapter()
        list.adapter = rows
        applyView(coversEnabled())
        list.addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        swipe.refreshAtTopOf(list, ::refreshPage)

        val show = requestedShow
        if (show == null) {
            if (query.isNotBlank() && results.isEmpty() && !searchError) searchFor(query.trim())
        } else {
            feedHeader.isVisible = true
            subscribe.setOnClickListener { toggleSubscription() }
            view.findViewById<View>(R.id.podcastFeedRefresh).setOnClickListener { readFeed(show) }
            view.findViewById<View>(R.id.podcastFeedShare).setOnClickListener {
                PlaybackShare.show(requireContext(), feed?.show?.title ?: show.title, show.feedUrl)
            }
            if (feed == null) readFeed(show)
        }
        downloadStates = library.states()
        render()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(1400)
                    val states = withContext(Dispatchers.IO) { library.states() }
                    if (states != downloadStates) {
                        downloadStates = states
                        render()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        downloadStates = library.states()
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("downloads", pane == Pane.DOWNLOADS)
        outState.putString("query", query)
        super.onSaveInstanceState(outState)
    }

    private fun render() {
        val show = requestedShow
        val searching = show == null && query.isNotBlank()
        attribution.isVisible = searching && results.isNotEmpty()
        val busy = networkJob?.isActive == true
        loading.isVisible = busy && show != null && !swipe.isRefreshing
        val downloads = if (show != null || (!searching && pane == Pane.DOWNLOADS)) {
            library.downloads().associateBy { it.episode.id }
        } else emptyMap()
        val items: List<Row>
        val empty: Int
        if (show != null) {
            val current = feed?.show ?: show
            requireView().findViewById<TextView>(R.id.podcastFeedTitle).text = current.title.ifBlank { current.feedUrl }
            val subscribed = library.isSubscribed(current)
            subscribe.isEnabled = feed != null || subscribed
            subscribe.setText(if (subscribed) R.string.podcast_unsubscribe else R.string.podcast_subscribe)
            if (feedError && feed == null) {
                // Downloaded episodes of this show remain accessible when its feed is offline.
                items = downloads.values.filter { it.episode.show.feedUrl == show.feedUrl }
                    .map { episodeRow(it.episode, it) }
                empty = R.string.podcast_feed_error
            } else {
                items = feed?.episodes.orEmpty().map { episodeRow(it, downloads[it.id]) }
                empty = R.string.podcast_no_episodes
            }
        } else if (searching) {
            items = results.map { showRow(it) }
            empty = when {
                busy -> R.string.podcast_searching
                searchError -> R.string.podcast_search_error
                else -> R.string.podcast_no_results
            }
        } else when (pane) {
            Pane.SUBSCRIPTIONS -> {
                items = library.subscriptions().map { showRow(it) }
                empty = R.string.podcast_no_subscriptions
            }
            Pane.DOWNLOADS -> {
                items = downloads.values.map { episodeRow(it.episode, it, showTitle = true) }
                empty = R.string.podcast_no_downloads
            }
        }
        val episodes = items.mapNotNull { it.station }
        episodeQueue = if (episodes.isEmpty()) null else StationSaveManager.playbackSnapshot(requireContext(), episodes)
        rows.replace(items)
        arguments?.getString(FOCUS_EPISODE)?.let { id ->
            val position = items.indexOfFirst { it.station?.StationUuid == DataRadioStation.PODCAST_PREFIX + id }
            if (position >= 0) {
                list.scrollToPosition(position)
                requireArguments().remove(FOCUS_EPISODE)
            }
        }
        status.setText(empty)
        status.isVisible = items.isEmpty() && !loading.isVisible
    }

    override fun isSearchAvailable() = arguments?.containsKey(FEED_URL) != true
    override fun getSearchHint() = R.string.podcast_search_hint
    override fun getSearchQuery() = query

    override fun onSearchChanged(text: String) {
        if (text == query) return
        query = text
        if (text.isBlank()) {
            networkJob?.cancel()
            networkJob = null
            results = emptyList()
            searchError = false
            render()
        } else searchFor(text.trim(), debounce = true)
    }

    override fun onSearchSubmitted(text: String) {
        if (searchError && text.isNotBlank()) searchFor(text.trim())
    }

    private fun refreshPage(): Job {
        requestedShow?.let { return readFeed(it) }
        if (query.isNotBlank()) return searchFor(query.trim(), fromSwipe = true)
        if (pane == Pane.DOWNLOADS) return request(
            load = { withContext(Dispatchers.IO) { library.states() } },
            success = { downloadStates = it },
            failure = { toast(R.string.podcast_refresh_failed) }
        )
        return request(
            load = { SubscriptionNotifications.get(requireContext()).refreshPodcasts() },
            success = { if (it > 0) toast(R.string.podcast_refresh_failed) },
            failure = { toast(R.string.podcast_refresh_failed) }
        )
    }

    private fun searchFor(text: String, debounce: Boolean = false, fromSwipe: Boolean = false): Job {
        if (!fromSwipe) results = emptyList()
        searchError = false
        val locale = resources.configuration.locales[0]
        return request(
            debounce = debounce,
            load = { withContext(Dispatchers.IO) { catalog.search(text, locale) } },
            success = { results = it },
            failure = {
                searchError = true
                if (fromSwipe && results.isNotEmpty()) toast(R.string.podcast_search_error)
            }
        )
    }

    private fun readFeed(show: PodcastShow): Job =
        request(
            load = { withContext(Dispatchers.IO) { catalog.load(show) } },
            success = { value ->
                feed = value
                feedError = false
                if (requireArguments().getBoolean(ADD_FEED)) {
                    subscribe(value)
                    requireArguments().putBoolean(ADD_FEED, false)
                } else if (library.isSubscribed(show)) library.subscribe(value.show)
            },
            failure = {
                feedError = true
                if (feed != null) toast(R.string.podcast_feed_error)
            }
        )

    private fun <T> request(
        debounce: Boolean = false,
        load: suspend () -> T,
        success: (T) -> Unit,
        failure: () -> Unit
    ): Job {
        networkJob?.cancel()
        val request = viewLifecycleOwner.lifecycleScope.launch {
            if (debounce) delay(350)
            val result = try {
                load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                networkJob = null
                failure()
                render()
                return@launch
            }
            networkJob = null
            success(result)
            render()
        }
        networkJob = request
        render()
        return request
    }

    private fun showRow(show: PodcastShow) = Row(show.title, show.publisher,
        open = { openShow(show) }, image = show.imageUrl,
        actions = listOf(
            Action(R.string.podcast_share_feed) { PlaybackShare.show(requireContext(), show.title, show.feedUrl) }
        ))

    private fun episodeRow(episode: PodcastEpisode, download: PodcastLibrary.PodcastDownload?,
                           showTitle: Boolean = false): Row {
        val state = downloadStates[episode.id]
        val stateLabel = when (state) {
            PodcastLibrary.DownloadState.QUEUED -> R.string.podcast_download_queued
            PodcastLibrary.DownloadState.DOWNLOADING -> R.string.podcast_downloading
            PodcastLibrary.DownloadState.COMPLETE -> R.string.podcast_downloaded
            PodcastLibrary.DownloadState.FAILED -> R.string.podcast_download_failed
            null -> null
        }
        val subtitle = listOfNotNull(episode.show.title.takeIf { showTitle },
            stateLabel?.let(::getString), episode.date.takeIf { it.isNotBlank() }).joinToString(" · ")
        val actions = mutableListOf(Action(R.string.playback_share) {
            PlaybackShare.show(requireContext(), episode.title, episode.pageUrl, episode.audioUrl)
        })
        if (!Utils.urlIndicatesHlsStream(episode.audioUrl)
            && (state == null || state == PodcastLibrary.DownloadState.FAILED)) {
            actions.add(0, Action(if (state == null) R.string.podcast_download else R.string.podcast_download_retry) {
                changeDownload { library.download(episode) }
            })
        }
        if (download != null) {
            actions.add(Action(if (state == PodcastLibrary.DownloadState.DOWNLOADING ||
                state == PodcastLibrary.DownloadState.QUEUED) R.string.podcast_cancel_download
                else R.string.podcast_remove_download) {
                changeDownload { library.removeDownload(download) }
            })
        }
        val episodeStation = episode.station()
        return Row(episode.title, subtitle, open = {
            val station = episodeStation.forQueue(episodeQueue)
            if (library.localUri(station) != null) AudioOutputs.selectPhone(requireContext(), station)
            else Utils.showPlaySelection(requireActivity().application as RadioDroidApp, station, parentFragmentManager)
        }, actions = actions, image = episode.show.imageUrl, station = episodeStation)
    }

    private fun changeDownload(change: () -> Unit) {
        try {
            change()
            downloadStates = library.states()
            render()
        } catch (_: RuntimeException) {
            toast(R.string.podcast_download_error)
        }
    }

    private fun toggleSubscription() {
        val show = feed?.show ?: requestedShow ?: return
        if (library.isSubscribed(show)) {
            library.unsubscribe(show)
            val notifications = SubscriptionNotifications.get(requireContext())
            notifications.inbox.markPodcastsRead(setOf(show.feedUrl))
            notifications.refreshDeviceNotifications()
            notifications.subscriptionsChanged()
        } else feed?.let(::subscribe)
        render()
    }

    private fun subscribe(feed: PodcastFeed) {
        SubscriptionNotifications.get(requireContext()).inbox.record("podcast:" + feed.show.feedUrl,
            feed.episodes.map { it.id }, emptyList())
        library.subscribe(feed.show)
        SubscriptionNotifications.get(requireContext()).subscriptionsChanged()
    }

    private fun openShow(show: PodcastShow, add: Boolean = false) {
        (requireActivity() as ActivityMain).openPage(forShow(show, add))
    }

    fun downloadsSelected() = pane == Pane.DOWNLOADS

    fun selectDownloads(selected: Boolean) {
        pane = if (selected) Pane.DOWNLOADS else Pane.SUBSCRIPTIONS
        if (query.isNotEmpty()) onSearchChanged("")
        render()
        requireActivity().invalidateOptionsMenu()
    }

    fun addFeed() {
        val entry = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_podcast_feed, null)
        val input = entry.findViewById<EditText>(R.id.podcastFeedUrl)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.podcast_add_feed)
            .setView(entry)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.podcast_add, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = input.text.toString().trim().toHttpUrlOrNull()
                if (url == null) input.error = getString(R.string.podcast_invalid_url)
                else {
                    dialog.dismiss()
                    openShow(PodcastShow("", url.toString()), add = true)
                }
            }
        }
        dialog.show()
    }

    private fun toast(message: Int) = Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()

    private data class Action(val title: Int, val run: () -> Unit)
    private data class Row(val title: String, val subtitle: String, val open: () -> Unit,
                           val actions: List<Action>, val image: String, val station: DataRadioStation? = null)

    private class RowAdapter : RecyclerView.Adapter<RowHolder>() {
        private var rows = emptyList<Row>()
        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = RowHolder(
            LayoutInflater.from(parent.context).inflate(if ((parent as RecyclerView).layoutManager is androidx.recyclerview.widget.GridLayoutManager) R.layout.cover_podcast else R.layout.list_item_podcast, parent, false))
        override fun onBindViewHolder(holder: RowHolder, position: Int) = holder.bind(rows[position])
        fun replace(items: List<Row>) {
            rows = items
            notifyDataSetChanged()
        }
    }

    private class RowHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val title = view.findViewById<TextView>(R.id.podcastRowTitle)
        private val subtitle = view.findViewById<TextView>(R.id.podcastRowSubtitle)
        private val more = view.findViewById<ImageButton>(R.id.podcastRowActions)

        fun bind(row: Row) {
            itemView.findViewById<android.widget.ImageView>(R.id.podcastCover)?.let { art ->
                com.squareup.picasso.Picasso.get().cancelRequest(art)
                art.setImageResource(R.drawable.ic_podcast_24dp)
                if (row.image.isNotBlank()) com.squareup.picasso.Picasso.get().load(row.image)
                    .fit().centerCrop().placeholder(R.drawable.ic_podcast_24dp).into(art)
            }
            title.text = row.title
            subtitle.text = row.subtitle
            subtitle.isVisible = row.subtitle.isNotEmpty()
            itemView.setOnClickListener { row.open() }
            more.contentDescription = more.context.getString(R.string.podcast_row_actions, row.title)
            more.setOnClickListener {
                PopupMenu(more.context, more).apply {
                    row.actions.forEachIndexed { index, action -> menu.add(0, index, index, action.title) }
                    setOnMenuItemClickListener { item ->
                        row.actions[item.itemId].run()
                        true
                    }
                }.show()
            }
        }
    }

    companion object {
        fun forDownloads() = PodcastFragment().apply {
            arguments = Bundle().apply { putBoolean(DOWNLOADS, true) }
        }

        fun forShow(show: PodcastShow, add: Boolean = false, episodeId: String? = null) = PodcastFragment().apply {
            arguments = Bundle().apply {
                putString(FEED_URL, show.feedUrl)
                putString(FEED_TITLE, show.title)
                putString(FEED_PUBLISHER, show.publisher)
                putBoolean(ADD_FEED, add)
                putString(FOCUS_EPISODE, episodeId)
            }
        }

        private const val FEED_URL = "feed_url"
        private const val FEED_TITLE = "feed_title"
        private const val FEED_PUBLISHER = "feed_publisher"
        private const val ADD_FEED = "add_feed"
        private const val FOCUS_EPISODE = "focus_episode"
        private const val DOWNLOADS = "start_downloads"
    }
}
