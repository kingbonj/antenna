package net.programmierecke.radiodroid2

import android.graphics.Typeface
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.programmierecke.radiodroid2.podcast.PodcastFragment
import net.programmierecke.radiodroid2.podcast.PodcastShow
import net.programmierecke.radiodroid2.signals.SignalArticleFragment
import net.programmierecke.radiodroid2.utils.refreshAtTopOf
import net.programmierecke.radiodroid2.youtube.YouTubeAudio

class SubscriptionInboxFragment : Fragment(R.layout.fragment_subscription_inbox) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val notifications = SubscriptionNotifications.get(requireContext())
        val inbox = notifications.inbox
        val empty = view.findViewById<View>(R.id.subscriptionInboxEmpty)
        val markAll = view.findViewById<View>(R.id.subscriptionMarkAllRead)
        val list = view.findViewById<RecyclerView>(R.id.subscriptionInboxList)
        val adapter = UpdatesAdapter { item ->
            inbox.markRead(item.id)
            notifications.refreshDeviceNotifications()
            val host = requireActivity() as ActivityMain
            if (item.kind == UpdateKind.PODCAST) {
                host.openPage(PodcastFragment.forShow(PodcastShow(item.source, item.url), episodeId = item.id))
            } else if (item.kind == UpdateKind.ARTICLE) {
                host.openPage(SignalArticleFragment.forId(item.id))
            } else {
                YouTubeAudio.fromLink(item.url)?.let { station ->
                    station.Name = item.title
                    station.State = item.source
                    Utils.showPlaySelection(host.application as RadioDroidApp, station, parentFragmentManager)
                }
            }
        }
        list.layoutManager = LinearLayoutManager(requireContext())
        list.adapter = adapter
        view.findViewById<SwipeRefreshLayout>(R.id.swiperefresh).refreshAtTopOf(list) {
            viewLifecycleOwner.lifecycleScope.launch {
                val complete = try {
                    notifications.refreshInbox()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (!complete) Toast.makeText(requireContext(), R.string.notify_refresh_failed, Toast.LENGTH_SHORT).show()
            }
        }
        markAll.setOnClickListener {
            inbox.markRead()
            notifications.refreshDeviceNotifications()
        }
        inbox.updates.observe(viewLifecycleOwner) { items ->
            adapter.submitList(items)
            empty.isVisible = items.isEmpty()
            markAll.isVisible = items.any { !it.read }
        }
    }

    private class UpdatesAdapter(private val open: (SubscriptionUpdate) -> Unit) :
        ListAdapter<SubscriptionUpdate, UpdateHolder>(object : DiffUtil.ItemCallback<SubscriptionUpdate>() {
            override fun areItemsTheSame(old: SubscriptionUpdate, new: SubscriptionUpdate) = old.id == new.id
            override fun areContentsTheSame(old: SubscriptionUpdate, new: SubscriptionUpdate) = old == new
        }) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = UpdateHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.list_item_subscription_update, parent, false))

        override fun onBindViewHolder(holder: UpdateHolder, position: Int) {
            val update = getItem(position)
            val context = holder.itemView.context
            holder.title.text = update.title
            holder.title.setTypeface(null, if (update.read) Typeface.NORMAL else Typeface.BOLD)
            val source = update.source.ifBlank { context.getString(update.kind.label) }
            val age = DateUtils.getRelativeTimeSpanString(update.received, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            holder.subtitle.text = context.getString(R.string.notify_entry_source, source, age)
            holder.unread.isVisible = !update.read
            holder.itemView.setOnClickListener { open(update) }
        }
    }

    private class UpdateHolder(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.subscriptionUpdateTitle)
        val subtitle: TextView = view.findViewById(R.id.subscriptionUpdateSource)
        val unread: View = view.findViewById(R.id.subscriptionUpdateUnread)
    }
}
