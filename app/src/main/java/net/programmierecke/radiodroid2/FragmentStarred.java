package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import android.util.DisplayMetrics;
import android.util.Log;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import net.programmierecke.radiodroid2.station.ItemAdapterStation;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.ItemAdapterIconOnlyStation;
import net.programmierecke.radiodroid2.interfaces.IAdapterRefreshable;
import net.programmierecke.radiodroid2.interfaces.IFragmentSearchable;
import net.programmierecke.radiodroid2.station.StationActions;
import net.programmierecke.radiodroid2.station.StationsFilter;

import java.util.Observable;
import java.util.Observer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class FragmentStarred extends Fragment implements IAdapterRefreshable, ToolbarSearch, IFragmentSearchable, Observer {
    private static final String TAG = "FragmentStarred";

    private RecyclerView rvStations;
    private View emptyState;

    private FavouriteManager favouriteManager;
    private String searchQuery = "";

    void onStationClick(DataRadioStation theStation) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) getActivity().getApplication();
        ItemAdapterStation adapter = (ItemAdapterStation) rvStations.getAdapter();
        StationSaveManager queue = searchQuery.isEmpty() ? favouriteManager :
                StationSaveManager.playbackSnapshot(requireContext(), adapter.getVisibleStations(), favouriteManager);
        Utils.showPlaySelection(radioDroidApp, theStation.forQueue(queue), getActivity().getSupportFragmentManager());
    }

    public void RefreshListGui() {
        if (BuildConfig.DEBUG) Log.d(TAG, "refreshing the stations list.");

        if (rvStations == null) return;
        ItemAdapterStation adapter = (ItemAdapterStation) rvStations.getAdapter();

        if (BuildConfig.DEBUG) Log.d(TAG, "stations count:" + favouriteManager.listStations.size());

        boolean searching = !searchQuery.isEmpty();
        List<DataRadioStation> stations = favouriteManager.listStations;
        if (searching) {
            String[] words = searchQuery.toLowerCase(Locale.ROOT).split("\\s+");
            stations = new ArrayList<>();
            for (DataRadioStation station : favouriteManager.listStations) {
                String details = TextUtils.join(" ", new String[]{Objects.toString(station.Name, ""),
                        Objects.toString(station.TagsAll, ""), Objects.toString(station.Country, ""),
                        Objects.toString(station.Language, ""), Objects.toString(station.StreamUrl, "")})
                        .toLowerCase(Locale.ROOT);
                boolean match = true;
                for (String word : words) {
                    if (!details.contains(word)) {
                        match = false;
                        break;
                    }
                }
                if (match) stations.add(station);
            }
        }
        adapter.setStationMovesEnabled(!searching);
        adapter.updateList(this, stations);
        emptyState.setVisibility(stations.isEmpty() ? View.VISIBLE : View.GONE);
        ((TextView) emptyState.findViewById(R.id.emptyStateTitle)).setText(
                searching ? R.string.favorites_no_search_results : R.string.favorites_empty_title);
        ((TextView) emptyState.findViewById(R.id.emptyStateDetail)).setText(
                searching ? R.string.favorites_search_description : R.string.favorites_empty_description);
        ((TextView) emptyState.findViewById(R.id.emptyStateAction)).setText(
                searching ? R.string.clear_station_search : R.string.browse_stations);
    }

    @Override
    public void Search(StationsFilter.SearchStyle style, String query) {
        searchQuery = query.trim();
        RefreshListGui();
    }

    @Override
    public int getSearchHint() {
        return R.string.search_favorites_hint;
    }

    @Override
    public void onSearchChanged(String text) {
        Search(StationsFilter.SearchStyle.ByName, text);
    }

    @Override
    public String getSearchQuery() {
        return searchQuery;
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("favorites_search", searchQuery);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {

        if (savedInstanceState != null) searchQuery = savedInstanceState.getString("favorites_search", "");
        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        favouriteManager = radioDroidApp.getFavouriteManager();
        favouriteManager.addObserver(this);

        // Inflate the layout for this fragment
        View view = inflater.inflate(R.layout.fragment_stations, container, false);
        emptyState = view.findViewById(R.id.emptyState);
        ((TextView) emptyState.findViewById(R.id.emptyStateTitle)).setText(R.string.favorites_empty_title);
        ((TextView) emptyState.findViewById(R.id.emptyStateDetail)).setText(R.string.favorites_empty_description);
        emptyState.findViewById(R.id.emptyStateAction).setOnClickListener(v -> {
            ActivityMain activity = (ActivityMain) requireActivity();
            if (searchQuery.isEmpty()) activity.showStationDirectory();
            else activity.clearStationSearch();
        });
        rvStations = (RecyclerView) view.findViewById(R.id.recyclerViewStations);

        ItemAdapterStation adapter;
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(getContext());
        if (sharedPref.getBoolean("load_icons", false) && sharedPref.getBoolean("icons_only_favorites_style", false)) {
            adapter = new ItemAdapterIconOnlyStation(getActivity(), R.layout.list_item_icon_only_station, StationsFilter.FilterType.LOCAL);
            Context ctx = getContext();
            DisplayMetrics displayMetrics = ctx.getResources().getDisplayMetrics();
            int itemWidth = (int) ctx.getResources().getDimension(R.dimen.regular_style_icon_container_width);
            int noOfColumns = Math.max(1, displayMetrics.widthPixels / itemWidth);
            GridLayoutManager glm = new GridLayoutManager(ctx, noOfColumns);
            rvStations.setAdapter(adapter);
            rvStations.setLayoutManager(glm);
            ((ItemAdapterIconOnlyStation)adapter).enableItemMove(rvStations);
        } else {
            adapter = new ItemAdapterStation(getActivity(), R.layout.list_item_station, StationsFilter.FilterType.LOCAL);
            LinearLayoutManager llm = new LinearLayoutManager(getContext());
            llm.setOrientation(RecyclerView.VERTICAL);

            rvStations.setAdapter(adapter);
            rvStations.setLayoutManager(llm);
            DividerItemDecoration dividerItemDecoration = new DividerItemDecoration(rvStations.getContext(),
                    llm.getOrientation());
            rvStations.addItemDecoration(dividerItemDecoration);
            adapter.enableItemMoveAndRemoval(rvStations);
        }

        adapter.setStationActionsListener(new ItemAdapterStation.StationActionsListener() {
            @Override
            public void onStationClick(DataRadioStation station, int pos) {
                FragmentStarred.this.onStationClick(station);
            }

            @Override
            public void onStationSwiped(final DataRadioStation station) {
                StationActions.removeFromFavourites(requireContext(), getView(), station);
            }

            @Override
            public void onStationMoved(int from, int to) {
                favouriteManager.moveWithoutNotify(from, to);
            }

            @Override
            public void onStationMoveFinished() {
                // We don't want to update RecyclerView during its layout process
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    favouriteManager.Save();
                    favouriteManager.notifyObservers();
                });
            }
        });

        SwipeRefreshLayout swipe = view.findViewById(R.id.swiperefresh);
        swipe.setOnChildScrollUpCallback((layout, child) -> rvStations.canScrollVertically(-1));
        swipe.setOnRefreshListener(() -> {
            favouriteManager.checkDirectory(true);
            swipe.setRefreshing(Boolean.TRUE.equals(favouriteManager.isCheckingDirectory().getValue()));
        });
        favouriteManager.isCheckingDirectory().observe(getViewLifecycleOwner(), swipe::setRefreshing);

        RefreshListGui();

        return view;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        rvStations.setAdapter(null);
        rvStations = null;
        emptyState = null;

        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        favouriteManager = radioDroidApp.getFavouriteManager();
        favouriteManager.deleteObserver(this);
    }

    @Override
    public void update(Observable o, Object arg) {
        RefreshListGui();
    }
}
