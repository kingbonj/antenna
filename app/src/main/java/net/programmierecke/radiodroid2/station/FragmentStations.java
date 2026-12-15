package net.programmierecke.radiodroid2.station;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.button.MaterialButton;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.BuildConfig;
import net.programmierecke.radiodroid2.FragmentBase;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioBrowserDirectory;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.StationSaveManager;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.interfaces.IFragmentSearchable;
import net.programmierecke.radiodroid2.utils.CustomFilter;

import java.util.ArrayList;
import java.util.List;

public class FragmentStations extends FragmentBase implements IFragmentSearchable {
    private static final String TAG = "FragmentStations";

    public static final String KEY_SEARCH_ENABLED = "SEARCH_ENABLED";
    public static final String KEY_SUGGESTED = "SUGGESTED";

    private RecyclerView rvStations;
    private ViewGroup layoutError;
    private MaterialButton btnRetry;
    private SwipeRefreshLayout swipeRefreshLayout;

    private SharedPreferences sharedPref;

    private boolean searchEnabled = false;

    private StationsFilter stationsFilter;
    private StationsFilter.SearchStyle lastSearchStyle = StationsFilter.SearchStyle.ByName;
    private String lastQuery = "";
    private DirectoryFilters filters = DirectoryFilters.EMPTY;

    void onStationClick(DataRadioStation theStation, int pos) {
        RadioDroidApp radioDroidApp = (RadioDroidApp) getActivity().getApplication();
        ItemAdapterStation adapter = (ItemAdapterStation) rvStations.getAdapter();
        StationSaveManager queue = StationSaveManager.playbackSnapshot(requireContext(), adapter.getVisibleStations());
        Utils.showPlaySelection(radioDroidApp, theStation.forQueue(queue), getActivity().getSupportFragmentManager());
    }

    @Override
    protected void RefreshListGui() {
        if (rvStations == null || !hasUrl()) {
            return;
        }

        if (BuildConfig.DEBUG) Log.d(TAG, "refreshing the stations list.");

        Context ctx = getContext();
        if (sharedPref == null) {
            sharedPref = PreferenceManager.getDefaultSharedPreferences(ctx);
        }

        boolean show_broken = sharedPref.getBoolean("show_broken", false);

        ArrayList<DataRadioStation> filteredStationsList = new ArrayList<>();
        List<DataRadioStation> radioStations = DataRadioStation.DecodeJson(getUrlResult());

        if (BuildConfig.DEBUG) Log.d(TAG, "station count:" + radioStations.size());

        for (DataRadioStation station : radioStations) {
            if (show_broken || station.Working) {
                filteredStationsList.add(station);
            }
        }

        ItemAdapterStation adapter = (ItemAdapterStation) rvStations.getAdapter();
        if (adapter != null) {
            adapter.updateList(null, filteredStationsList);
        }
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        Log.d("STATIONS","onCreateView()");
        Bundle bundle = getArguments();
        if (bundle != null) {
            searchEnabled = bundle.getBoolean(KEY_SEARCH_ENABLED, false);
        }

        // Inflate the layout for this fragment
        View view = inflater.inflate(R.layout.fragment_stations_remote, container, false);
        rvStations = (RecyclerView) view.findViewById(R.id.recyclerViewStations);
        layoutError = view.findViewById(R.id.layoutError);
        btnRetry = view.findViewById(R.id.btnRefresh);

        ItemAdapterStation adapter = new ItemAdapterStation(getActivity(), R.layout.list_item_station, StationsFilter.FilterType.GLOBAL);
        adapter.setStationActionsListener(new ItemAdapterStation.StationActionsListener() {
            @Override
            public void onStationClick(DataRadioStation station, int pos) {
                FragmentStations.this.onStationClick(station, pos);
            }

            @Override
            public void onStationSwiped(DataRadioStation station) {
            }

            @Override
            public void onStationMoved(int from, int to) {
            }

            @Override
            public void onStationMoveFinished() {
            }
        });

        if (searchEnabled) {
            stationsFilter = adapter.getFilter();

            stationsFilter.setDelayer(new CustomFilter.Delayer() {
                private int previousLength = 0;

                public long getPostingDelay(CharSequence constraint) {
                    if (constraint == null) {
                        return 0;
                    }

                    long delay = 300;
                    if (constraint.length() < previousLength) {
                        delay = 500;
                    }
                    previousLength = constraint.length();

                    return delay;
                }
            });

            adapter.setFilterListener(searchStatus -> {
                if (getView() != view) {
                    return;
                }
                boolean failed = searchStatus == StationsFilter.SearchStatus.ERROR;
                boolean empty = adapter.getItemCount() == 0;
                layoutError.setVisibility(failed || empty ? View.VISIBLE : View.GONE);
                ((android.widget.TextView) layoutError.findViewById(R.id.textError))
                        .setText(failed ? R.string.error_list_update : R.string.search_no_stations);
                btnRetry.setVisibility(failed ? View.VISIBLE : View.GONE);
                RadioBrowserDirectory.Source source = null;
                if (searchStatus == StationsFilter.SearchStatus.SAVED) {
                    source = RadioBrowserDirectory.Source.SAVED;
                } else if (searchStatus == StationsFilter.SearchStatus.BACKUP) {
                    source = RadioBrowserDirectory.Source.BACKUP;
                }
                showDirectorySource(view, source);
                LocalBroadcastManager.getInstance(getContext()).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
                swipeRefreshLayout.setRefreshing(false);
            });

            btnRetry.setOnClickListener(v -> search(true));
        }

        LinearLayoutManager llm = new LinearLayoutManager(getContext());
        llm.setOrientation(LinearLayoutManager.VERTICAL);

        rvStations.setLayoutManager(llm);
        rvStations.setAdapter(adapter);

        DividerItemDecoration dividerItemDecoration = new DividerItemDecoration(rvStations.getContext(),
                llm.getOrientation());
        rvStations.addItemDecoration(dividerItemDecoration);

        swipeRefreshLayout = (SwipeRefreshLayout) view.findViewById(R.id.swiperefresh);
        if (bundle != null && bundle.getBoolean(KEY_SUGGESTED)) {
            swipeRefreshLayout.setEnabled(false);
            adapter.updateList(null, SuggestedStations.list());
        }
        swipeRefreshLayout.setOnChildScrollUpCallback((layout, child) -> rvStations.canScrollVertically(-1));
        swipeRefreshLayout.setOnRefreshListener(
                () -> {
                    if (hasUrl()) {
                        DownloadUrl(true, false);
                    } else if (searchEnabled) {
                        search(true);
                    }
                }
        );

        RefreshListGui();

        if (lastQuery != null && stationsFilter != null){
            search(false);
        }

        return view;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        rvStations.setAdapter(null);
        rvStations = null;
    }

    @Override
    public void Search(StationsFilter.SearchStyle searchStyle, String query) {
        lastQuery = query;
        lastSearchStyle = searchStyle;
        filters = DirectoryFilters.EMPTY;
        search(false);
    }

    public void searchWithFilters(String query, DirectoryFilters filters) {
        lastQuery = query;
        lastSearchStyle = StationsFilter.SearchStyle.ByName;
        this.filters = filters;
        search(false);
    }

    private void search(boolean force) {
        if (rvStations != null && searchEnabled) {
            if (!TextUtils.isEmpty(lastQuery) || !filters.isEmpty()) {
                LocalBroadcastManager.getInstance(getContext()).sendBroadcast(new Intent(ActivityMain.ACTION_SHOW_LOADING));
            }

            if (filters.isEmpty()) stationsFilter.search(lastSearchStyle, lastQuery, force);
            else stationsFilter.search(lastQuery, filters, force);
            if (force) {
                RadioDroidApp app = (RadioDroidApp) requireContext().getApplicationContext();
                app.refreshOfflineDirectory();
            }
        }
    }

    @Override
    protected void DownloadFinished() {
        if (swipeRefreshLayout != null) {
            swipeRefreshLayout.setRefreshing(false);
        }
    }
}
