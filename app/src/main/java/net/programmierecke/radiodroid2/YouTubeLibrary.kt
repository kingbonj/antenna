package net.programmierecke.radiodroid2

import net.programmierecke.radiodroid2.station.DataRadioStation
import net.programmierecke.radiodroid2.youtube.YouTubeAudio
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal sealed interface LibraryEntry
internal data class Shelf(val kind: String, val title: String, val id: String = "", val artwork: String? = null) : LibraryEntry
internal data class LibraryTrack(val station: DataRadioStation) : LibraryEntry
internal data class LibraryPage(val entries: List<LibraryEntry>, val next: String?)
internal class LibraryFailure(val messageId: Int, val expired: Boolean = false) : IOException()

internal class YouTubeLibrary(private val http: OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()) {

    fun load(shelf: Shelf, music: Boolean, page: String?, token: String): LibraryPage {
        val data = when (shelf.kind) {
            "subscriptions" -> get("subscriptions", "snippet", "mine", "true", page, token)
            "playlists" -> get("playlists", "snippet", "mine", "true", page, token)
            "likes" -> get("videos", "snippet,status", "myRating", "like", page, token)
            "playlist", "channel" -> {
                val uploads = if (shelf.kind == "channel") {
                    val channel = get("channels", "contentDetails", "id", shelf.id, null, token)
                    channel.getJSONArray("items").optJSONObject(0)?.getJSONObject("contentDetails")
                        ?.getJSONObject("relatedPlaylists")?.optString("uploads").orEmpty()
                } else shelf.id
                if (uploads.isEmpty()) return LibraryPage(emptyList(), null)
                get("playlistItems", "snippet,status", "playlistId", uploads, page, token)
            }
            else -> error("Unknown YouTube collection")
        }
        val items = data.getJSONArray("items")
        val entries = buildList {
            for (index in 0 until items.length()) {
                val item = items.getJSONObject(index)
                val snippet = item.getJSONObject("snippet")
                val title = snippet.getString("title")
                val thumbnails = snippet.optJSONObject("thumbnails")
                val artwork = listOf("high", "medium", "default").firstNotNullOfOrNull {
                    thumbnails?.optJSONObject(it)?.optString("url")?.takeIf { url -> url.startsWith("https://") }
                }
                val resource = snippet.optJSONObject("resourceId")
                when (shelf.kind) {
                    "subscriptions" -> resource?.optString("channelId")?.takeIf { it.isNotEmpty() }?.let {
                        add(Shelf("channel", title, it, artwork))
                    }
                    "playlists" -> add(Shelf("playlist", title, item.getString("id"), artwork))
                    else -> {
                        if (item.optJSONObject("status")?.optString("privacyStatus") == "private") continue
                        if (music && shelf.kind == "likes" && snippet.optString("categoryId") != "10") continue
                        val id = if (shelf.kind == "likes") item.getString("id") else resource?.optString("videoId")
                        val host = if (music) "music.youtube.com" else "www.youtube.com"
                        val station = YouTubeAudio.fromLink("https://$host/watch?v=$id") ?: continue
                        station.Name = title
                        station.State = snippet.optString("videoOwnerChannelTitle", snippet.optString("channelTitle"))
                        station.IconUrl = artwork
                        add(LibraryTrack(station))
                    }
                }
            }
        }
        return LibraryPage(entries, data.optString("nextPageToken").takeIf { it.isNotEmpty() })
    }

    private fun get(resource: String, part: String, filter: String, value: String,
                    page: String?, token: String): JSONObject {
        val url = "https://www.googleapis.com/youtube/v3/".toHttpUrl().newBuilder()
            .addPathSegment(resource).addQueryParameter("part", part)
            .addQueryParameter(filter, value).addQueryParameter("maxResults", "50")
        if (page != null) url.addQueryParameter("pageToken", page)
        val request = Request.Builder().url(url.build()).header("Authorization", "Bearer $token").build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) return JSONObject(body)
            val reason = runCatching { JSONObject(body).getJSONObject("error")
                .getJSONArray("errors").getJSONObject(0).getString("reason") }.getOrNull()
            val message = when {
                response.code == 401 || reason == "insufficientPermissions" -> R.string.youtube_library_grant
                reason == "accessNotConfigured" -> R.string.youtube_library_setup
                reason in setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded") -> R.string.youtube_library_quota
                else -> R.string.youtube_library_failed
            }
            throw LibraryFailure(message, expired = response.code == 401)
        }
    }
}
