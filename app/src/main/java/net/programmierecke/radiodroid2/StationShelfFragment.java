package net.programmierecke.radiodroid2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationActions;
import net.programmierecke.radiodroid2.station.StationArtwork;
import net.programmierecke.radiodroid2.station.SuggestedStations;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Observer;

public final class StationShelfFragment extends FragmentBase {
    private static final int MAX_CARDS = 16;
    private static final String SECTION = "section";
    private RadioDroidApp app;
    private Cards cards;
    private View root;
    private View loading;
    private View retry;
    private View seeAll;
    private TextView empty;
    private boolean failed;
    private final Observer stationsChanged = (source, value) -> {
        View view = root;
        if (view != null) view.post(this::refreshCards);
    };
    private final BroadcastReceiver artworkChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (cards != null) cards.notifyDataSetChanged();
        }
    };

    static StationShelfFragment create(FragmentTabs.Section section, String url) {
        StationShelfFragment fragment = new StationShelfFragment();
        Bundle args = new Bundle();
        args.putString(SECTION, section.name());
        args.putString("url", url);
        fragment.setArguments(args);
        return fragment;
    }

    private FragmentTabs.Section section() {
        return FragmentTabs.Section.valueOf(requireArguments().getString(SECTION));
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle state) {
        return inflater.inflate(R.layout.layout_station_shelf, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle state) {
        super.onViewCreated(view, state);
        app = (RadioDroidApp) requireActivity().getApplication();
        root = view;
        updateShelfPadding();
        loading = view.findViewById(R.id.stationShelfLoading);
        retry = view.findViewById(R.id.stationShelfRetry);
        empty = view.findViewById(R.id.stationShelfEmpty);
        empty.setText(R.string.station_shelf_empty);
        seeAll = view.findViewById(R.id.stationShelfSeeAll);
        FragmentTabs.Section section = section();
        TextView title = view.findViewById(R.id.stationShelfTitle);
        title.setText(section.title);
        seeAll.setContentDescription(getString(R.string.station_shelf_see_all_named, getString(section.title)));
        seeAll.setOnClickListener(button -> ((FragmentTabs) requireParentFragment()).openSection(section));
        retry.setOnClickListener(button -> {
            beginRefresh(true);
            app.refreshOfflineDirectory();
        });

        RecyclerView list = view.findViewById(R.id.stationShelfList);
        list.setContentDescription(getString(section.title));
        list.setLayoutManager(new LinearLayoutManager(requireContext(), RecyclerView.HORIZONTAL, false));
        list.setNestedScrollingEnabled(false);
        cards = new Cards();
        cards.setStateRestorationPolicy(RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        list.setAdapter(cards);
        refreshCards();
        loading.setVisibility(hasUrl() && getUrlResult() == null && !failed ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateShelfPadding();
        if (cards != null) cards.notifyDataSetChanged();
    }

    private void updateShelfPadding() {
        if (root == null) return;
        root.setPaddingRelative(root.getPaddingStart(),
                getResources().getDimensionPixelSize(R.dimen.station_shelf_padding_top),
                root.getPaddingEnd(), getResources().getDimensionPixelSize(R.dimen.station_shelf_padding_bottom));
    }

    @Override
    public void onStart() {
        super.onStart();
        app.getFavouriteManager().addObserver(stationsChanged);
        if (section() == FragmentTabs.Section.RECENT) app.getHistoryManager().addObserver(stationsChanged);
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(artworkChanged,
                new IntentFilter(StationArtwork.ACTION_CHANGED));
        refreshCards();
    }

    @Override
    public void onStop() {
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(artworkChanged);
        app.getFavouriteManager().deleteObserver(stationsChanged);
        app.getHistoryManager().deleteObserver(stationsChanged);
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        if (root != null) ((RecyclerView) root.findViewById(R.id.stationShelfList)).setAdapter(null);
        cards = null;
        root = null;
        loading = null;
        retry = null;
        empty = null;
        seeAll = null;
        super.onDestroyView();
    }

    @Override
    protected boolean showDirectoryProgress() {
        return false;
    }

    void beginRefresh(boolean bypassCache) {
        if (!hasUrl()) return;
        failed = false;
        if (root != null) {
            retry.setVisibility(View.GONE);
            empty.setVisibility(View.GONE);
            loading.setVisibility(View.VISIBLE);
        }
        downloadDirectory(bypassCache, false, false);
    }

    @Override
    protected void DownloadFinished() {
        if (loading != null) loading.setVisibility(View.GONE);
        if (getParentFragment() instanceof FragmentTabs) {
            ((FragmentTabs) getParentFragment()).shelfRefreshFinished(this);
        }
    }

    @Override
    protected void RefreshListGui() {
        failed = false;
        refreshCards();
    }

    @Override
    protected void onDirectoryLoadFailed() {
        failed = true;
        refreshCards();
    }

    private void refreshCards() {
        if (cards == null || !isAdded()) return;
        boolean recent = section() == FragmentTabs.Section.RECENT;
        List<DataRadioStation> stations = switch (section()) {
            case RECENT -> app.getHistoryManager().getList();
            case SUGGESTED -> SuggestedStations.list();
            default -> DataRadioStation.DecodeJson(getUrlResult());
        };
        boolean showBroken = PreferenceManager.getDefaultSharedPreferences(requireContext())
                .getBoolean("show_broken", false);
        List<DataRadioStation> visible = new ArrayList<>();
        for (DataRadioStation station : stations) {
            if (recent || showBroken || station.Working) visible.add(station);
            if (visible.size() >= MAX_CARDS) break;
        }
        cards.update(visible);
        if (recent && root.getParent() instanceof View) {
            ((View) root.getParent()).setVisibility(visible.isEmpty() ? View.GONE : View.VISIBLE);
        }
        seeAll.setVisibility(visible.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        retry.setVisibility(failed ? View.VISIBLE : View.GONE);
        empty.setVisibility(!recent && getUrlResult() != null && visible.isEmpty() && !failed
                ? View.VISIBLE : View.GONE);
    }

    private final class Cards extends RecyclerView.Adapter<Card> {
        private List<DataRadioStation> stations = Collections.emptyList();

        void update(List<DataRadioStation> list) {
            stations = list;
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount() {
            return stations.size();
        }

        @NonNull
        @Override
        public Card onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new Card(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.list_item_station_shelf, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Card card, int position) {
            DataRadioStation station = stations.get(position);
            int width = getResources().getDimensionPixelSize(R.dimen.station_shelf_card_width);
            ViewGroup.LayoutParams cardSize = card.itemView.getLayoutParams();
            if (cardSize.width != width) {
                cardSize.width = width;
                card.itemView.setLayoutParams(cardSize);
            }
            int artworkHeight = getResources().getDimensionPixelSize(R.dimen.station_shelf_artwork_height);
            ViewGroup.LayoutParams artworkSize = card.artworkArea.getLayoutParams();
            if (artworkSize.height != artworkHeight) {
                artworkSize.height = artworkHeight;
                card.artworkArea.setLayoutParams(artworkSize);
            }
            card.name.setText(station.Name);
            StationArtwork.bind(card.artwork, station, 108);
            card.itemView.setContentDescription(getString(R.string.station_shelf_play, station.Name));
            card.itemView.setOnClickListener(view -> {
                StationSaveManager queue = StationSaveManager.playbackSnapshot(requireContext(), stations);
                Utils.showPlaySelection(app, station.forQueue(queue), requireActivity().getSupportFragmentManager());
            });
            card.itemView.setOnLongClickListener(view -> {
                StationActions.showWebLinks(requireActivity(), station);
                return true;
            });

            boolean favourite = app.getFavouriteManager().has(station.StationUuid);
            card.favorite.setImageResource(favourite ? R.drawable.ic_star_24dp : R.drawable.ic_star_border_24dp);
            card.favorite.setContentDescription(getString(favourite ? R.string.detail_unstar : R.string.detail_star));
            card.favorite.setOnClickListener(view -> {
                if (app.getFavouriteManager().has(station.StationUuid)) {
                    StationActions.removeFromFavourites(requireContext(), view, station);
                } else {
                    StationActions.markAsFavourite(requireContext(), station);
                }
            });
        }
    }

    private static final class Card extends RecyclerView.ViewHolder {
        final View artworkArea;
        final ImageView artwork;
        final TextView name;
        final ImageButton favorite;

        Card(View view) {
            super(view);
            artworkArea = view.findViewById(R.id.stationShelfArtworkArea);
            artwork = view.findViewById(R.id.stationShelfArtwork);
            name = view.findViewById(R.id.stationShelfName);
            favorite = view.findViewById(R.id.stationShelfFavorite);
        }
    }
}
