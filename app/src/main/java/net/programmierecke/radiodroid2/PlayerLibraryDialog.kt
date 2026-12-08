package net.programmierecke.radiodroid2

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import net.programmierecke.radiodroid2.history.TrackHistoryAdapter
import net.programmierecke.radiodroid2.history.TrackHistoryViewModel
import kotlin.math.roundToInt

class PlayerLibraryDialog : BottomSheetDialogFragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View =
        inflater.inflate(R.layout.dialog_player_library, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        view.findViewById<TextView>(R.id.playerLibraryTitle)
            .setText(R.string.tab_player_history)
        val list = view.findViewById<RecyclerView>(R.id.playerLibraryList)
        val content = view.findViewById<View>(R.id.playerLibraryContent)
        content.layoutParams.height = (minOf(400, (resources.configuration.screenHeightDp * 0.55).toInt()) *
            resources.displayMetrics.density).roundToInt()
        list.layoutManager = LinearLayoutManager(requireContext())
        list.addItemDecoration(DividerItemDecoration(requireContext(), DividerItemDecoration.VERTICAL))
        val empty = view.findViewById<View>(R.id.emptyState)
        empty.findViewById<TextView>(R.id.emptyStateTitle)
            .setText(R.string.now_playing_track_empty)
        empty.findViewById<TextView>(R.id.emptyStateDetail)
            .setText(R.string.now_playing_track_empty_detail)
        empty.findViewById<View>(R.id.emptyStateAction).isVisible = false

        fun showContent(count: Int) {
            empty.isVisible = count == 0
            list.isVisible = count > 0
        }

        val adapter = TrackHistoryAdapter(requireActivity())
        list.adapter = adapter
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() = showContent(adapter.itemCount)
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = onChanged()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = onChanged()
        })
        ViewModelProvider(this)[TrackHistoryViewModel::class.java].allHistoryPaged.observe(viewLifecycleOwner) {
            adapter.submitList(it)
            showContent(it?.size ?: 0)
        }
    }

    companion object {
        private const val TAG = "player_library"

        @JvmStatic
        fun open(activity: FragmentActivity) {
            val manager = activity.supportFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            PlayerLibraryDialog().showNow(manager, TAG)
        }
    }
}
