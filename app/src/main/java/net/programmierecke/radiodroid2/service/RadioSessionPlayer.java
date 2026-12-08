package net.programmierecke.radiodroid2.service;

import android.media.MediaRouter2;
import android.os.Build;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.SimpleBasePlayer;
import androidx.media3.common.util.UnstableApi;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.dlna.DlnaRenderer;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.live.StreamLiveInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Exposes the radio player's live state and station controls to Media3. */
@UnstableApi
final class RadioSessionPlayer extends SimpleBasePlayer {
    private final PlayerService service;
    private final RadioDroidBrowser browser;
    private DataRadioStation pendingStation;

    RadioSessionPlayer(PlayerService service, RadioDroidBrowser browser) {
        super(service.getMainLooper());
        this.service = service;
        this.browser = browser;
    }

    void refresh() {
        invalidateState();
    }

    @Override
    protected State getState() {
        PlayState playState = service.getSessionPlayState();
        DataRadioStation station = service.getSessionStation();
        if (playState == PlayState.Idle) {
            station = pendingStation;
        }

        Commands.Builder commands = new Commands.Builder().addAll(
                COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_SET_MEDIA_ITEM,
                COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_METADATA, COMMAND_GET_TIMELINE,
                COMMAND_GET_AUDIO_ATTRIBUTES,
                COMMAND_RELEASE);
        List<DataRadioStation> queue = station == null ? Collections.emptyList()
                : station.queue == null ? Collections.singletonList(station) : station.queue.getPlaybackQueue(station);
        if (queue.size() > 1 && playState != PlayState.Idle) {
            commands.addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_PREVIOUS,
                    COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM);
        }
        long episodeDuration = playState == PlayState.Idle ? 0 : service.getEpisodeDuration();
        if (episodeDuration > 0) commands.add(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM);
        DlnaRenderer renderer = service.getDlna().renderer();
        boolean remoteVolume = service.isCasting() || (renderer != null && renderer.supportsVolume());
        if (remoteVolume) {
            commands.addAll(COMMAND_GET_DEVICE_VOLUME, COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
                    COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS);
        }
        State.Builder state = new State.Builder().setAvailableCommands(commands.build());
        if (service.isRemoteOutput()) {
            DeviceInfo.Builder deviceInfo = new DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
                    .setMaxVolume(remoteVolume ? 100 : 0);
            if (service.isCasting() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                List<MediaRouter2.RoutingController> controllers =
                        MediaRouter2.getInstance(service).getControllers();
                if (controllers.size() == 2) {
                    deviceInfo.setRoutingControllerId(controllers.get(1).getId());
                }
            }
            state.setDeviceInfo(deviceInfo.build())
                    .setDeviceVolume(remoteVolume ? getRemoteVolume() : 0)
                    .setIsDeviceMuted(renderer != null ? service.getDlna().isMuted()
                            : service.getCastHandler().isMuted());
        }
        if (station == null) {
            return state.build();
        }

        boolean playWhenReady = playState == PlayState.Playing || playState == PlayState.PrePlaying;
        int playbackState;
        switch (playState) {
            case Playing:
            case Paused:
                playbackState = STATE_READY;
                break;
            case PrePlaying:
                playbackState = STATE_BUFFERING;
                break;
            default:
                playbackState = STATE_IDLE;
                break;
        }

        MediaItem item = browser.stationItem(station);
        MediaMetadata.Builder metadata = item.mediaMetadata.buildUpon();
        String status = service.getPlaybackStatus();
        StreamLiveInfo liveInfo = service.getLiveInfo();
        if (status != null) {
            metadata.setArtist(status);
        } else if (playState != PlayState.Idle && !liveInfo.getTitle().isEmpty()) {
            metadata.setTitle(liveInfo.hasArtistAndTrack() ? liveInfo.getTrack() : liveInfo.getTitle())
                    .setArtist(liveInfo.hasArtistAndTrack() ? liveInfo.getArtist() : station.Name);
        }
        MediaMetadata mediaMetadata = metadata.build();
        MediaItemData.Builder entry = new MediaItemData.Builder(item.mediaId)
                .setMediaItem(item.buildUpon().setMediaMetadata(mediaMetadata).build())
                .setMediaMetadata(mediaMetadata)
                .setIsDynamic(!station.isOnDemandAudio());
        if (episodeDuration > 0) {
            entry.setIsSeekable(true).setDurationUs(episodeDuration * 1000);
            state.setContentPositionMs(service.getEpisodePosition());
        }
        List<MediaItemData> playlist = new ArrayList<>(queue.size());
        int currentIndex = 0;
        for (DataRadioStation queued : queue) {
            if (queued == station) {
                currentIndex = playlist.size();
                playlist.add(entry.build());
            } else {
                MediaItem queuedItem = browser.stationItem(queued);
                playlist.add(new MediaItemData.Builder(queuedItem.mediaId)
                        .setMediaItem(queuedItem)
                        .setMediaMetadata(queuedItem.mediaMetadata)
                        .setIsDynamic(!queued.isOnDemandAudio())
                        .build());
            }
        }
        return state.setPlaylist(playlist).setCurrentMediaItemIndex(currentIndex)
                .setRepeatMode(playlist.size() > 1 ? REPEAT_MODE_ALL : REPEAT_MODE_OFF)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .setUsage(service.isAlarmPlayback() ? C.USAGE_ALARM : C.USAGE_MEDIA)
                        .build())
                .setPlaybackState(playbackState)
                .setIsLoading(playbackState == STATE_BUFFERING)
                .setPlayWhenReady(playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .build();
    }

    @Override
    protected ListenableFuture<?> handleSetMediaItems(
            List<MediaItem> items, int startIndex, long startPositionMs) {
        int index = startIndex == C.INDEX_UNSET ? 0 : startIndex;
        pendingStation = index >= 0 && index < items.size()
                ? browser.getStationForPlayback(items.get(index).mediaId) : null;
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handlePrepare() {
        // Live streams are opened when the user requests playback.
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSetPlayWhenReady(boolean playWhenReady) {
        if (!playWhenReady) {
            service.pause(PauseReason.USER);
        } else if (pendingStation != null) {
            DataRadioStation station = pendingStation;
            pendingStation = null;
            service.playAndWarnIfMetered(station);
        } else {
            service.resume();
        }
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSeek(int mediaItemIndex, long positionMs, int seekCommand) {
        if (seekCommand == COMMAND_SEEK_TO_NEXT || seekCommand == COMMAND_SEEK_TO_NEXT_MEDIA_ITEM) {
            service.next();
        } else if (seekCommand == COMMAND_SEEK_TO_PREVIOUS || seekCommand == COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) {
            service.previous();
        } else if (seekCommand == COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM && positionMs != C.TIME_UNSET) {
            service.seekEpisode(positionMs);
        }
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleStop() {
        pendingStation = null;
        service.stop();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSetDeviceVolume(int volume, int flags) {
        if (service.getDlna().renderer() != null) service.getDlna().setVolume(volume);
        else service.getCastHandler().setVolume(volume);
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleIncreaseDeviceVolume(int flags) {
        return handleSetDeviceVolume(getRemoteVolume() + 5, flags);
    }

    @Override
    protected ListenableFuture<?> handleDecreaseDeviceVolume(int flags) {
        return handleSetDeviceVolume(getRemoteVolume() - 5, flags);
    }

    @Override
    protected ListenableFuture<?> handleSetDeviceMuted(boolean muted, int flags) {
        if (service.getDlna().renderer() != null) service.getDlna().setMuted(muted);
        else service.getCastHandler().setMuted(muted);
        return Futures.immediateVoidFuture();
    }

    private int getRemoteVolume() {
        return service.getDlna().renderer() != null ? service.getDlna().volume()
                : service.getCastHandler().getVolume();
    }

    @Override
    protected ListenableFuture<?> handleRelease() {
        return Futures.immediateVoidFuture();
    }
}
