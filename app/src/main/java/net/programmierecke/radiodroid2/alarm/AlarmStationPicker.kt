package net.programmierecke.radiodroid2.alarm

import android.app.Dialog
import android.os.Bundle
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.station.DataRadioStation
import net.programmierecke.radiodroid2.station.StationsFilter

class AlarmStationPicker : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val app = requireActivity().application as RadioDroidApp
        val saved = distinctStations(app.favouriteManager.list + app.historyManager.list)
        val view = layoutInflater.inflate(R.layout.dialog_alarm_station, null)
        val query: EditText = view.findViewById(R.id.alarmStationSearch)
        val list: ListView = view.findViewById(R.id.alarmStationChoices)
        val status: TextView = view.findViewById(R.id.alarmStationStatus)
        val adapter = ArrayAdapter<Choice>(requireContext(), android.R.layout.simple_list_item_1)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            adapter.getItem(position)?.let {
                parentFragmentManager.setFragmentResult(RESULT, Bundle().apply {
                    putParcelable(AlarmEditorDialog.STATION, it.station)
                })
                dismiss()
            }
        }

        fun localMatches(): List<DataRadioStation> {
            val text = query.text.toString().trim()
            return saved.filter { it.Name.orEmpty().contains(text, ignoreCase = true) }
        }
        fun show(stations: List<DataRadioStation>, message: Int? = null) {
            adapter.setNotifyOnChange(false)
            adapter.clear()
            adapter.addAll(stations.take(100).map(::Choice))
            adapter.notifyDataSetChanged()
            status.isVisible = message != null
            if (message != null) status.setText(message)
        }

        val search = StationsFilter(app, StationsFilter.FilterType.GLOBAL, object : StationsFilter.DataProvider {
            override fun getOriginalStationList() = emptyList<DataRadioStation>()

            override fun notifyFilteredStationsChanged(
                result: StationsFilter.SearchStatus, stations: List<DataRadioStation>
            ) {
                if (!isAdded) return
                val matches = distinctStations(localMatches() + stations)
                val message = when {
                    result == StationsFilter.SearchStatus.ERROR -> R.string.error_list_update
                    matches.isEmpty() && query.text.length >= 2 -> R.string.search_no_stations
                    result == StationsFilter.SearchStatus.BACKUP -> R.string.directory_backup_results
                    else -> null
                }
                show(matches, message)
            }
        }).apply { setDelayer { 300L } }
        query.doAfterTextChanged {
            val text = it.toString().trim()
            show(localMatches(), if (text.length >= 2) R.string.alarm_searching_stations else null)
            search.search(StationsFilter.SearchStyle.ByName, text, false)
        }
        show(saved)
        view.isFocusableInTouchMode = true
        view.requestFocus()

        return AlertDialog.Builder(requireContext())
            .setTitle(R.string.alarm_pick_station)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .apply { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN) }
    }

    private class Choice(val station: DataRadioStation) {
        override fun toString(): String = station.Name.orEmpty()
    }

    private fun distinctStations(stations: List<DataRadioStation>) = stations
        .filter { !it.Name.isNullOrBlank() }
        .distinctBy { it.StationUuid.orEmpty().ifBlank { it.StreamUrl.orEmpty() } }

    companion object {
        const val RESULT = "alarm_station_result"
    }
}
