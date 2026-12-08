package net.programmierecke.radiodroid2.widgets

import android.content.Context
import net.programmierecke.radiodroid2.podcast.PodcastFeed
import net.programmierecke.radiodroid2.podcast.PodcastShow
import net.programmierecke.radiodroid2.station.DataRadioStation
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal sealed interface WidgetSource {
    data class Item(val entry: WidgetEntry) : WidgetSource
    data class Series(val show: PodcastShow, val episodes: List<WidgetEntry>) : WidgetSource {
        constructor(feed: PodcastFeed) : this(feed.show, feed.episodes.take(30).map { WidgetEntry(it.station()) })
    }
    data object Favorites : WidgetSource
}

internal data class WidgetEntry(
    val id: String,
    val name: String,
    val url: String,
    val artwork: String,
    val subtitle: String,
    val tags: String,
    val page: String,
    val hls: Boolean
) {
    constructor(station: DataRadioStation) : this(
        station.StationUuid.orEmpty(), station.Name.orEmpty(), station.StreamUrl.orEmpty(),
        station.IconUrl.orEmpty(), station.State.orEmpty(), station.TagsAll.orEmpty(),
        station.HomePageUrl.orEmpty(), station.Hls
    )

    fun station() = DataRadioStation().also {
        it.StationUuid = id
        it.Name = name
        it.StreamUrl = url
        it.IconUrl = artwork
        it.State = subtitle
        it.TagsAll = tags
        it.HomePageUrl = page
        it.Hls = hls
    }

    fun json() = JSONObject().put("id", id).put("name", name).put("url", url)
        .put("art", artwork).put("subtitle", subtitle).put("tags", tags).put("page", page).put("hls", hls)

    constructor(json: JSONObject) : this(
        json.getString("id"), json.getString("name"), json.getString("url"), json.optString("art"),
        json.optString("subtitle"), json.optString("tags"), json.optString("page"), json.optBoolean("hls")
    )
}

internal object WidgetSources {
    private fun preferences(context: Context) = context.getSharedPreferences("widget_sources", Context.MODE_PRIVATE)

    fun read(context: Context, id: Int): WidgetSource? {
        val stored = preferences(context).getString(id.toString(), null) ?: return null
        return try {
            val json = JSONObject(stored)
            when (json.getString("kind")) {
                "item" -> WidgetSource.Item(WidgetEntry(json.getJSONObject("entry")))
                "favorites" -> WidgetSource.Favorites
                "series" -> {
                    val episodes = json.getJSONArray("episodes")
                    WidgetSource.Series(
                        PodcastShow(json.getString("title"), json.getString("feed"),
                            json.optString("publisher"), json.optString("art")),
                        List(episodes.length()) { WidgetEntry(episodes.getJSONObject(it)) }
                    )
                }
                else -> null
            }
        } catch (_: JSONException) {
            null
        }
    }

    fun write(context: Context, id: Int, source: WidgetSource) {
        val json = JSONObject()
        when (source) {
            is WidgetSource.Item -> json.put("kind", "item").put("entry", source.entry.json())
            WidgetSource.Favorites -> json.put("kind", "favorites")
            is WidgetSource.Series -> json.put("kind", "series").put("title", source.show.title)
                .put("feed", source.show.feedUrl).put("publisher", source.show.publisher)
                .put("art", source.show.imageUrl).put("episodes", JSONArray(source.episodes.map(WidgetEntry::json)))
        }
        preferences(context).edit().putString(id.toString(), json.toString()).apply()
    }

    fun remove(context: Context, ids: IntArray) {
        val editor = preferences(context).edit()
        ids.forEach { editor.remove(it.toString()) }
        editor.apply()
    }

    fun restore(context: Context, oldIds: IntArray, newIds: IntArray) {
        val previous = oldIds.map { read(context, it) }
        remove(context, oldIds)
        newIds.zip(previous).forEach { (id, source) -> if (source != null) write(context, id, source) }
    }
}
