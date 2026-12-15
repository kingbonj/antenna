package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Bundle;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import net.programmierecke.radiodroid2.interfaces.IFragmentRefreshable;
import net.programmierecke.radiodroid2.interfaces.IFragmentSearchable;
import net.programmierecke.radiodroid2.station.DirectoryFilters;
import net.programmierecke.radiodroid2.station.FragmentStations;
import net.programmierecke.radiodroid2.station.StationsFilter;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class FragmentTabs extends Fragment implements IFragmentRefreshable, ToolbarSearch, IFragmentSearchable {
    enum Section {
        RECENT(R.id.stationShelfRecent, R.string.station_shelf_recent, null),
        POPULAR(R.id.stationShelfPopular, R.string.discovery_popular, "json/stations/topclick/100"),
        LOCAL(R.id.stationShelfLocal, R.string.action_local, null),
        SUGGESTED(R.id.stationShelfSuggested, R.string.station_shelf_suggested, null),
        TOP_RATED(R.id.stationShelfTopRated, R.string.discovery_top_rated, "json/stations/topvote/100"),
        CHANGED(R.id.stationShelfChanged, R.string.discovery_recent_changes, "json/stations/lastchange/100"),
        LISTENERS(R.id.stationShelfListeners, R.string.station_shelf_listeners, "json/stations/lastclick/100");

        final int container;
        final int title;
        final String url;

        Section(int container, int title, @Nullable String url) {
            this.container = container;
            this.title = title;
            this.url = url;
        }
    }

    private static final StationsFilter.SearchStyle[] FILTER_ORDER = {
            StationsFilter.SearchStyle.ByCountryCodeExact,
            StationsFilter.SearchStyle.ByLanguageExact,
            StationsFilter.SearchStyle.ByTagExact
    };
    private final EnumMap<StationsFilter.SearchStyle, String> selectedFilters =
            new EnumMap<>(StationsFilter.SearchStyle.class);
    private final EnumMap<StationsFilter.SearchStyle, String> filterLabels =
            new EnumMap<>(StationsFilter.SearchStyle.class);
    private final Set<StationShelfFragment> pending = new HashSet<>();

    private SwipeRefreshLayout shelves;
    private NestedScrollView shelfScroll;
    private LinearLayout shelfSections;
    private View filterStrip;
    private boolean pairedRows;
    private View detailContainer;
    private View selectionBar;
    private TextView selection;
    private TextView clearFilters;
    private String localUrl;
    private String lastSearchQuery = "";
    private boolean showingResults;
    private StationsFilter.SearchStyle category;
    private Section expandedSection;

    public FragmentTabs() {
        super(R.layout.layout_tabs);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        localUrl = findLocalUrl();
        if (savedInstanceState == null) return;
        lastSearchQuery = savedInstanceState.getString("discovery_query", "");
        showingResults = savedInstanceState.getBoolean("discovery_results");
        String savedCategory = savedInstanceState.getString("discovery_category");
        if (savedCategory != null) category = StationsFilter.SearchStyle.valueOf(savedCategory);
        String savedSection = savedInstanceState.getString("discovery_section");
        if (savedSection != null) expandedSection = Section.valueOf(savedSection);
        for (StationsFilter.SearchStyle style : FILTER_ORDER) {
            String value = savedInstanceState.getString("filter_value_" + style.name());
            if (value != null) {
                selectedFilters.put(style, value);
                filterLabels.put(style, savedInstanceState.getString("filter_label_" + style.name(), value));
            }
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        shelves = view.findViewById(R.id.stationShelfRefresh);
        shelfScroll = view.findViewById(R.id.stationShelfScroll);
        shelfSections = view.findViewById(R.id.stationShelfSections);
        filterStrip = view.findViewById(R.id.discoveryFilters);
        pairedRows = false;
        detailContainer = view.findViewById(R.id.stationDiscoveryDetail);
        selectionBar = view.findViewById(R.id.discoveryContext);
        selection = view.findViewById(R.id.discoverySelection);
        clearFilters = view.findViewById(R.id.clearDiscoveryFilters);
        shelves.setOnChildScrollUpCallback((layout, child) -> shelfScroll.canScrollVertically(-1));
        shelves.setOnRefreshListener(this::refreshShelves);
        clearFilters.setOnClickListener(button -> clearDisplayedFilters());
        view.findViewById(R.id.discoveryBack).setOnClickListener(button -> {
            ((ActivityMain) requireActivity()).finishSearchInput();
            closeDiscoveryDetail();
        });
        view.findViewById(R.id.filterCountry).setOnClickListener(button -> showFilter(FILTER_ORDER[0]));
        view.findViewById(R.id.filterLanguage).setOnClickListener(button -> showFilter(FILTER_ORDER[1]));
        view.findViewById(R.id.filterGenre).setOnClickListener(button -> showFilter(FILTER_ORDER[2]));

        FragmentManager fm = getChildFragmentManager();
        FragmentTransaction setup = fm.beginTransaction().setReorderingAllowed(true);
        for (Section section : Section.values()) {
            String url = section == Section.LOCAL ? localUrl : section.url;
            Fragment current = fm.findFragmentById(section.container);
            if (section == Section.LOCAL && url == null) {
                if (current != null) setup.remove(current);
                view.findViewById(section.container).setVisibility(View.GONE);
            } else if (current == null) {
                setup.add(section.container, StationShelfFragment.create(section, url));
            }
        }
        if (!setup.isEmpty()) setup.commitNow();
        applyShelfLayout();
        updateDetail();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyShelfLayout();
        requireActivity().invalidateOptionsMenu();
    }

    private boolean landscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    void showFilterMenu() {
        CharSequence[] labels = new CharSequence[FILTER_ORDER.length + 1];
        labels[0] = getString(R.string.discovery_all_stations);
        for (int i = 0; i < FILTER_ORDER.length; i++) {
            StationsFilter.SearchStyle style = FILTER_ORDER[i];
            String label = getString(filterName(style));
            String value = filterLabels.get(style);
            labels[i + 1] = value == null ? label : getString(R.string.discovery_filter_selection, label, value);
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.station_discovery_filters)
                .setItems(labels, (dialog, index) -> {
                    if (index == 0) {
                        category = null;
                        expandedSection = null;
                        clearDisplayedFilters();
                    } else {
                        showFilter(FILTER_ORDER[index - 1]);
                    }
                })
                .show();
    }

    private void applyShelfLayout() {
        if (shelfSections == null) return;
        filterStrip.setVisibility(View.GONE);
        boolean pair = landscape() && getResources().getConfiguration().screenWidthDp >= 600;
        if (pairedRows == pair) return;

        ArrayList<View> containers = new ArrayList<>();
        View anchor = null;
        for (Section section : Section.values()) {
            View container = shelfSections.findViewById(section.container);
            containers.add(container);
            View row = pairedRows ? (View) container.getParent() : container;
            if (anchor == null && container.getVisibility() == View.VISIBLE && row.getBottom() > shelfScroll.getScrollY()) {
                anchor = container;
            }
        }
        for (View container : containers) ((ViewGroup) container.getParent()).removeView(container);
        shelfSections.removeAllViews();
        pairedRows = pair;

        LinearLayout row = null;
        for (int i = 0; i < containers.size(); i++) {
            View container = containers.get(i);
            if (!pair) {
                shelfSections.addView(container, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            } else {
                if (i % 2 == 0) {
                    row = new LinearLayout(requireContext());
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    shelfSections.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                }
                row.addView(container, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
        }
        if (anchor != null) {
            View target = pair ? (View) anchor.getParent() : anchor;
            NestedScrollView scroll = shelfScroll;
            scroll.post(() -> {
                if (shelfScroll == scroll) scroll.scrollTo(0, target.getTop());
            });
        }
    }

    @Override
    public void onDestroyView() {
        pending.clear();
        shelves = null;
        shelfScroll = null;
        shelfSections = null;
        pairedRows = false;
        filterStrip = null;
        detailContainer = null;
        selectionBar = null;
        selection = null;
        clearFilters = null;
        super.onDestroyView();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("discovery_query", lastSearchQuery);
        state.putBoolean("discovery_results", showingResults);
        if (category != null) state.putString("discovery_category", category.name());
        if (expandedSection != null) state.putString("discovery_section", expandedSection.name());
        for (StationsFilter.SearchStyle style : FILTER_ORDER) {
            state.putString("filter_value_" + style.name(), selectedFilters.get(style));
            state.putString("filter_label_" + style.name(), filterLabels.get(style));
        }
    }

    @Nullable
    private String findLocalUrl() {
        TelephonyManager phone = (TelephonyManager) requireContext().getSystemService(Context.TELEPHONY_SERVICE);
        String[] codes = {
                phone == null ? null : phone.getNetworkCountryIso(),
                phone == null ? null : phone.getSimCountryIso(),
                getResources().getConfiguration().getLocales().get(0).getCountry()
        };
        for (String code : codes) {
            if (code != null && code.length() == 2) {
                return "json/stations/bycountrycodeexact/" + code.toUpperCase(Locale.ROOT)
                        + "?order=clickcount&reverse=true";
            }
        }
        return null;
    }

    void openSection(Section section) {
        if (section == Section.RECENT) {
            ((ActivityMain) requireActivity()).openPage(new FragmentHistory());
            return;
        }
        expandedSection = section;
        category = null;
        showingResults = false;
        updateDetail();
    }

    private void showFilter(StationsFilter.SearchStyle style) {
        ((ActivityMain) requireActivity()).finishSearchInput();
        expandedSection = null;
        category = style;
        updateDetail();
    }

    void selectCategory(StationsFilter.SearchStyle style, String query, String title) {
        selectedFilters.put(style, query);
        filterLabels.put(style, title);
        startSearch();
    }

    private void clearDisplayedFilters() {
        if (category == null) {
            selectedFilters.clear();
            filterLabels.clear();
        } else {
            selectedFilters.remove(category);
            filterLabels.remove(category);
        }
        startSearch();
    }

    @Override
    public void Search(StationsFilter.SearchStyle style, String query) {
        if (style == StationsFilter.SearchStyle.ByName) {
            lastSearchQuery = query.trim();
            startSearch();
        } else {
            selectCategory(style, query, query);
        }
    }

    @Override
    public int getSearchHint() {
        return R.string.search_stations_hint;
    }

    @Override
    public void onSearchChanged(String text) {
        Search(StationsFilter.SearchStyle.ByName, text);
    }

    @Override
    public String getSearchQuery() {
        return lastSearchQuery;
    }

    private boolean hasSearch() {
        return !lastSearchQuery.isEmpty() || !selectedFilters.isEmpty();
    }

    private void startSearch() {
        category = null;
        expandedSection = null;
        showingResults = hasSearch();
        updateDetail();
    }

    boolean closeDiscoveryDetail() {
        if (category == null && expandedSection == null && !showingResults) return false;
        boolean wasCategory = category != null;
        boolean wasResults = showingResults && !wasCategory;
        category = null;
        expandedSection = null;
        showingResults = wasCategory && hasSearch();
        if (wasResults) {
            lastSearchQuery = "";
            selectedFilters.clear();
            filterLabels.clear();
            ((ActivityMain) requireActivity()).clearStationSearch();
        }
        updateDetail();
        return true;
    }

    private void updateDetail() {
        if (detailContainer == null) return;
        FragmentManager fm = getChildFragmentManager();
        if (fm.isStateSaved()) return;
        boolean showDetail = category != null || expandedSection != null || showingResults;
        detailContainer.setVisibility(showDetail ? View.VISIBLE : View.GONE);
        shelves.setVisibility(showDetail ? View.GONE : View.VISIBLE);
        selectionBar.setVisibility(showDetail ? View.VISIBLE : View.GONE);

        Fragment current = fm.findFragmentById(R.id.stationDiscoveryDetail);
        if (!showDetail) {
            if (current != null) fm.beginTransaction().remove(current).commitNow();
            return;
        }

        String tag;
        Bundle args = new Bundle();
        Fragment desired;
        if (category != null) {
            tag = category.name();
            desired = new FragmentCategories();
            args.putString(FragmentCategories.ARG_FILTER, tag);
            args.putString("url", categoryUrl());
            selection.setText(categoryTitle());
        } else if (expandedSection != null) {
            tag = expandedSection.name();
            desired = new FragmentStations();
            args.putString("url", expandedSection == Section.LOCAL ? localUrl : expandedSection.url);
            args.putBoolean(FragmentStations.KEY_SUGGESTED, expandedSection == Section.SUGGESTED);
            selection.setText(expandedSection.title);
        } else {
            tag = "station_search";
            desired = new FragmentStations();
            args.putBoolean(FragmentStations.KEY_SEARCH_ENABLED, true);
            ArrayList<String> labels = new ArrayList<>();
            for (StationsFilter.SearchStyle style : FILTER_ORDER) {
                if (filterLabels.containsKey(style)) {
                    labels.add(getString(R.string.discovery_filter_selection, getString(filterName(style)),
                            filterLabels.get(style)));
                }
            }
            selection.setText(labels.isEmpty() ? getString(R.string.station_search_results) : TextUtils.join("\n", labels));
        }
        if (current == null || !tag.equals(current.getTag())) {
            desired.setArguments(args);
            fm.beginTransaction().setReorderingAllowed(true)
                    .replace(R.id.stationDiscoveryDetail, desired, tag).commitNow();
            current = desired;
        }
        if (showingResults && category == null && expandedSection == null) {
            DirectoryFilters filters = new DirectoryFilters(
                    selectedFilters.get(FILTER_ORDER[0]),
                    selectedFilters.get(FILTER_ORDER[1]),
                    selectedFilters.get(FILTER_ORDER[2]));
            ((FragmentStations) current).searchWithFilters(lastSearchQuery, filters);
        }

        boolean canClear = category != null ? selectedFilters.containsKey(category)
                : showingResults && !selectedFilters.isEmpty();
        clearFilters.setVisibility(canClear ? View.VISIBLE : View.GONE);
        if (canClear) clearFilters.setText(category == null ? getString(R.string.clear_discovery_filters)
                : getString(R.string.clear_discovery_filter, getString(filterName(category))));
    }

    private String categoryUrl() {
        if (category == FILTER_ORDER[0]) return "json/countrycodes";
        if (category == FILTER_ORDER[1]) return "json/languages";
        return "json/tags";
    }

    private int categoryTitle() {
        if (category == FILTER_ORDER[0]) return R.string.discovery_choose_country;
        if (category == FILTER_ORDER[1]) return R.string.discovery_choose_language;
        return R.string.discovery_choose_genre;
    }

    private int filterName(StationsFilter.SearchStyle style) {
        if (style == FILTER_ORDER[0]) return R.string.discovery_country;
        if (style == FILTER_ORDER[1]) return R.string.discovery_language;
        return R.string.discovery_genre;
    }

    @Override
    public void Refresh() {
        if (shelves == null) return;
        Fragment detail = getChildFragmentManager().findFragmentById(R.id.stationDiscoveryDetail);
        if (detail instanceof FragmentBase) {
            ((FragmentBase) detail).DownloadUrl(true);
        } else {
            refreshShelves();
        }
    }

    private void refreshShelves() {
        pending.clear();
        for (Section section : Section.values()) {
            if (section == Section.RECENT || section == Section.SUGGESTED) continue;
            Fragment row = getChildFragmentManager().findFragmentById(section.container);
            if (row instanceof StationShelfFragment) {
                StationShelfFragment shelf = (StationShelfFragment) row;
                pending.add(shelf);
                shelf.beginRefresh(true);
            }
        }
        shelves.setRefreshing(!pending.isEmpty());
        ((RadioDroidApp) requireActivity().getApplication()).refreshOfflineDirectory();
    }

    void shelfRefreshFinished(StationShelfFragment shelf) {
        if (pending.remove(shelf) && pending.isEmpty() && shelves != null) shelves.setRefreshing(false);
    }
}
