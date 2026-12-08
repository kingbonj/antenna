package net.programmierecke.radiodroid2

import android.content.Intent
import android.net.Uri
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import java.net.HttpURLConnection

object ReleaseCheck {
    @JvmStatic fun check(activity: androidx.fragment.app.FragmentActivity, automatic: Boolean) {
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(activity)
        if (automatic) {
            val now = System.currentTimeMillis()
            if (!prefs.getBoolean("auto_check_release", true) ||
                now - prefs.getLong("last_release_check", 0L) in 0 until 86400000L) return
            prefs.edit().putLong("last_release_check", now).apply()
        }
        activity.lifecycleScope.launch {
            val latest = withContext(Dispatchers.IO) {
                runCatching {
                    val connection = URL("https://api.github.com/repos/kingbonj/antenna/releases/latest").openConnection() as HttpURLConnection
                    try {
                        connection.connectTimeout = 10000
                        connection.readTimeout = 10000
                        connection.setRequestProperty("User-Agent", "Antenna")
                        val json = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                        json.getString("tag_name").removePrefix("v").also { require(version(it).size == 3) }
                    } finally { connection.disconnect() }
                }.getOrNull()
            }
            val newer = latest != null && version(latest).zip(version(BuildConfig.VERSION_NAME))
                .firstOrNull { it.first != it.second }?.let { it.first > it.second } == true
            if (automatic && (!newer || !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))) return@launch
            val dialog = androidx.appcompat.app.AlertDialog.Builder(activity).setTitle("Antenna updates")
            dialog.setMessage(when {
                latest == null -> "Could not check GitHub. Try again later."
                newer -> "Antenna " + latest + " is available."
                else -> "You have the latest release."
            })
            if (newer) dialog.setPositiveButton("View release") { _, _ ->
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kingbonj/antenna/releases/tag/v" + latest)))
            }
            dialog.setNegativeButton(android.R.string.ok, null).show()
        }
    }
    private fun version(value: String) = value.split('.').map { it.toInt() }
}
