package net.programmierecke.radiodroid2;

import android.content.Context;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.AtomicFile;
import android.util.Log;

import com.google.gson.Gson;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.ByteString;

public final class RadioBrowserDirectory {
    public enum Source {
        LIVE, FRESH, SAVED, BACKUP
    }

    public static final class Result {
        public final String body;
        public final Source source;
        final String mirror;

        private Result(String body, Source source, String mirror) {
            this.body = body;
            this.source = source;
            this.mirror = mirror;
        }
    }

    private static final String TAG = "RadioBrowserDirectory";
    private static final long FRESH_MS = TimeUnit.HOURS.toMillis(1);
    private static final long MIRROR_TIMEOUT_MS = 3500;
    private static final long TOTAL_TIMEOUT_MS = 11000;
    private static final long BACKUP_MIRROR_TIMEOUT_MS = 12000;
    private static final long BACKUP_TOTAL_TIMEOUT_MS = 30000;
    private static final int MAX_BACKUP_BYTES = 5 * 1024 * 1024;
    private static final String BACKUP_PATH =
            "json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=2000";
    private static final int MAX_SAVED_REQUESTS = 64;
    private static final long MAX_SAVED_BYTES = 32 * 1024 * 1024;
    private static final int MAX_RESPONSE_TO_SAVE = 5 * 1024 * 1024;
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final Gson GSON = new Gson();

    private final Context context;
    private final File savedRequests;
    private final FallbackStationsManager backup;

    private enum Payload {
        OBJECT, CATEGORIES, STATIONS, BACKUP
    }

    public RadioBrowserDirectory(Context context, FallbackStationsManager backup) {
        this.context = context.getApplicationContext();
        this.savedRequests = new File(this.context.getFilesDir(), "radio-browser/requests");
        this.backup = backup;
    }

    public Result fetch(OkHttpClient client, String relativePath, boolean force,
                        Map<String, String> params) {
        HttpUrl path = HttpUrl.parse("https://directory.invalid/" + relativePath);
        if (path == null) {
            return null;
        }
        List<String> segments = path.pathSegments();
        boolean stationList = segments.size() >= 2 && segments.get(0).equals("json")
                && segments.get(1).equals("stations");
        boolean categoryList = path.encodedPath().matches("/json/(countrycodes|languages|tags)");
        Payload payload = stationList ? Payload.STATIONS : categoryList ? Payload.CATEGORIES : Payload.OBJECT;
        String parameters = params == null ? null : GSON.toJson(new TreeMap<>(params));
        AtomicFile saved = payload == Payload.OBJECT ? null : savedFile(path, parameters);
        boolean connected = Utils.hasAnyConnection(context);
        if (connected && !force && saved != null) {
            Result fresh = readSaved(saved, true);
            if (fresh != null) {
                return fresh;
            }
        }

        Result live = connected ? fetchLive(client, relativePath, parameters, payload, null) : null;
        if (live != null) {
            if (saved != null) {
                save(saved, live.body);
            }
            return live;
        }
        if (saved == null) {
            return null;
        }
        Result previous = readSaved(saved, false);
        if (previous != null) {
            return previous;
        }
        String bundled = backup.lookup(path, params);
        return bundled == null ? null : new Result(bundled, Source.BACKUP, null);
    }

    boolean refreshBackup(OkHttpClient client) {
        if (!Utils.hasAnyConnection(context)) {
            return false;
        }
        return fetchLive(client, BACKUP_PATH, null, Payload.BACKUP, null) != null;
    }

    Result lookupFavourites(OkHttpClient client, Iterable<String> uuids, String excludedMirror) {
        if (!Utils.hasAnyConnection(context)) return null;
        String parameters = GSON.toJson(Collections.singletonMap("uuids", TextUtils.join(",", uuids)));
        return fetchLive(client, "json/stations/byuuid", parameters, Payload.STATIONS, excludedMirror);
    }

    private Result fetchLive(OkHttpClient client, String relativePath, String parameters, Payload payload, String excludedMirror) {
        if (Thread.currentThread().isInterrupted()) {
            return null;
        }
        boolean downloadingBackup = payload == Payload.BACKUP;
        long mirrorTimeout = downloadingBackup ? BACKUP_MIRROR_TIMEOUT_MS : MIRROR_TIMEOUT_MS;
        long deadline = SystemClock.elapsedRealtime()
                + (downloadingBackup ? BACKUP_TOTAL_TIMEOUT_MS : TOTAL_TIMEOUT_MS);
        LinkedHashSet<String> mirrors = new LinkedHashSet<>();
        mirrors.add(RadioBrowserServerManager.getCurrentServer());
        mirrors.addAll(Arrays.asList(RadioBrowserServerManager.getServerList(false)));
        for (String mirror : mirrors) {
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
                break;
            }
            if (mirror == null || mirror.equalsIgnoreCase(excludedMirror)) {
                continue;
            }
            Request.Builder request = new Request.Builder()
                    .url(RadioBrowserServerManager.constructEndpoint(mirror, relativePath));
            if (parameters != null) {
                request.post(RequestBody.create(JSON, parameters));
            }
            Call call = client.newCall(request.build());
            call.timeout().timeout(Math.min(mirrorTimeout, remaining), TimeUnit.MILLISECONDS);
            try (Response response = call.execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    Log.d(TAG, mirror + " returned HTTP " + response.code());
                    continue;
                }
                ResponseBody responseBody = response.body();
                if (downloadingBackup) {
                    responseBody = response.peekBody(MAX_BACKUP_BYTES + 1L);
                    if (responseBody.contentLength() > MAX_BACKUP_BYTES) {
                        Log.w(TAG, "Offline directory download exceeded the size limit");
                        continue;
                    }
                }
                String body = responseBody.string();
                if (payload == Payload.OBJECT) {
                    new JSONObject(body);
                } else {
                    JSONArray records = validateList(body, payload != Payload.CATEGORIES);
                    if (downloadingBackup && !backup.replaceSnapshot(records)) {
                        continue;
                    }
                }
                if (excludedMirror == null) RadioBrowserServerManager.setCurrentServer(mirror);
                return new Result(body, Source.LIVE, mirror);
            } catch (IOException | JSONException e) {
                Log.d(TAG, "Directory request failed on " + mirror + ": " + e.getMessage());
            }
        }
        return null;
    }

    private static JSONArray validateList(String body, boolean stations) throws JSONException {
        JSONArray items = new JSONArray(body);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            item.getString("name");
            if (stations) {
                if (item.optString("stationuuid").isEmpty() && item.optString("id").isEmpty()) {
                    throw new JSONException("Station has no ID");
                }
                item.getString("homepage");
                item.getString("favicon");
                item.getString("tags");
                item.getString("country");
                item.getString("state");
                item.getString("language");
                item.getInt("votes");
                item.getInt("clickcount");
            } else {
                item.getInt("stationcount");
            }
        }
        return items;
    }

    private AtomicFile savedFile(HttpUrl path, String parameters) {
        String key = path + "\n" + (parameters == null ? "GET" : parameters);
        return new AtomicFile(new File(savedRequests, ByteString.encodeUtf8(key).sha256().hex()));
    }

    private synchronized Result readSaved(AtomicFile file, boolean freshOnly) {
        try {
            byte[] body = file.readFully();
            long age = System.currentTimeMillis() - file.getBaseFile().lastModified();
            if (!freshOnly || (age >= 0 && age < FRESH_MS)) {
                return new Result(new String(body, StandardCharsets.UTF_8),
                        freshOnly ? Source.FRESH : Source.SAVED, null);
            }
        } catch (FileNotFoundException ignored) {
            // This request has never been saved.
        } catch (IOException e) {
            Log.w(TAG, "Couldn't read saved directory response", e);
        }
        return null;
    }

    private synchronized void save(AtomicFile file, String body) {
        byte[] data = body.getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_RESPONSE_TO_SAVE) {
            return;
        }
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            stream.write(data);
            file.finishWrite(stream);
            File[] entries = savedRequests.listFiles(entry -> entry.getName().length() == 64);
            if (entries != null) {
                Arrays.sort(entries, Comparator.comparingLong(File::lastModified));
                long totalBytes = 0;
                for (File entry : entries) {
                    totalBytes += entry.length();
                }
                for (int i = 0; i < entries.length
                        && (entries.length - i > MAX_SAVED_REQUESTS || totalBytes > MAX_SAVED_BYTES); i++) {
                    totalBytes -= entries[i].length();
                    new AtomicFile(entries[i]).delete();
                }
            }
        } catch (IOException e) {
            file.failWrite(stream);
            Log.w(TAG, "Couldn't save directory response", e);
        }
    }
}
