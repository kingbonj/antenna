package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.AsyncTask;
import android.preference.PreferenceManager;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import net.programmierecke.radiodroid2.station.DataRadioStation;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Observable;
import java.util.Vector;

import info.debatty.java.stringsimilarity.Cosine;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

public class StationSaveManager extends Observable {
    protected interface StationStatusListener {
        void onStationStatusChanged(DataRadioStation station, boolean favourite);
    }

    Context context;
    List<DataRadioStation> listStations = new ArrayList<DataRadioStation>();

    protected StationStatusListener stationStatusListener;

    public StationSaveManager(Context ctx) {
        this(ctx, true);
    }

    private StationSaveManager(Context ctx, boolean restore) {
        this.context = ctx;
        if (restore) Load();
    }

    private StationSaveManager snapshotSource;

    public static StationSaveManager playbackSnapshot(Context context, List<DataRadioStation> stations) {
        return playbackSnapshot(context, stations, null);
    }

    public static StationSaveManager playbackSnapshot(Context context, List<DataRadioStation> stations,
                                                        StationSaveManager source) {
        StationSaveManager snapshot = new StationSaveManager(context.getApplicationContext(), false);
        snapshot.listStations.addAll(stations);
        snapshot.snapshotSource = source;
        return snapshot;
    }

    public List<DataRadioStation> getPlaybackQueue(DataRadioStation current) {
        Map<String, DataRadioStation> sourceEntries = new LinkedHashMap<>();
        if (snapshotSource != null) {
            for (DataRadioStation station : snapshotSource.getList()) {
                sourceEntries.putIfAbsent(station.StationUuid, station);
            }
        }
        Map<String, DataRadioStation> queue = new LinkedHashMap<>();
        for (DataRadioStation entry : listStations) {
            String id = entry.StationUuid;
            if (id == null) continue;
            DataRadioStation playable = id.equals(current.StationUuid) ? current
                    : snapshotSource == null ? entry : sourceEntries.get(id);
            if (playable != null) queue.putIfAbsent(id, playable);
        }
        List<DataRadioStation> items = new ArrayList<>(queue.values());
        if (!queue.containsKey(current.StationUuid)) items.add(0, current);
        return items;
    }

    public List<String> getSkipCandidates(String currentId, int direction) {
        List<DataRadioStation> stations = new ArrayList<>(listStations);
        int currentIndex = direction > 0 ? -1 : 0;
        for (int i = 0; i < stations.size(); i++) {
            if (Objects.equals(currentId, stations.get(i).StationUuid)) {
                currentIndex = i;
                break;
            }
        }
        Set<String> candidates = new LinkedHashSet<>();
        for (int step = 1; step <= stations.size(); step++) {
            String id = stations.get(Math.floorMod(currentIndex + step * direction, stations.size())).StationUuid;
            if (id != null && !Objects.equals(currentId, id)) candidates.add(id);
        }
        return new ArrayList<>(candidates);
    }

    protected String getSaveId() {
        return "default";
    }

    protected void setStationStatusListener(StationStatusListener stationStatusListener) {
        this.stationStatusListener = stationStatusListener;
    }

    @Override
    public void notifyObservers() {
        if (countObservers() == 0) return;
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(this::notifyObservers);
            return;
        }
        setChanged();
        super.notifyObservers();
    }

    public void add(DataRadioStation station) {
        if (station.queue == null)
            station.queue = this;
        listStations.add(station);
        Save();

        notifyObservers();

        if (stationStatusListener != null) {
            stationStatusListener.onStationStatusChanged(station, true);
        }
    }

    public void addMultiple(List<DataRadioStation> stations) {
        for (DataRadioStation station_new: stations){
            listStations.add(station_new);
        }
        Save();

        notifyObservers();
    }

    public void replaceList(List<DataRadioStation> stations_new) {
        for (DataRadioStation station_new: stations_new) {
            for (int i = 0; i < listStations.size(); i++) {
                if (listStations.get(i).StationUuid.equals(station_new.StationUuid)){
                    listStations.set(i, station_new);
                    break;
                }
            }
        }
        Save();

        notifyObservers();
    }

    public void addFront(DataRadioStation station) {
        if (station.queue == null)
            station.queue = this;
        listStations.add(0, station);
        Save();

        notifyObservers();

        if (stationStatusListener != null) {
            stationStatusListener.onStationStatusChanged(station, true);
        }
    }

        public void addAll(List<DataRadioStation> stations) {
        if (stations == null)
            return;
        for (DataRadioStation station : stations) {
            station.queue = this;
        }
        listStations.addAll(stations);
    }
    
    public DataRadioStation getLast() {
        if (!listStations.isEmpty()) {
            return listStations.get(listStations.size() - 1);
        }

        return null;
    }

    public DataRadioStation getFirst() {
        if (!listStations.isEmpty()) {
            return listStations.get(0);
        }

        return null;
    }

    public DataRadioStation getById(String id) {
        for (DataRadioStation station : listStations) {
            if (id.equals(station.StationUuid)) {
                return snapshotSource == null ? station : snapshotSource.getById(id);
            }
        }
        return null;
    }

    public DataRadioStation getNextById(String id) {
        if (listStations.isEmpty())
            return null;

        for (int i = 0; i < listStations.size() - 1; i++) {
            if (listStations.get(i).StationUuid.equals(id)) {
                return listStations.get(i + 1);
            }
        }
        return listStations.get(0);
    }

    public DataRadioStation getPreviousById(String id) {
        if (listStations.isEmpty())
            return null;

        for (int i = 1; i < listStations.size(); i++) {
            if (listStations.get(i).StationUuid.equals(id)) {
                return listStations.get(i - 1);
            }
        }
        return listStations.get(listStations.size() - 1);
    }

    public void moveWithoutNotify(int fromPos, int toPos) {
        Collections.rotate(listStations.subList(Math.min(fromPos, toPos), Math.max(fromPos, toPos) + 1), Integer.signum(fromPos - toPos));
    }

    public void move(int fromPos, int toPos) {
        moveWithoutNotify(fromPos, toPos);
        notifyObservers();
    }

    public @Nullable
    DataRadioStation getBestNameMatch(String query) {
        DataRadioStation bestStation = null;
        query = query.toUpperCase();
        double smallesDistance = Double.MAX_VALUE;

        Cosine distMeasure = new Cosine(); // must be in the loop for some measures (e.g. Sift4)
        for (DataRadioStation station : listStations) {
            double distance = distMeasure.distance(station.Name.toUpperCase(), query);
            if (distance < smallesDistance) {
                bestStation = station;
                smallesDistance = distance;
            }
        }

        return bestStation;
    }

    public int remove(String id) {
        for (int i = 0; i < listStations.size(); i++) {
            DataRadioStation station = listStations.get(i);
            if (station.StationUuid.equals(id)) {
                listStations.remove(i);
                Save();
                notifyObservers();

                if (stationStatusListener != null) {
                    stationStatusListener.onStationStatusChanged(station, false);
                }

                return i;
            }
        }

        return -1;
    }

    public void restore(DataRadioStation station, int pos) {
        station.queue = this;
        listStations.add(pos, station);
        Save();

        notifyObservers();

        if (stationStatusListener != null) {
            stationStatusListener.onStationStatusChanged(station, false);
        }
    }

    public void clear() {
        List<DataRadioStation> oldStation = listStations;
        listStations = new ArrayList<>();
        Save();

        notifyObservers();

        if (stationStatusListener != null) {
            for (DataRadioStation station : oldStation) {
                stationStatusListener.onStationStatusChanged(station, false);
            }
        }
    }

    @Override
    public boolean hasChanged() {
        return true;
    }

    public int size() {
        return listStations.size();
    }

    public boolean isEmpty() {
        return listStations.size() == 0;
    }

    public boolean has(String id) {
        DataRadioStation station = getById(id);
        return station != null;
    }

    private boolean hasInvalidUuids() {
        for (DataRadioStation station : listStations) {
            if (!station.hasValidUuid()) {
                return true;
            }
        }

        return false;
    }

    public List<DataRadioStation> getList() {
        return Collections.unmodifiableList(listStations);
    }

    private void refreshStationsFromServer() {
        final RadioDroidApp radioDroidApp = (RadioDroidApp) context.getApplicationContext();
        final OkHttpClient httpClient = radioDroidApp.getHttpClient();
        LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(ActivityMain.ACTION_SHOW_LOADING));

        new AsyncTask<Void, Void, ArrayList<DataRadioStation>>() {
            private ArrayList<DataRadioStation> savedStations;

            @Override
            protected void onPreExecute() {
                savedStations = new ArrayList<>(listStations);
            }

            @Override
            protected ArrayList<DataRadioStation> doInBackground(Void... params) {
                ArrayList<DataRadioStation> stationsToRemove = new ArrayList<>();
                for (DataRadioStation station : savedStations) {
                    if (!station.refresh(httpClient, context) && !(StationSaveManager.this instanceof FavouriteManager)
                            && !station.hasValidUuid() && station.RefreshRetryCount > DataRadioStation.MAX_REFRESH_RETRIES) {
                        stationsToRemove.add(station);
                    }
                }

                return stationsToRemove;
            }

            @Override
            protected void onPostExecute(ArrayList<DataRadioStation> stationsToRemove) {
                listStations.removeAll(stationsToRemove);

                Save();

                notifyObservers();

                LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
                super.onPostExecute(stationsToRemove);
            }
        }.execute();
    }

    void Load() {
        listStations.clear();

        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        String str = sharedPref.getString(getSaveId(), null);
        if (str != null) {
            List<DataRadioStation> arr = DataRadioStation.DecodeJson(str);
            for (DataRadioStation station : arr) {
                station.queue = this;
            }
            listStations.addAll(arr);
            if (hasInvalidUuids() && Utils.hasAnyConnection(context)) {
                refreshStationsFromServer();
            }
        } else {
            Log.w("SAVE", "Load() no stations to load");
        }
    }

    void Save() {
        JSONArray arr = new JSONArray();
        for (DataRadioStation station : listStations) {
            arr.put(station.toJson());
        }

        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor editor = sharedPref.edit();
        String str = arr.toString();
        if (BuildConfig.DEBUG) {
            Log.d("SAVE", "wrote: " + str);
        }
        editor.putString(getSaveId(), str);
        editor.commit();
    }

    private static final String M3U_PREFIX = "#RADIOBROWSERUUID:";
    private static final String M3U_INFO = "#EXTINF:";

    public void exportPlaylist(Uri uri) {
        List<DataRadioStation> stations = new ArrayList<>(listStations);
        new AsyncTask<Void, Void, Boolean>() {
            @Override
            protected Boolean doInBackground(Void... ignored) {
                try (OutputStream output = context.getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) {
                        return false;
                    }
                    try (BufferedWriter writer = new BufferedWriter(
                            new OutputStreamWriter(output, StandardCharsets.UTF_8))) {
                        writer.write("#EXTM3U\n");
                        for (DataRadioStation station : stations) {
                            writer.write(M3U_PREFIX + station.StationUuid + "\n");
                            writer.write(M3U_INFO + "-1," + m3uLine(station.Name) + "\n");
                            writer.write(m3uLine(station.StreamUrl) + "\n\n");
                        }
                    }
                    return true;
                } catch (IOException | SecurityException e) {
                    Log.e("SAVE", "Could not export playlist", e);
                    return false;
                }
            }

            @Override
            protected void onPostExecute(Boolean success) {
                Toast.makeText(context, success ? R.string.playlist_exported : R.string.playlist_export_failed,
                        Toast.LENGTH_SHORT).show();
            }
        }.execute();
    }

    public void importPlaylist(Uri uri) {
        Set<String> existingIds = new HashSet<>();
        for (DataRadioStation station : listStations) {
            existingIds.add(station.StationUuid);
        }
        new AsyncTask<Void, Void, List<DataRadioStation>>() {
            @Override
            protected List<DataRadioStation> doInBackground(Void... ignored) {
                try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                    if (input == null) {
                        return null;
                    }
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(input, StandardCharsets.UTF_8))) {
                        return readPlaylist(reader, existingIds);
                    }
                } catch (IOException | SecurityException e) {
                    Log.e("LOAD", "Could not import playlist", e);
                    return null;
                }
            }

            @Override
            protected void onPostExecute(List<DataRadioStation> stations) {
                if (stations == null) {
                    Toast.makeText(context, R.string.playlist_import_failed, Toast.LENGTH_SHORT).show();
                    return;
                }

                List<DataRadioStation> added = new ArrayList<>();
                for (DataRadioStation station : stations) {
                    if (getById(station.StationUuid) == null) {
                        station.queue = StationSaveManager.this;
                        added.add(station);
                    }
                }
                if (!added.isEmpty()) {
                    addMultiple(added);
                }
                Toast.makeText(context, context.getString(R.string.playlist_imported, added.size()),
                        Toast.LENGTH_SHORT).show();
            }
        }.execute();
    }

    private List<DataRadioStation> readPlaylist(BufferedReader reader, Set<String> existingIds) throws IOException {
        Map<String, DataRadioStation> entries = new LinkedHashMap<>();
        String id = null;
        String title = null;
        String line;
        boolean isPlaylist = false;
        while ((line = reader.readLine()) != null) {
            if (line.startsWith("\uFEFF")) {
                line = line.substring(1);
            }
            line = line.trim();
            if (line.equals("#EXTM3U")) {
                isPlaylist = true;
            } else if (line.startsWith(M3U_PREFIX)) {
                String previousId = id;
                if (previousId != null) {
                    entries.putIfAbsent(previousId, null);
                }
                String candidate = line.substring(M3U_PREFIX.length()).trim();
                id = candidate.matches("[A-Za-z0-9:_-]{1,128}") ? candidate : null;
                title = null;
            } else if (line.startsWith(M3U_INFO)) {
                int comma = line.indexOf(',');
                title = comma < 0 ? null : line.substring(comma + 1).trim();
            } else if (!line.isEmpty() && !line.startsWith("#")) {
                HttpUrl url = HttpUrl.parse(line);
                if (url == null) {
                    continue;
                }
                if (id == null) {
                    id = DataRadioStation.LOCAL_STATION_PREFIX
                            + UUID.nameUUIDFromBytes(url.toString().getBytes(StandardCharsets.UTF_8));
                }
                DataRadioStation station = new DataRadioStation();
                station.StationUuid = id;
                station.Name = title == null || title.isEmpty() ? url.host() : title;
                station.StreamUrl = url.toString();
                station.TagsAll = "";
                entries.putIfAbsent(id, station);
                id = null;
                title = null;
            }
        }
        if (id != null) {
            entries.putIfAbsent(id, null);
        }
        entries.keySet().removeAll(existingIds);

        List<String> unresolved = new ArrayList<>();
        for (Map.Entry<String, DataRadioStation> entry : entries.entrySet()) {
            if (entry.getValue() == null && !entry.getKey().startsWith(DataRadioStation.LOCAL_STATION_PREFIX)) {
                unresolved.add(entry.getKey());
            }
        }
        if (!unresolved.isEmpty()) {
            RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
            List<DataRadioStation> resolved = Utils.getStationsByUuid(app.getHttpClient(), context, unresolved);
            if (resolved != null) {
                for (DataRadioStation station : resolved) {
                    if (entries.containsKey(station.StationUuid)) {
                        entries.putIfAbsent(station.StationUuid, station);
                    }
                }
            }
        }

        List<DataRadioStation> stations = new ArrayList<>();
        for (DataRadioStation station : entries.values()) {
            if (station != null) {
                stations.add(station);
            }
        }
        if (stations.isEmpty() && (!isPlaylist || !entries.isEmpty())) {
            throw new IOException("No playable stations in playlist");
        }
        return stations;
    }

    private static String m3uLine(String text) {
        return text == null ? "" : text.replace('\r', ' ').replace('\n', ' ');
    }
}
