package net.programmierecke.radiodroid2

import android.app.DownloadManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.players.selector.AudioOutputs
import net.programmierecke.radiodroid2.station.StationArtwork
import net.programmierecke.radiodroid2.utils.refreshAtTopOf

class OfflineAudioFragment : Fragment(R.layout.fragment_offline_audio) {
    private data class Row(val entry: OfflineYouTube.Entry, val progress: OfflineYouTube.Progress)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val store = OfflineYouTube(requireContext())
        val empty = view.findViewById<View>(R.id.offlineAudioEmpty)
        val list = view.findViewById<RecyclerView>(R.id.offlineAudioList)
        val adapter = DownloadsAdapter(
            play = { row, rows ->
                val station = row.entry.station
                if (store.localUri(station) != null) {
                    val completed = rows.filter { it.progress.status == DownloadManager.STATUS_SUCCESSFUL }
                        .map { it.entry.station }
                    val queue = StationSaveManager.playbackSnapshot(requireContext(), completed)
                    AudioOutputs.selectPhone(requireContext(), station.forQueue(queue))
                }
            },
            remove = { row ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { store.remove(row.entry) } }
                    if (result.isFailure) Toast.makeText(requireContext(), R.string.offline_audio_remove_failed,
                        Toast.LENGTH_SHORT).show()
                }
            },
            retry = { row -> OfflineAudioActions.enqueue(requireActivity(), row.entry.station) }
        )
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        val reading = Mutex()
        suspend fun reload() = reading.withLock {
            val rows = withContext(Dispatchers.IO) {
                store.entries().map { Row(it, store.progress(it)) }
            }
            empty.isVisible = rows.isEmpty()
            adapter.submitList(rows)
        }
        view.findViewById<SwipeRefreshLayout>(R.id.swiperefresh).refreshAtTopOf(list) {
            viewLifecycleOwner.lifecycleScope.launch { reload() }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    reload()
                    delay(750)
                }
            }
        }
    }

    private class DownloadsAdapter(
        private val play: (Row, List<Row>) -> Unit,
        private val remove: (Row) -> Unit,
        private val retry: (Row) -> Unit
    ) : ListAdapter<Row, DownloadHolder>(object : DiffUtil.ItemCallback<Row>() {
        override fun areItemsTheSame(old: Row, new: Row) = old.entry.id == new.entry.id
        override fun areContentsTheSame(old: Row, new: Row) = old.progress == new.progress &&
            old.entry.station.Name == new.entry.station.Name && old.entry.station.IconUrl == new.entry.station.IconUrl
    }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = DownloadHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.list_item_offline_audio, parent, false))

        override fun onBindViewHolder(holder: DownloadHolder, position: Int) {
            val row = getItem(position)
            val station = row.entry.station
            val context = holder.itemView.context
            val complete = row.progress.status == DownloadManager.STATUS_SUCCESSFUL
            val failed = row.progress.status == DownloadManager.STATUS_FAILED
            val percent = row.progress.percent
            holder.title.text = station.Name
            holder.status.text = when {
                complete -> context.getString(R.string.offline_audio_saved)
                failed -> context.getString(R.string.offline_audio_failed)
                percent != null -> context.getString(R.string.offline_audio_percent, percent)
                else -> context.getString(R.string.offline_audio_waiting)
            }
            holder.progress.isVisible = !complete && !failed
            holder.progress.isIndeterminate = percent == null
            holder.progress.progress = percent ?: 0
            StationArtwork.bind(holder.artwork, station, 56)
            holder.itemView.setOnClickListener(if (complete) View.OnClickListener { play(row, currentList) } else null)
            holder.itemView.isClickable = complete
            holder.more.contentDescription = context.getString(R.string.offline_audio_options, station.Name)
            holder.more.setOnClickListener {
                PopupMenu(context, holder.more).apply {
                    if (failed) menu.add(R.string.offline_audio_retry).setOnMenuItemClickListener { retry(row); true }
                    val removeLabel = if (complete || failed) R.string.offline_audio_remove else R.string.offline_audio_cancel
                    menu.add(removeLabel).setOnMenuItemClickListener { remove(row); true }
                }.show()
            }
        }
    }

    private class DownloadHolder(view: View) : RecyclerView.ViewHolder(view) {
        val artwork: ImageView = view.findViewById(R.id.offlineAudioArtwork)
        val title: TextView = view.findViewById(R.id.offlineAudioItemTitle)
        val status: TextView = view.findViewById(R.id.offlineAudioStatus)
        val progress: ProgressBar = view.findViewById(R.id.offlineAudioProgress)
        val more: ImageButton = view.findViewById(R.id.offlineAudioOptions)
    }
}
