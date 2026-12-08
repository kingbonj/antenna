package net.programmierecke.radiodroid2.widgets

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.podcast.PodcastCatalog
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Refreshes series in the background so a widget tap can always use its cached episodes. */
class WidgetFeedRefresh : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val shows = WidgetPlayers.ids(this).mapNotNull { id ->
            val source = WidgetSources.read(this, id) as? WidgetSource.Series ?: return@mapNotNull null
            id to source
        }.groupBy { it.second.show.feedUrl }
        if (shows.isEmpty()) return false
        val app = application as RadioDroidApp
        val catalog = PodcastCatalog(app.newHttpClient().callTimeout(12, TimeUnit.SECONDS).build())
        work = CoroutineScope(Dispatchers.Main).launch {
            for (widgets in shows.values) {
                val updated = withContext(Dispatchers.IO) {
                    try {
                        WidgetSource.Series(catalog.load(widgets.first().second.show))
                    } catch (_: IOException) {
                        null
                    } catch (_: org.xmlpull.v1.XmlPullParserException) {
                        null
                    }
                } ?: continue
                if (updated.episodes.isEmpty()) continue
                for ((id, source) in widgets) {
                    if (WidgetSources.read(this@WidgetFeedRefresh, id) != source) continue
                    WidgetSources.write(this@WidgetFeedRefresh, id, updated)
                    WidgetPlayers.update(this@WidgetFeedRefresh, id)
                }
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    override fun onDestroy() {
        work?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 1024

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val hasSeries = WidgetPlayers.ids(context).any { WidgetSources.read(context, it) is WidgetSource.Series }
            if (!hasSeries) {
                scheduler.cancel(JOB_ID)
            } else if (scheduler.getPendingJob(JOB_ID) == null) {
                scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, WidgetFeedRefresh::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(TimeUnit.HOURS.toMillis(6))
                    .setPersisted(true)
                    .build())
            }
        }
    }
}
