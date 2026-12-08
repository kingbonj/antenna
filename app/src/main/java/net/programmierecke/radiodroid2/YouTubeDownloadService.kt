package net.programmierecke.radiodroid2

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import kotlinx.coroutines.*
import net.programmierecke.radiodroid2.adblock.NativeYouTubeHttp
import net.programmierecke.radiodroid2.youtube.YouTubeAudio
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException

class YouTubeDownloadService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tasks = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        tasks[params.jobId] = scope.launch {
            try {
                withContext(Dispatchers.IO) { download(params) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("OfflineAudio", "Audio download failed: " + error.javaClass.simpleName)
            }
            tasks.remove(params.jobId)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        tasks.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun download(params: JobParameters) {
        val page = requireNotNull(params.extras.getString("url"))
        val station = requireNotNull(YouTubeAudio.fromLink(page))
        val store = OfflineYouTube(this)
        val output = store.partial(params.jobId)
        val result = store.completed(params.jobId)
        if (result.exists()) return
        output.parentFile!!.mkdirs()
        val client = NativeYouTubeHttp.mediaClient(page)
        var format = getSharedPreferences("youtube_formats", MODE_PRIVATE).getString(params.jobId.toString(), null)
        for (attempt in 0..3) {
            try {
                val url = (YouTubeAudio.resolvePlayableUrl(station, false) ?: throw IOException()).toHttpUrl()
                val length = url.queryParameter("clen")?.toLongOrNull() ?: throw IOException("Missing length")
                require(length > 0)
                val identity = listOf(url.queryParameter("itag"), url.queryParameter("lmt"), length).joinToString("/")
                if (format != identity || output.length() > length) {
                    store.updateJob(station, params.jobId) {
                        output.delete()
                        format = identity
                        getSharedPreferences("youtube_formats", MODE_PRIVATE).edit()
                            .putString(params.jobId.toString(), identity).commit()
                    }
                }
                while (output.length() < length) {
                    currentCoroutineContext().ensureActive()
                    val start = output.length()
                    val end = minOf(start + 512 * 1024 - 1, length - 1)
                    val ranged = url.newBuilder().setQueryParameter("range", "$start-$end").build()
                    client.newCall(Request.Builder().url(ranged).build()).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP " + response.code)
                        val body = response.body ?: throw IOException()
                        val expected = end - start + 1
                        val buffer = okio.Buffer()
                        val source = body.source()
                        while (buffer.size < expected) {
                            if (source.read(buffer, expected - buffer.size) == -1L) throw IOException("Short range")
                        }
                        if (!source.exhausted()) throw IOException("Unexpected range length")
                        currentCoroutineContext().ensureActive()
                        store.updateJob(station, params.jobId) {
                            output.outputStreamAppend(buffer.readByteArray())
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                store.updateJob(station, params.jobId) {
                    if (!output.renameTo(result)) throw IOException("Cannot commit audio")
                    getSharedPreferences("youtube_formats", MODE_PRIVATE).edit().remove(params.jobId.toString()).apply()
                }
                return
            } catch (e: IOException) {
                if (attempt == 3) throw e
                delay(1000L shl attempt)
            }
        }
    }

    private fun java.io.File.outputStreamAppend(bytes: ByteArray) {
        java.io.FileOutputStream(this, true).use { it.write(bytes) }
    }
}
