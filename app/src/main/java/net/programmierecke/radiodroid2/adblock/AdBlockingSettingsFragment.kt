package net.programmierecke.radiodroid2.adblock

import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.View
import android.widget.EditText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import net.programmierecke.radiodroid2.FragmentSettings
import net.programmierecke.radiodroid2.R
import okhttp3.HttpUrl.Companion.toHttpUrl

class AdBlockingSettingsFragment : FragmentSettings() {
    private lateinit var enabled: SwitchPreferenceCompat
    private lateinit var automatic: SwitchPreferenceCompat
    private lateinit var update: Preference
    private lateinit var count: Preference
    private lateinit var builtIns: PreferenceCategory
    private lateinit var custom: PreferenceCategory
    private lateinit var add: Preference
    private val listRows = mutableMapOf<String, Preference>()

    override fun onCreatePreferences(state: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            key = "pref_category_ad_blocking"
            setTitle(R.string.ad_blocking_title)
            enabled = switch(R.string.ad_blocking_enabled, NativeAdBlocking::setEnabled).apply {
                setSummary(R.string.ad_blocking_enabled_summary)
                addPreference(this)
            }
            automatic = switch(R.string.ad_blocking_automatic, NativeAdBlocking::setAutomatic).apply {
                setSummary(R.string.ad_blocking_automatic_summary)
                addPreference(this)
            }
            update = Preference(context).apply {
                setTitle(R.string.ad_blocking_update)
                setOnPreferenceClickListener {
                    NativeAdBlocking.refreshNow()
                    true
                }
                addPreference(this)
            }
            count = Preference(context).apply {
                setTitle(R.string.ad_blocking_blocked)
                isSelectable = false
                addPreference(this)
            }
            builtIns = PreferenceCategory(context).apply { setTitle(R.string.ad_blocking_filter_lists) }
            addPreference(builtIns)
            custom = PreferenceCategory(context).apply { setTitle(R.string.ad_blocking_custom_lists) }
            addPreference(custom)
            add = Preference(context).apply {
                setTitle(R.string.ad_blocking_add_list)
                setOnPreferenceClickListener {
                    addList()
                    true
                }
            }
            custom.addPreference(add)
        }
        render(NativeAdBlocking.state.value)
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                NativeAdBlocking.state.collect(::render)
            }
        }
    }

    private fun render(state: NativeAdBlocking.State) {
        enabled.isChecked = state.enabled
        automatic.isChecked = state.automatic
        update.isEnabled = !state.refreshing
        update.summary = when {
            state.refreshing -> getString(R.string.ad_blocking_updating)
            state.lists.any { it.failed } -> getString(R.string.ad_blocking_update_failed)
            else -> null
        }
        count.summary = NativeAdBlocking.blockedRequests().toString()

        val current = state.lists.mapTo(HashSet()) { it.subscription.url }
        for (url in listRows.keys.toList()) {
            if (url !in current) listRows.remove(url)?.let(custom::removePreference)
        }
        state.lists.forEach { status ->
            val list = status.subscription
            val row = listRows.getOrPut(list.url) { createListRow(list) }
            if (row is SwitchPreferenceCompat) row.isChecked = list.enabled
            val lastUpdated = if (status.lastUpdated > 0) DateUtils.getRelativeTimeSpanString(status.lastUpdated)
                else getString(R.string.ad_blocking_not_downloaded)
            row.summary = when {
                status.failed -> getString(R.string.ad_blocking_list_failed, lastUpdated)
                !list.enabled -> getString(R.string.ad_blocking_list_off)
                list.builtIn == NativeAdBlocking.BuiltIn.ACCEPTABLE_ADS -> getString(R.string.ad_blocking_acceptable_summary, lastUpdated)
                else -> lastUpdated
            }
        }
    }

    private fun createListRow(list: NativeAdBlocking.Subscription): Preference {
        val title = when (list.builtIn) {
            NativeAdBlocking.BuiltIn.EASY_LIST -> R.string.ad_blocking_easylist
            NativeAdBlocking.BuiltIn.EASY_PRIVACY -> R.string.ad_blocking_easyprivacy
            NativeAdBlocking.BuiltIn.ACCEPTABLE_ADS -> R.string.ad_blocking_acceptable
            null -> null
        }
        if (title != null) {
            return switch(title) { value -> NativeAdBlocking.setListEnabled(list.url, value) }
                .also(builtIns::addPreference)
        }
        val url = list.url.toHttpUrl()
        return Preference(requireContext()).apply {
            this.title = url.host + url.encodedPath
            setOnPreferenceClickListener {
                val current = NativeAdBlocking.state.value.lists.firstOrNull { it.subscription.url == list.url }
                    ?.subscription ?: return@setOnPreferenceClickListener true
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(this.title)
                    .setItems(intArrayOf(
                        if (current.enabled) R.string.ad_blocking_disable_list else R.string.ad_blocking_enable_list,
                        R.string.ad_blocking_remove_list
                    ).map(::getString).toTypedArray()) { _, which ->
                        if (which == 0) NativeAdBlocking.setListEnabled(current.url, !current.enabled)
                        else NativeAdBlocking.removeList(current.url)
                    }
                    .setNegativeButton(android.R.string.cancel, null).show()
                true
            }
        }.also(custom::addPreference)
    }

    private fun switch(title: Int, set: (Boolean) -> Unit) = SwitchPreferenceCompat(requireContext()).apply {
        setTitle(title)
        isPersistent = false
        setOnPreferenceChangeListener { _, value ->
            set(value as Boolean)
            true
        }
    }

    private fun addList() {
        val input = EditText(requireContext()).apply {
            setHint(R.string.ad_blocking_list_url)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.ad_blocking_add_list)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.ad_blocking_add, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (NativeAdBlocking.addList(input.text.toString())) dialog.dismiss()
                else input.error = getString(R.string.ad_blocking_invalid_list)
            }
        }
        dialog.show()
    }
}
