package net.programmierecke.radiodroid2

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.players.selector.AudioOutputs
import net.programmierecke.radiodroid2.players.selector.PlayerType
import net.programmierecke.radiodroid2.station.DataRadioStation
import net.programmierecke.radiodroid2.station.StationActions
import net.programmierecke.radiodroid2.station.StationArtwork
import net.programmierecke.radiodroid2.utils.refreshAtTopOf
import net.programmierecke.radiodroid2.youtube.YouTubeAudio
import java.util.Locale

class YouTubeFragment : Fragment(R.layout.fragment_youtube), ToolbarSearch, net.programmierecke.radiodroid2.MediaView {
    private lateinit var loading: View
    private lateinit var status: TextView
    private lateinit var list: RecyclerView
    private lateinit var adapter: AudioResults
    private var job: Job? = null
    private lateinit var access: YouTubeLibraryAccess
    private val library = YouTubeLibrary()
    private lateinit var heading: TextView
    private lateinit var action: TextView
    private var account: String? = null
    private val path = mutableListOf<Shelf>()
    private var music = false
    private var all = false
    private var query = ""
    private var queue: StationSaveManager? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val previous = PreferenceManager.getDefaultSharedPreferences(requireContext()).getString("youtube_section", "video")
        music = state?.getBoolean("music") ?: (previous == "music")
        all = state?.getBoolean("all") ?: (previous == "all")
        query = state?.getString("query").orEmpty()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putBoolean("music", music)
        state.putBoolean("all", all)
        state.putString("query", query)
    }

    override fun coversEnabled() = androidx.preference.PreferenceManager
        .getDefaultSharedPreferences(requireContext()).getBoolean("youtube_audio_cover", true)

    override fun setCovers(enabled: Boolean) {
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(requireContext())
            .edit().putBoolean("youtube_audio_cover", enabled).apply()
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

    override fun onViewCreated(view: View, state: Bundle?) {
        loading = view.findViewById(R.id.youtubeLoading)
        status = view.findViewById(R.id.youtubeStatus)
        list = view.findViewById(R.id.youtubeResults)
        heading = view.findViewById(R.id.youtubeShelfTitle)
        action = view.findViewById(R.id.youtubeShelfAction)
        access = YouTubeLibraryAccess(this)
        adapter = AudioResults(::playResult, { OfflineAudioActions.enqueue(requireActivity(), it) }) { shelf ->
            path.add(shelf)
            refreshSearch()
        }
        applyView(coversEnabled())
        list.adapter = adapter
        view.findViewById<SwipeRefreshLayout>(R.id.swiperefresh).refreshAtTopOf(list) {
            refreshSearch(fromSwipe = true)
        }

        refreshSearch()
        access.observe(this) { linked ->
            if (account != linked) {
                account = linked
                path.clear()
                if (query.isBlank()) refreshSearch()
            }
        }
    }

    override fun onDestroyView() {
        account = null
        list.adapter = null
        queue = null
        super.onDestroyView()
    }

    override fun getSearchQuery() = query
    override fun getSearchHint() = R.string.youtube_search_hint

    override fun onSearchChanged(text: String) {
        if (text == query) return
        query = text
        refreshSearch(debounce = true)
    }

    override fun onSearchSubmitted(text: String) {
        val direct = YouTubeAudio.fromLink(text.trim())
        if (direct != null) {
            direct.Name = getString(R.string.nav_item_youtube)
            play(direct)
        } else if (job?.isActive != true && adapter.itemCount == 0) {
            refreshSearch()
        }
    }

    private fun refreshSearch(debounce: Boolean = false, fromSwipe: Boolean = false): Job? {
        val text = query.trim()
        val searchMusic = music
        val searchAll = all
        val locale = resources.configuration.locales[0]
        job?.cancel()
        heading.isVisible = false
        action.isVisible = false
        if (!fromSwipe) {
            queue = null
            adapter.replace(emptyList())
        }
        val email = account
        if (text.isEmpty() && email != null) {
            if (searchAll && path.isEmpty()) {
                showAllCollections()
                return null
            }
            val shelf = path.lastOrNull() ?: startShelf()
            if (shelf != null) {
                return displayShelf(email, shelf, fromSwipe = fromSwipe)
            }
        }
        if (text.isEmpty() || YouTubeAudio.fromLink(text) != null) {
            loading.isVisible = false
            status.setText(when {
                text.isNotEmpty() -> R.string.youtube_submit_link
                searchAll -> R.string.youtube_all_search_prompt
                else -> R.string.youtube_search_prompt
            })
            status.isVisible = true
            return null
        }
        loading.isVisible = !fromSwipe
        status.isVisible = false
        val search = viewLifecycleOwner.lifecycleScope.launch {
            if (debounce) delay(350)
            val results = if (searchAll) coroutineScope {
                val videos = async { searchResults(text, false, locale) }
                val songs = async { searchResults(text, true, locale) }
                mergeYouTubeResults(videos.await(), songs.await())
            } else searchResults(text, searchMusic, locale)
            loading.isVisible = false
            if (results.isNullOrEmpty()) {
                if (results != null) {
                    queue = null
                    adapter.replace(emptyList())
                }
                status.setText(if (results == null) R.string.youtube_search_failed else R.string.youtube_no_results)
                status.isVisible = true
            } else {
                queue = StationSaveManager.playbackSnapshot(requireContext(), results)
                adapter.replace(results.map(::LibraryTrack))
                list.scrollToPosition(0)
            }
        }
        job = search
        return search
    }

    private suspend fun searchResults(text: String, music: Boolean, locale: Locale): List<DataRadioStation>? = try {
        withContext(Dispatchers.IO) { YouTubeAudio.search(text, music, locale) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun showAllCollections() {
        heading.setText(R.string.youtube_library)
        heading.isVisible = true
        loading.isVisible = false
        status.isVisible = false
        adapter.replace(listOf(
            Shelf("subscriptions", getString(R.string.youtube_subscriptions), musicMode = false),
            Shelf("playlists", getString(R.string.youtube_playlists), musicMode = false),
            Shelf("likes", getString(R.string.youtube_likes), musicMode = false),
            Shelf("likes", getString(R.string.youtube_liked_music), musicMode = true)
        ))
    }

    fun closeCollection(): Boolean {
        if (path.isEmpty()) return false
        path.removeAt(path.lastIndex)
        refreshSearch()
        return true
    }

    private fun startShelf(): Shelf? {
        val preferences = PreferenceManager.getDefaultSharedPreferences(requireContext())
        val key = if (music) "youtube_music_start" else "youtube_start"
        val kind = preferences.getString(key, if (music) "library" else "subscriptions")
        return when (kind) {
            "subscriptions" -> Shelf(kind, getString(R.string.youtube_subscriptions))
            "library" -> Shelf(kind, getString(R.string.youtube_library))
            "playlists" -> Shelf(kind, getString(R.string.youtube_playlists))
            "likes" -> Shelf(kind, getString(if (music) R.string.youtube_liked_music else R.string.youtube_likes))
            else -> null
        }
    }

    private fun displayShelf(email: String, shelf: Shelf, page: String? = null, fromSwipe: Boolean = false): Job? {
        heading.text = shelf.title
        heading.isVisible = true
        action.isVisible = false
        status.isVisible = false
        if (shelf.kind == "library") {
            loading.isVisible = false
            adapter.replace(listOf(Shelf("playlists", getString(R.string.youtube_playlists)),
                Shelf("likes", getString(R.string.youtube_liked_music))))
            return null
        }

        val musicMode = shelf.musicMode ?: music
        loading.isVisible = !fromSwipe
        val load = viewLifecycleOwner.lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val token = access.token(email)
                    try {
                        library.load(shelf, musicMode, page, token)
                    } catch (error: LibraryFailure) {
                        if (!error.expired) throw error
                        ensureActive()
                        access.invalidate(token)
                        library.load(shelf, musicMode, page, access.token(email))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                loading.isVisible = false
                status.setText((error as? LibraryFailure)?.messageId ?: R.string.youtube_library_failed)
                status.isVisible = true
                if (error is LibraryFailure && error.messageId == R.string.youtube_library_grant) {
                    action.setText(R.string.youtube_account_title)
                    action.setOnClickListener {
                        FragmentSettings.openNewSettingsSubFragment(requireActivity() as ActivityMain,
                            FragmentSettings.YOUTUBE_ACCOUNT_SETTINGS)
                    }
                } else {
                    action.setText(R.string.youtube_library_retry)
                    action.setOnClickListener { displayShelf(email, shelf, page) }
                }
                action.isVisible = true
                return@launch
            }
            loading.isVisible = false
            val contents = if (all) result.entries.map { entry ->
                if (entry is Shelf) entry.copy(musicMode = musicMode) else entry
            } else result.entries
            val entries = if (page == null) contents else adapter.items + contents
            adapter.replace(entries)
            val tracks = entries.filterIsInstance<LibraryTrack>().map { it.station }
            queue = if (tracks.isEmpty()) null else StationSaveManager.playbackSnapshot(requireContext(), tracks)
            status.setText(if (result.next == null) R.string.youtube_library_empty else R.string.youtube_library_empty_page)
            status.isVisible = entries.isEmpty()
            if (page == null) list.scrollToPosition(0)
            if (result.next != null) {
                action.setText(R.string.youtube_library_more)
                action.setOnClickListener { displayShelf(email, shelf, result.next) }
                action.isVisible = true
            }
        }
        job = load
        return load
    }

    fun isMusicMode() = music

    fun isAllMode() = all

    fun selectAllMode() {
        if (all && path.isEmpty()) return
        changeSection("all")
    }

    fun selectMusicMode(selected: Boolean) {
        if (!all && music == selected && path.isEmpty()) return
        changeSection(if (selected) "music" else "video")
    }

    private fun changeSection(section: String) {
        all = section == "all"
        music = section == "music"
        PreferenceManager.getDefaultSharedPreferences(requireContext()).edit().putString("youtube_section", section).apply()
        path.clear()
        refreshSearch()
        requireActivity().invalidateOptionsMenu()
    }

    private fun playResult(source: DataRadioStation) = play(source.forQueue(queue))

    private fun play(source: DataRadioStation) {
        val app = requireActivity().application as RadioDroidApp
        Utils.playAndWarnIfMetered(app, source, PlayerType.RADIODROID) {
            AudioOutputs.selectPhone(app, source)
        }
    }

    private class AudioResults(
        private val play: (DataRadioStation) -> Unit,
        private val download: (DataRadioStation) -> Unit,
        private val open: (Shelf) -> Unit
    ) : RecyclerView.Adapter<AudioResult>() {
        var items = emptyList<LibraryEntry>()
            private set

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, type: Int) = AudioResult(
            LayoutInflater.from(parent.context).inflate(if ((parent as RecyclerView).layoutManager is androidx.recyclerview.widget.GridLayoutManager) R.layout.cover_youtube_audio else R.layout.list_item_youtube_audio, parent, false)
        )

        override fun onBindViewHolder(holder: AudioResult, position: Int) {
            val entry = items[position]
            holder.share.isVisible = entry is LibraryTrack
            if (entry is Shelf) {
                holder.title.text = entry.title
                holder.artist.isVisible = false
                holder.artwork.isVisible = true
                val picasso = com.squareup.picasso.Picasso.get()
                picasso.cancelRequest(holder.artwork)
                val fallback = when (entry.kind) {
                    "likes" -> R.drawable.cover_liked_music
                    "playlist", "playlists" -> R.drawable.cover_my_playlists
                    else -> R.drawable.ic_youtube_24dp
                }
                holder.artwork.setImageResource(fallback)
                entry.artwork?.let { picasso.load(it).fit().centerInside().placeholder(fallback).error(fallback).into(holder.artwork) }
                holder.itemView.setOnClickListener { open(entry) }
                return
            }
            holder.artwork.isVisible = true
            val item = (entry as LibraryTrack).station
            holder.title.text = item.Name
            holder.artist.text = item.State
            holder.artist.isVisible = !item.State.isNullOrBlank()
            StationArtwork.bind(holder.artwork, item, if (holder.artwork.layoutParams.width == ViewGroup.LayoutParams.MATCH_PARENT) 180 else 52)
            holder.itemView.setOnClickListener { play(item) }
            val context = holder.share.context
            holder.share.contentDescription = context.getString(R.string.youtube_share_item, item.Name)
            holder.share.contentDescription = "Options for " + item.Name
            holder.share.setImageResource(R.drawable.ic_more_vert_black_24dp)
            holder.share.setOnClickListener {
                android.widget.PopupMenu(context, holder.share).apply {
                    menu.add("Share").setOnMenuItemClickListener { StationActions.share(context, item); true }
                    menu.add(R.string.offline_audio_save).setOnMenuItemClickListener { download(item); true }
                }.show()
            }
        }

        fun replace(results: List<LibraryEntry>) {
            items = results
            notifyDataSetChanged()
        }
    }

    private class AudioResult(view: View) : RecyclerView.ViewHolder(view) {
        val artwork: ImageView = view.findViewById(R.id.youtubeResultArtwork)
        val title: TextView = view.findViewById(R.id.youtubeResultTitle)
        val artist: TextView = view.findViewById(R.id.youtubeResultArtist)
        val share: ImageButton = view.findViewById(R.id.youtubeResultShare)
    }
}

internal fun mergeYouTubeResults(videos: List<DataRadioStation>?, songs: List<DataRadioStation>?): List<DataRadioStation>? {
    if (videos == null) return songs
    if (songs == null) return videos
    val seen = hashSetOf<String>()
    return buildList {
        for (index in 0 until maxOf(videos.size, songs.size)) {
            videos.getOrNull(index)?.let { if (seen.add(it.StationUuid)) add(it) }
            songs.getOrNull(index)?.let { if (seen.add(it.StationUuid)) add(it) }
        }
    }
}
