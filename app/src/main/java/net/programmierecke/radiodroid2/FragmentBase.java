package net.programmierecke.radiodroid2;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.AsyncTask;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.util.Collections;

import okhttp3.OkHttpClient;

public class FragmentBase extends Fragment {
    private String relativeUrl;
    private String urlResult;
    private RadioBrowserDirectory.Source directorySource;

    private AsyncTask<Void, Void, RadioBrowserDirectory.Result> task;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bundle arguments = getArguments();
        relativeUrl = arguments == null ? null : arguments.getString("url");
        DownloadUrl(false, showDirectoryProgress());
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        showDirectorySource(view, directorySource);
        SwipeRefreshLayout swipe = view.findViewById(R.id.swiperefresh);
        View list = view.findViewById(R.id.recyclerViewStations);
        if (swipe != null && list != null) {
            swipe.setOnChildScrollUpCallback((layout, child) -> list.canScrollVertically(-1));
        }
    }

    @Override
    public void onDestroy() {
        if (task != null) {
            task.cancel(true);
        }
        super.onDestroy();
    }

    protected String getUrlResult() {
        return urlResult;
    }

    protected boolean hasUrl() {
        return !TextUtils.isEmpty(relativeUrl);
    }

    protected void showDirectorySource(View root, RadioBrowserDirectory.Source source) {
        if (root == null) {
            return;
        }
        TextView status = root.findViewById(R.id.directoryStatus);
        if (status == null) {
            return;
        }
        if (source == RadioBrowserDirectory.Source.SAVED) {
            status.setText(R.string.directory_saved_results);
            status.setVisibility(View.VISIBLE);
        } else if (source == RadioBrowserDirectory.Source.BACKUP) {
            status.setText(R.string.directory_backup_results);
            status.setVisibility(View.VISIBLE);
        } else {
            status.setVisibility(View.GONE);
        }
    }

    public void DownloadUrl(final boolean forceUpdate) {
        DownloadUrl(forceUpdate, true);
    }

    public void DownloadUrl(final boolean forceUpdate, final boolean displayProgress) {
        downloadDirectory(forceUpdate, displayProgress, true);
    }

    protected final void downloadDirectory(boolean forceUpdate, boolean displayProgress, boolean updateBackup) {
        Context context = getContext();
        if (context == null || !hasUrl()) {
            return;
        }
        if (task != null) {
            task.cancel(true);
        }

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        String hideBroken = Boolean.toString(!prefs.getBoolean("show_broken", false));
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        OkHttpClient client = app.getHttpClient();
        LocalBroadcastManager broadcasts = LocalBroadcastManager.getInstance(app);
        if (displayProgress) {
            broadcasts.sendBroadcast(new Intent(ActivityMain.ACTION_SHOW_LOADING));
        }
        task = new AsyncTask<Void, Void, RadioBrowserDirectory.Result>() {
            @Override
            protected RadioBrowserDirectory.Result doInBackground(Void... ignored) {
                return app.getDirectory().fetch(client, relativeUrl, forceUpdate,
                        Collections.singletonMap("hidebroken", hideBroken));
            }

            @Override
            protected void onPostExecute(RadioBrowserDirectory.Result result) {
                DownloadFinished();
                if (displayProgress) broadcasts.sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
                if (result != null) {
                    urlResult = result.body;
                    directorySource = result.source;
                    showDirectorySource(getView(), directorySource);
                    if (getView() != null) {
                        RefreshListGui();
                    }
                } else {
                    onDirectoryLoadFailed();
                }
            }
        }.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
        if (forceUpdate && updateBackup) {
            app.refreshOfflineDirectory();
        }
    }

    protected boolean showDirectoryProgress() {
        return true;
    }

    protected void onDirectoryLoadFailed() {
        if (getContext() != null) {
            Toast.makeText(getContext(), R.string.error_list_update, Toast.LENGTH_SHORT).show();
        }
    }

    protected void RefreshListGui() {
    }

    protected void DownloadFinished() {
    }
}
