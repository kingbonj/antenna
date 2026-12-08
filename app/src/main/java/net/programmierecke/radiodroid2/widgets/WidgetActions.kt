package net.programmierecke.radiodroid2.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.widget.Toast
import net.programmierecke.radiodroid2.IPlayerService
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.Utils
import net.programmierecke.radiodroid2.players.PlayState
import net.programmierecke.radiodroid2.players.selector.PlayerType
import net.programmierecke.radiodroid2.service.PauseReason
import net.programmierecke.radiodroid2.service.PlayerService

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class WidgetActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val action = intent.action ?: return
        if (!WidgetPlayers.isManaged(context, id) || action !in setOf(TOGGLE, PREVIOUS, NEXT)) return
        val source = WidgetSources.read(context, id) ?: return
        val app = context.applicationContext as RadioDroidApp
        val result = goAsync()
        val handler = Handler(Looper.getMainLooper())
        val connection = object : ServiceConnection {
            var bound = false
            var finished = false
            val timeout = Runnable { finish() }

            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                try {
                    val player = PlayerService.getLocalPlayer(binder) ?: return
                    if (WidgetSources.read(app, id) == source) dispatch(app, id, source, action, player)
                } catch (_: RemoteException) {
                    Toast.makeText(app, R.string.widget_source_error, Toast.LENGTH_SHORT).show()
                } finally {
                    finish()
                }
            }

            override fun onNullBinding(name: ComponentName) = finish()
            override fun onServiceDisconnected(name: ComponentName) = finish()
            override fun onBindingDied(name: ComponentName) = finish()

            fun finish() {
                if (finished) return
                finished = true
                handler.removeCallbacks(timeout)
                if (bound) app.unbindService(this)
                result.finish()
            }
        }
        connection.bound = app.bindService(PlayerService.localBindingIntent(app), connection, Context.BIND_AUTO_CREATE)
        if (connection.bound) handler.postDelayed(connection.timeout, 5000)
        else connection.finish()
    }

    private fun dispatch(app: RadioDroidApp, id: Int, source: WidgetSource, action: String, player: IPlayerService) {
        val current = player.currentStation
        val owned = WidgetPlayers.owns(id, source, current)
        if (owned && action == TOGGLE) {
            when (player.playerState) {
                PlayState.Playing, PlayState.PrePlaying -> {
                    player.Pause(PauseReason.USER)
                    return
                }
                PlayState.Paused -> {
                    player.Resume()
                    return
                }
                else -> Unit
            }
        }
        if (action != TOGGLE && owned) {
            if (current.queue != null) {
                if (action == NEXT) player.SkipToNext() else player.SkipToPrevious()
            } else if (player.episodeDuration > 0) {
                val position = player.episodePosition + if (action == NEXT) 30_000 else -15_000
                player.seekEpisode(position.coerceIn(0, player.episodeDuration))
            }
            return
        }
        val direction = when (action) {
            NEXT -> 1
            PREVIOUS -> -1
            else -> 0
        }
        val station = WidgetPlayers.makeStation(app, id, source, direction) ?: return
        Utils.playAndWarnIfMetered(app, station, PlayerType.RADIODROID, {
            player.SetStation(station)
            player.Play(false)
        }, { target, type ->
            player.SetStation(target)
            player.warnAboutMeteredConnection(type)
        })
    }

    companion object {
        const val TOGGLE = "net.programmierecke.radiodroid2.widget.TOGGLE"
        const val PREVIOUS = "net.programmierecke.radiodroid2.widget.PREVIOUS"
        const val NEXT = "net.programmierecke.radiodroid2.widget.NEXT"

        internal fun pending(context: Context, id: Int, action: String): PendingIntent =
            PendingIntent.getBroadcast(context, id, Intent(context, WidgetActions::class.java)
                .setAction(action).setData(Uri.parse("antenna-widget://player/$id"))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id), PendingIntent.FLAG_IMMUTABLE)
    }
}
