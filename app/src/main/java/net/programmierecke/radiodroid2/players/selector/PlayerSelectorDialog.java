package net.programmierecke.radiodroid2.players.selector;


import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import net.programmierecke.radiodroid2.ActivityMain;
import net.programmierecke.radiodroid2.CastHandler;
import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.players.dlna.DlnaRenderer;
import net.programmierecke.radiodroid2.players.mpd.MPDClient;
import net.programmierecke.radiodroid2.players.mpd.MPDServerData;
import net.programmierecke.radiodroid2.players.mpd.MPDServersRepository;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.io.IOException;
import java.util.List;
import java.util.ArrayList;

import static net.programmierecke.radiodroid2.Utils.parseIntWithDefault;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PlayerSelectorDialog extends BottomSheetDialogFragment {

    public static final String FRAGMENT_TAG = "mpd_servers_dialog_fragment";

    private MPDClient mpdClient;
    private DataRadioStation stationToPlay;

    public static class Selection extends ViewModel {
        private DataRadioStation station;
    }

    private BroadcastReceiver updateUIReceiver;

    private RecyclerView recyclerViewServers;
    private PlayerSelectorAdapter playerSelectorAdapter;

    private MPDServersRepository serversRepository;

    private Button btnEnableMPD;
    private Button btnAddMPDServer;
    private Button findDlna;
    private TextView scanStatus;
    private TextView castStatus;
    private CastHandler cast;
    private MediaRouter router;
    private MediaRouteSelector castSelector;
    private boolean castScanning;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable finishCastScan = () -> {
        castScanning = false;
        updateCastRoutes();
    };
    private final MediaRouter.Callback routeChanges = new MediaRouter.Callback() {
        @Override public void onRouteAdded(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route) { updateCastRoutes(); }
        @Override public void onRouteChanged(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route) { updateCastRoutes(); }
        @Override public void onRouteRemoved(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route) { updateCastRoutes(); }
        @Override public void onRouteSelected(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route, int reason) { updateCastRoutes(); }
        @Override public void onRouteUnselected(@NonNull MediaRouter router, @NonNull MediaRouter.RouteInfo route, int reason) { updateCastRoutes(); }
    };
    private AsyncTask<Void, Void, List<DlnaRenderer>> scan;

    public static PlayerSelectorDialog forStation(@Nullable DataRadioStation station) {
        PlayerSelectorDialog dialog = new PlayerSelectorDialog();
        Bundle args = new Bundle();
        args.putParcelable("station", station);
        dialog.setArguments(args);
        return dialog;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Selection selection = new ViewModelProvider(this).get(Selection.class);
        if (selection.station == null) selection.station = requireArguments().getParcelable("station");
        stationToPlay = selection.station;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.dialog_mpd_servers, container, false);

        RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
        mpdClient = radioDroidApp.getMpdClient();
        serversRepository = mpdClient.getMpdServersRepository();

        recyclerViewServers = view.findViewById(R.id.recyclerViewMPDServers);
        recyclerViewServers.setLayoutManager(new LinearLayoutManager(requireContext()));

        playerSelectorAdapter = new PlayerSelectorAdapter(requireContext(), stationToPlay);
        playerSelectorAdapter.setActionListener(new PlayerSelectorAdapter.ActionListener() {
            @Override
            public void editServer(@NonNull MPDServerData mpdServerData) {
                editOrAddServer(new MPDServerData(mpdServerData));
            }

            @Override
            public void removeServer(@NonNull MPDServerData mpdServerData) {
                serversRepository.removeServer(mpdServerData);
            }
        });
        recyclerViewServers.setAdapter(playerSelectorAdapter);

        btnEnableMPD = view.findViewById(R.id.btnEnableMPD);
        btnAddMPDServer = view.findViewById(R.id.btnAddMPDServer);
        findDlna = view.findViewById(R.id.btnFindDlna);
        scanStatus = view.findViewById(R.id.dlnaScanStatus);
        castStatus = view.findViewById(R.id.outputCastStatus);
        cast = radioDroidApp.getCastHandler();
        router = MediaRouter.getInstance(requireContext());
        findDlna.setOnClickListener(button ->
                ((ActivityMain) requireActivity()).withLocalNetworkAccess(() -> {
                    if (getView() == view) {
                        if (mpdClient.isMpdEnabled()) mpdClient.enableAutoUpdate();
                        startScan(radioDroidApp);
                        startCastDiscovery();
                    }
                }));

        btnEnableMPD.setOnClickListener(view12 -> {
            if (mpdClient.isMpdEnabled()) {
                AudioOutputs.stopActiveMpd(requireContext());
                mpdClient.setMPDEnabled(false);
                updateEnableMpdButton();
            } else {
                ((ActivityMain) requireActivity()).withLocalNetworkAccess(() -> {
                    if (getView() != null) {
                        mpdClient.setMPDEnabled(true);
                        mpdClient.enableAutoUpdate();
                        updateEnableMpdButton();
                    }
                });
            }
        });

        btnAddMPDServer.setOnClickListener(view1 -> editOrAddServer(null));


        LiveData<List<MPDServerData>> servers = serversRepository.getAllServers();
        servers.observe(getViewLifecycleOwner(), mpdServers -> {
            playerSelectorAdapter.setEntries(mpdServers);
            AudioOutputs.updateMpdStatus(mpdServers);
        });
        TextView activeDevice = view.findViewById(R.id.outputActiveDevice);
        TextView transferStatus = view.findViewById(R.id.outputTransferStatus);
        AudioOutputs.observe().observe(getViewLifecycleOwner(), output -> {
            activeDevice.setText(getString(R.string.output_active, AudioOutputs.activeName(requireContext())));
            String message = output.getConnectingTo() != null
                    ? getString(R.string.output_connecting_to, output.getConnectingTo())
                    : output.getFailedDevice() != null
                    ? getString(R.string.output_device_failed, output.getFailedDevice()) : null;
            transferStatus.setText(message);
            transferStatus.setVisibility(message == null ? View.GONE : View.VISIBLE);
            playerSelectorAdapter.notifyRadioDroidPlaybackStateChanged();
        });

        updateUIReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (PlayerService.PLAYER_SERVICE_STATE_CHANGE.equals(intent.getAction())) {
                    playerSelectorAdapter.notifyRadioDroidPlaybackStateChanged();
                } else if (AudioOutputs.ACTION_DEVICES_CHANGED.equals(intent.getAction())) {
                    attachCastDiscovery();
                }
            }
        };

        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (Utils.hasLocalNetworkAccess(requireContext())) {
            startScan((RadioDroidApp) requireActivity().getApplication());
        }
    }

    @Override
    public void onDestroyView() {
        stopCastDiscovery();
        if (scan != null) {
            scan.cancel(true);
            scan = null;
        }
        super.onDestroyView();
    }

    private void startCastDiscovery() {
        if (!cast.isReal() || !Utils.hasLocalNetworkAccess(requireContext())) return;
        cast.onCreate(requireContext());
        castScanning = true;
        handler.removeCallbacks(finishCastScan);
        handler.postDelayed(finishCastScan, 4500);
        attachCastDiscovery();
    }

    private void attachCastDiscovery() {
        if (!isResumed() || getView() == null) return;
        MediaRouteSelector selector = cast.getRouteSelector();
        if (selector != null && !selector.equals(castSelector)) {
            router.removeCallback(routeChanges);
            castSelector = selector;
            router.addCallback(selector, routeChanges, MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN);
        }
        updateCastRoutes();
    }

    private void updateCastRoutes() {
        if (getView() == null || !cast.isReal()) return;
        List<MediaRouter.RouteInfo> routes = new ArrayList<>();
        if (castSelector != null) {
            for (MediaRouter.RouteInfo route : router.getRoutes()) {
                if (route.isEnabled() && route != router.getDefaultRoute()
                        && route.getPlaybackType() == MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE
                        && route.matchesSelector(castSelector)) {
                    routes.add(route);
                }
            }
        }
        playerSelectorAdapter.setCastRoutes(routes);
        boolean showStatus = routes.isEmpty() && Utils.hasLocalNetworkAccess(requireContext());
        castStatus.setVisibility(showStatus ? View.VISIBLE : View.GONE);
        if (showStatus) castStatus.setText(castScanning || cast.isInitializing() ? R.string.output_cast_searching
                : castSelector == null ? R.string.output_cast_unavailable : R.string.output_cast_empty);
    }

    private void stopCastDiscovery() {
        handler.removeCallbacks(finishCastScan);
        if (router != null) router.removeCallback(routeChanges);
        castSelector = null;
        castScanning = false;
    }

    private void startScan(RadioDroidApp app) {
        if (scan != null) return;
        findDlna.setEnabled(false);
        scanStatus.setText(R.string.dlna_scanning);
        scan = new AsyncTask<Void, Void, List<DlnaRenderer>>() {
            @Override
            protected List<DlnaRenderer> doInBackground(Void... ignored) {
                try {
                    return app.getDlnaDiscovery().scan(app);
                } catch (IOException | SecurityException e) {
                    return null;
                }
            }

            @Override
            protected void onPostExecute(List<DlnaRenderer> results) {
                scan = null;
                findDlna.setEnabled(true);
                if (results == null) {
                    scanStatus.setText(R.string.dlna_discovery_failed);
                } else {
                    playerSelectorAdapter.setDlnaRenderers(results);
                    if (results.isEmpty()) scanStatus.setText(R.string.dlna_no_devices);
                    else if (stationToPlay == null) scanStatus.setText(R.string.dlna_choose_station);
                    else scanStatus.setText("");
                }
            }
        }.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
    }


    @Override
    public void onResume() {
        super.onResume();

        if (mpdClient.isMpdEnabled() && Utils.hasLocalNetworkAccess(requireContext())) {
            mpdClient.enableAutoUpdate();
        }

        IntentFilter filter = new IntentFilter();
        filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        filter.addAction(AudioOutputs.ACTION_DEVICES_CHANGED);
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(updateUIReceiver, filter);
        startCastDiscovery();

        updateEnableMpdButton();
    }

    @Override
    public void onPause() {
        stopCastDiscovery();
        super.onPause();

        mpdClient.disableAutoUpdate();
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(updateUIReceiver);
    }

    private void updateEnableMpdButton() {
        if (mpdClient.isMpdEnabled()) {
            btnEnableMPD.setText(R.string.action_disable_mpd);
        } else {
            btnEnableMPD.setText(R.string.action_enable_mpd);
        }
    }

    private void editOrAddServer(final @Nullable MPDServerData server) {
        LayoutInflater inflater = getLayoutInflater();
        View server_view = inflater.inflate(R.layout.layout_server_alert, null);
        final EditText editName = server_view.findViewById(R.id.mpd_server_name);
        final EditText editHostnameH = server_view.findViewById(R.id.mpd_server_hostname);
        final EditText editPassword = server_view.findViewById(R.id.mpd_server_password);
        final EditText editPort = server_view.findViewById(R.id.mpd_server_port);

        if (server != null) {
            editName.setText(server.name);
            editHostnameH.setText(server.hostname);
            editPort.setText(String.valueOf(server.port));
        }

        final AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setView(server_view)
                .setPositiveButton(R.string.alert_select_mpd_server_save, null)
                .setNeutralButton(R.string.alert_select_mpd_server_remove, null)
                .setTitle(R.string.alert_add_or_edit_mpd_server).create();

        dialog.setOnShowListener(dialogInterface -> {
            Button btnPositive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Button btnRemove = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);

            btnPositive.setOnClickListener(v -> {
                String serverName = editName.getText().toString().trim();
                String hostname = editHostnameH.getText().toString().trim();
                String password = editPassword.getText().toString().trim();
                int port = parseIntWithDefault(editPort.getText().toString().trim(), 0);

                if (serverName.isEmpty() || hostname.isEmpty() || port == 0) {
                    return;
                }

                if (server != null) {
                    server.name = serverName;
                    server.hostname = hostname;
                    server.port = port;
                    server.password = password;

                    serversRepository.updatePersistentData(server);
                } else {
                    MPDServerData server1 = new MPDServerData(serverName, hostname, port, password);
                    serversRepository.addServer(server1);
                }

                mpdClient.launchQuickCheck();

                dialog.cancel();
            });

            btnRemove.setOnClickListener(v -> {
                if (server != null) {
                    serversRepository.removeServer(server);
                    mpdClient.launchQuickCheck();
                }

                dialog.cancel();
            });
        });

        editName.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus)
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        });
        editName.requestFocus();
        dialog.show();
    }
}
