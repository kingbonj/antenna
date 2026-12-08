package net.programmierecke.radiodroid2.alarm

import android.app.Dialog
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.TextView
import android.widget.TimePicker
import androidx.appcompat.app.AlertDialog
import androidx.core.os.BundleCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import net.programmierecke.radiodroid2.ActivityMain
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.station.DataRadioStation
import java.text.DateFormatSymbols
import java.util.Calendar

class AlarmEditorDialog : DialogFragment() {
    private var station: DataRadioStation? = null
    private lateinit var stationButton: TextView
    private lateinit var time: TimePicker
    private lateinit var repeatSummary: TextView
    private val selectedDays = mutableSetOf<Int>()
    private val dayOrder by lazy {
        val first = Calendar.getInstance().firstDayOfWeek - 1
        (0..6).map { (first + it) % 7 }
    }
    private val dayNames by lazy { DateFormatSymbols().weekdays }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val app = requireActivity().application as RadioDroidApp
        val id = requireArguments().getInt(ALARM_ID, NEW_ALARM)
        val original = if (id == NEW_ALARM) null else app.alarmManager.getById(id)
        station = BundleCompat.getParcelable(savedInstanceState ?: requireArguments(), STATION, DataRadioStation::class.java)
            ?: original?.station
        selectedDays.clear()
        selectedDays.addAll(savedInstanceState?.getIntegerArrayList(DAYS) ?: original?.weekDays.orEmpty())

        val view = layoutInflater.inflate(R.layout.dialog_alarm_editor, null)
        stationButton = view.findViewById(R.id.alarmStation)
        time = view.findViewById(R.id.alarmTime)
        repeatSummary = view.findViewById(R.id.alarmRepeatSummary)
        time.setIs24HourView(DateFormat.is24HourFormat(requireContext()))
        val now = Calendar.getInstance()
        time.hour = savedInstanceState?.getInt(HOUR) ?: original?.hour ?: now.get(Calendar.HOUR_OF_DAY)
        time.minute = savedInstanceState?.getInt(MINUTE) ?: original?.minute ?: now.get(Calendar.MINUTE)

        updateStation()
        childFragmentManager.setFragmentResultListener(AlarmStationPicker.RESULT, this) { _, result ->
            station = BundleCompat.getParcelable(result, STATION, DataRadioStation::class.java)
            updateStation()
        }
        stationButton.setOnClickListener {
            if (childFragmentManager.findFragmentByTag(AlarmStationPicker.RESULT) == null) {
                AlarmStationPicker().showNow(childFragmentManager, AlarmStationPicker.RESULT)
            }
        }
        val weekdays: ChipGroup = view.findViewById(R.id.alarmWeekdays)
        val shortNames = DateFormatSymbols().shortWeekdays
        dayOrder.forEach { day ->
            weekdays.addView(Chip(weekdays.context).apply {
                text = shortNames[day + 1]
                contentDescription = dayNames[day + 1]
                isCheckable = true
                isChecked = day in selectedDays
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedDays.add(day) else selectedDays.remove(day)
                    updateRepeatSummary()
                }
            })
        }
        updateRepeatSummary()

        return AlertDialog.Builder(requireContext())
            .setTitle(if (id == NEW_ALARM) R.string.alarm_add_control else R.string.alarm_edit)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.alarm_save_new) { _, _ ->
                val chosen = station ?: return@setPositiveButton
                time.clearFocus()
                if (id == NEW_ALARM) {
                    app.alarmManager.add(chosen, time.hour, time.minute, selectedDays.toList())
                    (requireActivity() as? ActivityMain)?.requestAlarmNotificationPermission()
                } else {
                    app.alarmManager.update(id, chosen, time.hour, time.minute, selectedDays.toList())
                }
            }.create()
    }

    override fun onStart() {
        super.onStart()
        updateStation()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(STATION, station)
        outState.putInt(HOUR, time.hour)
        outState.putInt(MINUTE, time.minute)
        outState.putIntegerArrayList(DAYS, ArrayList(selectedDays))
    }

    private fun updateStation() {
        stationButton.text = station?.Name ?: getString(R.string.alarm_pick_station)
        (dialog as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = station != null
    }

    private fun updateRepeatSummary() {
        repeatSummary.text = if (selectedDays.isEmpty()) getString(R.string.alarm_repeat_once)
            else dayOrder.filter { it in selectedDays }.joinToString(", ") { dayNames[it + 1] }
    }

    companion object {
        internal const val STATION = "station"
        private const val TAG = "alarm_editor"
        private const val ALARM_ID = "alarm_id"
        private const val NEW_ALARM = -1
        private const val HOUR = "hour"
        private const val MINUTE = "minute"
        private const val DAYS = "days"

        @JvmStatic
        @JvmOverloads
        fun open(activity: FragmentActivity, station: DataRadioStation? = null, alarmId: Int = NEW_ALARM) {
            val manager = activity.supportFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            AlarmEditorDialog().apply {
                arguments = Bundle().apply {
                    putParcelable(STATION, station)
                    putInt(ALARM_ID, alarmId)
                }
            }.showNow(manager, TAG)
        }
    }
}
