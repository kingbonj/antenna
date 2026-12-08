package net.programmierecke.radiodroid2.players.mpd;

import android.content.Context;
import android.os.Handler;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class MPDClient {
    private static final String TAG = "MPDClient";

    private static int QUICK_REFRESH_TIMEOUT = 150;
    private static int ALIVE_REFRESH_TIMEOUT = 1000;
    private static int DEAD_REFRESH_TIMEOUT = 1000;

    private ScheduledExecutorService userTaskThreadPool;
    private ScheduledExecutorService connectionCheckerThreadPool;

    private MPDServersRepository mpdServersRepository;
    private LiveData<List<MPDServerData>> mpdServers;

    private Handler mainThreadHandler;

    // We queue changes to apply them in main thread instead of worrying about concurrent access to
    // the repository
    private ConcurrentLinkedQueue<MPDServerData> serverChangesQueue = new ConcurrentLinkedQueue<>();

    private boolean mpdEnabled = false;

    private boolean autoUpdateEnabled = false;

    public MPDClient(Context context) {
        mpdServersRepository = new MPDServersRepository(context);
        mpdServers = mpdServersRepository.getAllServers();

        mainThreadHandler = new Handler(context.getMainLooper());
    }

    public MPDServersRepository getMpdServersRepository() {
        return mpdServersRepository;
    }

    public void enqueueTask(@NonNull MPDServerData server, @NonNull final MPDAsyncTask task) {
        if (!mpdEnabled) {
            Log.e(TAG, "Trying to enqueue task when mpd is not enabled!");
            return;
        }

        task.setTimeout(getTimeout(server.hostname));
        task.setParams(this, server);

        userTaskThreadPool.submit(task);
    }

    public void enableAutoUpdate() {
        if (!mpdEnabled) {
            setMPDEnabled(true);
            Log.w(TAG, "enableAutoUpdate called with mpd disabled, enabling mpd");
        }

        if (autoUpdateEnabled) return;
        autoUpdateEnabled = true;
        mpdServersRepository.resetAllConnectionStatus();
        launchQuickCheck();
    }

    public void disableAutoUpdate() {
        autoUpdateEnabled = false;
        stopPolling();
    }

    public void launchQuickCheck() {
        if (!autoUpdateEnabled) return;
        stopPolling();
        List<MPDServerData> servers = mpdServers.getValue();
        if (servers == null || servers.isEmpty()) return;

        ScheduledExecutorService pool = Executors.newScheduledThreadPool(2);
        connectionCheckerThreadPool = pool;
        for (MPDServerData server : new ArrayList<>(servers)) {
            pool.execute(() -> pollServer(pool, server, QUICK_REFRESH_TIMEOUT));
        }
    }

    private void stopPolling() {
        if (connectionCheckerThreadPool != null) {
            connectionCheckerThreadPool.shutdownNow();
            connectionCheckerThreadPool = null;
        }
    }

    public boolean isMpdEnabled() {
        return mpdEnabled;
    }

    public void setMPDEnabled(boolean enabled) {
        if (enabled != mpdEnabled) {
            if (enabled) {
                userTaskThreadPool = Executors.newSingleThreadScheduledExecutor();
            } else {
                disableAutoUpdate();
                userTaskThreadPool.shutdown();
            }

            mpdEnabled = enabled;
        }
    }

    void notifyServerUpdate(@NonNull MPDServerData mpdServerData) {
        serverChangesQueue.add(mpdServerData);

        mainThreadHandler.post(() -> {
            MPDServerData changedData;
            while ((changedData = serverChangesQueue.poll()) != null) {
                mpdServersRepository.updateRuntimeData(changedData);
            }
        });
    }

    private static int getTimeout(String hostname) {
        return hostname.startsWith("192.168.")
                || hostname.startsWith("127.0.")
                || hostname.startsWith("localhost")
                || hostname.startsWith("10.")
                || hostname.contains(".local") ? 300
                : 2 * 1000;

    }

    private void pollServer(ScheduledExecutorService pool, MPDServerData mpdServerData, int timeout) {
        MPDAsyncTask task = new MPDAsyncTask();
        task.setStages(
                new MPDAsyncTask.ReadStage[]{
                        MPDAsyncTask.okReadStage(),
                        MPDAsyncTask.statusReadStage(false),
                },
                new MPDAsyncTask.WriteStage[]{
                        MPDAsyncTask.statusWriteStage()},
                task13 -> {
                    if (task13.getMpdServerData().connected) {
                        task13.getMpdServerData().connected = false;
                        task13.notifyServerUpdated();
                    }
                }
        );

        task.setTimeout(timeout);
        task.setParams(this, mpdServerData);

        task.run();
        // The picker owns this pool. A result from an old picker must never restart polling.
        mainThreadHandler.post(() -> {
            if (connectionCheckerThreadPool != pool) return;
            boolean alive = mpdServerData.connected;
            int nextTimeout = alive ? ALIVE_REFRESH_TIMEOUT : DEAD_REFRESH_TIMEOUT;
            pool.schedule(() -> pollServer(pool, mpdServerData, nextTimeout),
                    alive ? 2 : 8, TimeUnit.SECONDS);
        });
    }
}
