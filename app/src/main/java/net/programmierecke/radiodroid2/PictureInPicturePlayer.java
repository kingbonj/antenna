package net.programmierecke.radiodroid2;

import android.app.PictureInPictureParams;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;
import android.util.Rational;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.RequiresApi;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.squareup.picasso.Picasso;

import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationArtwork;

/** Displays the existing media session in Android's floating player window. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class PictureInPicturePlayer {
    private static final Rational ASPECT_RATIO = new Rational(16, 9);
    private final ActivityMain activity;
    private final View mainContent;
    private final View card;
    private final ImageView artwork;
    private final TextView stationName;
    private final TextView detail;
    private boolean observing;

    private final BroadcastReceiver playbackChanges = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateNowPlaying();
        }
    };

    static boolean isSupported(Context context) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    PictureInPicturePlayer(ActivityMain activity) {
        this.activity = activity;
        mainContent = activity.findViewById(R.id.main_content);
        FrameLayout root = activity.findViewById(android.R.id.content);
        card = activity.getLayoutInflater().inflate(R.layout.player_picture_in_picture, root, false);
        artwork = card.findViewById(R.id.pip_artwork);
        stationName = card.findViewById(R.id.pip_station);
        detail = card.findViewById(R.id.pip_detail);
        card.setVisibility(View.GONE);
        root.addView(card);
    }

    @RequiresApi(Build.VERSION_CODES.O)
    void enter() {
        if (activity.isInPictureInPictureMode()) return;
        if (PlayerServiceUtil.getPlayerState() == PlayState.Idle || PlayerServiceUtil.getCurrentStation() == null) {
            Toast.makeText(activity, R.string.pip_start_station, Toast.LENGTH_SHORT).show();
            return;
        }

        PictureInPictureParams.Builder params = new PictureInPictureParams.Builder()
                .setAspectRatio(ASPECT_RATIO);
        Rect bounds = new Rect();
        if (mainContent.getGlobalVisibleRect(bounds)) {
            int width = Math.min(bounds.width(), (int) (bounds.height() * ASPECT_RATIO.floatValue()));
            int height = (int) (width / ASPECT_RATIO.floatValue());
            int left = bounds.centerX() - width / 2;
            int top = bounds.centerY() - height / 2;
            params.setSourceRectHint(new Rect(left, top, left + width, top + height));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setSeamlessResizeEnabled(false);
        }
        onModeChanged(true);
        try {
            if (activity.enterPictureInPictureMode(params.build())) return;
        } catch (IllegalStateException | IllegalArgumentException e) {
            Log.d("PictureInPicture", "Unable to enter picture-in-picture", e);
        }
        onModeChanged(false);
        Toast.makeText(activity, R.string.pip_unavailable, Toast.LENGTH_LONG).show();
    }

    void onModeChanged(boolean floating) {
        card.setVisibility(floating ? View.VISIBLE : View.GONE);
        mainContent.setVisibility(floating ? View.INVISIBLE : View.VISIBLE);
        if (!floating) {
            release();
            return;
        }
        if (!observing) {
            IntentFilter filter = new IntentFilter(PlayerService.PLAYER_SERVICE_BOUND);
            filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
            filter.addAction(PlayerService.PLAYER_SERVICE_META_UPDATE);
            filter.addAction(StationArtwork.ACTION_CHANGED);
            LocalBroadcastManager.getInstance(activity).registerReceiver(playbackChanges, filter);
            observing = true;
        }
        updateNowPlaying();
    }

    void release() {
        if (observing) {
            LocalBroadcastManager.getInstance(activity).unregisterReceiver(playbackChanges);
            observing = false;
        }
        Picasso.get().cancelRequest(artwork);
        artwork.setImageResource(R.mipmap.ic_launcher_round);
    }

    private void updateNowPlaying() {
        DataRadioStation station = PlayerServiceUtil.getCurrentStation();
        PlayState state = PlayerServiceUtil.getPlayerState();
        stationName.setText(station != null ? station.Name : activity.getString(R.string.app_name));
        String track = PlayerServiceUtil.getMetadataLive().getTitle();
        switch (state) {
            case Playing:
                detail.setText(station != null && station.isOnDemandAudio() ? station.State
                        : TextUtils.isEmpty(track) ? activity.getString(R.string.pip_live) : track);
                break;
            case Paused:
                detail.setText(R.string.pip_paused);
                break;
            case PrePlaying:
                detail.setText(R.string.pip_connecting);
                break;
            default:
                detail.setText(R.string.pip_idle);
        }

        StationArtwork.bind(artwork, Utils.shouldLoadIcons(activity) ? station : null, 96);
    }
}
