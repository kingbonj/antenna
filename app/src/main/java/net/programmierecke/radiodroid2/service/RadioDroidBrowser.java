package net.programmierecke.radiodroid2.service;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.LibraryResult;
import androidx.media3.session.MediaLibraryService.LibraryParams;
import androidx.media3.session.MediaLibraryService.MediaLibrarySession;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionError;
import androidx.preference.PreferenceManager;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.StationSaveManager;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationArtwork;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static androidx.media.utils.MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_BROWSABLE;
import static androidx.media.utils.MediaConstants.DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_PLAYABLE;
import static androidx.media.utils.MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM;
import static androidx.media.utils.MediaConstants.DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM;

@UnstableApi
final class RadioDroidBrowser implements MediaLibrarySession.Callback {
    private static final String ROOT = "__ROOT__";
    private static final String FAVORITES = "__FAVORITE__";
    private static final String HISTORY = "__HISTORY__";
    private static final String STATION = "station";

    private final RadioDroidApp app;

    RadioDroidBrowser(RadioDroidApp app) {
        this.app = app;
    }

    @Override
    public ListenableFuture<MediaSession.ConnectionResult> onConnectAsync(
            MediaSession session, MediaSession.ControllerInfo controller) {
        if (!controller.isTrusted() && controller.getUid() != app.getApplicationInfo().uid
                && !isSystemApp(controller)) {
            return Futures.immediateFuture(MediaSession.ConnectionResult.reject());
        }
        return Futures.immediateFuture(
                new MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                        .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS)
                        .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                        .build());
    }

    private boolean isSystemApp(MediaSession.ControllerInfo controller) {
        try {
            ApplicationInfo caller = app.getPackageManager().getApplicationInfo(controller.getPackageName(), 0);
            return caller.uid == controller.getUid()
                    && (caller.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    @Override
    public ListenableFuture<LibraryResult<MediaItem>> onGetLibraryRoot(
            MediaLibrarySession session, MediaSession.ControllerInfo browser, @Nullable LibraryParams params) {
        Bundle extras = new Bundle();
        extras.putInt(DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM);
        boolean showGrid = Utils.shouldLoadIcons(app) && PreferenceManager.getDefaultSharedPreferences(app)
                .getBoolean("icons_only_favorites_style", false);
        extras.putInt(DESCRIPTION_EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, showGrid
                ? DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
                : DESCRIPTION_EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM);
        LibraryParams rootParams = new LibraryParams.Builder().setExtras(extras).build();
        return Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, R.string.app_name), rootParams));
    }

    @Override
    public ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> onGetChildren(
            MediaLibrarySession session, MediaSession.ControllerInfo browser, String parentId,
            int page, int pageSize, @Nullable LibraryParams params) {
        // Car hosts browse whole folders rather than requesting additional pages.
        if (session.isAutoCompanionController(browser) || session.isAutomotiveController(browser)) {
            page = 0;
            pageSize = Integer.MAX_VALUE;
        }
        if (ROOT.equals(parentId)) {
            return Futures.immediateFuture(LibraryResult.ofItemList(page(ImmutableList.of(
                    folder(FAVORITES, R.string.nav_item_starred),
                    folder(HISTORY, R.string.nav_item_history)), page, pageSize), params));
        }

        List<DataRadioStation> stations;
        switch (parentId) {
            case FAVORITES:
                stations = app.getFavouriteManager().getList();
                break;
            case HISTORY:
                stations = app.getHistoryManager().getList();
                break;
            default:
                return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE));
        }

        List<MediaItem> items = new ArrayList<>();
        for (DataRadioStation station : page(stations, page, pageSize)) {
            items.add(stationItem(station, parentId));
        }
        return Futures.immediateFuture(LibraryResult.ofItemList(items, params));
    }

    @Override
    public ListenableFuture<LibraryResult<MediaItem>> onGetItem(
            MediaLibrarySession session, MediaSession.ControllerInfo browser, String mediaId) {
        MediaItem item;
        switch (mediaId) {
            case ROOT:
                item = folder(ROOT, R.string.app_name);
                break;
            case FAVORITES:
                item = folder(FAVORITES, R.string.nav_item_starred);
                break;
            case HISTORY:
                item = folder(HISTORY, R.string.nav_item_history);
                break;
            default:
                DataRadioStation station = getStation(mediaId);
                item = station != null ? stationItem(station, collectionOf(mediaId)) : null;
                break;
        }
        return Futures.immediateFuture(item != null ? LibraryResult.ofItem(item, null)
                : LibraryResult.ofError(SessionError.ERROR_BAD_VALUE));
    }

    @Override
    public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onSetMediaItems(
            MediaSession session, MediaSession.ControllerInfo controller, List<MediaItem> requests,
            int startIndex, long startPositionMs) {
        int index = startIndex == C.INDEX_UNSET ? 0 : startIndex;
        if (index < 0 || index >= requests.size()) {
            return Futures.immediateFailedFuture(new IllegalArgumentException("No station selected"));
        }
        MediaItem request = requests.get(index);
        String query = request.requestMetadata.searchQuery;
        if (query == null) return selectedStation(getStation(request.mediaId), collectionOf(request.mediaId));

        Bundle extras = request.requestMetadata.extras;
        String title = extras == null ? null : extras.getString(MediaStore.EXTRA_MEDIA_TITLE);
        String name = (TextUtils.isEmpty(title) ? query : title).trim()
                .replaceFirst("(?i)\\s+(?:on|in|with)\\s+(?:Antenna|Radio\\s*Droid)$", "");
        return name.isEmpty() ? recentStation() : search(name);
    }

    @Override
    public ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
            MediaSession session, MediaSession.ControllerInfo controller, boolean isForPlayback) {
        return recentStation();
    }

    private ListenableFuture<MediaSession.MediaItemsWithStartPosition> recentStation() {
        DataRadioStation station = app.getHistoryManager().getFirst();
        if (station != null) {
            return selectedStation(station, HISTORY);
        }
        return selectedStation(app.getFavouriteManager().getFirst(), FAVORITES);
    }

    @Nullable
    DataRadioStation getStation(String mediaId) {
        String collection = collectionOf(mediaId);
        String stationId = mediaId.substring(mediaId.indexOf('|') + 1);
        if (stationId.isEmpty()) {
            return null;
        }
        switch (collection) {
            case FAVORITES:
                return app.getFavouriteManager().getById(stationId);
            case HISTORY:
                return app.getHistoryManager().getById(stationId);
            default:
                DataRadioStation station = app.getFavouriteManager().getById(stationId);
                if (station == null) {
                    station = app.getHistoryManager().getById(stationId);
                }
                if (station == null) {
                    station = app.getFallbackStationsManager().getById(stationId);
                }
                return station;
        }
    }

    MediaItem stationItem(DataRadioStation station) {
        return stationItem(station, STATION);
    }

    @Nullable
    DataRadioStation getStationForPlayback(String mediaId) {
        DataRadioStation station = getStation(mediaId);
        if (station == null) return null;
        switch (collectionOf(mediaId)) {
            case FAVORITES:
                return station.forQueue(app.getFavouriteManager());
            case HISTORY:
                return station.forQueue(StationSaveManager.playbackSnapshot(app, app.getHistoryManager().getList()));
            default:
                if (app.getFavouriteManager().has(station.StationUuid)) {
                    return station.forQueue(app.getFavouriteManager());
                }
                if (app.getHistoryManager().has(station.StationUuid)) {
                    return station.forQueue(StationSaveManager.playbackSnapshot(app, app.getHistoryManager().getList()));
                }
                return station;
        }
    }

    private MediaItem stationItem(DataRadioStation station, String collection) {
        Uri artwork = Utils.shouldLoadIcons(app)
                ? StationArtwork.browserArtworkUri(app, station) : Utils.resourceToUri(app.getResources(), R.drawable.ic_launcher);
        return new MediaItem.Builder()
                .setMediaId(collection + "|" + station.StationUuid)
                .setMediaMetadata(new MediaMetadata.Builder()
                        .setTitle(station.Name)
                        .setAlbumTitle(station.isOnDemandAudio() ? station.State : station.Name)
                        .setArtist(station.isOnDemandAudio() ? station.State : null)
                        .setArtworkUri(artwork)
                        .setMediaType(station.isPodcast() ? MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
                                : station.isYouTube() ? MediaMetadata.MEDIA_TYPE_MUSIC : MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .build())
                .build();
    }

    private MediaItem folder(String id, int title) {
        return new MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(new MediaMetadata.Builder()
                        .setTitle(app.getString(title))
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS)
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build())
                .build();
    }

    private ListenableFuture<MediaSession.MediaItemsWithStartPosition> selectedStation(
            @Nullable DataRadioStation station, String collection) {
        if (station == null) {
            return Futures.immediateFailedFuture(new IllegalArgumentException("Unknown station"));
        }
        return Futures.immediateFuture(new MediaSession.MediaItemsWithStartPosition(
                Collections.singletonList(stationItem(station, collection)), C.INDEX_UNSET, C.TIME_UNSET));
    }

    private ListenableFuture<MediaSession.MediaItemsWithStartPosition> search(String name) {
        List<DataRadioStation> favourites = app.getFavouriteManager().getList();
        List<DataRadioStation> history = app.getHistoryManager().getList();
        for (boolean exact : new boolean[]{true, false}) {
            DataRadioStation favourite = findStation(favourites, name, exact);
            if (favourite != null) return selectedStation(favourite, FAVORITES);
            DataRadioStation recent = findStation(history, name, exact);
            if (recent != null) return selectedStation(recent, HISTORY);
        }
        // The cached directory may need to be read from disk on a cold service start.
        return Futures.submitAsync(() -> {
            DataRadioStation candidate = app.getFallbackStationsManager().getBestNameMatch(name);
            if (candidate != null && !matchesName(candidate.Name, name, false)) candidate = null;
            return selectedStation(candidate, STATION);
        }, AsyncTask.THREAD_POOL_EXECUTOR);
    }

    @Nullable
    private static DataRadioStation findStation(List<DataRadioStation> stations, String name, boolean exact) {
        for (DataRadioStation station : stations) {
            if (matchesName(station.Name, name, exact)) return station;
        }
        return null;
    }

    private static boolean matchesName(String station, String query, boolean exact) {
        if (station == null) return false;
        if (exact) return station.trim().equalsIgnoreCase(query);
        return station.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    private static String collectionOf(String mediaId) {
        int separator = mediaId.indexOf('|');
        return separator < 0 ? STATION : mediaId.substring(0, separator);
    }

    private static <T> List<T> page(List<T> items, int page, int pageSize) {
        long start = (long) page * pageSize;
        if (start >= items.size()) {
            return Collections.emptyList();
        }
        int end = (int) Math.min(start + pageSize, items.size());
        return items.subList((int) start, end);
    }
}
