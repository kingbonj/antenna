package net.programmierecke.radiodroid2;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import net.programmierecke.radiodroid2.station.DataRadioStation;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import info.debatty.java.stringsimilarity.Cosine;
import okhttp3.HttpUrl;

public final class FallbackStationsManager {
    private static final String TAG = "FallbackStationsManager";
    private static final int MIN_STATIONS = 700;
    private static final int MIN_COUNTRIES = 50;

    private final Context context;
    private final AtomicFile downloadedDirectory;
    private Map<String, JSONObject> stations;

    public FallbackStationsManager(Context context) {
        this.context = context.getApplicationContext();
        downloadedDirectory = new AtomicFile(new File(this.context.getFilesDir(),
                "radio-browser/offline-stations.json"));
    }

    private synchronized Map<String, JSONObject> stations() {
        if (stations == null) {
            try {
                stations = usableSnapshot(new JSONArray(new String(downloadedDirectory.readFully(),
                        StandardCharsets.UTF_8)));
                return stations;
            } catch (FileNotFoundException ignored) {
                // The packaged snapshot seeds the directory until the first successful refresh.
            } catch (IOException | JSONException e) {
                Log.w(TAG, "Couldn't load the downloaded station directory", e);
            }

            stations = new LinkedHashMap<>();
            try (InputStream input = context.getResources().openRawResource(R.raw.fallback_stations)) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    bytes.write(buffer, 0, read);
                }
                JSONArray array = new JSONArray(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                for (int i = 0; i < array.length(); i++) {
                    JSONObject station = array.getJSONObject(i);
                    if (station.optString("url").isEmpty()) {
                        station.put("url", station.optString("url_resolved"));
                    }
                    stations.put(normalize(station.getString("stationuuid")), station);
                }
            } catch (IOException | JSONException e) {
                Log.e(TAG, "Could not load bundled stations", e);
            }
        }
        return stations;
    }

    synchronized boolean replaceSnapshot(JSONArray records) {
        FileOutputStream output = null;
        try {
            Map<String, JSONObject> replacement = usableSnapshot(records);
            byte[] data = new JSONArray(replacement.values()).toString().getBytes(StandardCharsets.UTF_8);
            output = downloadedDirectory.startWrite();
            output.write(data);
            downloadedDirectory.finishWrite(output);
            output = null;
            if (!Arrays.equals(data, downloadedDirectory.readFully())) {
                Log.w(TAG, "The offline directory write could not be verified");
                return false;
            }
            stations = replacement;
            return true;
        } catch (IOException | JSONException e) {
            if (output != null) {
                downloadedDirectory.failWrite(output);
            }
            Log.w(TAG, "Keeping the previous offline directory: " + e.getMessage());
            return false;
        }
    }

    private static Map<String, JSONObject> usableSnapshot(JSONArray records) throws JSONException {
        Map<String, JSONObject> result = new LinkedHashMap<>();
        Set<String> countries = new LinkedHashSet<>();
        for (int i = 0; i < records.length(); i++) {
            JSONObject station = records.getJSONObject(i);
            String id = normalize(station.optString("stationuuid"));
            if (station.optInt("lastcheckok") != 1 || station.optString("name").trim().isEmpty()
                    || !isStationUuid(id)) {
                continue;
            }
            String original = station.optString("url");
            String resolved = station.optString("url_resolved");
            if (HttpUrl.parse(original) == null) {
                if (HttpUrl.parse(resolved) == null) {
                    continue;
                }
                station.put("url", resolved);
            }
            if (HttpUrl.parse(resolved) == null) {
                station.put("url_resolved", "");
            }
            if (result.putIfAbsent(id, station) == null) {
                String country = station.optString("countrycode").toUpperCase(Locale.ROOT);
                if (country.matches("[A-Z]{2}")) {
                    countries.add(country);
                }
            }
        }
        if (result.size() < MIN_STATIONS || countries.size() < MIN_COUNTRIES) {
            throw new JSONException("Incomplete directory with " + result.size()
                    + " working stations across " + countries.size() + " countries or territories");
        }
        return result;
    }

    private static boolean isStationUuid(String id) {
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public DataRadioStation getById(String id) {
        JSONObject station = stations().get(normalize(id));
        return station == null ? null : DataRadioStation.DecodeJsonSingle(station.toString());
    }

    public String getStreamUrl(String id) {
        JSONObject station = stations().get(normalize(id));
        if (station == null) {
            return null;
        }
        return station.optString("url_resolved").isEmpty()
                ? station.optString("url") : station.optString("url_resolved");
    }

    public DataRadioStation getBestNameMatch(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        Cosine cosine = new Cosine();
        String query = normalize(name);
        JSONObject best = null;
        double bestDistance = Double.MAX_VALUE;
        for (JSONObject station : stations().values()) {
            double distance = cosine.distance(normalize(station.optString("name")), query);
            if (distance < bestDistance) {
                best = station;
                bestDistance = distance;
            }
        }
        return best == null ? null : DataRadioStation.DecodeJsonSingle(best.toString());
    }

    String lookup(HttpUrl url, Map<String, String> params) {
        Map<String, String> options = new HashMap<>();
        if (params != null) {
            options.putAll(params);
        }
        for (String name : url.queryParameterNames()) {
            options.put(name, url.queryParameter(name));
        }
        boolean hideBroken = Boolean.parseBoolean(options.get("hidebroken"));
        List<String> path = url.pathSegments();
        if (path.size() == 2) {
            switch (path.get(1)) {
                case "countrycodes":
                    return categories("countrycode", hideBroken);
                case "languages":
                    return categories("language", hideBroken);
                case "tags":
                    return categories("tags", hideBroken);
                default:
                    return null;
            }
        }
        if (!path.get(1).equals("stations")) {
            return null;
        }
        String endpoint = path.get(2);
        String value = path.size() > 3 ? normalize(path.get(3)) : "";
        int offset = Math.max(0, Utils.parseIntWithDefault(options.get("offset"), 0));
        int limit = Math.max(0, Utils.parseIntWithDefault(options.get("limit"), Integer.MAX_VALUE));
        if (endpoint.equals("byuuid")) {
            String ids = path.size() > 3 ? value : options.getOrDefault("uuids", "");
            JSONArray result = new JSONArray();
            for (String id : ids.split(",")) {
                JSONObject station = stations().get(normalize(id));
                if (station != null && visible(station, hideBroken)) {
                    result.put(station);
                }
            }
            return result.toString();
        }

        Comparator<JSONObject> order;
        switch (endpoint) {
            case "topclick":
                order = Comparator.comparingInt((JSONObject row) -> row.optInt("clickcount")).reversed();
                limit = Math.min(limit, Math.max(0, Utils.parseIntWithDefault(value, 100)));
                break;
            case "topvote":
                order = Comparator.comparingInt((JSONObject row) -> row.optInt("votes")).reversed();
                limit = Math.min(limit, Math.max(0, Utils.parseIntWithDefault(value, 100)));
                break;
            case "lastclick":
                order = Comparator.comparing((JSONObject row) -> row.optString("clicktimestamp")).reversed();
                limit = Math.min(limit, Math.max(0, Utils.parseIntWithDefault(value, 100)));
                break;
            case "lastchange":
                order = Comparator.comparing((JSONObject row) -> row.optString("lastchangetime")).reversed();
                limit = Math.min(limit, Math.max(0, Utils.parseIntWithDefault(value, 100)));
                break;
            case "byname":
            case "bycountrycodeexact":
            case "bycountryexact":
            case "bylanguageexact":
            case "bytagexact":
            case "search":
                order = Comparator.comparing((JSONObject row) -> normalize(row.optString("name")));
                if ("clickcount".equals(options.get("order"))) {
                    order = Comparator.comparingInt(row -> row.optInt("clickcount"));
                }
                if (Boolean.parseBoolean(options.get("reverse"))) {
                    order = order.reversed();
                }
                break;
            default:
                return null;
        }
        List<JSONObject> matches = new ArrayList<>();
        for (JSONObject station : stations().values()) {
            boolean matchesSearch = "search".equals(endpoint) ? matchesFilters(station, options) :
                    matches(station, endpoint, value);
            if (visible(station, hideBroken) && matchesSearch) {
                matches.add(station);
            }
        }
        matches.sort(order);
        JSONArray result = new JSONArray();
        for (int i = offset; i < matches.size() && result.length() < limit; i++) {
            result.put(matches.get(i));
        }
        return result.toString();
    }

    private String categories(String field, boolean hideBroken) {
        Map<String, Integer> counts = new HashMap<>();
        for (JSONObject station : stations().values()) {
            if (visible(station, hideBroken)) {
                for (String name : values(station, field)) {
                    counts.merge(name, 1, Integer::sum);
                }
            }
        }
        List<String> names = new ArrayList<>(counts.keySet());
        names.sort(Comparator.naturalOrder());
        JSONArray result = new JSONArray();
        try {
            for (String name : names) {
                String label = field.equals("countrycode") ? name.toUpperCase(Locale.ROOT) : name;
                result.put(new JSONObject().put("name", label).put("stationcount", counts.get(name)));
            }
            return result.toString();
        } catch (JSONException e) {
            Log.e(TAG, "Could not build offline categories", e);
            return null;
        }
    }

    private static boolean matches(JSONObject station, String endpoint, String value) {
        switch (endpoint) {
            case "byname":
                return normalize(station.optString("name")).contains(value);
            case "bycountrycodeexact":
                return normalize(station.optString("countrycode")).equals(value);
            case "bycountryexact":
                return normalize(station.optString("country")).equals(value);
            case "bylanguageexact":
                return values(station, "language").contains(value);
            case "bytagexact":
                return values(station, "tags").contains(value);
            default:
                return true;
        }
    }

    private static boolean matchesFilters(JSONObject station, Map<String, String> options) {
        String name = normalize(options.get("name"));
        String country = normalize(options.get("countrycode"));
        String language = normalize(options.get("language"));
        String genre = normalize(options.get("tag"));
        return normalize(station.optString("name")).contains(name)
                && (country.isEmpty() || normalize(station.optString("countrycode")).equals(country))
                && (language.isEmpty() || values(station, "language").contains(language))
                && (genre.isEmpty() || values(station, "tags").contains(genre));
    }

    private static boolean visible(JSONObject station, boolean hideBroken) {
        return !hideBroken || station.optInt("lastcheckok", 1) != 0;
    }

    private static Set<String> values(JSONObject station, String field) {
        Set<String> values = new LinkedHashSet<>();
        for (String token : station.optString(field).split(",")) {
            String normalized = normalize(token);
            if (!normalized.isEmpty()) {
                values.add(normalized);
            }
        }
        return values;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
