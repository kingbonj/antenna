package net.programmierecke.radiodroid2.station

import android.app.Dialog
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.media3.common.util.UnstableApi
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.Utils
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

@UnstableApi
class StationEditorDialog : DialogFragment() {
    private lateinit var app: RadioDroidApp
    private lateinit var name: EditText
    private lateinit var url: EditText
    private lateinit var genre: EditText
    private lateinit var testButton: Button
    private lateinit var status: TextView
    private var probe: StationStreamProbe? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        app = requireActivity().application as RadioDroidApp
        val stationId = requireArguments().getString(STATION_ID)
        val station = stationId?.let(app.favouriteManager::getById)?.takeIf { it.isPrivateStation }
        val content = layoutInflater.inflate(R.layout.dialog_station_editor, null)
        name = content.findViewById(R.id.stationEditorName)
        url = content.findViewById(R.id.stationEditorUrl)
        genre = content.findViewById(R.id.stationEditorGenre)
        testButton = content.findViewById(R.id.stationEditorTest)
        status = content.findViewById(R.id.stationEditorTestResult)

        name.setText(station?.Name)
        url.setText(station?.StreamUrl)
        genre.setText(station?.TagsAll)
        name.doAfterTextChanged { updateButtons(stationId) }
        url.doAfterTextChanged {
            stopProbe()
            status.isVisible = false
            updateButtons(stationId)
        }
        testButton.setOnClickListener {
            val stream = currentUrl() ?: return@setOnClickListener
            stopProbe()
            showStatus(R.string.station_editor_testing)
            probe = StationStreamProbe(app, stream.toString()) { outcome ->
                probe = null
                showStatus(outcome)
                updateButtons(stationId)
            }.also { it.start() }
            updateButtons(stationId)
        }
        content.isFocusableInTouchMode = true
        content.requestFocus()
        val style = if (Utils.isDarkTheme(requireContext())) R.style.StationArtworkAlert_Dark else R.style.StationArtworkAlert
        return MaterialAlertDialogBuilder(requireContext(), style)
            .setTitle(if (stationId == null) R.string.add_station_by_url else R.string.edit_private_station)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.station_editor_save, null)
            .create()
            .apply { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN) }
    }

    override fun onStart() {
        super.onStart()
        val stationId = requireArguments().getString(STATION_ID)
        updateButtons(stationId)
        (dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            save(stationId)
        }
    }

    override fun onDestroyView() {
        stopProbe()
        super.onDestroyView()
    }

    private fun stopProbe() {
        probe?.close()
        probe = null
    }

    private fun currentUrl(): HttpUrl? = url.text.toString().trim().toHttpUrlOrNull()

    private fun updateButtons(stationId: String?) {
        val valid = currentUrl() != null
        if (url.text.isNotBlank() && !valid) url.error = getString(R.string.station_editor_invalid_url)
        else url.error = null
        testButton.isEnabled = valid && probe == null
        val canEdit = stationId == null || app.favouriteManager.getById(stationId)?.isPrivateStation == true
        if (!canEdit) showStatus(R.string.station_editor_missing)
        (dialog as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled =
            canEdit && valid && name.text.isNotBlank()
    }

    private fun showStatus(message: Int) {
        status.setText(message)
        status.isVisible = true
    }

    private fun save(stationId: String?) {
        val stream = currentUrl()?.toString() ?: return
        val title = name.text.toString().trim()
        if (title.isEmpty()) return
        val current = stationId?.let(app.favouriteManager::getById)
        if (stationId != null && current?.isPrivateStation != true) {
            updateButtons(stationId)
            return
        }
        val station = DataRadioStation().apply {
            if (current == null) StationUuid = DataRadioStation.LOCAL_STATION_PREFIX + UUID.randomUUID()
            else copyPropertiesFrom(current)
            Name = title
            if (StreamUrl != stream) {
                StreamUrl = stream
                Codec = ""
                Bitrate = 0
                Hls = Utils.urlIndicatesHlsStream(stream)
            }
            TagsAll = genre.text.toString().trim()
            Working = true
        }.forQueue(app.favouriteManager)
        if (current == null) {
            app.favouriteManager.add(station)
        } else {
            app.favouriteManager.replaceList(listOf(station))
            if (app.historyManager.has(station.StationUuid)) {
                app.historyManager.replaceList(listOf(station.forQueue(app.historyManager)))
            }
            app.alarmManager.updatePrivateStation(station)
        }
        dismiss()
    }

    companion object {
        private const val TAG = "station_editor"
        private const val STATION_ID = "station_id"

        @JvmStatic
        fun open(activity: FragmentActivity, station: DataRadioStation?) {
            if (station != null && !station.isPrivateStation) return
            val manager = activity.supportFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            StationEditorDialog().apply {
                arguments = Bundle().apply { putString(STATION_ID, station?.StationUuid) }
            }.showNow(manager, TAG)
        }
    }
}
