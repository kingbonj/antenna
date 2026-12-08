package net.programmierecke.radiodroid2

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.MainThread
import androidx.media3.common.util.BackgroundExecutor
import androidx.media3.common.util.UnstableApi
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.SessionState
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionTransferCallback
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.images.WebImage
import net.programmierecke.radiodroid2.cast.CastAwareActivity
import net.programmierecke.radiodroid2.cast.CastRouteListener
import net.programmierecke.radiodroid2.cast.CastStream
import net.programmierecke.radiodroid2.players.PlayState
import net.programmierecke.radiodroid2.players.selector.AudioOutputs
import net.programmierecke.radiodroid2.players.selector.PlayerType
import net.programmierecke.radiodroid2.service.PlayerServiceUtil
import net.programmierecke.radiodroid2.station.DataRadioStation
import java.io.IOException
import java.util.function.Consumer

/** Keeps the Cast transport alive across activity changes. Playback policy belongs to PlayerService. */
@MainThread
@UnstableApi
class CastHandler {
    private var context: CastContext? = null
    private var initializing = false
    private var activity: CastAwareActivity? = null
    private var session: CastSession? = null
    private var client: RemoteMediaClient? = null
    private var listener: CastRouteListener? = null
    private var requestedStation: DataRadioStation? = null

    fun isReal(): Boolean = true

    fun isCastAvailable(): Boolean = context != null

    fun isCastSessionAvailable(): Boolean = client != null
    fun isInitializing(): Boolean = initializing
    fun getRouteSelector(): MediaRouteSelector? = context?.mergedSelector
    fun getDeviceName(): String? = session?.castDevice?.friendlyName

    fun takeRequestedStation(): DataRadioStation? = requestedStation.also { requestedStation = null }

    fun selectOutput(route: MediaRouter.RouteInfo, station: DataRadioStation) {
        AudioOutputs.connecting(PlayerType.CAST, route.name)
        if (route.isSelected && isCastSessionAvailable()) {
            PlayerServiceUtil.playCast(station)
        } else {
            requestedStation = station
            route.select()
        }
    }

    fun setActivity(activity: CastAwareActivity?) {
        this.activity = activity
    }

    fun setListener(listener: CastRouteListener?) {
        this.listener = listener
        if (client != null) {
            listener?.onCastConnectionChanged(true)
        }
    }

    fun onCreate(host: Context) {
        if (context != null || initializing || !Utils.hasLocalNetworkAccess(host)) {
            return
        }
        val app = host.applicationContext
        if (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app)
            != ConnectionResult.SUCCESS) {
            return
        }
        initializing = true
        val initialization = try {
            CastContext.getSharedInstance(app, BackgroundExecutor.get())
        } catch (error: RuntimeException) {
            initializing = false
            Log.w(TAG, "Cast initialization failed", error)
            return
        }
        initialization.addOnCompleteListener { task ->
                initializing = false
                if (task.isSuccessful) {
                    val ready = task.result
                    context = ready
                    ready.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
                    ready.addSessionTransferCallback(transferListener)
                    attach(ready.sessionManager.currentCastSession)
                } else {
                    Log.w(TAG, "Cast initialization failed", task.exception)
                }
                activity?.invalidateOptionsMenuForCast()
            }
    }

    fun load(station: DataRadioStation, url: String, result: Consumer<Boolean>) {
        val receiver = client
        if (receiver == null) {
            result.accept(false)
            return
        }
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK)
        metadata.putString(MediaMetadata.KEY_TITLE, station.Name)
        if (!station.IconUrl.isNullOrEmpty()) {
            val artwork = Uri.parse(station.IconUrl)
            if (artwork.scheme == "https" || artwork.scheme == "http") {
                metadata.addImage(WebImage(artwork))
            }
        }
        val item = MediaInfo.Builder(stationContentId(station.StationUuid))
            .setContentUrl(url)
            .setMetadata(metadata)
            .setStreamType(if (station.isPodcast) MediaInfo.STREAM_TYPE_BUFFERED else MediaInfo.STREAM_TYPE_LIVE)
        CastStream.mimeType(url, station.Codec, station.Hls)?.let { item.setContentType(it) }
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(item.build())
            .setAutoplay(false)
            .build()
        receiver.load(request).setResultCallback {
            result.accept(receiver === client && it.status.isSuccess)
        }
    }

    fun getStationId(): String? {
        val id = client?.mediaInfo?.contentId ?: return null
        return if (id.startsWith(STATION_PREFIX)) id.removePrefix(STATION_PREFIX) else null
    }

    fun getPlayState(): PlayState {
        val receiver = client ?: return PlayState.Idle
        return when {
            receiver.isBuffering || receiver.isLoadingNextItem -> PlayState.PrePlaying
            receiver.isPlaying -> PlayState.Playing
            receiver.isPaused -> PlayState.Paused
            else -> PlayState.Idle
        }
    }

    fun play() {
        client?.play()
    }

    fun pause() {
        client?.pause()
    }

    fun stop() {
        client?.stop()
    }

    fun getVolume(): Int = ((session?.volume ?: 0.0) * 100).toInt()

    fun isMuted(): Boolean = session?.isMute ?: false

    fun setVolume(volume: Int) {
        try {
            session?.volume = volume.coerceIn(0, 100) / 100.0
        } catch (error: IOException) {
            Log.w(TAG, "Could not set Cast volume", error)
        }
    }

    fun setMuted(muted: Boolean) {
        try {
            session?.isMute = muted
        } catch (error: IOException) {
            Log.w(TAG, "Could not mute Cast", error)
        }
    }

    private fun attach(next: CastSession?) {
        val connected = next?.takeIf { it.isConnected }
        val remote = connected?.remoteMediaClient
        if (remote === client && connected === session) {
            return
        }
        client?.unregisterCallback(clientCallback)
        session?.removeCastListener(volumeListener)
        session = connected
        client = remote
        remote?.registerCallback(clientCallback)
        connected?.addCastListener(volumeListener)
        listener?.onCastConnectionChanged(remote != null)
        activity?.invalidateOptionsMenuForCast()
    }

    private val clientCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            listener?.onCastStatusChanged()
        }

        override fun onMetadataUpdated() {
            listener?.onCastStatusChanged()
        }

        override fun onMediaError(error: MediaError) {
            Log.w(TAG, "Receiver reported a media error: " + error.detailedErrorCode)
            listener?.onCastPlaybackFailed()
        }
    }

    private val volumeListener = object : Cast.Listener() {
        override fun onVolumeChanged() {
            listener?.onCastStatusChanged()
        }
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session)
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session)
        override fun onSessionEnded(session: CastSession, error: Int) {
            if (this@CastHandler.session === session) attach(null)
        }
        override fun onSessionSuspended(session: CastSession, reason: Int) {
            if (this@CastHandler.session === session) attach(null)
        }
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            requestedStation = null
            AudioOutputs.failed(PlayerType.CAST)
        }
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) = onSessionStartFailed(session, error)
    }

    private val transferListener = object : SessionTransferCallback() {
        override fun onTransferring(transferType: Int) {
            if (transferType == TRANSFER_TYPE_FROM_REMOTE_TO_LOCAL) {
                listener?.onCastReturnStarted()
            }
        }

        override fun onTransferred(transferType: Int, sessionState: SessionState) {
            if (transferType == TRANSFER_TYPE_FROM_REMOTE_TO_LOCAL) {
                listener?.onCastReturnFinished(true)
            }
        }

        override fun onTransferFailed(transferType: Int, failureReason: Int) {
            if (transferType == TRANSFER_TYPE_FROM_REMOTE_TO_LOCAL) {
                listener?.onCastReturnFinished(false)
            }
        }
    }

    private companion object {
        private const val TAG = "CastHandler"
        private const val STATION_PREFIX = "antenna:"
        private fun stationContentId(uuid: String) = STATION_PREFIX + uuid
    }
}
