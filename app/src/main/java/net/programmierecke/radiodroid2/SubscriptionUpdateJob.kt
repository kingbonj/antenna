package net.programmierecke.radiodroid2

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.PersistableBundle
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class SubscriptionUpdateJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val notifications = SubscriptionNotifications.get(this)
        work = CoroutineScope(Dispatchers.Main).launch {
            val retry = try {
                notifications.checkInBackground()
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Subscription check failed", error)
                true
            }
            work = null
            jobFinished(params, retry)
            // JobService queues jobFinished on the main looper. Plan the next run after it handles completion.
            if (!retry) Handler(mainLooper).post { notifications.subscriptionsChanged() }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        work = null
        return true
    }

    override fun onDestroy() {
        work?.cancel()
        super.onDestroy()
    }

    companion object {
        internal const val JOB_ID = 1027
        private const val DUE_AT = "subscription_check_at"
        private const val TAG = "SubscriptionUpdateJob"

        internal fun schedule(context: Context, dueAt: Long) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val pending = scheduler.getPendingJob(JOB_ID)
            if (dueAt == Long.MAX_VALUE) {
                if (pending != null) scheduler.cancel(JOB_ID)
                return
            }
            if (pending?.extras?.getLong(DUE_AT) == dueAt) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, SubscriptionUpdateJob::class.java))
                .setExtras(PersistableBundle().apply { putLong(DUE_AT, dueAt) })
                .setMinimumLatency((dueAt - System.currentTimeMillis()).coerceAtLeast(0))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(TimeUnit.MINUTES.toMillis(15), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            if (Build.VERSION.SDK_INT >= 26) job.setRequiresBatteryNotLow(true)
            if (scheduler.schedule(job.build()) == JobScheduler.RESULT_FAILURE) {
                Log.w(TAG, "Android could not schedule the subscription check")
            }
        }
    }
}
