package net.programmierecke.radiodroid2.alarm;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.RadioDroidApp;

import java.util.Observer;

public class FragmentAlarm extends Fragment {
    private RadioAlarmManager ram;
    private ItemAdapterRadioAlarm adapterRadioAlarm;
    private ListView lvAlarms;
    private Observer alarmsObserver;

    public FragmentAlarm() {
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        RadioDroidApp radioDroidApp = (RadioDroidApp)getActivity().getApplication();
        ram = radioDroidApp.getAlarmManager();

        View view = inflater.inflate(R.layout.layout_alarms, container, false);

        adapterRadioAlarm = new ItemAdapterRadioAlarm(getActivity());
        lvAlarms = view.findViewById(R.id.listViewAlarms);
        lvAlarms.setAdapter(adapterRadioAlarm);
        View emptyState = view.findViewById(R.id.emptyState);
        ((TextView) emptyState.findViewById(R.id.emptyStateTitle)).setText(R.string.alarms_empty_title);
        ((TextView) emptyState.findViewById(R.id.emptyStateDetail)).setText(R.string.alarm_select_station_help);
        TextView addAlarm = emptyState.findViewById(R.id.emptyStateAction);
        addAlarm.setText(R.string.alarm_add_control);
        addAlarm.setOnClickListener(v -> AlarmEditorDialog.open(requireActivity()));
        lvAlarms.setEmptyView(emptyState);
        lvAlarms.setClickable(true);
        lvAlarms.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Object anObject = parent.getItemAtPosition(position);
                if (anObject instanceof DataRadioStationAlarm) {
                    DataRadioStationAlarm alarm = (DataRadioStationAlarm) anObject;
                    AlarmEditorDialog.open(requireActivity(), alarm.station, alarm.id);
                }
            }
        });

        alarmsObserver = (o, arg) -> RefreshListAndView();

        return view;
    }

    @Override
    public void onResume() {
        super.onResume();

        RefreshListAndView();

        ram.getSavedAlarmsObservable().addObserver(alarmsObserver);
    }

    @Override
    public void onPause() {
        super.onPause();

        ram.getSavedAlarmsObservable().deleteObserver(alarmsObserver);
    }

    private void RefreshListAndView() {
        adapterRadioAlarm.clear();
        adapterRadioAlarm.addAll(ram.getList());
    }

}
