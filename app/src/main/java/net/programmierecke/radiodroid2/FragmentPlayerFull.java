package net.programmierecke.radiodroid2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.selector.AudioOutputs;
import net.programmierecke.radiodroid2.service.PauseReason;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationActions;
import net.programmierecke.radiodroid2.station.StationArtwork;
import net.programmierecke.radiodroid2.station.live.ShoutcastInfo;

import java.util.Observable;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class FragmentPlayerFull extends Fragment {

    private final FavouritesObserver favouritesObserver = new FavouritesObserver();
    private final BroadcastReceiver playbackChanges = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            fullUpdate();
        }
    };
    private boolean updating;

    private FavouriteManager favouriteManager;

    private View scrollViewContent;
    private ImageView artwork;
    private TextView stationTitle;
    private TextView trackTitle;
    private TextView output;
    private View info;
    private View share;
    private View timeline;
    private SeekBar seekBar;
    private TextView episodeTime;
    private boolean scrubbing;
    private boolean episodeActive;
    private final Runnable timelineTick = this::updateEpisodeTimeline;
    private ImageButton btnPlay;
    private ImageButton btnPrev;
    private ImageButton btnNext;
    private ImageButton btnFavourite;
    private View downloadButton;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle state) {
        RadioDroidApp app = (RadioDroidApp) requireActivity().getApplication();
        favouriteManager = app.getFavouriteManager();

        View view = inflater.inflate(R.layout.layout_player_full, container, false);
        scrollViewContent = view.findViewById(R.id.scrollViewContent);
        artwork = view.findViewById(R.id.imageViewArt);
        stationTitle = view.findViewById(R.id.nowPlayingStation);
        trackTitle = view.findViewById(R.id.textViewGeneralInfo);
        output = view.findViewById(R.id.nowPlayingOutput);
        info = view.findViewById(R.id.nowPlayingInfo);
        share = view.findViewById(R.id.nowPlayingShare);
        timeline = view.findViewById(R.id.podcastTimeline);
        seekBar = view.findViewById(R.id.podcastSeek);
        episodeTime = view.findViewById(R.id.podcastElapsed);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                setEpisodeTime(progress, bar.getMax());
                if (!scrubbing) PlayerServiceUtil.seekEpisode(progress * 1000L);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                scrubbing = true;
                bar.getParent().requestDisallowInterceptTouchEvent(true);
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                scrubbing = false;
                bar.getParent().requestDisallowInterceptTouchEvent(false);
                PlayerServiceUtil.seekEpisode(bar.getProgress() * 1000L);
                updateEpisodeTimeline();
            }
        });
        share.setOnClickListener(button -> {
            DataRadioStation station = AudioOutputs.currentStation(requireContext());
            if (station == null) return;
            String track = AudioOutputs.isMpd() ? "" : PlayerServiceUtil.getMetadataLive().getTitle();
            String title = station.isOnDemandAudio() || TextUtils.isEmpty(track)
                    ? station.Name : track + " · " + station.Name;
            StationActions.share(requireContext(), station, title);
        });
        btnPlay = view.findViewById(R.id.buttonPlay);
        btnPrev = view.findViewById(R.id.buttonPrev);
        btnNext = view.findViewById(R.id.buttonNext);
        btnFavourite = view.findViewById(R.id.buttonFavorite);
        downloadButton = view.findViewById(R.id.buttonDownloadAudio);
        downloadButton.setOnClickListener(button -> OfflineAudioActions.enqueue(requireActivity(),
                AudioOutputs.currentStation(requireContext())));

        View pictureInPicture = view.findViewById(R.id.buttonPictureInPicture);
        pictureInPicture.setVisibility(PictureInPicturePlayer.isSupported(requireContext()) ? View.VISIBLE : View.GONE);
        pictureInPicture.setOnClickListener(button -> ((ActivityMain) requireActivity()).enterPlayerPictureInPicture());
        output.setOnClickListener(button -> Utils.showOutputPicker(getParentFragmentManager(),
                AudioOutputs.currentStation(requireContext())));
        view.findViewById(R.id.nowPlayingTrackHistory).setOnClickListener(button ->
                PlayerLibraryDialog.open(requireActivity()));
        info.setOnClickListener(button -> showStationInfo());

        btnPlay.setOnClickListener(button -> togglePlayback());
        btnPrev.setOnClickListener(button -> {
            if (!AudioOutputs.skipMpd(requireContext(), -1)) PlayerServiceUtil.skipToPrevious();
        });
        btnNext.setOnClickListener(button -> {
            if (!AudioOutputs.skipMpd(requireContext(), 1)) PlayerServiceUtil.skipToNext();
        });
        btnFavourite.setOnClickListener(button -> {
            DataRadioStation station = AudioOutputs.currentStation(requireContext());
            if (station == null) return;
            if (favouriteManager.has(station.StationUuid)) {
                StationActions.removeFromFavourites(requireContext(), button, station);
            } else {
                StationActions.markAsFavourite(requireContext(), station);
            }
        });
        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle state) {
        super.onViewCreated(view, state);
        AudioOutputs.observe().observe(getViewLifecycleOwner(), route -> {
            if (updating) fullUpdate();
        });
    }

    public void init() {
        if (getView() != null) fullUpdate();
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) stopUpdating();
        else startUpdating();
    }

    @Override
    public void onResume() {
        super.onResume();
        startUpdating();
    }

    @Override
    public void onPause() {
        stopUpdating();
        super.onPause();
    }

    private void startUpdating() {
        // FragmentManager can dispatch onHiddenChanged(false) before it makes the view visible.
        if (updating || !isResumed() || isHidden() || getView() == null) return;
        updating = true;
        IntentFilter filter = new IntentFilter(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        filter.addAction(PlayerService.PLAYER_SERVICE_META_UPDATE);
        filter.addAction(PlayerService.PLAYER_SERVICE_BOUND);
        filter.addAction(StationArtwork.ACTION_CHANGED);
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(playbackChanges, filter);
        favouriteManager.addObserver(favouritesObserver);
        fullUpdate();
    }

    private void stopUpdating() {
        if (!updating) return;
        updating = false;
        scrubbing = false;
        timeline.removeCallbacks(timelineTick);
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(playbackChanges);
        favouriteManager.deleteObserver(favouritesObserver);
    }

    public void resetScroll() {
        if (scrollViewContent != null) scrollViewContent.scrollTo(0, 0);
    }

    public boolean isScrolled() {
        return scrollViewContent != null && scrollViewContent.getScrollY() > 0;
    }

    private void togglePlayback() {
        if (AudioOutputs.toggleMpd(requireContext())) return;
        if (PlayerServiceUtil.isPlaying()) {
            PlayerServiceUtil.pause(PauseReason.USER);
        } else if (PlayerServiceUtil.getPlayerState() == PlayState.Paused) {
            PlayerServiceUtil.resume();
        } else {
            DataRadioStation station = Utils.getCurrentOrLastStation(requireContext());
            if (station != null) Utils.showPlaySelection((RadioDroidApp) requireActivity().getApplication(),
                    station, getParentFragmentManager());
        }
    }

    private void fullUpdate() {
        DataRadioStation station = AudioOutputs.currentStation(requireContext());
        episodeActive = station != null && station.isOnDemandAudio();
        stationTitle.setText(station != null ? station.Name : getString(R.string.player_choose_station));
        String track = AudioOutputs.isMpd() ? null : PlayerServiceUtil.getMetadataLive().getTitle();
        trackTitle.setText(station == null ? "" : episodeActive ? station.State
                : TextUtils.isEmpty(track) ? getString(R.string.now_playing_live) : track);
        info.setEnabled(station != null);
        share.setEnabled(station != null);
        output.setText(getString(R.string.now_playing_output, AudioOutputs.activeName(requireContext())));
        btnPlay.setEnabled(station != null);
        boolean canSkip = AudioOutputs.isMpd() ? AudioOutputs.canSkipMpd()
                : station != null && station.queue != null
                && !station.queue.getSkipCandidates(station.StationUuid, 1).isEmpty();
        btnPrev.setEnabled(canSkip);
        btnNext.setEnabled(canSkip);
        StationArtwork.bind(artwork, station, 288);
        updatePlaybackButtons(AudioOutputs.isPlaying());
        boolean canDownload = OfflineAudioActions.canDownload(station);
        btnFavourite.setVisibility(episodeActive ? View.GONE : View.VISIBLE);
        downloadButton.setVisibility(canDownload ? View.VISIBLE : View.GONE);
        requireView().findViewById(R.id.playerItemAction).setVisibility(
                !episodeActive || canDownload ? View.VISIBLE : View.GONE);
        if (!episodeActive) updateFavouriteButton();
        updateEpisodeTimeline();
    }

    private void updateEpisodeTimeline() {
        timeline.removeCallbacks(timelineTick);
        long duration = episodeActive && AudioOutputs.isPhone() ? PlayerServiceUtil.getEpisodeDuration() : 0;
        timeline.setVisibility(duration > 0 ? View.VISIBLE : View.GONE);
        if (updating && episodeActive && AudioOutputs.isPhone() && PlayerServiceUtil.isPlaying()) {
            timeline.postDelayed(timelineTick, 1000);
        }
        if (duration <= 0 || scrubbing) return;
        int seconds = (int) Math.min(Integer.MAX_VALUE, duration / 1000);
        int position = (int) (PlayerServiceUtil.getEpisodePosition() / 1000);
        seekBar.setMax(seconds);
        seekBar.setProgress(position);
        setEpisodeTime(position, seconds);
    }

    private void setEpisodeTime(int position, int duration) {
        episodeTime.setText(getString(R.string.podcast_elapsed, DateUtils.formatElapsedTime(position),
                DateUtils.formatElapsedTime(duration)));
    }

    private void updatePlaybackButtons(boolean playing) {
        btnPlay.setImageResource(playing ? R.drawable.ic_pause_circle : R.drawable.ic_play_circle);
        btnPlay.setContentDescription(getString(playing ? R.string.detail_pause : R.string.detail_play));
    }

    private void showStationInfo() {
        DataRadioStation station = AudioOutputs.currentStation(requireContext());
        if (station == null) return;
        if (station.isOnDemandAudio()) {
            new AlertDialog.Builder(requireContext()).setTitle(station.Name).setMessage(station.State)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        StringBuilder details = new StringBuilder(station.getLongDetails(requireContext()));
        if (!TextUtils.isEmpty(station.TagsAll)) details.append("\n\n").append(station.TagsAll.replace(",", ", "));
        if (PlayerServiceUtil.isPlaying()) {
            ShoutcastInfo stream = PlayerServiceUtil.getShoutcastInfo();
            String data = Utils.getReadableBytes(PlayerServiceUtil.getTransferredBytes());
            if (stream != null && stream.bitrate > 0) data += " (" + stream.bitrate + " kbps)";
            long start = PlayerServiceUtil.getLastPlayStartTime();
            long seconds = start > 0 ? Math.max(0, (System.currentTimeMillis() - start) / 1000) : 0;
            details.append("\n\n").append(getString(R.string.now_playing_stream_usage, data))
                    .append("\n").append(getString(R.string.now_playing_stream_buffer,
                            DateUtils.formatElapsedTime(PlayerServiceUtil.getBufferedSeconds())))
                    .append("\n").append(getString(R.string.now_playing_stream_duration, DateUtils.formatElapsedTime(seconds)));
        }
        new AlertDialog.Builder(requireContext()).setTitle(station.Name).setMessage(details)
                .setPositiveButton(android.R.string.ok, null).show();
    }
    private void updateFavouriteButton() {
        DataRadioStation station = AudioOutputs.currentStation(requireContext());

        if (station != null && favouriteManager.has(station.StationUuid)) {
            btnFavourite.setImageResource(R.drawable.ic_star_24dp);
            btnFavourite.setContentDescription(requireContext().getApplicationContext().getString(R.string.detail_unstar));
        } else {
            btnFavourite.setImageResource(R.drawable.ic_star_border_24dp);
            btnFavourite.setContentDescription(requireContext().getApplicationContext().getString(R.string.detail_star));
        }
    }

    private class FavouritesObserver implements java.util.Observer {

        @Override
        public void update(Observable o, Object arg) {
            updateFavouriteButton();
        }
    }

}
