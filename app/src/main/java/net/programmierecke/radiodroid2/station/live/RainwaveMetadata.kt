package net.programmierecke.radiodroid2.station.live

import android.os.Handler
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.function.BiConsumer

/** Rainwave's official relay may send empty ICY titles. Follow its public schedule while tuned in. */
internal class RainwaveMetadata(
    private val client: OkHttpClient,
    private val handler: Handler,
    private val onTitle: BiConsumer<Int, StreamLiveInfo>,
) {
    private var channel: Int? = null
    private var inFlight: Call? = null
    private val refresh = Runnable { channel?.let(::fetch) }

    fun watch(nextChannel: Int?) {
        if (nextChannel == channel) return
        handler.removeCallbacks(refresh)
        inFlight?.cancel()
        inFlight = null
        channel = nextChannel
        nextChannel?.let(::fetch)
    }

    private fun fetch(channelId: Int) {
        val request = Request.Builder().url("https://rainwave.cc/api4/info?sid=$channelId").build()
        val call = client.newCall(request)
        inFlight = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = complete(call, channelId, null)

            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    try {
                        if (it.isSuccessful) parse(it.peekBody(256 * 1024).string()) else null
                    } catch (_: IOException) {
                        null
                    } catch (_: JSONException) {
                        null
                    }
                }
                complete(call, channelId, result)
            }
        })
    }

    private fun complete(call: Call, channelId: Int, result: Schedule?) {
        handler.post {
            if (inFlight !== call || channel != channelId) return@post
            inFlight = null
            result?.title?.let { onTitle.accept(channelId, StreamLiveInfo(mapOf("StreamTitle" to it))) }
            if (channel == channelId && inFlight == null) handler.postDelayed(refresh, result?.delay ?: 30_000)
        }
    }

    private data class Schedule(val title: String?, val delay: Long)

    private fun parse(body: String): Schedule? {
        val data = JSONObject(body)
        val current = data.optJSONObject("sched_current") ?: return null
        val song = current.optJSONArray("songs")?.optJSONObject(0)
        val title = song?.optString("title")?.trim()?.takeIf(String::isNotEmpty)
        val artists = song?.optJSONArray("artists")
        val artist = (0 until (artists?.length() ?: 0)).mapNotNull {
            artists?.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty)
        }.joinToString(", ")
        val now = data.optJSONObject("api_info")?.optLong("time") ?: 0
        val end = current.optLong("end")
        val delay = if (now > 0 && end > 0) (end - now + 2).coerceIn(12, 90) * 1000 else 30_000
        return Schedule(title?.let { if (artist.isEmpty()) it else "$artist - $it" }, delay)
    }
}
