package net.programmierecke.radiodroid2

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.map
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.programmierecke.radiodroid2.podcast.PodcastLibrary
import net.programmierecke.radiodroid2.signals.SignalCheck
import net.programmierecke.radiodroid2.signals.Signals
import java.util.concurrent.TimeUnit

class SubscriptionNotifications private constructor(private val app: RadioDroidApp) {
    internal val inbox = SubscriptionInbox(app)
    private val scanner = SubscriptionScanner(app, inbox)
    private val subscriptionCheck = Mutex()
    private val settings = PreferenceManager.getDefaultSharedPreferences(app)
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var polling: Job? = null
    private var signalPolling: Job? = null
    private var visibleActivities = 0
    private var playing = false
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Signals.STORAGE) scope.launch { Signals.get(app).trim() }
        if (key == MASTER || key == Signals.INTERVAL || key == UpdateKind.ARTICLE.preference) {
            if (!enabled(UpdateKind.ARTICLE)) manager.cancel(notificationId(UpdateKind.ARTICLE))
            signalsChanged()
        }
        if (key == MASTER || key == INTERVAL || UpdateKind.entries.any { it != UpdateKind.ARTICLE && it.preference == key }) {
            for (kind in UpdateKind.entries) if (!enabled(kind)) manager.cancel(notificationId(kind))
            restartChecking(checkSoon = key != INTERVAL)
        }
    }

    init {
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannels(UpdateKind.entries.map {
                NotificationChannel(it.channel, app.getString(it.label), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { setShowBadge(true) }
            })
        }
        settings.registerOnSharedPreferenceChangeListener(preferenceListener)
    }

    fun activityStarted() {
        visibleActivities++
        updatePolling()
        updateSignalPolling()
    }

    fun activityStopped() {
        visibleActivities = (visibleActivities - 1).coerceAtLeast(0)
        updatePolling()
        updateSignalPolling()
    }

    fun playbackChanged(active: Boolean) {
        if (playing == active) return
        playing = active
        updatePolling()
        updateSignalPolling()
    }

    fun accountChanged() {
        scanner.syncAccount()
        refreshDeviceNotifications()
        restartChecking(checkSoon = true)
    }

    private fun restartChecking(checkSoon: Boolean) {
        polling?.cancel()
        polling = null
        if (checkSoon) settings.edit().remove(LAST_CHECK).apply()
        updatePolling()
    }

    private fun updatePolling() {
        if ((!playing && visibleActivities == 0) || UpdateKind.entries.none { it != UpdateKind.ARTICLE && enabled(it) }) {
            polling?.cancel()
            polling = null
            return
        }
        if (polling?.isActive == true) return
        polling = scope.launch {
            while (isActive) {
                val interval = settings.getString(INTERVAL, "60")?.toLongOrNull()?.coerceIn(15, 720) ?: 60
                val intervalMs = TimeUnit.MINUTES.toMillis(interval)
                val elapsed = System.currentTimeMillis() - settings.getLong(LAST_CHECK, 0)
                if (elapsed in 0 until intervalMs) delay(intervalMs - elapsed)
                checkSubscriptions()
                settings.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply()
                delay(intervalMs)
            }
        }
    }

    fun signalsChanged() {
        signalPolling?.cancel()
        signalPolling = null
        updateSignalPolling()
    }

    private fun updateSignalPolling() {
        if (!playing && visibleActivities == 0) {
            signalPolling?.cancel()
            signalPolling = null
            return
        }
        if (signalPolling?.isActive == true) return
        signalPolling = scope.launch {
            while (isActive) {
                val result = checkSignals(automatic = true)
                val wait = result.nextAt - System.currentTimeMillis()
                delay(if (result.nextAt == Long.MAX_VALUE) Long.MAX_VALUE
                    else wait.coerceIn(5_000, TimeUnit.MINUTES.toMillis(15)))
            }
        }
    }

    internal suspend fun checkSignals(automatic: Boolean = false, only: String? = null): SignalCheck {
        val result = Signals.get(app).check(inbox, automatic, only, enabled(UpdateKind.ARTICLE))
        if (result.expiredFeeds) refreshDeviceNotifications()
        if (result.notified) post(UpdateKind.ARTICLE, quiet = false)
        return result
    }

    internal suspend fun refreshPodcasts(): Int {
        val alerts = enabled(UpdateKind.PODCAST)
        val result = withContext(Dispatchers.IO) { scanner.checkPodcasts(alerts) }
        PodcastLibrary(app).updateSubscriptions(result.shows)
        if (result.notified) post(UpdateKind.PODCAST, quiet = false)
        return result.failures
    }

    internal suspend fun refreshInbox(): Boolean {
        val signalsOk = !enabled(UpdateKind.ARTICLE) || checkSignals().failures == 0
        if (UpdateKind.entries.any { it != UpdateKind.ARTICLE && enabled(it) }) checkSubscriptions()
        return signalsOk
    }

    private suspend fun checkSubscriptions() = subscriptionCheck.withLock {
        val changed = withContext(Dispatchers.IO) { scanner.scan() }
        for (kind in changed) post(kind, quiet = false)
    }

    internal fun refreshDeviceNotifications() {
        val active = manager.activeNotifications.mapTo(hashSetOf()) { it.id }
        for (kind in UpdateKind.entries) {
            if (notificationId(kind) in active) post(kind, quiet = true)
        }
    }

    fun showUnreadOnDevice() {
        for (kind in UpdateKind.entries) post(kind, quiet = true)
    }

    val unread = inbox.updates.map { items -> items.count { !it.read } }

    val unreadCount: Int
        get() = inbox.current().count { !it.read }

    private fun enabled(kind: UpdateKind): Boolean =
        settings.getBoolean(MASTER, true) && (kind == UpdateKind.PODCAST || kind == UpdateKind.ARTICLE || BuildConfig.FLAVOR == "play")
            && settings.getBoolean(kind.preference, true)

    private fun notificationId(kind: UpdateKind) = 4720 + kind.ordinal

    private fun post(kind: UpdateKind, quiet: Boolean) {
        val unread = inbox.current().filter { it.kind == kind && !it.read }
        val id = notificationId(kind)
        if (!enabled(kind) || unread.isEmpty()) {
            manager.cancel(id)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return
        if (!manager.areNotificationsEnabled()) return
        val target = Intent(app, ActivityMain::class.java)
            .setAction(OPEN_INBOX).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (kind == UpdateKind.ARTICLE && unread.size == 1) {
            target.setAction(OPEN_SIGNAL).putExtra(SIGNAL_ID, unread.first().id)
        }
        val intent = PendingIntent.getActivity(app, id, target,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val style = NotificationCompat.InboxStyle()
        unread.take(5).forEach { style.addLine(it.title) }
        if (unread.size > 5) style.setSummaryText(app.resources.getQuantityString(
            R.plurals.notification_unread, unread.size, unread.size))
        val notification = NotificationCompat.Builder(app, kind.channel)
            .setSmallIcon(R.drawable.ic_notification_bell)
            .setContentTitle(app.getString(kind.label))
            .setContentText(unread.first().title)
            .setStyle(style)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setNumber(unread.size)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(quiet)
            .build()
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // Notification permission can be revoked while a check is running.
        }
    }

    companion object {
        const val OPEN_INBOX = "net.programmierecke.radiodroid2.OPEN_SUBSCRIPTION_INBOX"
        const val OPEN_SIGNAL = "net.programmierecke.radiodroid2.OPEN_SIGNAL"
        const val SIGNAL_ID = "signal_id"
        const val INTERVAL = "notify_subscription_interval"
        private const val MASTER = "notify_subscriptions"
        private const val LAST_CHECK = "notify_subscription_last_check"
        @Volatile private var instance: SubscriptionNotifications? = null

        @JvmStatic
        fun get(context: Context): SubscriptionNotifications = instance ?: synchronized(this) {
            instance ?: SubscriptionNotifications(context.applicationContext as RadioDroidApp).also { instance = it }
        }
    }
}
