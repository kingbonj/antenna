package net.programmierecke.radiodroid2;

import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

public class ApplicationSelectorDialog extends DialogFragment {
    static final String RESULT = "alarm_player_choice";

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle savedInstanceState) {
        PackageManager pm = requireContext().getPackageManager();
        LinkedHashMap<ComponentName, ResolveInfo> players = new LinkedHashMap<>();
        for (String scheme : new String[]{"https", "http"}) {
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(scheme + "://example.com/stream"), "audio/*");
            for (ResolveInfo match : pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)) {
                ActivityInfo activity = match.activityInfo;
                if (activity.exported && activity.enabled) {
                    players.put(new ComponentName(activity.packageName, activity.name), match);
                }
            }
        }
        List<ResolveInfo> listInfos = new ArrayList<>(players.values());
        listInfos.sort(new ResolveInfo.DisplayNameComparator(pm));
        ArrayAdapter<String> arrayAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.select_dialog_singlechoice);
        for (ResolveInfo info : listInfos) arrayAdapter.add(info.loadLabel(pm).toString());

        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext());
        builder.setTitle(R.string.alert_select_external_alarm_app);
        builder.setNegativeButton(android.R.string.cancel, null);
        if (listInfos.isEmpty()) {
            builder.setMessage(R.string.alarm_no_external_player);
        } else {
            builder.setAdapter(arrayAdapter, (dialog, which) -> {
                ActivityInfo info = listInfos.get(which).activityInfo;
                Bundle choice = new Bundle();
                choice.putString("package", info.packageName);
                choice.putString("activity", info.name);
                getParentFragmentManager().setFragmentResult(RESULT, choice);
            });
        }
        return builder.create();
    }
}
