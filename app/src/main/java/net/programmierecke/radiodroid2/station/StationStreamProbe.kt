package net.programmierecke.radiodroid2.station

import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import net.programmierecke.radiodroid2.R
import net.programmierecke.radiodroid2.RadioDroidApp
import net.programmierecke.radiodroid2.Utils
import net.programmierecke.radiodroid2.players.exoplayer.IcyDataSource
import net.programmierecke.radiodroid2.players.exoplayer.RadioDataSourceFactory
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo
import java.util.concurrent.TimeUnit

/** Prepares audio without starting playback or taking audio focus from the active station. */
@UnstableApi
internal class StationStreamProbe(app: RadioDroidApp, url: String, private val result: (Int) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var started = false
    private val timeout = Runnable { finish(R.string.station_editor_test_timeout) }

    private val sources = RadioDataSourceFactory(
        app.httpClient.newBuilder()
            .callTimeout(9, TimeUnit.SECONDS)
            .build(),
        DefaultBandwidthMeter.Builder(app).build(),
        object : IcyDataSource.IcyDataSourceListener {
            override fun onDataSourceConnected() = Unit
            override fun onDataSourceConnectionLost() = Unit
            override fun onDataSourceConnectionLostIrrecoverably() = Unit
            override fun onDataSourceShoutcastInfo(info: ShoutcastInfo?) = Unit
            override fun onDataSourceStreamLiveInfo(info: StreamLiveInfo) = Unit
            override fun onDataSourceBytesRead(bytes: ByteArray, offset: Int, length: Int) = Unit
        },
        0, 0
    )
    private val appContext = app.applicationContext
    private val streamUrl = url

    fun start() {
        if (started) return
        started = true
        val stream = MediaItem.fromUri(streamUrl)
        val errors = DefaultLoadErrorHandlingPolicy(0)
        val source = if (Utils.urlIndicatesHlsStream(streamUrl)) {
            HlsMediaSource.Factory(sources).setLoadErrorHandlingPolicy(errors).createMediaSource(stream)
        } else {
            ProgressiveMediaSource.Factory(sources).setLoadErrorHandlingPolicy(errors).createMediaSource(stream)
        }
        player = ExoPlayer.Builder(appContext).build().apply {
            volume = 0f
            playWhenReady = false
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) {
                        val status = if (currentTracks.isTypeSupported(C.TRACK_TYPE_AUDIO)) {
                            R.string.station_editor_test_ready
                        } else R.string.station_editor_test_failed
                        main.post { finish(status) }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    main.post { finish(R.string.station_editor_test_failed) }
                }
            })
            setMediaSource(source)
            prepare()
        }
        main.postDelayed(timeout, 12_000)
    }

    fun close() {
        main.removeCallbacks(timeout)
        val current = player
        player = null
        current?.release()
    }

    private fun finish(status: Int) {
        if (player == null) return
        close()
        result(status)
    }
}
