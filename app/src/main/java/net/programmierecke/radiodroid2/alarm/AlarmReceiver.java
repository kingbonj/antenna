package net.programmierecke.radiodroid2.alarm;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.IPlayerService;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.service.ConnectivityChecker;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.station.DataRadioStation;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class AlarmReceiver extends BroadcastReceiver {
    private static final String TAG = "AlarmReceiver";
    private static final int BACKUP_NOTIFICATION_ID = 2;
    private static final String BACKUP_CHANNEL = "backup-alarm";
    private static final int SERVICE_BIND_TIMEOUT_MS = 5000;

    @Override
    public void onReceive(Context context, Intent intent) {
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        int alarmId = intent.getIntExtra("id", -1);
        DataRadioStation station = app.getAlarmManager().getStation(alarmId);
        app.getAlarmManager().resetAllAlarms();

        if (station == null) {
            Toast.makeText(context, R.string.alert_alarm_not_working, Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(context, R.string.alert_alarm_working, Toast.LENGTH_SHORT).show();

        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(app);
        boolean warnOnMetered = preferences.getBoolean("warn_no_wifi", false);
        if (warnOnMetered && ConnectivityChecker.getCurrentConnectionType(app)
                == ConnectivityChecker.ConnectionType.METERED) {
            playSystemAlarm(app);
            return;
        }

        String packageName = preferences.getString("shareapp_package", null);
        String activityName = preferences.getString("shareapp_activity", null);
        if (preferences.getBoolean("alarm_external", false) && packageName != null && activityName != null
                && new Intent().setClassName(packageName, activityName).resolveActivityInfo(app.getPackageManager(), 0) != null) {
            prepareExternalAlarm(app, station, packageName, activityName, alarmId);
            return;
        }

        int timeoutMinutes = Utils.parseIntWithDefault(preferences.getString("alarm_timeout", "10"), 10);
        startRadioAlarm(app, station, timeoutMinutes);
    }

    private void startRadioAlarm(RadioDroidApp app, DataRadioStation station, int timeoutMinutes) {
        PendingResult pending = goAsync();
        Handler handler = new Handler(Looper.getMainLooper());
        class AlarmConnection implements ServiceConnection {
            private boolean finished;
            private final Runnable timeout = () -> finish(true);

            @Override
            public void onServiceConnected(ComponentName component, IBinder binder) {
                IPlayerService player = PlayerService.getLocalPlayer(binder);
                if (player == null) {
                    finish(true);
                    return;
                }
                try {
                    player.SetStation(station);
                    player.Play(true);
                    if (player.getPlayerState() != PlayState.Idle && timeoutMinutes > 0) {
                        player.addTimer(timeoutMinutes * 60);
                    }
                    finish(false);
                } catch (RemoteException e) {
                    Log.e(TAG, "Could not start the radio alarm", e);
                    finish(true);
                }
            }

            @Override
            public void onNullBinding(ComponentName component) {
                finish(true);
            }

            @Override
            public void onServiceDisconnected(ComponentName component) {
                finish(true);
            }

            void finish(boolean useBackup) {
                if (finished) {
                    return;
                }
                finished = true;
                handler.removeCallbacks(timeout);
                app.unbindService(this);
                if (useBackup) {
                    playSystemAlarm(app);
                }
                pending.finish();
            }
        }

        AlarmConnection connection = new AlarmConnection();
        if (app.bindService(PlayerService.localBindingIntent(app), connection, Context.BIND_AUTO_CREATE)) {
            handler.postDelayed(connection.timeout, SERVICE_BIND_TIMEOUT_MS);
        } else {
            playSystemAlarm(app);
            pending.finish();
        }
    }

    private void prepareExternalAlarm(RadioDroidApp app, DataRadioStation station,
            String packageName, String activityName, int alarmId) {
        // Android restricts launching another app while this receiver is in the background.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent player = new Intent(Intent.ACTION_MAIN)
                    .setClassName(packageName, activityName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            String stream = station.StreamUrl;
            if (stream != null && !stream.isEmpty()) {
                player.setAction(Intent.ACTION_VIEW).setDataAndType(Uri.parse(stream), "audio/*");
            }
            PendingIntent openPlayer = PendingIntent.getActivity(app, alarmId, player,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            showSystemAlarm(app, openPlayer);
            return;
        }

        PendingResult pending = goAsync();
        new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... ignored) {
                return Utils.getPlayableStationLink(app.getHttpClient(), app, station);
            }

            @Override
            protected void onPostExecute(String url) {
                try {
                    if (url == null) {
                        playSystemAlarm(app);
                        return;
                    }
                    Intent player = new Intent(Intent.ACTION_VIEW)
                            .setClassName(packageName, activityName)
                            .setDataAndType(Uri.parse(url), "audio/*")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    app.startActivity(player);
                } catch (ActivityNotFoundException | SecurityException e) {
                    Log.w(TAG, "Could not launch the external alarm player", e);
                    playSystemAlarm(app);
                } finally {
                    pending.finish();
                }
            }
        }.execute();
    }

    public static void playSystemAlarm(Context context) {
        showSystemAlarm(context, null);
    }

    private static void showSystemAlarm(Context context, PendingIntent openPlayer) {
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(BACKUP_CHANNEL,
                    context.getString(R.string.alarm_backup), NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription(context.getString(R.string.alarm_back_desc));
            channel.setSound(sound, new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build());
            notifications.createNotificationChannel(channel);
        }

        NotificationCompat.Builder notification = new NotificationCompat.Builder(context, BACKUP_CHANNEL)
                .setSmallIcon(R.drawable.ic_access_alarms_black_24dp)
                .setContentTitle(context.getString(R.string.action_alarm))
                .setContentText(context.getString(openPlayer == null
                        ? R.string.alarm_fallback_info : R.string.alarm_open_external_player))
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setSound(sound, AudioManager.STREAM_ALARM)
                .setContentIntent(openPlayer)
                .setAutoCancel(true);
        notifications.notify(BACKUP_NOTIFICATION_ID, notification.build());
    }
}
