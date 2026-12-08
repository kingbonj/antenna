package net.programmierecke.radiodroid2;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.os.AsyncTask;
import android.os.Build;
import android.widget.Toast;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import net.programmierecke.radiodroid2.station.DataRadioStation;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static java.lang.Math.min;

public class FavouriteManager extends StationSaveManager {
    private final MutableLiveData<Boolean> checkingDirectory = new MutableLiveData<>(false);
    private final MutableLiveData<List<DataRadioStation>> missingFavourites = new MutableLiveData<>(Collections.emptyList());

    @Override
    protected String getSaveId() {
        return "favourites";
    }

    public FavouriteManager(Context ctx) {
        super(ctx);

        setStationStatusListener((station, favourite) -> {
            Intent local = new Intent();
            local.setAction(DataRadioStation.RADIO_STATION_LOCAL_INFO_CHAGED);
            local.putExtra(DataRadioStation.RADIO_STATION_UUID, station.StationUuid);
            LocalBroadcastManager.getInstance(ctx).sendBroadcast(local);
        });
    }

    @Override
    public void add(DataRadioStation station) {
        if (!has(station.StationUuid)) {
            super.add(station);
        }
    }

    @Override
    public void restore(DataRadioStation station, int pos) {
        if (!has(station.StationUuid)) {
            super.restore(station, pos);
        }
    }

    @Override
    void Load() {
        super.Load();
        updateShortcuts();
    }

    @Override
    void Save() {
        super.Save();
        updateShortcuts();
    }

    LiveData<Boolean> isCheckingDirectory() {
        return checkingDirectory;
    }

    LiveData<List<DataRadioStation>> getMissingFavourites() {
        return missingFavourites;
    }

    void checkDirectory(boolean requestedFromFavourites) {
        if (Boolean.TRUE.equals(checkingDirectory.getValue())) return;
        Map<String, DataRadioStation> checked = new LinkedHashMap<>();
        for (DataRadioStation station : listStations) {
            if (station.hasDirectoryIdentity()) {
                checked.put(station.StationUuid.toLowerCase(Locale.ROOT), station);
            }
        }
        if (checked.isEmpty()) return;

        missingFavourites.setValue(Collections.emptyList());
        checkingDirectory.setValue(true);
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        new AsyncTask<Void, Void, Boolean>() {
            private final Map<String, DataRadioStation> found = new LinkedHashMap<>();
            private boolean absenceConfirmed;

            @Override
            protected Boolean doInBackground(Void... ignored) {
                RadioBrowserDirectory directory = app.getDirectory();
                RadioBrowserDirectory.Result first = directory.lookupFavourites(app.getHttpClient(), checked.keySet(), null);
                if (!collectMatches(first, checked.keySet())) return false;

                Set<String> missing = new LinkedHashSet<>(checked.keySet());
                missing.removeAll(found.keySet());
                if (!missing.isEmpty()) {
                    RadioBrowserDirectory.Result second = directory.lookupFavourites(app.getHttpClient(), missing, first.mirror);
                    absenceConfirmed = collectMatches(second, missing);
                }
                return true;
            }

            private boolean collectMatches(RadioBrowserDirectory.Result result, Set<String> expected) {
                if (result == null) return false;
                List<DataRadioStation> stations = DataRadioStation.DecodeJson(result.body);
                Map<String, DataRadioStation> matches = new LinkedHashMap<>();
                for (DataRadioStation station : stations) {
                    String id = station.StationUuid.toLowerCase(Locale.ROOT);
                    if (!expected.contains(id) || !station.hasDirectoryIdentity()) return false;
                    matches.put(id, station);
                }
                try {
                    if (matches.size() != new JSONArray(result.body).length()) return false;
                } catch (JSONException invalidResponse) {
                    return false;
                }
                found.putAll(matches);
                return true;
            }

            @Override
            protected void onPostExecute(Boolean success) {
                try {
                    if (!success) {
                        if (requestedFromFavourites) Toast.makeText(context, R.string.error_list_update, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    applyDirectoryCheck(checked, found, absenceConfirmed);
                } finally {
                    checkingDirectory.setValue(false);
                }
            }
        }.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
    }

    private void applyDirectoryCheck(Map<String, DataRadioStation> checked, Map<String, DataRadioStation> found,
                                     boolean absenceConfirmed) {
        List<DataRadioStation> missing = new ArrayList<>();
        boolean changed = false;
        for (DataRadioStation station : listStations) {
            if (!station.hasDirectoryIdentity()) continue;
            String id = station.StationUuid.toLowerCase(Locale.ROOT);
            if (station != checked.get(id)) continue;
            DataRadioStation latest = found.get(id);
            if (latest != null) {
                station.copyPropertiesFrom(latest);
                station.DeletedOnServer = false;
                changed = true;
            } else if (absenceConfirmed) {
                changed |= !station.DeletedOnServer;
                station.DeletedOnServer = true;
                missing.add(station);
            }
        }
        if (changed) {
            Save();
            notifyObservers();
        }
        missingFavourites.setValue(missing);
    }

    void finishMissingReview(List<DataRadioStation> reviewed, List<DataRadioStation> selected) {
        if (missingFavourites.getValue() != reviewed) return;
        List<DataRadioStation> removed = new ArrayList<>();
        for (DataRadioStation station : selected) {
            if (station.hasDirectoryIdentity() && station.DeletedOnServer && listStations.remove(station)) {
                removed.add(station);
            }
        }
        if (!removed.isEmpty()) {
            Save();
            notifyObservers();
            for (DataRadioStation station : removed) stationStatusListener.onStationStatusChanged(station, false);
        }
        missingFavourites.setValue(Collections.emptyList());
    }

    public void updateShortcuts() {
        if (Build.VERSION.SDK_INT >= 25 && !BuildConfig.IS_TESTING.get()) {
            int number = min(listStations.size(), ActivityMain.MAX_DYNAMIC_LAUNCHER_SHORTCUTS);
            SetDynamicAppLauncherShortcuts setDynamicAppLauncherShortcuts = new SetDynamicAppLauncherShortcuts(number);
            for (int i = 0; i < number; i++) {
                listStations.get(i).prepareShortcut(context, setDynamicAppLauncherShortcuts);
            }
        }
    }

    @TargetApi(25)
    class SetDynamicAppLauncherShortcuts implements DataRadioStation.ShortcutReadyListener {
        ArrayList<ShortcutInfo> shortcuts;
        int expectedNumber;

        SetDynamicAppLauncherShortcuts(int expectedNumber) {
            this.expectedNumber = expectedNumber;
            shortcuts = new ArrayList<ShortcutInfo>(expectedNumber);
        }

        @Override
        public void onShortcutReadyListener(ShortcutInfo shortcut) {
            shortcuts.add(shortcut);
            if (shortcuts.size() >= expectedNumber) {
                ShortcutManager shortcutManager = context.getApplicationContext().getSystemService(ShortcutManager.class);
                shortcutManager.removeAllDynamicShortcuts();
                shortcutManager.setDynamicShortcuts(shortcuts);
            }
        }
    }
}

