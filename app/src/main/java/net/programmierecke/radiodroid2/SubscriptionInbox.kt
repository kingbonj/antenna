package net.programmierecke.radiodroid2

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

internal enum class UpdateKind(val preference: String, val channel: String, val label: Int) {
    PODCAST("notify_podcasts", "new_podcast_episodes", R.string.notify_podcasts),
    VIDEO("notify_youtube", "new_youtube_videos", R.string.notify_youtube),
    MUSIC("notify_youtube_music", "new_youtube_music", R.string.notify_youtube_music),
    ARTICLE("notify_signals", "new_rss_articles", R.string.notify_signals)
}

internal data class SubscriptionUpdate(
    val id: String, val kind: UpdateKind, val title: String, val source: String, val url: String,
    val received: Long = System.currentTimeMillis(), val read: Boolean = false
)

internal class SubscriptionInbox(context: Context) {
    private val prefs = context.getSharedPreferences("subscription_updates", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val listType = object : TypeToken<List<SubscriptionUpdate>>() {}.type
    private val idsType = object : TypeToken<List<String>>() {}.type
    private var items = gson.fromJson<List<SubscriptionUpdate>>(prefs.getString("inbox", null), listType).orEmpty()
    private val changes = MutableLiveData(items)
    val updates: LiveData<List<SubscriptionUpdate>> = changes

    @Synchronized
    fun setYouTubeAccount(key: String?) {
        if (prefs.getString("youtube-account", null) == key) return
        val editor = prefs.edit().putString("youtube-account", key).remove("youtube-cursor")
        for (name in prefs.all.keys) {
            if (name.startsWith("seen:yt:")) editor.remove(name)
        }
        val next = items.filter { it.kind != UpdateKind.VIDEO && it.kind != UpdateKind.MUSIC }
        editor.putString("inbox", gson.toJson(next)).apply()
        publish(next)
    }

    var youtubeCursor: String?
        get() = prefs.getString("youtube-cursor", null)
        set(value) { prefs.edit().putString("youtube-cursor", value).apply() }

    @Synchronized
    fun unseen(source: String, ids: List<String>): Set<String> {
        val seen = seen(source) ?: return emptySet()
        return ids.toSet() - seen.toSet()
    }

    @Synchronized
    fun record(source: String, ids: List<String>, candidates: List<SubscriptionUpdate>): Set<UpdateKind> {
        val old = seen(source)
        val known = old.orEmpty().toHashSet()
        val existing = items.mapTo(hashSetOf()) { it.id }
        val added = if (old == null) emptyList() else candidates.filter { it.id !in known && existing.add(it.id) }
        val remember = (ids + old.orEmpty()).distinct().take(1000)
        val editor = prefs.edit().putString("seen:" + source, gson.toJson(remember))
        val next = (added + items).take(200)
        if (next != items) editor.putString("inbox", gson.toJson(next))
        editor.apply()
        if (next != items) publish(next)
        return added.mapTo(mutableSetOf()) { it.kind }
    }

    @Synchronized
    fun markRead(id: String? = null) = markReadMatching { id == null || it.id == id }

    @Synchronized
    fun markRead(ids: Set<String>) = markReadMatching { it.id in ids }

    private inline fun markReadMatching(matches: (SubscriptionUpdate) -> Boolean) {
        val next = items.map { if (!it.read && matches(it)) it.copy(read = true) else it }
        if (next == items) return
        prefs.edit().putString("inbox", gson.toJson(next)).apply()
        publish(next)
    }

    @Synchronized
    fun add(candidates: List<SubscriptionUpdate>): Boolean {
        val existing = items.mapTo(hashSetOf()) { it.id }
        val added = candidates.filter { existing.add(it.id) }
        if (added.isEmpty()) return false
        val next = (added + items).take(200)
        prefs.edit().putString("inbox", gson.toJson(next)).apply()
        publish(next)
        return true
    }

    @Synchronized
    fun remove(ids: Set<String>) {
        val next = items.filterNot { it.id in ids }
        if (next == items) return
        prefs.edit().putString("inbox", gson.toJson(next)).apply()
        publish(next)
    }

    @Synchronized
    fun current() = items

    private fun publish(next: List<SubscriptionUpdate>) {
        items = next
        changes.postValue(next)
    }

    private fun seen(source: String): List<String>? =
        gson.fromJson(prefs.getString("seen:" + source, null), idsType)
}
