package net.programmierecke.radiodroid2.station;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.AsyncTask;
import android.text.TextUtils;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;

import com.google.android.material.snackbar.BaseTransientBottomBar;
import com.google.android.material.snackbar.Snackbar;

import net.programmierecke.radiodroid2.FavouriteManager;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioBrowserServerManager;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.alarm.AlarmEditorDialog;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import net.programmierecke.radiodroid2.views.ItemListDialog;
import net.programmierecke.radiodroid2.sharing.PlaybackShare;

import java.lang.ref.WeakReference;

import okhttp3.OkHttpClient;

public class StationActions {

    public static void setAsAlarm(final @NonNull FragmentActivity activity, final @NonNull DataRadioStation station) {
        AlarmEditorDialog.open(activity, station);
    }

    public static void showWebLinks(final @NonNull FragmentActivity activity, final @NonNull DataRadioStation station) {
        ItemListDialog.create(activity, new int[]{
                R.string.action_station_visit_website, R.string.action_station_copy_stream_url, R.string.action_station_share
        }, resourceId -> {
            if (resourceId == R.string.action_station_visit_website) {
                openStationHomeUrl(activity, station);
            } else if (resourceId == R.string.action_station_copy_stream_url) {
                retrieveAndCopyStreamUrlToClipboard(activity, station);
            } else if (resourceId == R.string.action_station_share) {
                share(activity, station);
            }
        }).show();
    }

    static void openStationHomeUrl(final @NonNull FragmentActivity activity, final @NonNull DataRadioStation station) {
        if (!TextUtils.isEmpty(station.HomePageUrl)) {
            Uri stationUrl = Uri.parse(station.HomePageUrl);
            if (stationUrl != null) {
                Intent newIntent = new Intent(Intent.ACTION_VIEW, stationUrl);
                activity.startActivity(newIntent);
            }
        }
    }

    private static void retrieveAndCopyStreamUrlToClipboard(Context context, DataRadioStation station) {
        String url = stationStreamLink(context, station);
        if (url != null) {
            PlaybackShare.copyLink(context, station.Name, url);
        } else {
            resolveLegacyStream(context, station, true);
        }
    }

    public static void markAsFavourite(final @NonNull Context context, final @NonNull DataRadioStation station) {
        final RadioDroidApp radioDroidApp = (RadioDroidApp) context.getApplicationContext();
        radioDroidApp.getFavouriteManager().add(station);

        Toast toast = Toast.makeText(context, context.getString(R.string.notify_starred), Toast.LENGTH_SHORT);
        toast.show();

        vote(context, station);
    }

    public static void removeFromFavourites(final @NonNull Context context, final @Nullable View view, final @NonNull DataRadioStation station) {
        final RadioDroidApp radioDroidApp = (RadioDroidApp) context.getApplicationContext();
        final FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();
        final int removedIdx = favouriteManager.remove(station.StationUuid);

        if (view != null) {
            final View viewAttachTo = view.getRootView().findViewById(R.id.fragment_player_small);

            Snackbar snackbar = Snackbar
                    .make(viewAttachTo, R.string.notify_station_removed_from_list, 6000);
            snackbar.setAnchorView(viewAttachTo);
            snackbar.setAction(R.string.action_station_removed_from_list_undo, view1 -> favouriteManager.restore(station, removedIdx));
            snackbar.show();
        }
    }

    public static void share(@NonNull Context context, @NonNull DataRadioStation station) {
        share(context, station, station.Name);
    }

    public static void share(Context context, DataRadioStation station, String title) {
        if (station.isOnDemandAudio()) {
            PlaybackShare.show(context, title, station.HomePageUrl, station.StreamUrl);
            return;
        }
        String url = stationStreamLink(context, station);
        if (url != null || PlaybackShare.link(station.HomePageUrl) != null) {
            PlaybackShare.show(context, title, url, station.HomePageUrl);
        } else {
            resolveLegacyStream(context, station, false);
        }
    }

    private static String stationStreamLink(Context context, DataRadioStation station) {
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        return PlaybackShare.link(station.StreamUrl, station.playableUrl,
                app.getFallbackStationsManager().getStreamUrl(station.StationUuid));
    }

    private static void resolveLegacyStream(Context context, DataRadioStation station, boolean copy) {
        WeakReference<Context> contextRef = new WeakReference<>(context);
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... params) {
                return Utils.getPlayableStationLink(app.getHttpClient(), app, station);
            }

            @Override
            protected void onPostExecute(String url) {
                Context target = contextRef.get();
                if (target == null || (target instanceof android.app.Activity
                        && ((android.app.Activity) target).isFinishing())) return;
                if (copy) PlaybackShare.copyLink(target, station.Name, url);
                else PlaybackShare.show(target, station.Name, url);
            }
        }.execute();
    }

    public static void playInRadioDroid(final @NonNull Context context, final @NonNull DataRadioStation station) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) context.getApplicationContext();

        Utils.playAndWarnIfMetered(radioDroidApp, station,
                PlayerType.RADIODROID, () -> Utils.play(radioDroidApp, station));
    }

    private static void vote(final @NonNull Context context, final @NonNull DataRadioStation station) {
        final WeakReference<Context> contextRef = new WeakReference<>(context);

        new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... params) {
                Context ctx = contextRef.get();
                if (ctx == null) {
                    return null;
                }

                final RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();
                final OkHttpClient httpClient = radioDroidApp.getHttpClient();

                return Utils.downloadFeedRelative(httpClient, ctx, "json/vote/" + station.StationUuid, true, null);
            }

            @Override
            protected void onPostExecute(String result) {
                super.onPostExecute(result);
            }
        }.execute();
    }
}
