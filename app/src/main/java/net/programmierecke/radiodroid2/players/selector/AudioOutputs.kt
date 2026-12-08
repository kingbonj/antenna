package net.programmierecke.radiodroid2.players.selector

import android.content.Context
import android.os.AsyncTask
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.preference.PreferenceManager
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.players.PlayState
import net.programmierecke.radiodroid2.players.PlayStationTask
import net.programmierecke.radiodroid2.players.mpd.MPDServerData
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDPauseTask
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDPlayTask
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDResumeTask
import net.programmierecke.radiodroid2.players.mpd.tasks.MPDStopTask
import net.programmierecke.radiodroid2.service.PlayerServiceUtil
import net.programmierecke.radiodroid2.station.DataRadioStation

/** App-side output state shared by the picker and playback screens. Service and MPD callbacks run on main. */
object AudioOutputs {
    const val ACTION_DEVICES_CHANGED = "net.programmierecke.radiodroid2.audio_output_devices"
    data class State(
        val type: PlayerType = PlayerType.RADIODROID,
        val name: String? = null,
        val connectingTo: String? = null,
        val failedDevice: String? = null,
        val mpdPlaying: Boolean? = null
    )

    private class Transfer(val type: PlayerType, val name: String) {
        var onTimeout: (() -> Unit)? = null
    }
    private data class MpdPlayback(val server: MPDServerData, val station: DataRadioStation, val playing: Boolean)

    private val state = MutableLiveData(State())
    private val main = Handler(Looper.getMainLooper())
    private var serviceType = PlayerType.RADIODROID
    private var serviceName: String? = null
    private var pending: Transfer? = null
    private var failure: String? = null
    private var mpd: MpdPlayback? = null

    @JvmStatic fun observe(): LiveData<State> = state
    @JvmStatic fun isPhone() = state.value?.type == PlayerType.RADIODROID
    @JvmStatic fun isMpd() = mpd != null
    @JvmStatic fun canSkipMpd(): Boolean {
        val station = mpd?.station ?: return false
        return station.queue?.getSkipCandidates(station.StationUuid, 1)?.isNotEmpty() == true
    }
    @JvmStatic fun isMpdServerFor(id: Int, station: DataRadioStation?) =
        mpd?.let { it.server.id == id && (station == null || it.station.StationUuid == station.StationUuid) } == true
    @JvmStatic fun isPlaying() = mpd?.playing ?: PlayerServiceUtil.isPlaying()
    @JvmStatic fun isConnecting() = pending != null
    @JvmStatic fun activeName(context: Context) = state.value?.name ?: context.getString(
        when (state.value?.type) {
            PlayerType.CAST -> R.string.output_cast_type
            PlayerType.DLNA_RENDERER -> R.string.output_dlna_type
            PlayerType.MPD_SERVER -> R.string.output_mpd_type
            else -> R.string.output_phone
        }
    )
    @JvmStatic fun currentStation(context: Context): DataRadioStation? =
        mpd?.station ?: net.programmierecke.radiodroid2.Utils.getCurrentOrLastStation(context)

    private fun publish() {
        val selected = mpd
        val next = State(if (selected != null) PlayerType.MPD_SERVER else serviceType,
            selected?.server?.name ?: serviceName, pending?.name, failure, selected?.playing)
        if (state.value != next) state.value = next
    }

    @JvmStatic
    fun connecting(type: PlayerType, name: String) {
        if (pending?.type == type && pending?.name == name) return
        val request = Transfer(type, name)
        pending = request
        failure = null
        publish()
        main.postDelayed({
            if (pending === request) {
                val onTimeout = request.onTimeout
                if (onTimeout == null) fail(request) else onTimeout()
            }
        }, 25_000)
    }

    private fun fail(request: Transfer) {
        if (pending !== request) return
        pending = null
        failure = request.name
        publish()
    }

    @JvmStatic
    fun failed(type: PlayerType) {
        pending?.takeIf { it.type == type }?.let(::fail)
    }

    @JvmStatic
    fun serviceChanged(context: Context, type: PlayerType, name: String?, playback: PlayState) {
        serviceType = type
        serviceName = name
        if (playback == PlayState.Playing) stopActiveMpd(context)
        if (pending?.type == type && (playback == PlayState.Playing || playback == PlayState.Paused)) {
            pending = null
            failure = null
        }
        publish()
    }

    @JvmStatic
    fun selectPhone(context: Context, station: DataRadioStation) {
        connecting(PlayerType.RADIODROID, context.getString(R.string.output_phone))
        PlayerServiceUtil.play(station)
    }

    @JvmStatic
    fun selectMpd(context: Context, server: MPDServerData, station: DataRadioStation) {
        startMpdTransfer(context, server, listOf(station).iterator(), null)
    }

    @JvmStatic
    fun skipMpd(context: Context, direction: Int): Boolean {
        val selected = mpd ?: return false
        val queue = selected.station.queue ?: return true
        val candidates = queue.getSkipCandidates(selected.station.StationUuid, direction)
            .mapNotNull(queue::getById)
            .filter { it.Working && !it.DeletedOnServer }
            .map { it.forQueue(queue) }
        if (candidates.isNotEmpty()) {
            startMpdTransfer(context, selected.server, candidates.iterator(), selected)
        }
        return true
    }

    private fun startMpdTransfer(
        context: Context, server: MPDServerData, candidates: Iterator<DataRadioStation>, previous: MpdPlayback?
    ) {
        if (pending != null) return
        val app = context.applicationContext as RadioDroidApp
        if (!app.mpdClient.isMpdEnabled || !server.connected) return
        connecting(PlayerType.MPD_SERVER, server.name)
        val request = checkNotNull(pending)
        var lastCommand: MPDPlayTask? = null
        var mayHaveInterrupted = false
        fun finishFailure() {
            if (pending !== request) return
            val oldUrl = previous?.station?.playableUrl
            if ((mayHaveInterrupted || lastCommand?.hasRequestedPlayback() == true) && !oldUrl.isNullOrBlank()) {
                app.mpdClient.enqueueTask(server, MPDPlayTask(oldUrl, null))
            }
            fail(request)
        }
        fun tryCandidate() {
            if (pending !== request) return
            if (!candidates.hasNext()) {
                finishFailure()
                return
            }
            val station = candidates.next()
            val resolve = PlayStationTask(station, app, { url ->
                if (pending !== request) return@PlayStationTask
                val command = MPDPlayTask(url, { task ->
                    main.post {
                        if (pending !== request) return@post
                        mayHaveInterrupted = mayHaveInterrupted || (task as MPDPlayTask).hasRequestedPlayback()
                        tryCandidate()
                    }
                }) {
                    main.post {
                        if (pending !== request) return@post
                        if (previous == null) {
                            if (mpd?.server?.id != server.id) stopActiveMpd(app)
                            PlayerServiceUtil.stop()
                        }
                        val playing = previous?.playing ?: true
                        if (!playing) app.mpdClient.enqueueTask(server, MPDPauseTask(null))
                        mpd = MpdPlayback(server, station, playing)
                        app.historyManager.add(station)
                        if (PreferenceManager.getDefaultSharedPreferences(app).getBoolean("auto_favorite", false)
                            && !app.favouriteManager.has(station.StationUuid)) {
                            app.favouriteManager.add(station)
                        }
                        pending = null
                        failure = null
                        publish()
                    }
                }
                lastCommand = command
                app.mpdClient.enqueueTask(server, command)
            }, { result -> if (result == PlayStationTask.ExecutionResult.FAILURE) tryCandidate() }, false)
            resolve.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR)
        }
        request.onTimeout = ::finishFailure
        tryCandidate()
    }

    @JvmStatic
    fun toggleMpd(context: Context): Boolean {
        val selected = mpd ?: return false
        val client = (context.applicationContext as RadioDroidApp).mpdClient
        val playing = !selected.playing
        val requested = selected.copy(playing = playing)
        mpd = requested
        val onFailure = net.programmierecke.radiodroid2.players.mpd.MPDAsyncTask.FailureCallback { _ ->
            main.post {
                if (mpd === requested) {
                    mpd = selected
                    failure = selected.server.name
                    publish()
                }
            }
        }
        client.enqueueTask(selected.server, if (playing) MPDResumeTask(onFailure) else MPDPauseTask(onFailure))
        publish()
        return true
    }

    @JvmStatic
    fun updateMpdStatus(servers: List<MPDServerData>) {
        if (pending?.type == PlayerType.MPD_SERVER) return
        val selected = mpd ?: return
        val server = servers.firstOrNull { it.id == selected.server.id }
        if (server == null || server.connected && server.status == MPDServerData.Status.Idle) {
            mpd = null
        } else if (server.connected) {
            mpd = selected.copy(server = server, playing = server.status == MPDServerData.Status.Playing)
        }
        publish()
    }

    @JvmStatic
    fun stopMpd(context: Context, server: MPDServerData) {
        val client = (context.applicationContext as RadioDroidApp).mpdClient
        if (mpd?.server?.id == server.id) mpd = null
        client.enqueueTask(server, MPDStopTask { main.post { failure = server.name; publish() } })
        publish()
    }

    @JvmStatic
    fun stopActiveMpd(context: Context) {
        val selected = mpd ?: return
        stopMpd(context, selected.server)
    }
}
