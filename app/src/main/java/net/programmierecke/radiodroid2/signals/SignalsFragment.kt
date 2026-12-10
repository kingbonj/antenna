package net.programmierecke.radiodroid2.signals

import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.ActivityMain
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.SubscriptionNotifications
import net.programmierecke.radiodroid2.ToolbarSearch
import net.programmierecke.radiodroid2.sharing.PlaybackShare

class SignalsFragment : Fragment(R.layout.fragment_signals), ToolbarSearch {
    private val model get() = Signals.get(requireContext())
    private val host get() = requireActivity() as ActivityMain
    private val notifications get() = SubscriptionNotifications.get(requireContext())
    private lateinit var adapter: SignalRows
    private lateinit var status: TextView
    private lateinit var choose: TextView
    private lateinit var unread: TextView
    private lateinit var older: View
    private lateinit var progress: View
    private var query = ""
    private var selectedFeed: String? = null
    private var unreadOnly = false
    private var renderJob: Job? = null
    private var operation: Job? = null
    private var directoryBrowse = false

    val savedSelected: Boolean get() = arguments?.getBoolean(SAVED) == true

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work {
            val imported = model.importOpml(uri)
            notifications.signalsChanged()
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
        selectedFeed = savedInstanceState?.getString(FEED)
        unreadOnly = savedInstanceState?.getBoolean(UNREAD) ?: false
        directoryBrowse = savedInstanceState?.getBoolean(BROWSE) ?: false
        status = view.findViewById(R.id.signalsStatus)
        choose = view.findViewById(R.id.signalsChooseFeed)
        unread = view.findViewById(R.id.signalsUnread)
        older = view.findViewById(R.id.signalsOlder)
        progress = view.findViewById(R.id.signalsProgress)
        adapter = SignalRows()
        view.findViewById<RecyclerView>(R.id.signalsList).apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = this@SignalsFragment.adapter
        }
        choose.isVisible = !savedSelected
        choose.setOnClickListener { chooseFeed() }
        choose.setOnLongClickListener {
            if (selectedFeed != null) configureFeed() else chooseFeed()
            true
        }
        unread.setOnClickListener {
            unreadOnly = !unreadOnly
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
        if (!savedSelected) viewLifecycleOwner.lifecycleScope.launch { model.refreshDirectory(force = false) }
        if (savedInstanceState == null) arguments?.getString(SHARED)?.let { preview(it) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(QUERY, query)
        outState.putString(FEED, selectedFeed)
        outState.putBoolean(UNREAD, unreadOnly)
        outState.putBoolean(BROWSE, directoryBrowse)
        super.onSaveInstanceState(outState)
    }

    override fun getSearchHint() = if (savedSelected) R.string.signals_search_saved else R.string.signals_search
    override fun getSearchQuery() = query
    override fun onSearchChanged(text: String) {
        query = text
        if (::adapter.isInitialized) render(debounce = true)
    }

    override fun onSearchSubmitted(text: String) {
        val address = SignalFeedClient.address(text)
        if (!savedSelected && address.isNotEmpty()) preview(address) else render()
    }

    fun addFeed() {
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.signals_feed_url)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_add_feed)
            .setView(input).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.signals_preview, null).create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val url = SignalFeedClient.address(input.text.toString())
                if (url.isEmpty()) input.error = getString(R.string.signals_invalid_url)
                else {
                    dialog.dismiss()
                    preview(url)
                }
            }
        }
        dialog.show()
    }

    fun refresh() = work {
        val result = notifications.checkSignals(only = selectedFeed)
        if (result.failures > 0) toast(getString(R.string.signals_refresh_partial))
        else toast(getString(R.string.signals_checked))
    }

    fun browse() {
        directoryBrowse = !directoryBrowse
        render()
    }

    fun refreshDirectory() = work {
        val refreshed = model.refreshDirectory(force = true)
        toast(getString(if (refreshed) R.string.signals_directory_updated else R.string.signals_directory_retained))
    }

    fun importSubscriptions() = importFile.launch(arrayOf("*/*"))
    fun exportSubscriptions() = exportFile.launch("antenna-signals.opml")

    fun configureFeed() {
        val current = selectedFeed ?: return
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
            listOf(title, frequency, alerts, words).forEach { form.addView(it) }
            MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.signals_feed_settings)
                .setView(form).setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.podcast_unsubscribe) { _, _ -> confirmUnsubscribe(subscription.source) }
                .setPositiveButton(R.string.signals_save) { _, _ ->
                    work {
                        withContext(Dispatchers.IO) {
                            model.store.configure(current, title.text.toString().trim().take(200), intervals[interval].toInt(),
                                modeValues[mode], words.text.toString().take(800))
                        }
                        notifications.signalsChanged()
                        model.changed()
                    }
                }.show()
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
                host.invalidateOptionsMenu()
                render()
                dialog.dismiss()
            }.setNeutralButton(R.string.signals_add_feed) { _, _ -> addFeed() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    fun hasFeedSelected() = selectedFeed != null

    private fun preview(url: String) = work {
        val found = model.discover(url)
        when (found.size) {
            0 -> toast(getString(R.string.signals_no_feeds))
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
                    selectedFeed = feed.source.url
                    directoryBrowse = false
                    query = ""
                    host.invalidateOptionsMenu()
                    notifications.signalsChanged()
                    render()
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
                    selectedFeed = null
                    host.invalidateOptionsMenu()
                    notifications.signalsChanged()
                    render()
                }
            }.show()
    }

    private fun render(debounce: Boolean = false) {
        renderJob?.cancel()
        val signals = model
        val term = query.trim()
        val feed = selectedFeed
        val saved = savedSelected
        val filter = unreadOnly
        val browse = directoryBrowse
        renderJob = viewLifecycleOwner.lifecycleScope.launch {
            if (debounce) delay(180)
            val (subscription, articles, sources) = withContext(Dispatchers.IO) {
                val selected = feed?.let(signals.store::subscription)
                val exact = if (browse && term.isEmpty()) emptyList() else signals.store.articles(feed, saved, term, filter)
                val related = if (term.isNotEmpty() && androidx.preference.PreferenceManager
                        .getDefaultSharedPreferences(requireContext()).getBoolean("signals_related_search", false)) {
                    signals.store.relatedSearch(term, signals.store.articles(feed, saved, "", filter))
                } else emptyList()
                val matches = when {
                    saved -> emptyList()
                    term.isNotEmpty() -> signals.searchDirectory(term)
                    browse -> signals.directory().take(80)
                    else -> emptyList()
                }
                Triple(selected, (exact + related).distinctBy { it.id }, matches)
            }
            choose.text = subscription?.source?.title ?: getString(R.string.signals_all_feeds)
            unread.setText(if (unreadOnly) R.string.signals_unread_only else R.string.signals_all_articles)
            unread.isVisible = !browse
            older.isVisible = subscription?.next?.isNotEmpty() == true && term.isEmpty() && !saved
            val groups = withContext(Dispatchers.Default) {
                val grouped = mutableListOf<MutableList<SignalArticle>>()
                for (article in articles) {
                    val match = if (feed == null && !saved) grouped.firstOrNull {
                        kotlin.math.abs(it.first().date - article.date) < 3 * SignalStore.DAY &&
                            SignalStore.sameStory(it.first(), article)
                    } else null
                    if (match == null) grouped += mutableListOf(article) else match += article
                }
                grouped
            }
            val rows = groups.map { group ->
                val item = group.first()
                val age = DateUtils.getRelativeTimeSpanString(item.date, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                val publishers = if (group.size > 1) getString(R.string.signals_related_count, group.size) else item.publisher
                val summary = listOf(publishers, age, if (item.updatedAt > 0) getString(R.string.signals_updated) else "",
                    if (item.offlineBytes > 0) getString(R.string.signals_offline_ready) else "")
                    .filter { it.isNotEmpty() }.joinToString(" · ")
                SignalRow(item.title, summary, !item.read, { host.openPage(SignalArticleFragment.forId(item.id)) },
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
                    ))
            } + sources.map { source ->
                SignalRow(source.title, source.topic.ifBlank { source.url }, false, { preview(source.url) },
                    listOf(R.string.playback_share to { PlaybackShare.show(requireContext(), source.title, source.url) }))
            }
            adapter.replace(rows)
            status.isVisible = rows.isEmpty() || subscription?.failures?.let { it > 0 } == true
            status.setText(when {
                subscription?.failures?.let { it > 0 } == true -> R.string.signals_refresh_partial
                term.isNotEmpty() -> R.string.signals_no_results
                saved -> R.string.signals_saved_empty
                else -> R.string.signals_empty
            })
        }
    }

    private fun work(action: suspend () -> Unit) {
        if (operation?.isActive == true) return
        operation = viewLifecycleOwner.lifecycleScope.launch {
            progress.isVisible = true
            try {
                action()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                toast(getString(R.string.signals_request_failed))
            } finally {
                progress.isVisible = false
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val SAVED = "saved"
        private const val SHARED = "shared"
        private const val QUERY = "query"
        private const val FEED = "feed"
        private const val UNREAD = "unread"
        private const val BROWSE = "browse"

        @JvmStatic fun forSection(saved: Boolean) = SignalsFragment().apply {
            arguments = Bundle().apply { putBoolean(SAVED, saved) }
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
                             val open: () -> Unit, val actions: List<Pair<Int, () -> Unit>>)

private class SignalRows : RecyclerView.Adapter<SignalRows.Holder>() {
    private var rows = emptyList<SignalRow>()
    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.list_item_signal, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        holder.title.text = row.title
        holder.title.setTypeface(null, if (row.unread) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        holder.detail.text = row.detail
        holder.itemView.setOnClickListener { row.open() }
        holder.more.contentDescription = holder.more.context.getString(R.string.podcast_row_actions, row.title)
        holder.more.setOnClickListener {
            PopupMenu(holder.more.context, holder.more).apply {
                row.actions.forEachIndexed { index, action -> menu.add(0, index, index, action.first) }
                setOnMenuItemClickListener { item -> row.actions[item.itemId].second(); true }
            }.show()
        }
    }

    fun replace(items: List<SignalRow>) {
        rows = items
        notifyDataSetChanged()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.signalRowTitle)
        val detail: TextView = view.findViewById(R.id.signalRowDetail)
        val more: View = view.findViewById(R.id.signalRowMenu)
    }
}
