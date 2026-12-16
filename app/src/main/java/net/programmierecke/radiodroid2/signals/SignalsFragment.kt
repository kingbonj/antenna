package net.programmierecke.radiodroid2.signals

import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import com.squareup.picasso.Callback
import com.squareup.picasso.Picasso
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.ActivityMain
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.SubscriptionNotifications
import net.programmierecke.radiodroid2.SubscriptionUpdate
import net.programmierecke.radiodroid2.ToolbarSearch
import net.programmierecke.radiodroid2.podcast.PodcastCatalog
import net.programmierecke.radiodroid2.podcast.PodcastFragment
import net.programmierecke.radiodroid2.podcast.PodcastLibrary
import net.programmierecke.radiodroid2.podcast.PodcastShow
import net.programmierecke.radiodroid2.sharing.PlaybackShare
import net.programmierecke.radiodroid2.utils.refreshAtTopOf
import java.util.concurrent.TimeUnit

class SignalsFragment : Fragment(R.layout.fragment_signals), ToolbarSearch {
    private enum class SearchPage(val label: Int) {
        ARTICLES(R.string.signals_articles), FEEDS(R.string.signals_feeds), PODCASTS(R.string.podcasts)
    }

    private data class ArticleGroup(val item: SignalArticle, val count: Int = 1)

    private data class Timeline(
        val feed: String?, val unread: Boolean, val includeUnfollowedSaved: Boolean, val offset: Int,
        val groups: List<ArticleGroup>, val next: SignalArticleCursor
    )

    private data class Sections(val articles: List<SignalRow>, val podcasts: List<SignalRow>)
    private data class PodcastSection(val episodes: List<Pair<SubscriptionUpdate, PodcastShow>>,
                                      val subscribed: Boolean, val downloads: Boolean)

    private val model get() = Signals.get(requireContext())
    private val host get() = requireActivity() as ActivityMain
    private val notifications get() = SubscriptionNotifications.get(requireContext())
    private lateinit var adapter: SignalRows
    private lateinit var list: RecyclerView
    private lateinit var status: TextView
    private lateinit var choose: TextView
    private lateinit var unread: TextView
    private lateinit var older: View
    private lateinit var progress: View
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var searchTabs: TabLayout
    private lateinit var feedControls: View
    private lateinit var removeFeeds: View
    private lateinit var saveTopicButton: TextView
    private lateinit var searchOnlineButton: View
    private var onlineResults = emptyList<SignalSource>()
    private var query = ""
    private var selectedFeed: String? = null
    private var unreadOnly = true
    private var renderJob: Job? = null
    private var nextPageJob: Job? = null
    private var timeline: Timeline? = null
    private var sections: Sections? = null
    private var articlesExpanded = true
    private var podcastsExpanded = true
    private var operation: Job? = null
    private var directoryBrowse = false
    private var searchFocused = false
    private var searchPage = SearchPage.ARTICLES

    val savedSelected: Boolean get() = arguments?.getBoolean(SAVED) == true
    val allSelected: Boolean get() = arguments?.getBoolean(ALL) == true
    val managementSelected: Boolean get() = arguments?.getBoolean(MANAGE) == true
    private val topicsSelected: Boolean get() = arguments?.getBoolean(TOPICS) == true
    private val topicId: Long get() = arguments?.getLong(TOPIC_ID) ?: 0L
    val topicMode: Boolean get() = topicsSelected || topicId != 0L
    val topicTitle: String? get() = arguments?.getString(TOPIC_TITLE)

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work {
            val imported = model.importOpml(uri)
            notifications.subscriptionsChanged()
            toast(getString(R.string.signals_imported, imported))
        }
    }
    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/x-opml")) { uri ->
        if (uri != null) work {
            model.exportOpml(uri)
            toast(getString(R.string.signals_exported))
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        query = savedInstanceState?.getString(QUERY).orEmpty()
        onlineResults = emptyList()
        selectedFeed = savedInstanceState?.getString(FEED)
        unreadOnly = savedInstanceState?.getBoolean(UNREAD, true) ?: unreadOnly
        articlesExpanded = savedInstanceState?.getBoolean(ARTICLES_EXPANDED, true) ?: articlesExpanded
        podcastsExpanded = savedInstanceState?.getBoolean(PODCASTS_EXPANDED, true) ?: podcastsExpanded
        directoryBrowse = savedInstanceState?.getBoolean(BROWSE) ?: false
        searchPage = SearchPage.entries.getOrNull(savedInstanceState?.getInt(SEARCH_PAGE) ?: 0) ?: SearchPage.ARTICLES
        status = view.findViewById(R.id.signalsStatus)
        choose = view.findViewById(R.id.signalsChooseFeed)
        unread = view.findViewById(R.id.signalsUnread)
        older = view.findViewById(R.id.signalsOlder)
        progress = view.findViewById(R.id.signalsProgress)
        swipe = view.findViewById(R.id.swiperefresh)
        feedControls = view.findViewById(R.id.signalsFeedControls)
        searchTabs = view.findViewById(R.id.signalsSearchTabs)
        val pages = if (allSelected) SearchPage.entries else SearchPage.entries.take(2)
        pages.forEach { page ->
            searchTabs.addTab(searchTabs.newTab().setText(page.label).setContentDescription(page.label), page == searchPage)
        }
        searchTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                searchPage = pages[tab.position]
                render()
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        view.findViewById<View>(R.id.signalsManageFeeds).apply {
            isVisible = !savedSelected
            setOnClickListener { host.openPage(forManagement()) }
        }
        view.findViewById<View>(R.id.signalsManageControls).isVisible = managementSelected
        view.findViewById<View>(R.id.signalsManageAdd).setOnClickListener { addFeed() }
        removeFeeds = view.findViewById(R.id.signalsManageRemove)
        removeFeeds.setOnClickListener { removeSelectedFeeds() }
        saveTopicButton = view.findViewById(R.id.signalsSaveTopic)
        saveTopicButton.setOnClickListener { editTopic(null) }
        searchOnlineButton = view.findViewById(R.id.signalsSearchOnline)
        searchOnlineButton.setOnClickListener { searchOnline() }
        adapter = SignalRows(viewLifecycleOwner.lifecycleScope, model::saved)
        list = view.findViewById<RecyclerView>(R.id.signalsList).apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@SignalsFragment.adapter
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val last = (layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
                    val page = timeline ?: return
                    val footer = page.offset + page.groups.size
                    if (dy > 0 && (sections == null || articlesExpanded) && last in (footer - 8)..footer) {
                        loadMoreArticles()
                    }
                }
            })
        }
        swipe.refreshAtTopOf(list, ::refreshPage)
        choose.isVisible = !savedSelected
        choose.setOnClickListener { chooseFeed() }
        choose.setOnLongClickListener {
            if (selectedFeed != null) configureFeed() else chooseFeed()
            true
        }
        unread.setOnClickListener {
            unreadOnly = !unreadOnly
            list.scrollToPosition(0)
            render()
        }
        older.setOnClickListener {
            selectedFeed?.let { url -> work { model.older(url) } }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.changes.collect { render() }
            }
        }
        if (allSelected) notifications.inbox.podcastUpdates.observe(viewLifecycleOwner) { render() }
        if (!savedSelected && !managementSelected && !topicMode) viewLifecycleOwner.lifecycleScope.launch {
            model.refreshDirectory(force = false)
        }
        if (savedInstanceState == null) arguments?.getString(SHARED)?.let { preview(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(QUERY, query)
        outState.putString(FEED, selectedFeed)
        outState.putBoolean(UNREAD, unreadOnly)
        outState.putBoolean(ARTICLES_EXPANDED, articlesExpanded)
        outState.putBoolean(PODCASTS_EXPANDED, podcastsExpanded)
        outState.putBoolean(BROWSE, directoryBrowse)
        outState.putInt(SEARCH_PAGE, searchPage.ordinal)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        timeline = null
        sections = null
        view?.findViewById<RecyclerView>(R.id.signalsList)?.adapter = null
        super.onDestroyView()
    }

    override fun getSearchHint() = when {
        managementSelected -> R.string.signals_search_followed
        savedSelected -> R.string.signals_search_saved
        allSelected -> R.string.signals_search_all
        else -> R.string.signals_search
    }
    override fun isSearchAvailable() = !topicsSelected
    override fun getSearchQuery() = query
    override fun onSearchChanged(text: String) {
        if (text == query) return
        query = text
        onlineResults = emptyList()
        if (::adapter.isInitialized) render(debounce = true)
    }

    fun onSearchFocusChanged(focused: Boolean) {
        if (focused == searchFocused) return
        searchFocused = focused
        if (view != null && ::adapter.isInitialized) render()
    }

    override fun onSearchSubmitted(text: String) {
        val address = SignalFeedClient.address(text)
        if (!savedSelected && !managementSelected && address.isNotEmpty()) preview(address) else render()
    }

    private fun searchOnline() = work {
        val term = query.trim()
        searchOnlineButton.isEnabled = false
        try {
            val found = model.searchOnlineDirectory(term)
            if (term != query.trim() || displayedPage() != SearchPage.FEEDS) return@work
            onlineResults = found
            if (found.isEmpty()) toast(getString(R.string.signals_online_empty))
            render().join()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (term == query.trim()) toast(getString(R.string.signals_online_failed))
        } finally {
            searchOnlineButton.isEnabled = true
        }
    }

    fun addFeed() = addressDialog(R.string.signals_add_feed, R.string.signals_feed_url) { address ->
        preview(address)
    }

    fun watchPage() = addressDialog(R.string.signals_watch_page, R.string.signals_watch_address) { address ->
        previewPage(address)
    }

    private fun addressDialog(title: Int, hint: Int, onAccepted: (String) -> Unit) {
        val input = EditText(requireContext()).apply {
            setHint(hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(title)
            .setView(input).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.signals_preview, null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val address = SignalFeedClient.address(input.text.toString())
                if (address.isEmpty()) input.error = getString(R.string.signals_invalid_url)
                else {
                    dialog.dismiss()
                    onAccepted(address)
                }
            }
        }
        dialog.show()
    }

    private fun previewPage(url: String) = work {
        val page = model.previewPage(url)
        if (page == null || page.choices.isEmpty()) {
            toast(getString(R.string.signals_watch_empty))
            return@work
        }
        val choices = page.choices.map { it.text.lineSequence().take(2).joinToString(" · ").take(150) }
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_watch_choose_section)
            .setItems(choices.toTypedArray()) { _, index -> confirmWatch(page, page.choices[index]) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun confirmWatch(page: PagePreview, choice: PageChoice) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(page.title)
            .setMessage(getString(R.string.signals_watch_page_hint) + "\n\n" + choice.text.take(6000))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.signals_watch_follow) { _, _ ->
                work {
                    val source = model.subscribePage(page, choice, page.title)
                    notifications.subscriptionsChanged()
                    if (managementSelected) render() else openFeed(source)
                }
            }.show()
    }

    private fun editTopic(existing: SignalTopic?) = work {
        val sources = withContext(Dispatchers.IO) { model.store.subscriptions().map { it.source } }
        val context = requireContext()
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (context.resources.displayMetrics.density * 20).toInt()
            setPadding(padding, padding / 2, padding, padding)
        }
        fun textField(label: Int, value: String) = EditText(context).apply {
            setHint(label)
            setSingleLine()
            setText(value)
            form.addView(this)
        }
        fun checkbox(label: Int, checked: Boolean) = CheckBox(context).apply {
            setText(label)
            isChecked = checked
            minHeight = (context.resources.displayMetrics.density * 48).toInt()
            form.addView(this)
        }
        val initial = existing?.query ?: query.trim()
        val name = textField(R.string.signals_topic_name, existing?.title ?: initial)
        val words = textField(R.string.signals_topic_keywords, initial)
        val exclude = textField(R.string.signals_topic_exclusions, existing?.exclude.orEmpty()).apply {
            id = R.id.signalsTopicExclude
        }
        form.addView(TextView(context).apply { setText(R.string.signals_topic_keywords_hint) })
        var source = existing?.source ?: selectedFeed.orEmpty()
        val scope = MaterialButton(context, null, com.google.android.material.R.attr.borderlessButtonStyle)
        fun labelScope() {
            scope.text = if (source.isBlank()) getString(R.string.signals_all_feeds)
                else sources.firstOrNull { it.url == source }?.title ?: getString(R.string.signals_topic_missing_source)
        }
        labelScope()
        scope.setOnClickListener {
            val labels = listOf(getString(R.string.signals_all_feeds)) + sources.map { it.title }
            MaterialAlertDialogBuilder(context).setTitle(R.string.signals_feeds)
                .setItems(labels.toTypedArray()) { _, index ->
                    source = sources.getOrNull(index - 1)?.url.orEmpty()
                    labelScope()
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        form.addView(scope)
        val alerts = checkbox(R.string.signals_topic_alert, existing?.alerts == true)
        val save = checkbox(R.string.signals_topic_offline, existing?.autoSave == true)
        val group = checkbox(R.string.signals_topic_group, existing?.groupStories ?: true)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(if (existing == null) R.string.signals_topic_save else R.string.signals_topic_edit)
            .setView(ScrollView(context).apply { addView(form) }).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.signals_topic_save, null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val keywords = words.text.toString().trim().take(200)
                if (SignalStore.searchWords(keywords).isEmpty()) {
                    words.error = getString(R.string.signals_topic_require_keywords)
                    return@setOnClickListener
                }
                val topic = SignalTopic(existing?.id ?: 0, name.text.toString().trim().take(120).ifBlank { keywords },
                    keywords, exclude.text.toString().trim().take(200), source, alerts.isChecked, save.isChecked, group.isChecked)
                dialog.dismiss()
                work {
                    val id = withContext(Dispatchers.IO) { model.store.saveTopic(topic) }
                    model.changed()
                    if (existing == null && !topicsSelected && id > 0) host.openPage(forTopic(topic.copy(id = id)))
                }
            }
        }
        dialog.show()
    }

    private fun removeTopic(topic: SignalTopic) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_topic_delete)
            .setMessage(getString(R.string.signals_topic_delete_message, topic.title))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.signals_topic_delete) { _, _ ->
                work {
                    withContext(Dispatchers.IO) { model.store.deleteTopic(topic.id) }
                    model.changed()
                }
            }.show()
    }

    private fun refreshPage(): Job {
        if (savedSelected || managementSelected || topicsSelected) return render()
        return when (displayedPage()) {
            SearchPage.FEEDS -> refreshDirectory()
            SearchPage.PODCASTS -> render()
            SearchPage.ARTICLES -> refresh()
        }
    }

    fun refresh() = refreshArticles(includePodcasts = isCombinedTimeline())

    private fun isCombinedTimeline() = allSelected && selectedFeed == null && query.isBlank() && !searchFocused

    private fun refreshArticles(includePodcasts: Boolean) = work {
        val feed = selectedFeed ?: withContext(Dispatchers.IO) {
            model.store.topic(topicId)?.source?.takeIf(String::isNotEmpty)
        }
        val failures = coroutineScope {
            val podcastFailures = if (includePodcasts) async { notifications.refreshPodcasts() } else null
            notifications.checkSignals(only = feed).failures + (podcastFailures?.await() ?: 0)
        }
        render().join()
        toast(getString(if (failures > 0) R.string.signals_refresh_partial else R.string.signals_checked))
    }

    fun browse() {
        directoryBrowse = !directoryBrowse
        render()
    }

    fun refreshDirectory() = work {
        val refreshed = model.refreshDirectory(force = true)
        render().join()
        toast(getString(if (refreshed) R.string.signals_directory_updated else R.string.signals_directory_retained))
    }

    fun importSubscriptions() = importFile.launch(arrayOf("*/*"))
    fun exportSubscriptions() = exportFile.launch("antenna-signals.opml")

    fun configureFeed() {
        selectedFeed?.let(::configureFeed)
    }

    private fun configureFeed(current: String) {
        work {
            val subscription = withContext(Dispatchers.IO) { model.store.subscription(current) } ?: return@work
            val labels = resources.getStringArray(R.array.signals_feed_intervals)
            val intervals = resources.getStringArray(R.array.signals_feed_interval_values)
            val modes = resources.getStringArray(R.array.signals_alert_modes)
            val modeValues = listOf("immediate", "rules", "digest", "silent")
            var interval = intervals.indexOf(subscription.interval.toString()).coerceAtLeast(0)
            var mode = modeValues.indexOf(subscription.mode).coerceAtLeast(0)
            val form = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                val margin = (24 * resources.displayMetrics.density).toInt()
                setPadding(margin, 0, margin, 0)
            }
            val title = EditText(requireContext()).apply {
                setSingleLine()
                hint = getString(R.string.signals_feed_name)
                setText(subscription.source.title)
            }
            val words = EditText(requireContext()).apply {
                hint = getString(R.string.signals_keywords_hint)
                setText(subscription.keywords)
                isVisible = mode == 1
            }
            val remainingDays = if (subscription.expiresAt == 0L) 0
            else ((subscription.expiresAt - System.currentTimeMillis() + SignalStore.DAY - 1)
                .coerceAtLeast(SignalStore.DAY) / SignalStore.DAY).toInt()
            val expiration = EditText(requireContext()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = getString(R.string.signals_expiry_hint)
                setSingleLine()
                setText(remainingDays.toString())
            }
            val expirationLabel = TextView(requireContext()).apply { setText(R.string.signals_expiry_days) }
            val frequency = TextView(requireContext()).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Subtitle1)
                minHeight = (48 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
                text = labels[interval]
                setOnClickListener {
                    MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_frequency)
                        .setSingleChoiceItems(labels, interval) { dialog, index ->
                            interval = index
                            text = labels[index]
                            dialog.dismiss()
                        }.show()
                }
            }
            val alerts = TextView(requireContext()).apply {
                setTextAppearance(com.google.android.material.R.style.TextAppearance_MaterialComponents_Subtitle1)
                minHeight = (48 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
                text = modes[mode]
                setOnClickListener {
                    MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_alert_mode)
                        .setSingleChoiceItems(modes, mode) { dialog, index ->
                            mode = index
                            text = modes[index]
                            words.isVisible = index == 1
                            dialog.dismiss()
                        }.show()
                }
            }
            listOf(title, frequency, alerts, words, expirationLabel, expiration).forEach { form.addView(it) }
            val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_feed_settings)
                .setView(ScrollView(requireContext()).apply { addView(form) }).setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.podcast_unsubscribe) { _, _ -> confirmUnsubscribe(subscription.source) }
                .setPositiveButton(R.string.signals_save, null).create()
            dialog.setOnShowListener {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val days = expiration.text.toString().trim().ifEmpty { "0" }.toIntOrNull()
                    if (days == null || days !in 0..3650) {
                        expiration.error = getString(R.string.signals_expiry_invalid)
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    work {
                        withContext(Dispatchers.IO) {
                            model.store.configure(current, title.text.toString().trim().take(200), intervals[interval].toInt(),
                                modeValues[mode], words.text.toString().take(800),
                                if (days == remainingDays) null else Signals.expiresAfter(days))
                        }
                        notifications.subscriptionsChanged()
                        model.changed()
                    }
                }
            }
            dialog.show()
        }
    }

    private fun chooseFeed() = work {
        val sources = withContext(Dispatchers.IO) { model.store.subscriptions().map { it.source } }
        if (sources.isEmpty()) {
            addFeed()
            return@work
        }
        val labels = (listOf(getString(R.string.signals_all_feeds)) + sources.map { it.title }).toTypedArray()
        val selection = sources.indexOfFirst { it.url == selectedFeed } + 1
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_feeds)
            .setSingleChoiceItems(labels, selection) { dialog, index ->
                selectedFeed = sources.getOrNull(index - 1)?.url
                directoryBrowse = false
                list.scrollToPosition(0)
                host.invalidateOptionsMenu()
                render()
                dialog.dismiss()
            }.setNeutralButton(R.string.signals_add_feed) { _, _ -> addFeed() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    fun hasFeedSelected() = selectedFeed != null

    fun canMarkAllRead() = !savedSelected && !managementSelected && !topicMode &&
        displayedPage() == SearchPage.ARTICLES && query.isBlank() && !searchFocused

    fun markAllRead() {
        if (!canMarkAllRead()) return
        val feed = selectedFeed
        work {
            val articleCount = model.markAllRead(feed, notifications.inbox)
            val count = if (isCombinedTimeline()) articleCount + withContext(Dispatchers.IO) {
                val subscriptions = PodcastLibrary(requireContext()).subscriptions().mapTo(hashSetOf()) { it.feedUrl }
                notifications.inbox.markPodcastsRead(subscriptions)
            } else articleCount
            notifications.refreshDeviceNotifications()
            val message = if (isCombinedTimeline()) R.plurals.signals_items_marked_read else R.plurals.signals_marked_read
            toast(resources.getQuantityString(message, count, count))
        }
    }

    private fun preview(url: String) = work {
        val found = model.discover(url)
        when (found.size) {
            0 -> MaterialAlertDialogBuilder(requireContext()).setMessage(R.string.signals_no_feeds)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.signals_watch_page) { _, _ -> previewPage(url) }.show()
            1 -> previewFeed(found.first())
            else -> MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_choose_feed)
                .setItems(found.map { it.source.title.ifBlank { it.source.url } }.toTypedArray()) { _, index ->
                    previewFeed(found[index])
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    private fun previewFeed(feed: SignalFeed) {
        val title = feed.source.title.ifBlank { feed.source.url }
        val latest = feed.entries.take(5).joinToString("\n") { "• ${it.title}" }
        MaterialAlertDialogBuilder(requireContext()).setTitle(title)
            .setMessage(listOf(feed.source.url, latest).filter(String::isNotEmpty).joinToString("\n\n"))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.podcast_subscribe) { _, _ ->
                work {
                    model.subscribe(feed)
                    notifications.subscriptionsChanged()
                    if (managementSelected) render() else openFeed(feed.source.url)
                }
            }.show()
    }

    private fun confirmUnsubscribe(source: SignalSource) {
        MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.podcast_unsubscribe)
            .setMessage(getString(R.string.signals_remove_feed, source.title))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.podcast_unsubscribe) { _, _ ->
                work {
                    model.unsubscribe(source.url)
                    if (selectedFeed == source.url) selectedFeed = null
                    host.invalidateOptionsMenu()
                    notifications.subscriptionsChanged()
                    render()
                }
            }.show()
    }

    private fun removeSelectedFeeds() = work {
        val sources = withContext(Dispatchers.IO) { model.store.subscriptions().map { it.source } }
        if (sources.isEmpty()) return@work
        val selected = linkedSetOf<String>()
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_remove_feeds)
            .setMultiChoiceItems(sources.map { it.title }.toTypedArray(), null) { connection, index, checked ->
                val url = sources[index].url
                if (checked) selected.add(url) else selected.remove(url)
                (connection as androidx.appcompat.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                    .isEnabled = selected.isNotEmpty()
            }.setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.signals_remove_feeds) { _, _ ->
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_remove_feeds)
                    .setMessage(R.string.signals_remove_feeds_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.signals_remove_feeds) { _, _ ->
                        work {
                            model.unsubscribe(selected)
                            notifications.subscriptionsChanged()
                        }
                    }.show()
            }.create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled = false
        }
        dialog.show()
    }

    private fun displayedPage(): SearchPage = when {
        savedSelected || topicMode -> SearchPage.ARTICLES
        searchFocused || query.isNotBlank() -> searchPage
        directoryBrowse -> SearchPage.FEEDS
        else -> SearchPage.ARTICLES
    }

    private fun render(debounce: Boolean = false): Job {
        renderJob?.cancel()
        nextPageJob?.cancel()
        timeline = null
        sections = null
        val term = query.trim()
        val feed = selectedFeed
        val searching = searchFocused || term.isNotEmpty()
        val page = displayedPage()
        val manager = managementSelected
        searchTabs.isVisible = searching && !savedSelected && !manager && !topicMode
        feedControls.isVisible = !manager && !topicMode && page == SearchPage.ARTICLES
        unread.isVisible = !savedSelected
        unread.setText(when {
            unreadOnly -> R.string.signals_unread_only
            isCombinedTimeline() -> R.string.signals_all_items
            else -> R.string.signals_all_articles
        })
        host.updateSignalReadAction(this)
        saveTopicButton.isVisible = topicsSelected || (!topicMode && !manager && !savedSelected &&
            page == SearchPage.ARTICLES && SignalStore.searchWords(term).isNotEmpty())
        searchOnlineButton.isVisible = !topicMode && !manager && !savedSelected &&
            page == SearchPage.FEEDS && SignalStore.searchWords(term).isNotEmpty()
        older.isVisible = false
        val saved = savedSelected
        val filter = unreadOnly && !saved
        val all = allSelected
        val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val signals = model
        val podcasts = PodcastLibrary(requireContext())
        val relatedSearch = prefs.getBoolean("signals_related_search", false)
        val job = viewLifecycleOwner.lifecycleScope.launch {
            if (debounce) delay(180)
            if (topicsSelected) {
                val topics = withContext(Dispatchers.IO) { signals.store.topics() }
                showRows(topics.map { topic ->
                    SignalRow(topic.title, topic.query, false, { host.openPage(forTopic(topic)) },
                        listOf(R.string.signals_topic_edit to { editTopic(topic) },
                            R.string.signals_topic_delete to { removeTopic(topic) }))
                }, R.string.signals_topic_empty)
                return@launch
            }
            if (topicId != 0L) {
                val topic = withContext(Dispatchers.IO) { signals.store.topic(topicId) }
                val articles = if (topic == null) emptyList() else withContext(Dispatchers.IO) {
                    signals.store.articles(null, saved = false, query = term, topic = topic)
                }
                showRows(articleRows(articles, canGroup = topic?.groupStories == true), R.string.signals_topic_matches_empty)
                return@launch
            }
            if (manager) {
                val subscriptions = withContext(Dispatchers.IO) { signals.store.subscriptions() }
                removeFeeds.isEnabled = subscriptions.isNotEmpty()
                val rows = subscriptions.filter {
                    it.source.title.contains(term, true) || it.source.url.contains(term, true)
                }.map(::managedRow)
                showRows(rows, if (term.isEmpty()) R.string.signals_manage_empty else R.string.signals_no_matching_feeds)
                return@launch
            }
            if (page == SearchPage.FEEDS) {
                val (sources, followed) = withContext(Dispatchers.IO) {
                    val subscribed = signals.store.subscriptions().map { it.source }
                    val matches = subscribed.filter { it.title.contains(term, true) || it.url.contains(term, true) }
                    val directory = if (term.isEmpty()) signals.directory().take(80) else signals.searchDirectory(term)
                    (matches + directory).distinctBy { it.url } to subscribed.mapTo(hashSetOf()) { it.url }
                }
                val known = (sources.map { it.url } + followed).mapTo(hashSetOf(), SignalFeedClient::directoryKey)
                val additional = onlineResults.filter { known.add(SignalFeedClient.directoryKey(it.url)) }
                val rows = buildList {
                    if (additional.isNotEmpty()) {
                        add(SignalRow(getString(R.string.signals_online_results), "", false, heading = true))
                        addAll(additional.map { feedRow(it, false) })
                        if (sources.isNotEmpty()) {
                            add(SignalRow(getString(R.string.signals_local_results), "", false, heading = true))
                        }
                    }
                    addAll(sources.map { feedRow(it, it.url in followed) })
                }
                showRows(rows, R.string.signals_no_matching_feeds)
                return@launch
            }
            if (page == SearchPage.PODCASTS) {
                val app = host.application as RadioDroidApp
                val locale = resources.configuration.locales[0]
                val (shows, failed) = withContext(Dispatchers.IO) {
                    val local = podcasts.subscriptions().filter { it.title.contains(term, true) || it.publisher.contains(term, true) }
                    if (term.length < 2) return@withContext local to false
                    try {
                        val client = app.newHttpClient().callTimeout(15, TimeUnit.SECONDS).build()
                        (local + PodcastCatalog(client).search(term, locale)).distinctBy { it.feedUrl } to false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        local to true
                    }
                }
                showRows(shows.map(::podcastRow), if (failed) R.string.podcast_search_error else R.string.podcast_no_results)
                return@launch
            }
            val paged = !saved && term.isEmpty()
            val includeUnfollowedSaved = all && !filter
            val combined = all && !searching && term.isEmpty() && feed == null && !saved
            val inbox = notifications.inbox
            val (subscription, articlePage, podcastRows) = withContext(Dispatchers.IO) {
                val selected = feed?.let(signals.store::subscription)
                val result = if (paged) signals.store.timeline(feed, filter, includeUnfollowedSaved) else {
                    val exact = signals.store.articles(feed, saved, term, filter, includeUnfollowedSaved)
                    val related = if (term.isNotEmpty() && relatedSearch) {
                        signals.store.relatedSearch(term, signals.store.articles(feed, saved, "", filter,
                            includeUnfollowedSaved))
                    } else emptyList()
                    SignalArticlePage((exact + related).distinctBy { it.id }, null)
                }
                val pod = if (combined) {
                    val subscribed = podcasts.subscriptions().associateBy { it.feedUrl }
                    val episodes = inbox.podcastEpisodes().filter { it.url in subscribed && (!filter || !it.read) }
                        .map { it to subscribed.getValue(it.url) }
                    PodcastSection(episodes, subscribed.isNotEmpty(), podcasts.downloads().isNotEmpty())
                } else null
                Triple(selected, result, pod)
            }
            if (feed != null && subscription == null) {
                selectedFeed = null
                host.invalidateOptionsMenu()
                render()
                return@launch
            }
            choose.text = subscription?.source?.title ?: getString(R.string.signals_all_feeds)
            older.isVisible = subscription?.next?.isNotEmpty() == true && term.isEmpty() && !saved
            val groups = groupArticles(articlePage.articles, canGroup = feed == null && !saved)
            timeline = articlePage.next?.let { Timeline(feed, filter, includeUnfollowedSaved, if (combined) 1 else 0, groups, it) }
            val failed = subscription?.failures?.let { it > 0 } == true
            val articleRows = groups.map(::articleRow) + listOfNotNull(timeline?.let { moreArticlesRow() })
            val articleMessage = when {
                failed -> R.string.signals_refresh_partial
                term.isNotEmpty() -> R.string.signals_no_matching_articles
                saved -> R.string.signals_saved_empty
                filter && combined -> R.string.signals_no_unread_articles
                filter -> R.string.signals_no_unread
                else -> R.string.signals_empty
            }
            if (combined) {
                val podcastSection = buildList {
                    if (podcastRows != null) {
                        addAll(podcastRows.episodes.map { (episode, show) -> episodeRow(episode, show) })
                        if (isEmpty() && podcastRows.subscribed) {
                            add(messageRow(if (filter) R.string.signals_no_unseen_episodes else R.string.signals_no_recent_episodes))
                        }
                        if (podcastRows.downloads) add(SignalRow(getString(R.string.signals_podcast_downloads), "", false,
                            { host.openPage(PodcastFragment.forDownloads()) }))
                    }
                }
                sections = Sections(articleRows.ifEmpty { listOf(messageRow(articleMessage)) }, podcastSection)
                showSections()
            } else showRows(articleRows, articleMessage, failed)
        }
        renderJob = job
        return job
    }

    private fun showRows(rows: List<SignalRow>, message: Int, showMessage: Boolean = false) {
        adapter.replace(rows)
        status.isVisible = rows.isEmpty() || showMessage
        status.setText(message)
    }

    private fun showSections() {
        val shown = sections ?: return
        status.isVisible = false
        adapter.replace(buildList {
            add(sectionHeader(R.string.signals_articles, articlesExpanded) {
                articlesExpanded = !articlesExpanded
                nextPageJob?.cancel()
                showSections()
            })
            if (articlesExpanded) addAll(shown.articles)
            if (shown.podcasts.isNotEmpty()) {
                add(sectionHeader(R.string.podcasts, podcastsExpanded) {
                    podcastsExpanded = !podcastsExpanded
                    showSections()
                })
                if (podcastsExpanded) addAll(shown.podcasts)
            }
        })
    }

    private fun sectionHeader(label: Int, expanded: Boolean, toggle: () -> Unit) =
        SignalRow(getString(label), "", false, toggle, heading = true, expanded = expanded)

    private fun messageRow(label: Int) = SignalRow(getString(label), "", false)

    private fun moreArticlesRow() = SignalRow(getString(R.string.signals_load_more), "", false, ::loadMoreArticles)

    private fun loadMoreArticles() {
        val current = timeline ?: return
        if (nextPageJob?.isActive == true || sections != null && !articlesExpanded) return
        val store = model.store
        nextPageJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    store.timeline(current.feed, current.unread, current.includeUnfollowedSaved, current.next)
                }
                val groups = groupArticles(page.articles, current.feed == null, current.groups)
                val articleRows = sections?.articles?.take(current.groups.size)?.toMutableList()
                for (index in current.groups.indices) {
                    if (groups[index] != current.groups[index]) {
                        val row = articleRow(groups[index])
                        adapter.update(current.offset + index, row)
                        articleRows?.set(index, row)
                    }
                }
                timeline = page.next?.let { current.copy(groups = groups, next = it) }
                val added = groups.drop(current.groups.size).map(::articleRow) + listOfNotNull(timeline?.let { moreArticlesRow() })
                adapter.replacePageControl(current.offset + current.groups.size, added)
                if (articleRows != null) sections = sections?.copy(articles = articleRows + added)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                toast(getString(R.string.signals_load_more_failed))
            }
        }
    }

    private fun openFeed(url: String) {
        selectedFeed = url
        directoryBrowse = false
        list.scrollToPosition(0)
        query = ""
        onlineResults = emptyList()
        host.finishSearchInput()
        host.invalidateOptionsMenu()
        render()
    }

    private fun podcastRow(show: PodcastShow) = SignalRow(show.title, show.publisher, false,
        { host.openPage(PodcastFragment.forShow(show)) },
        listOf(R.string.podcast_share_feed to { PlaybackShare.show(requireContext(), show.title, show.feedUrl) }),
        artwork = SignalFeedClient.url(show.imageUrl))

    private fun episodeRow(episode: SubscriptionUpdate, show: PodcastShow): SignalRow {
        fun setRead(read: Boolean) {
            if (read) notifications.inbox.markRead(episode.id) else notifications.inbox.markUnread(episode.id)
            notifications.refreshDeviceNotifications()
        }
        val age = DateUtils.getRelativeTimeSpanString(episode.received, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        return SignalRow(episode.title, getString(R.string.notify_entry_source, show.title, age), !episode.read, {
            setRead(true)
            host.openPage(PodcastFragment.forShow(show, episodeId = episode.id))
        }, listOf((if (episode.read) R.string.signals_mark_unread else R.string.signals_mark_read) to {
            setRead(!episode.read)
        }), artwork = SignalFeedClient.url(show.imageUrl))
    }

    private fun feedRow(source: SignalSource, subscribed: Boolean): SignalRow {
        val address = if (source.url.startsWith(PageWatch.PREFIX)) source.site else source.url
        val subtitle = if (subscribed) getString(R.string.signals_following) else source.topic.ifBlank { address }
        return SignalRow(source.title, subtitle, false,
            { if (subscribed) openFeed(source.url) else preview(source.url) },
            listOf(R.string.playback_share to { PlaybackShare.show(requireContext(), source.title, address) }))
    }

    private fun managedRow(feed: SignalSubscription): SignalRow {
        val source = feed.source
        val expiry = feed.expiresAt.takeIf { it > 0 }?.let {
            val date = DateUtils.formatDateTime(requireContext(), it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
            getString(R.string.signals_expiry_date, date)
        }
        val kind = if (source.url.startsWith(PageWatch.PREFIX)) getString(R.string.signals_watch_source) else null
        return SignalRow(source.title, listOfNotNull(kind, source.site.ifBlank { source.url }, expiry).joinToString(" · "),
            false, { configureFeed(source.url) }, remove = { confirmUnsubscribe(source) })
    }

    private suspend fun articleRows(articles: List<SignalArticle>, canGroup: Boolean): List<SignalRow> =
        groupArticles(articles, canGroup).map(::articleRow)

    private suspend fun groupArticles(articles: List<SignalArticle>, canGroup: Boolean,
                                      existing: List<ArticleGroup> = emptyList()): List<ArticleGroup> =
        withContext(Dispatchers.Default) {
            val grouped = existing.toMutableList()
            val firstCandidate = if (articles.isEmpty()) 0 else grouped.indexOfFirst {
                it.item.date - articles.first().date < 3 * SignalStore.DAY
            }.let { if (it < 0) grouped.size else it }
            for (article in articles) {
                val match = if (canGroup) (firstCandidate until grouped.size).firstOrNull { index ->
                    val item = grouped[index].item
                    kotlin.math.abs(item.date - article.date) < 3 * SignalStore.DAY && SignalStore.sameStory(item, article)
                } else null
                if (match == null) grouped += ArticleGroup(article)
                else grouped[match] = grouped[match].let { it.copy(count = it.count + 1) }
            }
            grouped
        }

    private fun articleRow(group: ArticleGroup): SignalRow {
        val (item, count) = group
        val age = DateUtils.getRelativeTimeSpanString(item.date, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        val publishers = if (count > 1) getString(R.string.signals_related_count, count) else item.publisher
        val summary = listOf(publishers, age, if (item.updatedAt > 0) getString(R.string.signals_updated) else "",
            if (item.offlineBytes > 0) getString(R.string.signals_offline_ready) else "")
            .filter { it.isNotEmpty() }.joinToString(" · ")
        return SignalRow(item.title, summary, !item.read, { host.openPage(SignalArticleFragment.forId(item.id)) },
            listOf(
                (if (item.read) R.string.signals_mark_unread else R.string.signals_mark_read) to {
                    work {
                        withContext(Dispatchers.IO) { model.store.markRead(item.id, !item.read) }
                        if (!item.read) {
                            notifications.inbox.markRead(item.id)
                            notifications.refreshDeviceNotifications()
                        }
                        model.changed()
                    }
                },
                (if (item.offlineBytes > 0) R.string.signals_remove_download else R.string.signals_save_offline) to {
                    work {
                        if (item.offlineBytes > 0) model.removeOffline(item.id)
                        else if (!model.save(item.id, true)) toast(getString(R.string.signals_save_failed))
                    }
                }
            ), artwork = item.image, offlineId = item.id.takeIf { item.offlineBytes > 0 })
    }

    private fun work(action: suspend () -> Unit): Job {
        operation?.takeIf { it.isActive }?.let { return it }
        val job = viewLifecycleOwner.lifecycleScope.launch {
            progress.isVisible = !swipe.isRefreshing
            try {
                action()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                toast(getString(R.string.signals_request_failed))
            } finally {
                progress.isVisible = false
            }
        }
        operation = job
        return job
    }

    private fun toast(message: String) = Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val SAVED = "saved"
        private const val SHARED = "shared"
        private const val QUERY = "query"
        private const val FEED = "feed"
        private const val UNREAD = "unread"
        private const val ARTICLES_EXPANDED = "articles_expanded"
        private const val PODCASTS_EXPANDED = "podcasts_expanded"
        private const val BROWSE = "browse"
        private const val SEARCH_PAGE = "search_page"
        private const val ALL = "all"
        private const val MANAGE = "manage"
        private const val TOPICS = "topics"
        private const val TOPIC_ID = "topic_id"
        private const val TOPIC_TITLE = "topic_title"

        @JvmStatic fun forSection(saved: Boolean) = SignalsFragment().apply {
            arguments = Bundle().apply { putBoolean(SAVED, saved) }
        }

        @JvmStatic fun forAll() = SignalsFragment().apply {
            arguments = Bundle().apply { putBoolean(ALL, true) }
        }

        @JvmStatic fun forTopics() = SignalsFragment().apply {
            arguments = Bundle().apply { putBoolean(TOPICS, true) }
        }

        private fun forTopic(topic: SignalTopic) = SignalsFragment().apply {
            arguments = Bundle().apply {
                putLong(TOPIC_ID, topic.id)
                putString(TOPIC_TITLE, topic.title)
            }
        }

        private fun forManagement() = SignalsFragment().apply {
            arguments = Bundle().apply { putBoolean(MANAGE, true) }
        }

        @JvmStatic fun forShared(text: String) = SignalsFragment().apply {
            arguments = Bundle().apply {
                val first = Regex("https?://[^\\s<>]+").find(text)?.value?.trimEnd('.', ',', ')')
                putString(SHARED, SignalFeedClient.address(first ?: text))
            }
        }
    }
}

private data class SignalRow(val title: String, val detail: String, val unread: Boolean,
                             val open: (() -> Unit)? = null, val actions: List<Pair<Int, () -> Unit>> = emptyList(),
                             val heading: Boolean = false, val remove: (() -> Unit)? = null,
                             val artwork: String = "", val offlineId: String? = null, val expanded: Boolean? = null)

private class SignalRows(
    private val viewScope: CoroutineScope,
    private val savedArticle: suspend (String) -> OfflineArticle?
) : RecyclerView.Adapter<SignalRows.Holder>() {
    private val rows = mutableListOf<SignalRow>()
    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.list_item_signal, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        bindArtwork(holder, row)
        holder.title.text = row.title
        holder.title.setTypeface(null,
            if (row.unread || row.heading) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        ViewCompat.setAccessibilityHeading(holder.title, row.heading)
        holder.chevron.isVisible = row.expanded != null
        ViewCompat.setStateDescription(holder.itemView, row.expanded?.let {
            holder.itemView.context.getString(if (it) R.string.signals_expanded else R.string.signals_collapsed)
        })
        if (row.expanded != null) holder.chevron.setImageResource(
            if (row.expanded) R.drawable.ic_expand_less_black_24dp else R.drawable.ic_expand_more_black_24dp)
        holder.detail.text = row.detail
        holder.detail.isVisible = row.detail.isNotEmpty()
        holder.itemView.setOnClickListener(row.open?.let { open -> View.OnClickListener { open() } })
        holder.itemView.isClickable = row.open != null
        holder.more.isVisible = row.actions.isNotEmpty() || row.remove != null
        holder.more.setImageResource(if (row.remove == null) R.drawable.ic_more_vert_black_24dp else R.drawable.ic_delete_white_24dp)
        holder.more.contentDescription = holder.more.context.getString(
            if (row.remove == null) R.string.podcast_row_actions else R.string.signals_remove_feed_action, row.title)
        holder.more.setOnClickListener {
            if (row.remove != null) {
                row.remove()
                return@setOnClickListener
            }
            PopupMenu(holder.more.context, holder.more).apply {
                row.actions.forEachIndexed { index, action -> menu.add(0, index, index, action.first) }
                setOnMenuItemClickListener { item -> row.actions[item.itemId].second(); true }
            }.show()
        }
    }

    private fun bindArtwork(holder: Holder, row: SignalRow) {
        clearArtwork(holder)
        val view = holder.artwork
        val size = view.layoutParams.width
        if (row.artwork.isNotBlank()) view.visibility = View.INVISIBLE
        fun loadThumbnail() {
            if (row.artwork.isBlank()) return
            Picasso.get().load(row.artwork).resize(size, size).centerCrop().into(view, object : Callback {
                override fun onSuccess() { view.isVisible = true }
                override fun onError(error: Exception) { view.isVisible = false }
            })
        }
        val offlineId = row.offlineId
        if (offlineId == null) {
            loadThumbnail()
        } else {
            holder.artworkJob = viewScope.launch {
                val images = savedArticle(offlineId)?.images.orEmpty()
                val encoded = images[row.artwork] ?: images.values.firstOrNull()
                val bitmap = withContext(Dispatchers.Default) {
                    encoded?.let { SignalArtwork.decode(it, size) }
                }
                if (bitmap == null) loadThumbnail()
                else {
                    view.setImageBitmap(bitmap)
                    view.isVisible = true
                }
            }
        }
    }

    private fun clearArtwork(holder: Holder) {
        holder.artworkJob?.cancel()
        holder.artworkJob = null
        Picasso.get().cancelRequest(holder.artwork)
        holder.artwork.setImageDrawable(null)
        holder.artwork.isVisible = false
    }

    override fun onViewRecycled(holder: Holder) {
        clearArtwork(holder)
        super.onViewRecycled(holder)
    }

    fun replace(items: List<SignalRow>) {
        rows.clear()
        rows.addAll(items)
        notifyDataSetChanged()
    }

    fun update(index: Int, item: SignalRow) {
        rows[index] = item
        notifyItemChanged(index)
    }

    fun replacePageControl(index: Int, items: List<SignalRow>) {
        rows.removeAt(index)
        notifyItemRemoved(index)
        rows.addAll(index, items)
        if (items.isNotEmpty()) notifyItemRangeInserted(index, items.size)
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.signalRowTitle)
        val detail: TextView = view.findViewById(R.id.signalRowDetail)
        val more: ImageButton = view.findViewById(R.id.signalRowMenu)
        val artwork: ImageView = view.findViewById(R.id.signalRowArtwork)
        val chevron: ImageView = view.findViewById(R.id.signalSectionChevron)
        var artworkJob: Job? = null
    }
}
