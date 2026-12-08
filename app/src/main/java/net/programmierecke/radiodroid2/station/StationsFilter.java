package net.programmierecke.radiodroid2.station;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import net.programmierecke.radiodroid2.RadioBrowserDirectory;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.utils.CustomFilter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import me.xdrop.fuzzywuzzy.FuzzySearch;
import okhttp3.HttpUrl;

public class StationsFilter extends CustomFilter {
    public enum FilterType {
        /**
         * Will perform search only in initially set list
         */
        LOCAL,
        /**
         * Doesn't care about what is already in the list will search in ALL stations
         */
        GLOBAL,
    }

    public enum SearchStatus {
        SUCCESS,
        SAVED,
        BACKUP,
        ERROR
    }

    public enum SearchStyle {
        ByName,
        ByLanguageExact,
        ByCountryCodeExact,
        ByTagExact,
    }

    public interface DataProvider {
        List<DataRadioStation> getOriginalStationList();

        void notifyFilteredStationsChanged(SearchStatus status, List<DataRadioStation> filteredStations);
    }

    private static final int FUZZY_SEARCH_THRESHOLD = 55;

    private final FilterType filterType;
    private final Context context;
    private final DataProvider dataProvider;
    private volatile SearchRequest currentSearch;

    private static final class SearchRequest {
        final SearchStyle style;
        final String query;
        final boolean force;
        final DirectoryFilters filters;

        SearchRequest(SearchStyle style, String query, boolean force, DirectoryFilters filters) {
            this.style = style;
            this.query = query;
            this.force = force;
            this.filters = filters;
        }
    }

    private static final class StationResults extends FilterResults {
        final SearchRequest request;
        final SearchStatus status;
        final List<DataRadioStation> stations;

        StationResults(SearchRequest request, SearchStatus status, List<DataRadioStation> stations) {
            this.request = request;
            this.status = status;
            this.stations = stations;
            count = stations.size();
        }
    }

    private static final class WeightedStation {
        final DataRadioStation station;
        final int weight;

        WeightedStation(DataRadioStation station, int weight) {
            this.station = station;
            this.weight = weight;
        }
    }

    public StationsFilter(@NonNull Context context, FilterType filterType, @NonNull DataProvider dataProvider) {
        this.context = context;
        this.filterType = filterType;
        this.dataProvider = dataProvider;
    }

    public void search(SearchStyle style, String query, boolean force) {
        currentSearch = new SearchRequest(style, query, force, DirectoryFilters.EMPTY);
        filter(query);
    }

    void search(String query, DirectoryFilters filters, boolean force) {
        currentSearch = new SearchRequest(SearchStyle.ByName, query, force, filters);
        filter(query);
    }

    private StationResults searchGlobal(SearchRequest request) {
        String endpoint;
        switch (request.style) {
            case ByCountryCodeExact:
                endpoint = "bycountrycodeexact";
                break;
            case ByLanguageExact:
                endpoint = "bylanguageexact";
                break;
            case ByTagExact:
                endpoint = "bytagexact";
                break;
            default:
                endpoint = "byname";
                break;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        HashMap<String, String> params = new HashMap<>();
        params.put("order", "clickcount");
        params.put("reverse", "true");
        params.put("hidebroken", Boolean.toString(!prefs.getBoolean("show_broken", false)));
        String query = request.query.trim();
        String path;
        if (request.filters.isEmpty()) {
            path = new HttpUrl.Builder().scheme("https").host("directory.invalid")
                    .addPathSegments("json/stations/" + endpoint)
                    .addPathSegment(query.toLowerCase(Locale.ROOT))
                    .build().encodedPath().substring(1);
        } else {
            path = "json/stations/search";
            request.filters.applyTo(params);
            if (!query.isEmpty()) params.put("name", query);
        }

        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        RadioBrowserDirectory.Result result = app.getDirectory().fetch(
                app.getHttpClient(), path, request.force, params);
        if (result == null) {
            return new StationResults(request, SearchStatus.ERROR, Collections.emptyList());
        }
        SearchStatus status = SearchStatus.SUCCESS;
        if (result.source == RadioBrowserDirectory.Source.SAVED) {
            status = SearchStatus.SAVED;
        } else if (result.source == RadioBrowserDirectory.Source.BACKUP) {
            status = SearchStatus.BACKUP;
        }
        return new StationResults(request, status, DataRadioStation.DecodeJson(result.body));
    }

    @Override
    protected FilterResults performFiltering(CharSequence constraint) {
        String query = constraint == null ? "" : constraint.toString().trim().toLowerCase(Locale.ROOT);
        if (filterType == FilterType.GLOBAL) {
            SearchRequest request = currentSearch;
            if (request == null || (request.filters.isEmpty() &&
                    (query.isEmpty() || (request.style == SearchStyle.ByName && query.length() < 2)))) {
                return new StationResults(request, SearchStatus.SUCCESS, dataProvider.getOriginalStationList());
            }
            return searchGlobal(request);
        }

        List<DataRadioStation> original = dataProvider.getOriginalStationList();
        if (query.isEmpty()) {
            return new StationResults(null, SearchStatus.SUCCESS, original);
        }
        List<WeightedStation> ranked = new ArrayList<>();
        for (DataRadioStation station : original) {
            int weight = FuzzySearch.partialRatio(query, station.Name.toLowerCase(Locale.ROOT));
            if (weight > FUZZY_SEARCH_THRESHOLD) {
                ranked.add(new WeightedStation(station, weight / 4));
            }
        }
        ranked.sort((left, right) -> {
            int byWeight = Integer.compare(right.weight, left.weight);
            return byWeight == 0 ? Integer.compare(right.station.ClickCount, left.station.ClickCount) : byWeight;
        });
        List<DataRadioStation> matches = new ArrayList<>(ranked.size());
        for (WeightedStation station : ranked) {
            matches.add(station.station);
        }
        return new StationResults(null, SearchStatus.SUCCESS, matches);
    }

    @Override
    protected void publishResults(CharSequence constraint, FilterResults results) {
        if (results instanceof StationResults) {
            StationResults stations = (StationResults) results;
            if (stations.request == currentSearch) {
                dataProvider.notifyFilteredStationsChanged(stations.status, stations.stations);
            }
        }
    }
}
