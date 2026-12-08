package net.programmierecke.radiodroid2;

import android.content.Intent;
import android.os.AsyncTask;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import net.programmierecke.radiodroid2.adapters.ItemAdapterStatistics;
import net.programmierecke.radiodroid2.data.DataStatistics;
import net.programmierecke.radiodroid2.interfaces.IFragmentRefreshable;

import okhttp3.OkHttpClient;

public class FragmentServerInfo extends Fragment implements IFragmentRefreshable {
    private ItemAdapterStatistics itemAdapterStatistics;
    private AsyncTask<Void, Void, String> request;

    @Nullable
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.layout_statistics, container, false);

        itemAdapterStatistics = new ItemAdapterStatistics(requireContext(), R.layout.list_item_statistic);

        ListView lv = (ListView)view.findViewById(R.id.listViewStatistics);
        lv.setAdapter(itemAdapterStatistics);

        Download(false);

        return view;
    }

    void Download(final boolean forceUpdate){
        LocalBroadcastManager.getInstance(getContext()).sendBroadcast(new Intent(ActivityMain.ACTION_SHOW_LOADING));

        RadioDroidApp radioDroidApp = (RadioDroidApp) getActivity().getApplication();
        final OkHttpClient httpClient = radioDroidApp.getHttpClient();

        if (request != null) request.cancel(true);
        request = new AsyncTask<Void, Void, String>() {
            @Override
            protected String doInBackground(Void... params) {
                return Utils.downloadFeedRelative(httpClient, radioDroidApp, "json/stats", forceUpdate, null);
            }

            @Override
            protected void onPostExecute(String result) {
                request = null;
                if (getView() == null || itemAdapterStatistics == null) return;
                LocalBroadcastManager.getInstance(requireContext()).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
                if (result != null) {
                    itemAdapterStatistics.clear();
                    DataStatistics[] items = DataStatistics.DecodeJson(result);
                    for(DataStatistics item: items) {
                        itemAdapterStatistics.add(item);
                    }
                } else {
                    Toast.makeText(requireContext(), R.string.error_list_update, Toast.LENGTH_SHORT).show();
                }
                super.onPostExecute(result);
            }
        }.execute();
    }

    @Override
    public void onDestroyView() {
        if (request != null) {
            request.cancel(true);
            request = null;
            LocalBroadcastManager.getInstance(requireContext()).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
        }
        itemAdapterStatistics = null;
        super.onDestroyView();
    }

    @Override
    public void Refresh() {
        Download(true);
    }
}
