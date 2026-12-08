package net.programmierecke.radiodroid2.players;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.BuildConfig;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.players.exoplayer.ExoPlayerWrapper;
import net.programmierecke.radiodroid2.players.mediaplayer.MediaPlayerWrapper;
import net.programmierecke.radiodroid2.podcast.PodcastLibrary;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;

public class RadioPlayer implements PlayerWrapper.PlayListener {

    final private String TAG = "RadioPlayer";

    public interface PlayerListener {
        void onStateChanged(final PlayState status, final int audioSessionId);

        void onPlayerWarning(final int messageId);

        void onPlayerError(final int messageId);

        void onBufferedTimeUpdate(final long bufferedMs);

        // We are not interested in this events here so they will be forwarded to whoever hold RadioPlayer
        void foundShoutcastStream(ShoutcastInfo bitrate, boolean isHls);

        void foundLiveStreamInfo(StreamLiveInfo liveInfo);
    }

    private PlayerWrapper currentPlayer;
    private Context mainContext;

    private HandlerThread playerThread;
    private Handler playerThreadHandler;

    private PlayerListener playerListener;
    private PlayState playState = PlayState.Idle;


    private PlayStationTask playStationTask;
    private DataRadioStation requestedStation;
    private DataRadioStation sourceStation;

    private Runnable bufferCheckRunnable = new Runnable() {
        @Override
        public void run() {
            final long bufferTimeMs = currentPlayer.getBufferedMs();

            playerListener.onBufferedTimeUpdate(bufferTimeMs);

            if (BuildConfig.DEBUG) Log.d(TAG, String.format("buffered %d ms.", bufferTimeMs));

            playerThreadHandler.postDelayed(this, 2000);
        }
    };

    public RadioPlayer(Context mainContext) {
        this.mainContext = mainContext;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            // ExoPlayer has its own thread for cpu intensive tasks
            playerThreadHandler = new Handler(Looper.getMainLooper());
            currentPlayer = new ExoPlayerWrapper();
        } else {
            playerThread = new HandlerThread("MediaPlayerThread");
            playerThread.start();

            // MediaPlayer requires to be run in non-ui thread.
            playerThreadHandler = new Handler(playerThread.getLooper());
            // use old MediaPlayer on API levels < 16
            // https://github.com/google/ExoPlayer/issues/711
            currentPlayer = new MediaPlayerWrapper(playerThreadHandler);
        }

        currentPlayer.setStateListener(this);
    }

    private void play(String stationURL, DataRadioStation station, boolean isAlarm) {
        setState(PlayState.PrePlaying, -1);

        playerThreadHandler.post(() -> {
            if (requestedStation != station) return;
            sourceStation = station;
            if (station.isYouTube() && currentPlayer instanceof ExoPlayerWrapper) {
                if (stationURL.startsWith("content://") || stationURL.startsWith("file://")) {
                    ((ExoPlayerWrapper) currentPlayer).playOnDemandAudio(mainContext, station.StationUuid, Uri.parse(stationURL), false);
                    return;
                }
                ((ExoPlayerWrapper) currentPlayer).playYouTubeAudio(mainContext, station.StationUuid,
                        stationURL, station.youtubeLiveSegmentSeconds, station.StreamUrl);
            } else {
                currentPlayer.playRemote(playbackClient(), stationURL, mainContext, isAlarm);
            }
        });
    }

    private static int streamTimeout(SharedPreferences prefs, String key, int fallback) {
        int seconds = prefs.getInt(key, fallback);
        return seconds >= 0 && seconds <= Integer.MAX_VALUE / 1000 ? seconds : fallback;
    }

    private OkHttpClient playbackClient() {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(mainContext.getApplicationContext());
        final int connectTimeout = streamTimeout(prefs, "stream_connect_timeout", 5);
        final int readTimeout = streamTimeout(prefs, "stream_read_timeout", 10);

        RadioDroidApp radioDroidApp = (RadioDroidApp) mainContext.getApplicationContext();

        return radioDroidApp.newHttpClient()
                .connectTimeout(connectTimeout, TimeUnit.SECONDS)
                .readTimeout(readTimeout, TimeUnit.SECONDS)
                .build();

    }

    public final void play(DataRadioStation station, boolean isAlarm, boolean queueSkip) {
        cancelStationLinkRetrieval();
        requestedStation = station;
        setState(PlayState.PrePlaying, -1);

        if (station.isPodcast() && currentPlayer instanceof ExoPlayerWrapper) {
            playerThreadHandler.post(() -> {
                if (requestedStation != station) return;
                sourceStation = station;
                Uri offline = new PodcastLibrary(mainContext).localUri(station);
                ((ExoPlayerWrapper) currentPlayer).playOnDemandAudio(mainContext, station.StationUuid,
                        offline != null ? offline : Uri.parse(station.StreamUrl), true);
            });
            return;
        }

        playStationTask = new PlayStationTask(station, mainContext,
                (url) -> RadioPlayer.this.play(url, station, isAlarm),
                (executionResult) -> {
                    RadioPlayer.this.playStationTask = null;

                    if (executionResult == PlayStationTask.ExecutionResult.FAILURE) {
                        reportError(station, station.isYouTube()
                                ? R.string.youtube_audio_unavailable : R.string.error_station_load);
                    }
                }, !queueSkip, true);

        playStationTask.executeOnExecutor(android.os.AsyncTask.THREAD_POOL_EXECUTOR);
    }

    private void cancelStationLinkRetrieval() {
        if (playStationTask != null) {
            playStationTask.cancel(true);
            playStationTask = null;
        }
    }

    public final void pause() {
        cancelStationLinkRetrieval();
        requestedStation = null;

        playerThreadHandler.post(() -> {
            if (playState == PlayState.Idle || playState == PlayState.Paused) {
                return;
            }

            final int audioSessionId = getAudioSessionId();
            currentPlayer.pause();

            if (BuildConfig.DEBUG) {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
            }

            setState(PlayState.Paused, audioSessionId);
        });
    }

    public final void stop() {
        if (playState == PlayState.Idle) {
            return;
        }

        cancelStationLinkRetrieval();
        requestedStation = null;

        playerThreadHandler.post(() -> {
            final int audioSessionId = getAudioSessionId();

            currentPlayer.stop();

            if (BuildConfig.DEBUG) {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
            }

            setState(PlayState.Idle, audioSessionId);
        });
    }

    public final void destroy() {
        stop();

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN) {
            Looper looper = playerThread.getLooper();
            if (looper != null) {
                playerThreadHandler.post(() -> playerThread.quit());
            }
        }
    }

    public final boolean isPlaying() {
        // From user perspective PlayState.PrePlaying is playing and otherwise will lead to
        // inconsistencies in UI.
        return playState == PlayState.PrePlaying || playState == PlayState.Playing;
    }

    public final int getAudioSessionId() {
        return currentPlayer.getAudioSessionId();
    }

    public final void setVolume(float volume) {
        currentPlayer.setVolume(volume);
    }

    public final void runInPlayerThread(Runnable runnable) {
        playerThreadHandler.post(runnable);
    }

    public final void setPlayerListener(PlayerListener listener) {
        playerListener = listener;
    }

    public PlayState getPlayState() {
        return playState;
    }

    private void setState(PlayState state, int audioSessionId) {
        if (BuildConfig.DEBUG) Log.d(TAG, String.format("set state '%s'", state.name()));

        if (playState == state) {
            return;
        }

        if (BuildConfig.DEBUG) {
            if (state == PlayState.Playing) {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
                playerThreadHandler.post(bufferCheckRunnable);
            } else {
                playerThreadHandler.removeCallbacks(bufferCheckRunnable);
            }
        }

        playState = state;
        playerListener.onStateChanged(state, audioSessionId);
    }

    public long getTotalTransferredBytes() {
        return currentPlayer.getTotalTransferredBytes();
    }

    public long getCurrentPlaybackTransferredBytes() {
        return currentPlayer.getCurrentPlaybackTransferredBytes();
    }

    public long getBufferedSeconds() {
        return currentPlayer.getBufferedMs() / 1000;
    }

    public void restoreEpisodePosition(String id, long position, long duration) {
        if (duration > 0 && currentPlayer instanceof ExoPlayerWrapper) {
            ((ExoPlayerWrapper) currentPlayer).restoreEpisodePosition(id, position, duration);
        }
    }

    public long getEpisodeDuration() {
        return currentPlayer.getEpisodeDuration();
    }

    public long getEpisodePosition() {
        return currentPlayer.getEpisodePosition();
    }

    public void seekEpisode(long positionMs) {
        currentPlayer.seekEpisode(positionMs);
    }

    public boolean isLocal() {
        return currentPlayer.isLocal();
    }

    @Override
    public void onStateChanged(PlayState state) {
        if (sourceStation == requestedStation) setState(state, getAudioSessionId());
    }

    @Override
    public void onPlayerWarning(int messageId) {
        playerThreadHandler.post(() -> playerListener.onPlayerWarning(messageId));
    }

    @Override
    public void onPlayerError(int messageId) {
        reportError(sourceStation, messageId);
    }

    private void reportError(DataRadioStation station, int messageId) {
        playerThreadHandler.post(() -> {
            if (station == null || station != requestedStation) return;
            pause();
            playerListener.onPlayerError(messageId);
        });
    }

    @Override
    public void onDataSourceShoutcastInfo(ShoutcastInfo shoutcastInfo, boolean isHls) {
        playerListener.foundShoutcastStream(shoutcastInfo, isHls);
    }

    @Override
    public void onDataSourceStreamLiveInfo(StreamLiveInfo liveInfo) {
        playerListener.foundLiveStreamInfo(liveInfo);
    }
}
