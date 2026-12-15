package net.programmierecke.radiodroid2.service;

import java.util.Calendar;
import java.util.Date;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import android.app.PendingIntent;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothHeadset;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.media.audiofx.AudioEffect;
import android.os.Binder;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.CommandButton;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;

import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.BuildConfig;
import net.programmierecke.radiodroid2.CastHandler;
import net.programmierecke.radiodroid2.FavouriteManager;
import net.programmierecke.radiodroid2.HistoryManager;
import net.programmierecke.radiodroid2.IPlayerService;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.alarm.AlarmReceiver;
import net.programmierecke.radiodroid2.cast.CastRouteListener;
import net.programmierecke.radiodroid2.history.TrackHistoryEntry;
import net.programmierecke.radiodroid2.history.TrackHistoryRepository;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.PlayStationTask;
import net.programmierecke.radiodroid2.players.dlna.DlnaPlayback;
import net.programmierecke.radiodroid2.players.dlna.DlnaRenderer;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import net.programmierecke.radiodroid2.players.selector.AudioOutputs;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationArtwork;
import net.programmierecke.radiodroid2.station.SuggestedStations;
import net.programmierecke.radiodroid2.station.live.RainwaveMetadata;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;
import net.programmierecke.radiodroid2.widgets.WidgetPlayers;
import net.programmierecke.radiodroid2.SubscriptionNotifications;
import net.programmierecke.radiodroid2.players.RadioPlayer;

@UnstableApi
public class PlayerService extends MediaLibraryService
        implements RadioPlayer.PlayerListener, CastRouteListener {
    protected static final int NOTIFY_ID = 1;
    private static final String NOTIFICATION_CHANNEL_ID = "default";

    public static final String METERED_CONNECTION_WARNING_KEY = "warn_no_wifi";

    private static final String ACTION_BIND_LOCAL = "net.programmierecke.radiodroid2.BIND_LOCAL_PLAYER";

    public static final String PLAYER_SERVICE_TIMER_UPDATE = "net.programmierecke.radiodroid2.timerupdate";
    public static final String PLAYER_SERVICE_META_UPDATE = "net.programmierecke.radiodroid2.metaupdate";

    public static final String PLAYER_SERVICE_STATE_CHANGE = "net.programmierecke.radiodroid2.statechange";
    public static final String PLAYER_SERVICE_STATE_EXTRA_KEY = "state";

    public static final String PLAYER_SERVICE_METERED_CONNECTION = "net.programmierecke.radiodroid2.metered_connection";
    public static final String PLAYER_SERVICE_METERED_CONNECTION_PLAYER_TYPE = "PLAYER_TYPE";

    public static final String PLAYER_SERVICE_BOUND = "net.programmierecke.radiodroid2.playerservicebound";

    private final String TAG = "PLAY";

    private static final float FULL_VOLUME = 1f;
    private static final float DUCK_VOLUME = 0.4f;
    private static final int FOREGROUND_START_TIMEOUT_MS = 5000;
    private static final int CAST_LOAD_TIMEOUT_MS = 20000;

    private static final int METERED_CONNECTION_WARNING_COOLDOWN = 20 * 1000; // 20 seconds

    private static final int AUDIO_WARNING_DURATION = 2000;

    private SharedPreferences sharedPref;

    private TrackHistoryRepository trackHistoryRepository;

    private Context itsContext;
    private Handler handler;

    private DataRadioStation currentStation;

    private RadioPlayer radioPlayer;
    private RainwaveMetadata rainwaveMetadata;
    private CastHandler castHandler;
    private DlnaPlayback dlna;
    private Object phoneHandoff;
    private DataRadioStation castStation;
    private DataRadioStation castReturnStation;
    private CastRequest pendingCast;
    private PlayStationTask castLinkTask;
    private Runnable castLoadTimeout;
    private Runnable castPlaybackTimeout;
    private DataRadioStation castFallbackStation;
    private boolean castStarting;
    private PlayState lastCastState = PlayState.Idle;

    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasAudioFocus;
    private boolean alarmPlayback;
    private PlaybackRequest pendingPlayback;
    private QueueSkip queueSkip;
    private static final long QUEUE_STATION_TIMEOUT_MS = 12_000;
    private Runnable foregroundStartTimeout;
    private MediaLibrarySession mediaSession;
    private RadioSessionPlayer sessionPlayer;
    private boolean noisyReceiverRegistered;
    private boolean destroyed;
    private static final long PAUSE_GRACE_MS = 60_000;
    private PlayState previousSessionState = PlayState.Idle;
    // Kept across service recreation in this process, without retaining a player or service.
    private static DataRadioStation pausedStation;
    private static long pausedPositionMs;
    private static long pausedDurationMs;
    private final Runnable retirePausedSession = this::retirePausedSession;

    private BecomingNoisyReceiver becomingNoisyReceiver = new BecomingNoisyReceiver();
    private HeadsetConnectionReceiver headsetConnectionReceiver = new HeadsetConnectionReceiver();
    private ConnectivityChecker connectivityChecker = new ConnectivityChecker();

    private PauseReason pauseReason = PauseReason.NONE;

    private int lastErrorFromPlayer = -1;

    private long lastMeteredConnectionWarningTime;

    private ToneGenerator toneGenerator;
    private Runnable toneGeneratorStopRunnable;

    private CountDownTimer timer;
    private long seconds = 0;

    private StreamLiveInfo liveInfo = new StreamLiveInfo(null);
    private ShoutcastInfo streamInfo;

    private boolean isHls = false;

    private long lastPlayStartTime = 0;

    private boolean notificationIsActive = false;

    private static final class PlaybackRequest {
        final DataRadioStation station;
        final boolean alarm;

        PlaybackRequest(DataRadioStation station, boolean alarm) {
            this.station = station;
            this.alarm = alarm;
        }
    }

    private static final class QueueSkip {
        final DataRadioStation original;
        final Iterator<String> remaining;
        final boolean wasPlaying;
        final boolean cast;
        final DlnaRenderer renderer;
        DataRadioStation target;
        int requestedDirection;
        Runnable timeout;

        QueueSkip(DataRadioStation original, Iterator<String> remaining, boolean wasPlaying,
                  boolean cast, DlnaRenderer renderer) {
            this.original = original;
            this.remaining = remaining;
            this.wasPlaying = wasPlaying;
            this.cast = cast;
            this.renderer = renderer;
        }
    }

    private static final class CastRequest {
        final DataRadioStation station;
        boolean playWhenReady;
        boolean submitted;

        CastRequest(DataRadioStation station, boolean playWhenReady) {
            this.station = station;
            this.playWhenReady = playWhenReady;
        }
    }

    void sendBroadCast(String action) {
        Intent local = new Intent();
        local.setAction(action);
        LocalBroadcastManager.getInstance(itsContext).sendBroadcast(local);
    }

    private final IPlayerService.Stub itsBinder = new IPlayerService.Stub() {
        // This method exist because we need to set information about current radio station
        // and then use it in playerFragment when MPD player is working.
        public void SetStation(DataRadioStation station) {
            PlayerService.this.setStation(station);
        }

        public void SkipToNext() throws RemoteException {
            PlayerService.this.next();
        }

        public void SkipToPrevious() throws RemoteException {
            PlayerService.this.previous();
        }

        public void Play(boolean isAlarm) throws RemoteException {
            PlayerService.this.playCurrentStation(isAlarm);
        }

        public void Pause(PauseReason pauseReason) throws RemoteException {
            PlayerService.this.pause(pauseReason);
        }

        public void Resume() throws RemoteException {
            PlayerService.this.resume();
        }

        public void Stop() throws RemoteException {
            PlayerService.this.stop();
        }

        @Override
        public void addTimer(int secondsAdd) throws RemoteException {
            PlayerService.this.addTimer(secondsAdd);
        }

        @Override
        public void clearTimer() throws RemoteException {
            PlayerService.this.clearTimer();
        }

        @Override
        public long getTimerSeconds() throws RemoteException {
            return PlayerService.this.getTimerSeconds();
        }

        @Override
        public String getCurrentStationID() throws RemoteException {
            DataRadioStation station = PlayerService.this.getCurrentStation();
            return station != null ? station.StationUuid : null;
        }

        @Override
        public DataRadioStation getCurrentStation() throws RemoteException {
            return PlayerService.this.getCurrentStation();
        }

        @Override
        public StreamLiveInfo getMetadataLive() throws RemoteException {
            return PlayerService.this.liveInfo;
        }

        @Override
        public ShoutcastInfo getShoutcastInfo() throws RemoteException {
            return streamInfo;
        }

        @Override
        public boolean getIsHls() throws RemoteException {
            return isHls;
        }

        @Override
        public boolean isPlaying() throws RemoteException {
            PlayState state = getSessionPlayState();
            return state == PlayState.Playing || state == PlayState.PrePlaying;
        }

        @Override
        public PlayState getPlayerState() throws RemoteException {
            return getSessionPlayState();
        }

        @Override
        public long getEpisodeDuration() {
            return PlayerService.this.getEpisodeDuration();
        }

        @Override
        public long getEpisodePosition() {
            return PlayerService.this.getEpisodePosition();
        }

        @Override
        public void seekEpisode(long positionMs) {
            PlayerService.this.seekEpisode(positionMs);
        }

        @Override
        public void PlayCast(DataRadioStation station) throws RemoteException {
            playOnCast(station, true, false);
        }

        @Override
        public void PlayDlna(DataRadioStation station, DlnaRenderer renderer) throws RemoteException {
            playOnDlna(station, renderer);
        }

        @Override
        public DlnaRenderer GetDlnaRenderer() throws RemoteException {
            return dlna.renderer();
        }

        @Override
        public long getTransferredBytes() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getCurrentPlaybackTransferredBytes();
            }
            return 0;
        }

        @Override
        public long getBufferedSeconds() throws RemoteException {
            if (radioPlayer != null) {
                return radioPlayer.getBufferedSeconds();
            }
            return 0;
        }

        @Override
        public long getLastPlayStartTime() throws RemoteException {
            return lastPlayStartTime;
        }

        @Override
        public PauseReason getPauseReason() throws RemoteException {
            return PlayerService.this.pauseReason;
        }

        @Override
        public void enableMPD(String hostname, int port) throws RemoteException {
            if (radioPlayer != null) {
                // radioPlayer.enableMPDPlayer(hostname, port);
            }
        }

        @Override
        public void disableMPD() throws RemoteException {
            if (radioPlayer != null) {
                // radioPlayer.disableMPDPlayer();
            }
        }

        @Override
        public void warnAboutMeteredConnection(PlayerType playerType) throws RemoteException {
            PlayerService.this.warnAboutMeteredConnection(playerType);
        }

        @Override
        public boolean isNotificationActive() throws RemoteException {
            return notificationIsActive || pendingCast != null || dlna.isPending();
        }
    };

    private AudioManager.OnAudioFocusChangeListener afChangeListener =
            new AudioManager.OnAudioFocusChangeListener() {
                public void onAudioFocusChange(int focusChange) {
                    if (!hasAudioFocus || isRemoteOutput() || !radioPlayer.isLocal()) {
                        return;
                    }

                    switch (focusChange) {
                        case AudioManager.AUDIOFOCUS_GAIN:
                            if (BuildConfig.DEBUG) Log.d(TAG, "audio focus gain");

                            if (pauseReason == PauseReason.FOCUS_LOSS_TRANSIENT) {
                                registerNoisyReceiver();
                                resume();
                            }

                            radioPlayer.setVolume(FULL_VOLUME);
                            break;
                        case AudioManager.AUDIOFOCUS_LOSS:
                            if (BuildConfig.DEBUG) Log.d(TAG, "audio focus loss");

                            if (radioPlayer.isPlaying()) {
                                pause(PauseReason.FOCUS_LOSS);
                            }

                            break;
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                            if (BuildConfig.DEBUG) Log.d(TAG, "audio focus loss transient");

                            if (radioPlayer.isPlaying()) {
                                pause(PauseReason.FOCUS_LOSS_TRANSIENT);
                            }

                            break;
                        case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                            if (BuildConfig.DEBUG)
                                Log.d(TAG, "audio focus loss transient can duck");

                            radioPlayer.setVolume(DUCK_VOLUME);
                            break;
                    }
                }
            };

    private ConnectivityChecker.ConnectivityCallback connectivityCallback = new ConnectivityChecker.ConnectivityCallback() {
        @Override
        public void onConnectivityChanged(boolean connected, ConnectivityChecker.ConnectionType connectionType) {
            if (connectionType == ConnectivityChecker.ConnectionType.METERED && sharedPref.getBoolean(METERED_CONNECTION_WARNING_KEY, false)) {
                warnAboutMeteredConnection(PlayerType.RADIODROID);
            }
        }
    };

    private long getTimerSeconds() {
        return seconds;
    }

    private void clearTimer() {
        if (timer != null) {
            timer.cancel();
            timer = null;

            seconds = 0;

            sendBroadCast(PLAYER_SERVICE_TIMER_UPDATE);
        }
    }

    private void addTimer(int secondsAdd) {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }

        seconds += secondsAdd;

        timer = new CountDownTimer(seconds * 1000, 1000) {
            public void onTick(long millisUntilFinished) {
                seconds = millisUntilFinished / 1000;
                if (BuildConfig.DEBUG) Log.d(TAG, "" + seconds);

                sendBroadCast(PLAYER_SERVICE_TIMER_UPDATE);
            }

            public void onFinish() {
                stop();
                timer = null;
            }
        }.start();
    }

    // This binder exposes no transactions. Its interface is available only in this process.
    private static final class LocalBinder extends Binder {
        @Nullable IPlayerService player;

        LocalBinder(IPlayerService player) {
            this.player = player;
        }
    }

    private final LocalBinder localBinder = new LocalBinder(itsBinder);

    public static Intent localBindingIntent(Context context) {
        return new Intent(context, PlayerService.class).setAction(ACTION_BIND_LOCAL);
    }

    @Nullable
    public static IPlayerService getLocalPlayer(IBinder binder) {
        return binder instanceof LocalBinder ? ((LocalBinder) binder).player : null;
    }

    @Override
    public IBinder onBind(@Nullable Intent intent) {
        if (intent != null && ACTION_BIND_LOCAL.equals(intent.getAction())) {
            return localBinder;
        }
        return super.onBind(intent);
    }

    @Override
    public MediaLibrarySession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        return mediaSession;
    }

    @Override
    public void onCreate() {
        super.onCreate();

        sharedPref = PreferenceManager.getDefaultSharedPreferences(this);

        handler = new Handler(getMainLooper());

        itsContext = this;
        timer = null;
        audioManager = (AudioManager) itsContext.getSystemService(Context.AUDIO_SERVICE);

        radioPlayer = new RadioPlayer(PlayerService.this);
        radioPlayer.setPlayerListener(this);
        if (pausedStation != null) {
            currentStation = pausedStation;
            radioPlayer.restoreEpisodePosition(pausedStation.StationUuid, pausedPositionMs, pausedDurationMs);
        }

        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        rainwaveMetadata = new RainwaveMetadata(radioDroidApp.getHttpClient(), handler, (channel, info) -> {
            if (getSessionPlayState() == PlayState.Playing && channel.equals(currentRainwaveChannel())) {
                updateLiveInfo(info);
            }
        });
        castHandler = radioDroidApp.getCastHandler();
        dlna = new DlnaPlayback(radioDroidApp, handler, new DlnaPlayback.Listener() {
            @Override
            public void onDlnaStarted(DataRadioStation station) {
                if (queueSkip != null && station == queueSkip.target) completeQueueSkip();
                leaveCast(true);
                currentStation = station;
                if (!station.isOnDemandAudio()) radioDroidApp.getHistoryManager().add(station);
                notificationIsActive = true;
                pauseReason = PauseReason.NONE;
                lastErrorFromPlayer = -1;
                lastPlayStartTime = System.currentTimeMillis();
                liveInfo = new StreamLiveInfo(null);
                streamInfo = null;
                isHls = station.Hls || Utils.urlIndicatesHlsStream(station.playableUrl);
                clearPendingPlayback();
                stopMeteredConnectionListener();
                unregisterNoisyReceiver();
                radioPlayer.stop();
                releaseAudioFocus();
                onDlnaChanged();
            }

            @Override
            public void onDlnaChanged() {
                PlayState state = getSessionPlayState();
                if (dlna.renderer() != null || state == PlayState.Idle) {
                    notificationIsActive = state != PlayState.Idle;
                }
                updateSession();
                notifyPlayerState(state);
            }

            @Override
            public void onDlnaError() {
                AudioOutputs.failed(PlayerType.DLNA_RENDERER);
                toastOnUi(R.string.dlna_playback_failed);
            }

            @Override
            public void onDlnaStartFailed(DataRadioStation station) {
                if (queueSkip != null && station == queueSkip.target) tryNextQueueStation();
                else onDlnaError();
            }
        });
        RadioDroidBrowser browser = new RadioDroidBrowser(radioDroidApp);
        sessionPlayer = new RadioSessionPlayer(this, browser);

        DefaultMediaNotificationProvider notificationProvider =
                new DefaultMediaNotificationProvider.Builder(this)
                        .setNotificationId(NOTIFY_ID)
                        .setChannelId(NOTIFICATION_CHANNEL_ID)
                        .setChannelName(R.string.app_name)
                        .build();
        notificationProvider.setSmallIcon(R.drawable.ic_play_arrow_white_24dp);
        setMediaNotificationProvider(notificationProvider);
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER);

        PendingIntent sessionActivity = PendingIntent.getActivity(this, 0,
                new Intent(this, ActivityMain.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        CommandButton stopButton = new CommandButton.Builder(CommandButton.ICON_STOP)
                .setDisplayName(getString(R.string.action_stop))
                .setPlayerCommand(Player.COMMAND_STOP)
                .build();
        mediaSession = new MediaLibrarySession.Builder(this, sessionPlayer, browser)
                .setSessionActivity(sessionActivity)
                .setMediaButtonPreferences(Collections.singletonList(stopButton))
                .build();
        addSession(mediaSession);

        trackHistoryRepository = radioDroidApp.getTrackHistoryRepository();

        final IntentFilter headsetConnectionFilter = new IntentFilter();
        headsetConnectionFilter.addAction(Intent.ACTION_HEADSET_PLUG);
        headsetConnectionFilter.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
        headsetConnectionFilter.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED);

        registerReceiver(headsetConnectionReceiver, headsetConnectionFilter);
        castHandler.setListener(this);
        castHandler.onCreate(this);
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        rainwaveMetadata.watch(null);
        SubscriptionNotifications.get(this).playbackChanged(false);
        localBinder.player = null;
        handler.removeCallbacks(retirePausedSession);
        PlayerServiceUtil.releasePlaybackBinding();
        dlna.close();
        castHandler.setListener(null);
        castStation = null;
        cancelCastLoad();
        stop();
        removeSession(mediaSession);
        mediaSession.release();
        sessionPlayer.release();
        radioPlayer.destroy();
        unregisterReceiver(headsetConnectionReceiver);
        super.onDestroy();
    }

    void playAndWarnIfMetered(DataRadioStation station) {
        playAndWarnIfMetered(station, false);
    }

    private void playAndWarnIfMetered(DataRadioStation station, boolean alarm) {
        if (!alarm && dlna.renderer() != null) {
            playOnDlna(station, dlna.renderer());
            return;
        }
        if (!alarm && isCasting()) {
            playOnCast(station, true, false);
            return;
        }
        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        Utils.playAndWarnIfMetered(radioDroidApp, station, PlayerType.RADIODROID,
                () -> {
                    setStation(station);
                    playCurrentStation(alarm);
                },
                (station1, playerType) -> {
                    setStation(station1);
                    warnAboutMeteredConnection(playerType);
                });
    }

    public void setStation(DataRadioStation station) {
        clearQueueSkip();
        rainwaveMetadata.watch(null);
        this.currentStation = station;
    }

    public void playCurrentStation(final boolean isAlarm) {
        clearQueueSkip();
        startCurrentStation(isAlarm);
    }

    private void startCurrentStation(boolean isAlarm) {
        if (currentStation == null) {
            return;
        }

        pausedStation = null;
        phoneHandoff = null;
        if (dlna.renderer() != null || dlna.isPending()) {
            Object handoff = new Object();
            phoneHandoff = handoff;
            dlna.stop(() -> {
                if (phoneHandoff == handoff) {
                    startCurrentStation(isAlarm);
                }
            });
            return;
        }
        leaveCast(!isAlarm);
        clearPendingPlayback();
        PlayerServiceUtil.holdForPlayback(this);
        PlaybackRequest request = new PlaybackRequest(currentStation, isAlarm);
        if (Build.VERSION.SDK_INT < 35 || isPlaybackOngoing()) {
            startPlayback(request);
            return;
        }

        // Publish buffering so Media3 can enter the foreground before Android checks audio focus.
        pendingPlayback = request;
        foregroundStartTimeout = () -> failPendingPlayback(request);
        handler.postDelayed(foregroundStartTimeout, FOREGROUND_START_TIMEOUT_MS);
        notificationIsActive = true;
        lastErrorFromPlayer = -1;
        updateSession();
        notifyPlayerState(PlayState.PrePlaying);
    }

    @Override
    public ListenableFuture<Void> onUpdateNotificationAsync(MediaSession session, boolean startInForeground) {
        ListenableFuture<Void> update = super.onUpdateNotificationAsync(session, startInForeground);
        PlaybackRequest request = pendingPlayback;
        if (startInForeground && request != null) {
            Futures.addCallback(update, new FutureCallback<Void>() {
                @Override
                public void onSuccess(@Nullable Void ignored) {
                    if (pendingPlayback == request && isPlaybackOngoing()) {
                        clearPendingPlayback();
                        startPlayback(request);
                    }
                }

                @Override
                public void onFailure(Throwable error) {
                    Log.w(TAG, "Could not enter the foreground for playback", error);
                    failPendingPlayback(request);
                }
            }, ContextCompat.getMainExecutor(this));
        }
        return update;
    }

    private void startPlayback(PlaybackRequest request) {
        if (!acquireAudioFocus(request.alarm)) {
            handlePlaybackStartFailure(request);
            return;
        }

        alarmPlayback = request.alarm;
        pauseReason = PauseReason.NONE;
        lastMeteredConnectionWarningTime = 0;
        registerNoisyReceiver();
        liveInfo = new StreamLiveInfo(null);
        streamInfo = null;
        lastErrorFromPlayer = -1;
        notificationIsActive = true;
        radioPlayer.play(request.station, request.alarm, queueSkip != null);
        updateSession();
    }

    private void failPendingPlayback(PlaybackRequest request) {
        if (pendingPlayback == request) {
            handlePlaybackStartFailure(request);
        }
    }

    private void handlePlaybackStartFailure(PlaybackRequest request) {
        AudioOutputs.failed(PlayerType.RADIODROID);
        stop();
        notifyPlayerState(PlayState.Idle);
        if (request.alarm) {
            AlarmReceiver.playSystemAlarm(this);
        } else {
            toastOnUi(R.string.error_grant_audiofocus);
        }
    }

    private void clearPendingPlayback() {
        pendingPlayback = null;
        if (foregroundStartTimeout != null) {
            handler.removeCallbacks(foregroundStartTimeout);
            foregroundStartTimeout = null;
        }
    }

    public void pause(PauseReason pauseReason) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, String.format("pausing playback, reason %s", pauseReason.toString()));
        }

        if (queueSkip != null && queueSkip.renderer == null && !queueSkip.cast) {
            currentStation = queueSkip.original;
        }
        clearQueueSkip();
        if (dlna.renderer() != null) {
            dlna.pause();
            return;
        }
        phoneHandoff = null;
        dlna.cancelPending();
        if (pendingCast != null) {
            pendingCast.playWhenReady = false;
        }
        if (isCasting()) {
            clearCastStartup();
            castHandler.pause();
            return;
        }
        if (this.pauseReason == PauseReason.FOCUS_LOSS_TRANSIENT
                && pauseReason != PauseReason.FOCUS_LOSS_TRANSIENT
                && radioPlayer.getPlayState() == PlayState.Paused) {
            handler.removeCallbacks(retirePausedSession);
            handler.postDelayed(retirePausedSession, PAUSE_GRACE_MS);
        }
        this.pauseReason = pauseReason;
        if (pendingPlayback != null) {
            clearPendingPlayback();
            updateSession();
            notifyPlayerState(radioPlayer.getPlayState());
        }

        forceStopAudioWarning();

        if (pauseReason == PauseReason.METERED_CONNECTION) {
            lastMeteredConnectionWarningTime = System.currentTimeMillis();
        }


        // Pausing due to focus loss means that we can gain it again
        // so we should keep the focus and the wait for callback.
        if (pauseReason != PauseReason.FOCUS_LOSS_TRANSIENT) {
            releaseAudioFocus();
        }

        radioPlayer.pause();
    }

    public void next() {
        skipInQueue(1);
    }

    public void previous() {
        skipInQueue(-1);
    }

    private void skipInQueue(int direction) {
        if (queueSkip != null) {
            queueSkip.requestedDirection = direction;
            return;
        }
        if (currentStation == null || currentStation.queue == null) return;
        DataRadioStation original = currentStation;
        List<String> candidates = original.queue.getSkipCandidates(original.StationUuid, direction);
        if (candidates.isEmpty()) return;

        QueueSkip skip = new QueueSkip(original, candidates.iterator(), getSessionPlayState() == PlayState.Playing,
                isCasting(), dlna.renderer());
        Runnable start = () -> {
            queueSkip = skip;
            tryNextQueueStation();
        };
        if (isRemoteOutput() || radioPlayer.isPlaying()) {
            start.run();
        } else {
            RadioDroidApp app = (RadioDroidApp) getApplication();
            Utils.playAndWarnIfMetered(app, original, PlayerType.RADIODROID, start,
                    (station, type) -> {
                        DataRadioStation first = original.queue.getById(candidates.iterator().next());
                        if (first == null) return;
                        setStation(first.forQueue(original.queue));
                        warnAboutMeteredConnection(type);
                    });
        }
    }

    private void tryNextQueueStation() {
        QueueSkip skip = queueSkip;
        if (skip.timeout != null) handler.removeCallbacks(skip.timeout);
        while (skip.remaining.hasNext()) {
            DataRadioStation saved = skip.original.queue.getById(skip.remaining.next());
            if (saved == null) continue;
            DataRadioStation candidate = saved.forQueue(skip.original.queue);
            skip.target = candidate;
            if (skip.renderer != null) {
                requestDlnaPlayback(candidate, skip.renderer);
            } else if (skip.cast) {
                requestCastPlayback(candidate, true, false);
            } else {
                currentStation = candidate;
                skip.timeout = () -> {
                    if (queueSkip == skip && skip.target == candidate) tryNextQueueStation();
                };
                handler.postDelayed(skip.timeout, QUEUE_STATION_TIMEOUT_MS);
                startCurrentStation(false);
            }
            return;
        }

        clearQueueSkip();
        toastOnUi(R.string.no_playable_stations_in_queue);
        if (skip.wasPlaying && skip.renderer != null) {
            requestDlnaPlayback(skip.original, skip.renderer);
        } else if (skip.wasPlaying && skip.cast && castHandler.isCastSessionAvailable()) {
            requestCastPlayback(skip.original, true, true);
        } else if (skip.wasPlaying && !skip.cast) {
            currentStation = skip.original;
            startCurrentStation(false);
        } else {
            currentStation = skip.original;
            stop();
            notifyPlayerState(PlayState.Idle);
        }
    }

    private void completeQueueSkip() {
        QueueSkip finished = queueSkip;
        clearQueueSkip();
        if (finished.requestedDirection == 0) return;
        handler.post(() -> {
            if (queueSkip == null && currentStation == finished.target && getSessionPlayState() == PlayState.Playing) {
                skipInQueue(finished.requestedDirection);
            }
        });
    }

    private void clearQueueSkip() {
        if (queueSkip != null && queueSkip.timeout != null) handler.removeCallbacks(queueSkip.timeout);
        queueSkip = null;
    }

    public void resume() {
        if (BuildConfig.DEBUG) Log.d(TAG, "resuming playback.");

        if (dlna.renderer() != null) {
            dlna.resume();
            return;
        }
        if (dlna.isPending() || phoneHandoff != null) {
            return;
        }
        if (pendingCast != null) {
            pendingCast.playWhenReady = true;
            return;
        }
        if (isCasting()) {
            if (castHandler.getPlayState() == PlayState.Idle) {
                playOnCast(castStation, true, false);
            } else {
                castHandler.play();
            }
            return;
        }
        forceStopAudioWarning();

        boolean bypassMeteredConnectionWarning = false;

        if (pauseReason == PauseReason.METERED_CONNECTION) {
            long now = System.currentTimeMillis();
            long delta = now - lastMeteredConnectionWarningTime;

            bypassMeteredConnectionWarning = delta < METERED_CONNECTION_WARNING_COOLDOWN && delta > 0;
        }

        this.pauseReason = PauseReason.NONE;
        this.lastMeteredConnectionWarningTime = 0;

        if (pendingPlayback == null && !radioPlayer.isPlaying()) {
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            DataRadioStation station = currentStation;

            if (currentStation == null) {
                HistoryManager historyManager = radioDroidApp.getHistoryManager();
                station = historyManager.getFirst();
            }

            if (station == null) {
                station = radioDroidApp.getFavouriteManager().getFirst();
            }

            if (station != null) {
                if (bypassMeteredConnectionWarning) {
                    startMeteredConnectionListener();
                    setStation(station);
                    playCurrentStation(alarmPlayback);
                } else {
                    playAndWarnIfMetered(station, alarmPlayback);
                }

            }
        }
    }

    public void stop() {
        if (BuildConfig.DEBUG) Log.d(TAG, "stopping playback.");
        if (!destroyed) pausedStation = null;

        clearQueueSkip();
        phoneHandoff = null;
        if (!destroyed) dlna.stop(null);
        leaveCast(true);
        clearPendingPlayback();
        alarmPlayback = false;
        this.pauseReason = PauseReason.NONE;
        this.lastMeteredConnectionWarningTime = 0;
        this.notificationIsActive = false;

        liveInfo = new StreamLiveInfo(null);
        streamInfo = null;

        forceStopAudioWarning();

        releaseAudioFocus();
        unregisterNoisyReceiver();
        radioPlayer.stop();
        clearTimer();

        stopMeteredConnectionListener();
        updateSession();
        if (!destroyed && getSessionPlayState() == PlayState.Idle) {
            PlayerServiceUtil.releasePlaybackBinding();
            stopSelf();
        }
    }

    DataRadioStation getCurrentStation() {
        if (!notificationIsActive && dlna.isPending()) {
            return dlna.pendingStation();
        }
        if (!notificationIsActive && pendingCast != null) {
            return pendingCast.station;
        }
        return currentStation;
    }

    DataRadioStation getSessionStation() {
        if (queueSkip != null && queueSkip.renderer == null && !queueSkip.cast) {
            // Media controllers read metadata and playback state separately.
            // Keep the previous station visible until the skip has been committed.
            return queueSkip.original;
        }
        return getCurrentStation();
    }

    long getEpisodeDuration() {
        return currentStation != null && currentStation.isOnDemandAudio() && !isRemoteOutput()
                ? radioPlayer.getEpisodeDuration() : 0;
    }

    long getEpisodePosition() {
        return getEpisodeDuration() > 0 ? radioPlayer.getEpisodePosition() : 0;
    }

    void seekEpisode(long positionMs) {
        if (getEpisodeDuration() > 0) {
            radioPlayer.seekEpisode(positionMs);
            if (pausedStation == currentStation) pausedPositionMs = radioPlayer.getEpisodePosition();
            updateSession();
        }
    }

    PlayState getSessionPlayState() {
        if (dlna.renderer() != null) {
            return dlna.state();
        }
        if (isCasting()) {
            PlayState state = castHandler.getPlayState();
            return castStarting ? PlayState.PrePlaying : state;
        }
        if (pendingPlayback != null) {
            return PlayState.PrePlaying;
        }
        if (!notificationIsActive) {
            return pendingCast != null || dlna.isPending() ? PlayState.PrePlaying : PlayState.Idle;
        }
        if (pauseReason == PauseReason.METERED_CONNECTION) {
            return PlayState.Paused;
        }
        return radioPlayer.getPlayState();
    }

    boolean isCasting() {
        return castStation != null;
    }

    boolean isRemoteOutput() {
        return isCasting() || dlna.renderer() != null;
    }

    DlnaPlayback getDlna() {
        return dlna;
    }

    private void playOnDlna(DataRadioStation station, DlnaRenderer renderer) {
        clearQueueSkip();
        requestDlnaPlayback(station, renderer);
    }

    private void requestDlnaPlayback(DataRadioStation station, DlnaRenderer renderer) {
        AudioOutputs.connecting(PlayerType.DLNA_RENDERER, renderer.name);
        if (!Utils.hasLocalNetworkAccess(this)) {
            clearQueueSkip();
            AudioOutputs.failed(PlayerType.DLNA_RENDERER);
            toastOnUi(R.string.local_network_denied);
            return;
        }
        if (isAlarmPlayback()) {
            clearQueueSkip();
            AudioOutputs.failed(PlayerType.DLNA_RENDERER);
            toastOnUi(R.string.dlna_local_playback_busy);
            return;
        }
        phoneHandoff = null;
        cancelCastLoad();
        dlna.play(renderer, station);
    }

    CastHandler getCastHandler() {
        return castHandler;
    }

    private void playOnCast(DataRadioStation station, boolean playWhenReady, boolean reuseLink) {
        clearQueueSkip();
        requestCastPlayback(station, playWhenReady, reuseLink);
    }

    private void requestCastPlayback(DataRadioStation station, boolean playWhenReady, boolean reuseLink) {
        if (!castHandler.isCastSessionAvailable()) {
            clearQueueSkip();
            AudioOutputs.failed(PlayerType.CAST);
            toastOnUi(R.string.cast_stream_failed);
            return;
        }
        if (isAlarmPlayback()) {
            clearQueueSkip();
            AudioOutputs.failed(PlayerType.CAST);
            return;
        }

        String castName = castHandler.getDeviceName();
        AudioOutputs.connecting(PlayerType.CAST, castName != null ? castName : getString(R.string.output_cast_type));
        phoneHandoff = null;
        dlna.cancelPending();
        cancelCastLoad();
        CastRequest request = new CastRequest(station, playWhenReady);
        pendingCast = request;
        castLoadTimeout = () -> failCastLoad(request);
        handler.postDelayed(castLoadTimeout, CAST_LOAD_TIMEOUT_MS);
        if (!notificationIsActive) {
            updateSession();
            notifyPlayerState(PlayState.PrePlaying);
        }
        if (reuseLink && station.playableUrl != null) {
            sendCastLoad(request, station.playableUrl);
            return;
        }
        castLinkTask = new PlayStationTask(station, this, url -> sendCastLoad(request, url), result -> {
            if (result == PlayStationTask.ExecutionResult.FAILURE) {
                failCastLoad(request);
            }
        }, queueSkip == null);
        castLinkTask.executeOnExecutor(android.os.AsyncTask.THREAD_POOL_EXECUTOR);
    }

    private void sendCastLoad(CastRequest request, String url) {
        if (pendingCast != request) {
            return;
        }
        request.submitted = true;
        castHandler.load(request.station, url, accepted -> {
            if (pendingCast != request) {
                return;
            }
            if (!accepted) {
                failCastLoad(request);
                return;
            }
            if (isAlarmPlayback()) {
                castHandler.stop();
                failCastLoad(request);
                return;
            }
            cancelCastLoad();
            activateCastStation(request.station, request.playWhenReady);
            if (request.playWhenReady) {
                castHandler.play();
            }
        });
    }

    private void activateCastStation(DataRadioStation station, boolean starting) {
        dlna.stop(null);
        clearCastStartup();
        if (starting && !isCasting() && radioPlayer.isPlaying()) {
            castFallbackStation = currentStation;
        }
        castStation = station;
        castStarting = starting;
        lastCastState = PlayState.Idle;
        currentStation = station;
        notificationIsActive = true;
        lastErrorFromPlayer = -1;
        pauseReason = PauseReason.NONE;
        liveInfo = new StreamLiveInfo(null);
        streamInfo = null;
        isHls = station.Hls || Utils.urlIndicatesHlsStream(station.playableUrl == null ? "" : station.playableUrl);
        clearPendingPlayback();
        stopMeteredConnectionListener();
        unregisterNoisyReceiver();
        radioPlayer.stop();
        releaseAudioFocus();
        if (starting) {
            castPlaybackTimeout = this::onCastPlaybackFailed;
            handler.postDelayed(castPlaybackTimeout, CAST_LOAD_TIMEOUT_MS);
        }
        onCastStatusChanged();
    }

    private void failCastLoad(CastRequest request) {
        if (pendingCast == request) {
            cancelCastLoad();
            if (queueSkip != null && queueSkip.target == request.station) {
                tryNextQueueStation();
                return;
            }
            AudioOutputs.failed(PlayerType.CAST);
            toastOnUi(R.string.cast_stream_failed);
            updateSession();
            notifyPlayerState(getSessionPlayState());
        }
    }

    private void cancelCastLoad() {
        pendingCast = null;
        if (castLinkTask != null) {
            castLinkTask.cancel(true);
            castLinkTask = null;
        }
        if (castLoadTimeout != null) {
            handler.removeCallbacks(castLoadTimeout);
            castLoadTimeout = null;
        }
    }

    private void clearCastStartup() {
        castStarting = false;
        castFallbackStation = null;
        if (castPlaybackTimeout != null) {
            handler.removeCallbacks(castPlaybackTimeout);
            castPlaybackTimeout = null;
        }
    }

    private void leaveCast(boolean stopReceiver) {
        boolean stop = stopReceiver && (isCasting() || pendingCast != null && pendingCast.submitted);
        cancelCastLoad();
        clearCastStartup();
        castReturnStation = null;
        if (isCasting()) {
            castStation = null;
            notificationIsActive = false;
        }
        if (stop) {
            castHandler.stop();
        }
    }

    @Override
    public void onCastConnectionChanged(boolean connected) {
        if (!connected) {
            if (queueSkip != null && queueSkip.cast) clearQueueSkip();
            boolean hadPendingCast = pendingCast != null;
            cancelCastLoad();
            if (isCasting()) {
                castStation = null;
                clearCastStartup();
                notificationIsActive = false;
                updateSession();
                notifyPlayerState(PlayState.Idle);
            } else if (hadPendingCast) {
                updateSession();
                notifyPlayerState(getSessionPlayState());
            }
            return;
        }
        DataRadioStation requested = castHandler.takeRequestedStation();
        if (requested != null) {
            playOnCast(requested, true, true);
            return;
        }
        if (currentStation != null && radioPlayer.isPlaying()
                && !isAlarmPlayback()) {
            playOnCast(currentStation, true, true);
            return;
        }
        String id = castHandler.getStationId();
        if (id != null && castHandler.getPlayState() != PlayState.Idle && !isAlarmPlayback()) {
            RadioDroidApp app = (RadioDroidApp) getApplication();
            DataRadioStation station = app.getHistoryManager().getById(id);
            if (station == null) {
                station = app.getFavouriteManager().getById(id);
            }
            if (station != null) {
                activateCastStation(station, false);
            }
        }
    }

    @Override
    public void onCastStatusChanged() {
        if (!isCasting()) {
            return;
        }
        String receiverStationId = castHandler.getStationId();
        PlayState state = castHandler.getPlayState();
        if (!castStarting && pendingCast == null && state != PlayState.Idle
                && !castStation.StationUuid.equals(receiverStationId)) {
            leaveCast(false);
            updateSession();
            notifyPlayerState(PlayState.Idle);
            return;
        }
        if (state == PlayState.Playing && castStation.StationUuid.equals(receiverStationId)) {
            if (queueSkip != null && queueSkip.target == castStation) {
                if (!castStation.isOnDemandAudio()) {
                    ((RadioDroidApp) getApplication()).getHistoryManager().add(castStation);
                }
                completeQueueSkip();
            }
            clearCastStartup();
        }
        state = getSessionPlayState();
        if (state == PlayState.Playing && lastCastState != PlayState.Playing) {
            lastPlayStartTime = System.currentTimeMillis();
        }
        lastCastState = state;
        notificationIsActive = state != PlayState.Idle;
        updateSession();
        notifyPlayerState(state);
    }

    @Override
    public void onCastPlaybackFailed() {
        if (pendingCast != null) {
            failCastLoad(pendingCast);
        } else if (queueSkip != null && queueSkip.cast && queueSkip.target == castStation) {
            clearCastStartup();
            tryNextQueueStation();
        } else if (isCasting()) {
            DataRadioStation fallback = castFallbackStation;
            leaveCast(true);
            AudioOutputs.failed(PlayerType.CAST);
            toastOnUi(R.string.cast_stream_failed);
            if (fallback != null) {
                playAndWarnIfMetered(fallback);
            } else {
                updateSession();
                notifyPlayerState(PlayState.Idle);
            }
        }
    }

    @Override
    public void onCastReturnStarted() {
        PlayState state = getSessionPlayState();
        castReturnStation = isCasting() && (state == PlayState.Playing || state == PlayState.PrePlaying)
                ? castStation : null;
    }

    @Override
    public void onCastReturnFinished(boolean succeeded) {
        DataRadioStation station = castReturnStation;
        castReturnStation = null;
        if (succeeded && station != null && station == currentStation) {
            leaveCast(false);
            playAndWarnIfMetered(station);
        }
    }

    StreamLiveInfo getLiveInfo() {
        return liveInfo;
    }

    boolean isAlarmPlayback() {
        return pendingPlayback != null ? pendingPlayback.alarm : alarmPlayback;
    }

    String getPlaybackStatus() {
        if (pauseReason == PauseReason.METERED_CONNECTION) {
            return getString(R.string.notify_metered_connection);
        }
        if (lastErrorFromPlayer != -1) {
            return getString(lastErrorFromPlayer);
        }
        if (getSessionPlayState() == PlayState.PrePlaying) {
            return getString(R.string.notify_pre_play);
        }
        return null;
    }

    private void registerNoisyReceiver() {
        if (!noisyReceiverRegistered) {
            registerReceiver(becomingNoisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyReceiverRegistered = true;
        }
    }

    private void unregisterNoisyReceiver() {
        if (noisyReceiverRegistered) {
            unregisterReceiver(becomingNoisyReceiver);
            noisyReceiverRegistered = false;
        }
    }

    private boolean acquireAudioFocus(boolean alarm) {
        if (hasAudioFocus && alarm == alarmPlayback) {
            return true;
        }
        releaseAudioFocus();
        int gain = alarm ? AudioManager.AUDIOFOCUS_GAIN_TRANSIENT : AudioManager.AUDIOFOCUS_GAIN;
        int result;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest = new AudioFocusRequest.Builder(gain)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .setUsage(alarm ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_MEDIA)
                            .build())
                    .setOnAudioFocusChangeListener(afChangeListener, handler)
                    .build();
            result = audioManager.requestAudioFocus(audioFocusRequest);
        } else {
            result = audioManager.requestAudioFocus(afChangeListener,
                    alarm ? AudioManager.STREAM_ALARM : AudioManager.STREAM_MUSIC, gain);
        }
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        return hasAudioFocus;
    }

    private void releaseAudioFocus() {
        if (BuildConfig.DEBUG) Log.d(TAG, "releasing audio focus.");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
                audioFocusRequest = null;
            }
        } else if (hasAudioFocus) {
            audioManager.abandonAudioFocus(afChangeListener);
        }
        hasAudioFocus = false;
    }

    private void toastOnUi(final int messageId) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(itsContext, itsContext.getResources().getString(messageId), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void retirePausedSession() {
        if (destroyed || getSessionPlayState() != PlayState.Paused || isRemoteOutput()
                || pauseReason == PauseReason.FOCUS_LOSS_TRANSIENT) return;
        pausedStation = currentStation;
        pausedPositionMs = getEpisodePosition();
        pausedDurationMs = getEpisodeDuration();
        PlayerServiceUtil.releasePlaybackBinding();
        pauseAllPlayersAndStopSelf();
    }

    private void updateSession() {
        if (!destroyed) {
            PlayState state = getSessionPlayState();
            rainwaveMetadata.watch(state == PlayState.Playing && !isRemoteOutput() ? currentRainwaveChannel() : null);
            sessionPlayer.refresh();
            if (state != previousSessionState) {
                previousSessionState = state;
                SubscriptionNotifications.get(this).playbackChanged(
                        state == PlayState.Playing || state == PlayState.PrePlaying);
                handler.removeCallbacks(retirePausedSession);
                if (state == PlayState.Idle) {
                    PlayerServiceUtil.releasePlaybackBinding();
                    stopSelf();
                } else if (state == PlayState.Paused) {
                    handler.postDelayed(retirePausedSession, PAUSE_GRACE_MS);
                } else {
                    pausedStation = null;
                    PlayerServiceUtil.holdForPlayback(this);
                }
            }
            WidgetPlayers.sessionChanged(this,
                    getSessionStation(), state, liveInfo.getTitle(), getEpisodeDuration() > 0);
        }
    }

    private void warnAboutMeteredConnection(PlayerType playerType) {
        // The idea is to play a warning and give user some time frame to press the play media button
        // again to resume the playback. However media buttons may not work as expected and think
        // that current state is "playing" and send us "pause" regardless of our attempt to set state
        // to "paused".
        // FIXME: Make media buttons send correct events considering the above.

        stopMeteredConnectionListener();

        pause(PauseReason.METERED_CONNECTION);

        handler.post(() -> {
            toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 100);
            toneGenerator.startTone(ToneGenerator.TONE_SUP_RADIO_NOTAVAIL, AUDIO_WARNING_DURATION);
        });

        toneGeneratorStopRunnable = () -> {
            if (toneGenerator != null) {
                toneGenerator.stopTone();
                toneGenerator.release();
                toneGenerator = null;
            }
            toneGeneratorStopRunnable = null;
        };

        handler.postDelayed(toneGeneratorStopRunnable, AUDIO_WARNING_DURATION);

        Intent broadcast = new Intent();
        broadcast.setAction(PLAYER_SERVICE_METERED_CONNECTION);
        broadcast.putExtra(PLAYER_SERVICE_METERED_CONNECTION_PLAYER_TYPE, (Parcelable) playerType);
        LocalBroadcastManager.getInstance(itsContext).sendBroadcast(broadcast);

        notificationIsActive = currentStation != null;
        updateSession();
    }

    private void forceStopAudioWarning() {
        if (toneGenerator != null) {
            handler.removeCallbacks(toneGeneratorStopRunnable);
            toneGeneratorStopRunnable = null;

            handler.post(() -> {
                if (toneGenerator != null) {
                    toneGenerator.stopTone();
                    toneGenerator.release();
                    toneGenerator = null;
                }
            });
        }
    }

    private void startMeteredConnectionListener() {
        if (sharedPref.getBoolean(METERED_CONNECTION_WARNING_KEY, false)) {
            connectivityChecker.startListening(PlayerService.this, connectivityCallback);
        }
    }

    private void stopMeteredConnectionListener() {
        connectivityChecker.stopListening(PlayerService.this);
    }

    @Override
    public void onStateChanged(final PlayState state, final int audioSessionId) {
        // State changed can be called from the player's thread.

        handler.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || isRemoteOutput() || state != radioPlayer.getPlayState()) {
                    return;
                }
                lastErrorFromPlayer = -1;

                switch (state) {
                    case Paused:
                        break;
                    case Playing: {
                        if (queueSkip != null && queueSkip.target == currentStation) {
                            if (!currentStation.isOnDemandAudio()) {
                                ((RadioDroidApp) getApplication()).getHistoryManager().add(currentStation);
                            }
                            completeQueueSkip();
                        }
                        registerNoisyReceiver();

                        if (BuildConfig.DEBUG) {
                            Log.d(TAG, "Open audio effect control session, session id=" + audioSessionId);
                        }

                        lastPlayStartTime = System.currentTimeMillis();

                        Intent i = new Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);
                        i.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId);
                        i.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
                        itsContext.sendBroadcast(i);
                        break;
                    }
                    default: {
                        if (state != PlayState.PrePlaying) {
                            unregisterNoisyReceiver();
                        }

                        if (audioSessionId > 0) {
                            if (BuildConfig.DEBUG) {
                                Log.d(TAG, "Close audio effect control session, session id=" + audioSessionId);
                            }

                            Intent i = new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
                            i.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId);
                            i.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
                            itsContext.sendBroadcast(i);
                        }

                        if (state == PlayState.Idle && !dlna.isPending()) {
                            stop();
                        }

                        break;
                    }
                }

                if (state != PlayState.Paused && state != PlayState.Idle) {
                    startMeteredConnectionListener();
                } else {
                    stopMeteredConnectionListener();
                }

                updateSession();

                notifyPlayerState(state);
            }
        });
    }

    private void notifyPlayerState(PlayState state) {
        DlnaRenderer renderer = dlna.renderer();
        PlayerType output = isCasting() && !castStarting ? PlayerType.CAST
                : renderer != null ? PlayerType.DLNA_RENDERER : PlayerType.RADIODROID;
        String name = output == PlayerType.CAST ? castHandler.getDeviceName()
                : output == PlayerType.DLNA_RENDERER ? renderer.name : null;
        AudioOutputs.serviceChanged(this, output, name, state);
        Intent intent = new Intent(PLAYER_SERVICE_STATE_CHANGE);
        intent.putExtra(PLAYER_SERVICE_STATE_EXTRA_KEY, (Parcelable) state);
        LocalBroadcastManager.getInstance(itsContext).sendBroadcast(intent);
    }

    @Override
    public void onPlayerWarning(int messageId) {
        handler.post(() -> {
            if (!destroyed && !isRemoteOutput()) {
                reportPlaybackIssue(messageId);
            }
        });
    }

    @Override
    public void onPlayerError(int messageId) {
        handler.post(() -> {
            if (destroyed || isRemoteOutput()) {
                return;
            }
            if (alarmPlayback) {
                stop();
                AlarmReceiver.playSystemAlarm(this);
                return;
            }
            if (queueSkip != null && queueSkip.target == currentStation) {
                tryNextQueueStation();
                return;
            }
            stop();
            reportPlaybackIssue(messageId);
        });
    }

    private void reportPlaybackIssue(int messageId) {
        AudioOutputs.failed(PlayerType.RADIODROID);
        lastErrorFromPlayer = messageId;
        toastOnUi(messageId);
        updateSession();
    }

    @Override
    public void onBufferedTimeUpdate(long bufferedMs) {

    }

    @Override
    public void foundShoutcastStream(ShoutcastInfo info, boolean isHls) {
        DataRadioStation station = currentStation;
        handler.post(() -> {
            if (currentStation == station) updateStreamInfo(info, isHls);
        });
    }

    private void updateStreamInfo(ShoutcastInfo info, boolean isHls) {
        if (destroyed || isRemoteOutput()) {
            return;
        }
        this.streamInfo = info;
        this.isHls = isHls;
        if (info != null) {
            StationArtwork.rememberStreamGenre(this, currentStation, info.audioGenre);
//            if (info.audioName != null) {
//                if (!info.audioName.trim().equals("")) {
//                    currentStationName = info.audioName.trim();
//                }
//            }

            if (BuildConfig.DEBUG) {
                Log.d(TAG, "Metadata offset:" + info.metadataOffset);
                Log.d(TAG, "Bitrate:" + info.bitrate);
                Log.d(TAG, "Name:" + info.audioName);
                Log.d(TAG, "Hls:" + isHls);
                Log.d(TAG, "Server:" + info.serverName);
                Log.d(TAG, "AudioInfo:" + info.audioInfo);
            }
        }
        sendBroadCast(PLAYER_SERVICE_META_UPDATE);
    }

    @Override
    public void foundLiveStreamInfo(final StreamLiveInfo liveInfo) {
        handler.post(() -> {
            if (currentRainwaveChannel() == null || !TextUtils.isEmpty(liveInfo.getTitle())) {
                updateLiveInfo(liveInfo);
            }
        });
    }

    @Nullable
    private Integer currentRainwaveChannel() {
        return currentStation == null ? null : SuggestedStations.rainwaveChannel(currentStation.StationUuid);
    }

    private void updateLiveInfo(StreamLiveInfo liveInfo) {
        DataRadioStation station = currentStation;
        if (destroyed || isRemoteOutput() || station == null || !notificationIsActive) {
            return;
        }
        StreamLiveInfo oldLiveInfo = this.liveInfo;
        this.liveInfo = liveInfo;

        if (BuildConfig.DEBUG) {
            Map<String, String> rawMetadata = liveInfo.getRawMetadata();
            for (String key : rawMetadata.keySet()) {
                Log.i(TAG, "INFO:" + key + "=" + rawMetadata.get(key));
            }
        }

        if (oldLiveInfo == null || !oldLiveInfo.getTitle().equals(liveInfo.getTitle())) {
            sendBroadCast(PLAYER_SERVICE_META_UPDATE);
            updateSession();

            Calendar calendar = Calendar.getInstance();
            Date currentTime = calendar.getTime();

            trackHistoryRepository.getLastInsertedHistoryItem((trackHistoryEntry, dao) -> {
                if (trackHistoryEntry != null && trackHistoryEntry.title.equals(liveInfo.getTitle())) {
                    // Prevent from generating several same entries when rapidly doing pause and resume.
                    trackHistoryEntry.endTime = new Date(0);
                    dao.update(trackHistoryEntry);
                } else {
                    dao.setCurrentPlayingTrackEndTime(currentTime);

                    TrackHistoryEntry newTrackHistoryEntry = new TrackHistoryEntry();
                    newTrackHistoryEntry.stationUuid = station.StationUuid;
                    newTrackHistoryEntry.artist = liveInfo.getArtist();
                    newTrackHistoryEntry.title = liveInfo.getTitle();
                    newTrackHistoryEntry.track = liveInfo.getTrack();
                    newTrackHistoryEntry.stationIconUrl = station.IconUrl == null ? "" : station.IconUrl;
                    newTrackHistoryEntry.startTime = currentTime;
                    newTrackHistoryEntry.endTime = new Date(0);

                    trackHistoryRepository.insert(newTrackHistoryEntry);
                }
            });
        }
    }

}
