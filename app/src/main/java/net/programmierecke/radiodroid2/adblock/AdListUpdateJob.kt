package net.programmierecke.radiodroid2.adblock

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
import java.util.concurrent.TimeUnit

class AdListUpdateJob : JobService() {
    private val work = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        work[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            val success = withContext(Dispatchers.IO) { NativeAdBlocking.refresh(true) }
            work.remove(params.jobId)
            jobFinished(params, !success && params.jobId == INITIAL_JOB)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work.remove(params.jobId)?.cancel()
        return NativeAdBlocking.automatic
    }

    override fun onDestroy() {
        work.values.forEach(Job::cancel)
        super.onDestroy()
    }

    companion object {
        private const val INITIAL_JOB = 1025
        private const val PERIODIC_JOB = 1026

        internal fun schedule(context: Context, automatic: Boolean, missingLists: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!automatic) {
                scheduler.cancel(INITIAL_JOB)
                scheduler.cancel(PERIODIC_JOB)
                return
            }
            val service = ComponentName(context, AdListUpdateJob::class.java)
            if (scheduler.getPendingJob(PERIODIC_JOB) == null) {
                scheduler.schedule(JobInfo.Builder(PERIODIC_JOB, service)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(TimeUnit.DAYS.toMillis(1))
                    .setPersisted(true).build())
            }
            if (missingLists && scheduler.getPendingJob(INITIAL_JOB) == null) {
                scheduler.schedule(JobInfo.Builder(INITIAL_JOB, service)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(TimeUnit.MINUTES.toMillis(20), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build())
            }
        }
    }
}
