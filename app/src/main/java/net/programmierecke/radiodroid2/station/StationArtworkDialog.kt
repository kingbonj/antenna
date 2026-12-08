package net.programmierecke.radiodroid2.station

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.res.ResourcesCompat
import androidx.core.os.BundleCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.squareup.picasso.Picasso
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.Utils
import kotlin.math.roundToInt

class StationArtworkDialog : DialogFragment() {
    private val station: DataRadioStation
        get() = requireNotNull(BundleCompat.getParcelable(requireArguments(), ARGUMENT_STATION, DataRadioStation::class.java))

    private lateinit var preview: ImageView
    private lateinit var colorInput: TextInputLayout
    private lateinit var importButton: Button
    private lateinit var resetButton: Button
    private lateinit var message: TextView
    private lateinit var symbolName: TextView
    private val symbolButtons = mutableMapOf<ArtworkSymbol, ImageButton>()
    private var selectedSymbol = ArtworkSymbol.RADIO
    private var selectedColor = StationArtwork.DEFAULT_COLOR
    private var editingSymbol = false
    private var saving = false

    private val imagePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) persist(R.string.station_artwork_import_error) { context, station ->
            StationArtwork.importImage(context, station, uri)
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val content = layoutInflater.inflate(R.layout.dialog_station_artwork, null)
        preview = content.findViewById(R.id.stationArtworkPreview)
        colorInput = content.findViewById(R.id.artworkColorInput)
        importButton = content.findViewById(R.id.artworkImport)
        resetButton = content.findViewById(R.id.artworkReset)
        message = content.findViewById(R.id.artworkMessage)
        symbolName = content.findViewById(R.id.artworkSymbolName)
        content.findViewById<TextView>(R.id.artworkStationName).text = station.Name

        val choice = StationArtwork.choice(context, station)
        val savedSymbol = savedInstanceState?.getString(STATE_SYMBOL)
        val customSymbol = choice as? StationArtwork.Choice.Symbol
        selectedSymbol = ArtworkSymbol.entries.firstOrNull { it.name == savedSymbol }
            ?: customSymbol?.symbol ?: ArtworkSymbol.RADIO
        selectedColor = savedInstanceState?.getInt(STATE_COLOR) ?: customSymbol?.color ?: StationArtwork.DEFAULT_COLOR
        editingSymbol = savedInstanceState?.getBoolean(STATE_EDITING) ?: (choice is StationArtwork.Choice.Symbol)
        val colorField = requireNotNull(colorInput.editText)
        colorField.isSaveEnabled = false
        colorField.setText(savedInstanceState?.getString(STATE_HEX) ?: StationArtwork.formatColor(selectedColor))
        colorField.doAfterTextChanged {
            editingSymbol = true
            updatePreview()
        }

        resetButton.isVisible = choice != null
        resetButton.setOnClickListener { persist(R.string.station_artwork_save_error, StationArtwork::reset) }
        importButton.setOnClickListener {
            try {
                imagePicker.launch(arrayOf("image/*"))
            } catch (e: android.content.ActivityNotFoundException) {
                showMessage(R.string.station_artwork_import_error)
            }
        }
        setUpSymbols(content.findViewById(R.id.artworkSymbols))
        updatePreview()
        content.isFocusableInTouchMode = true
        content.requestFocus()

        val alertStyle = if (Utils.isDarkTheme(context)) R.style.StationArtworkAlert_Dark else R.style.StationArtworkAlert
        return MaterialAlertDialogBuilder(context, alertStyle)
            .setTitle(R.string.station_artwork_edit)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.station_artwork_save_symbol, null)
            .create()
            .apply { window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN) }
    }

    override fun onStart() {
        super.onStart()
        val button = (dialog as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE) ?: return
        button.isEnabled = !saving && colorFromField() != null
        button.setOnClickListener {
            val color = colorFromField() ?: return@setOnClickListener
            val symbol = selectedSymbol
            persist(R.string.station_artwork_save_error) { context, station ->
                StationArtwork.saveSymbol(context, station, symbol, color)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SYMBOL, selectedSymbol.name)
        outState.putInt(STATE_COLOR, selectedColor)
        outState.putBoolean(STATE_EDITING, editingSymbol)
        outState.putString(STATE_HEX, colorInput.editText?.text?.toString())
    }

    private fun setUpSymbols(grid: GridLayout) {
        symbolButtons.clear()
        val density = resources.displayMetrics.density
        val tileHeight = (56 * density).roundToInt()
        val padding = (5 * density).roundToInt()
        val background = TypedValue()
        requireContext().theme.resolveAttribute(android.R.attr.selectableItemBackground, background, true)
        ArtworkSymbol.entries.forEach { symbol ->
            val button = ImageButton(grid.context).apply {
                contentDescription = getString(symbol.label)
                layoutParams = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                    width = 0
                    height = tileHeight
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(padding, padding, padding, padding)
                if (background.resourceId != 0) setBackgroundResource(background.resourceId)
                setOnClickListener {
                    editingSymbol = true
                    selectedSymbol = symbol
                    updatePreview()
                }
            }
            symbolButtons[symbol] = button
            grid.addView(button)
        }
    }

    private fun colorFromField() = StationArtwork.parseColor(colorInput.editText?.text?.toString().orEmpty())

    private fun updatePreview() {
        val context = requireContext()
        val color = colorFromField()
        colorInput.error = if (color == null) getString(R.string.station_artwork_color_help) else null
        (dialog as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = color != null && !saving
        if (color != null) selectedColor = color

        if (editingSymbol) {
            Picasso.get().cancelRequest(preview)
            preview.setImageDrawable(SymbolArtwork(context, selectedSymbol, selectedColor))
        } else {
            StationArtwork.bind(preview, station, 160)
        }
        val tileColor = ResourcesCompat.getColor(resources, R.color.colorPrimaryDark, null)
        val density = resources.displayMetrics.density
        symbolButtons.forEach { (symbol, button) ->
            val selected = selectedSymbol == symbol
            button.isSelected = selected
            button.setImageDrawable(SymbolArtwork(context, symbol, if (selected) selectedColor else tileColor))
            button.foreground = if (selected) GradientDrawable().apply {
                cornerRadius = 6 * density
                setStroke((2 * density).roundToInt(), Utils.getAccentColor(context))
            } else null
        }
        symbolName.text = getString(R.string.station_artwork_selected, getString(selectedSymbol.label))
    }

    private fun showMessage(@StringRes text: Int) {
        message.setText(text)
        message.isVisible = true
    }

    private fun setSaving(value: Boolean) {
        saving = value
        isCancelable = !value
        importButton.isEnabled = !value
        resetButton.isEnabled = !value
        colorInput.isEnabled = !value
        symbolButtons.values.forEach { it.isEnabled = !value }
        (dialog as? AlertDialog)?.apply {
            getButton(AlertDialog.BUTTON_NEGATIVE)?.isEnabled = !value
            getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = !value && colorFromField() != null
        }
    }

    private fun persist(@StringRes error: Int, change: (Context, DataRadioStation) -> Unit) {
        if (saving) return
        val context = requireContext().applicationContext
        val station = station
        setSaving(true)
        showMessage(R.string.station_artwork_saving)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { change(context, station) }
                dismissAllowingStateLoss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not save station artwork", e)
                setSaving(false)
                showMessage(error)
            }
        }
    }

    companion object {
        private const val TAG = "StationArtworkDialog"
        private const val ARGUMENT_STATION = "station"
        private const val STATE_SYMBOL = "artwork_symbol"
        private const val STATE_COLOR = "artwork_color"
        private const val STATE_EDITING = "artwork_editing"
        private const val STATE_HEX = "artwork_hex"

        @JvmStatic
        fun open(activity: FragmentActivity, station: DataRadioStation) {
            val manager = activity.supportFragmentManager
            if (manager.isStateSaved || manager.findFragmentByTag(TAG) != null) return
            StationArtworkDialog().apply {
                arguments = Bundle().apply { putParcelable(ARGUMENT_STATION, station) }
            }.showNow(manager, TAG)
        }
    }
}
