package net.programmierecke.radiodroid2;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.RequiresApi;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentTransaction;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.Preference.OnPreferenceClickListener;
import androidx.preference.PreferenceScreen;
import androidx.preference.TwoStatePreference;

import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import com.mikepenz.iconics.typeface.library.community.material.CommunityMaterial;
import com.mikepenz.iconics.typeface.library.googlematerial.GoogleMaterial;
import com.bytehamster.lib.preferencesearch.SearchConfiguration;
import com.bytehamster.lib.preferencesearch.SearchPreference;

import net.programmierecke.radiodroid2.alarm.FragmentAlarm;
import net.programmierecke.radiodroid2.adblock.AdBlockingSettingsFragment;
import net.programmierecke.radiodroid2.proxy.ProxySettingsDialog;

import static net.programmierecke.radiodroid2.ActivityMain.FRAGMENT_FROM_BACKSTACK;

public class FragmentSettings extends PreferenceFragmentCompat implements SharedPreferences.OnSharedPreferenceChangeListener, PreferenceFragmentCompat.OnPreferenceStartScreenCallback  {

    private static final String NATIVE_ADBLOCK_SETTINGS = "pref_category_ad_blocking";
    protected static final String YOUTUBE_ACCOUNT_SETTINGS = "pref_category_youtube_account";
    private static final String BLUETOOTH_RESUME = "auto_resume_on_bluetooth_a2dp_connection";
    private static final String NOTIFICATIONS_SETTINGS = "pref_category_notifications";
    private static final String ASKED_FOR_NOTIFICATIONS = "asked_for_subscription_notifications";
    private final ActivityResultLauncher<String> requestSubscriptionNotifications = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted && getContext() != null) SubscriptionNotifications.get(requireContext()).showUnreadOnDevice();
                refreshNotificationPermission();
            });
    private final ActivityResultLauncher<String> requestBluetooth = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                TwoStatePreference preference = findPreference(BLUETOOTH_RESUME);
                if (preference != null) {
                    preference.setChecked(granted);
                }
                if (!granted) {
                    Toast.makeText(requireContext(), R.string.bluetooth_resume_permission, Toast.LENGTH_LONG).show();
                }
            });

    public static FragmentSettings openNewSettingsSubFragment(ActivityMain activity, String key) {
        FragmentSettings f = switch (key) {
            case YOUTUBE_ACCOUNT_SETTINGS -> new YouTubeAccountSettingsFragment();
            case NATIVE_ADBLOCK_SETTINGS -> new AdBlockingSettingsFragment();
            default -> new FragmentSettings();
        };
        Bundle args = new Bundle();
        args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, key);
        f.setArguments(args);
        FragmentTransaction fragmentTransaction = activity.getSupportFragmentManager().beginTransaction();
        fragmentTransaction.replace(R.id.containerView, f).addToBackStack(String.valueOf(FRAGMENT_FROM_BACKSTACK)).commit();
        return f;
    }

    @Override
    public boolean onPreferenceStartScreen(PreferenceFragmentCompat preferenceFragmentCompat,
                                           PreferenceScreen preferenceScreen) {
        openNewSettingsSubFragment((ActivityMain) getActivity(), preferenceScreen.getKey());
        return true;
    }

    private boolean isToplevel() {
        return getPreferenceScreen() == null || getPreferenceScreen().getKey().equals("pref_toplevel");
    }

    private void refreshToplevelIcons() {
        findPreference("shareapp_package").setSummary(getPreferenceManager().getSharedPreferences().getString("shareapp_package", ""));
        findPreference("pref_category_ui").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_monitor));
        findPreference("pref_category_startup").setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_flight_takeoff));
        findPreference("pref_category_interaction").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon.cmd_gesture_tap));
        findPreference("pref_category_player").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_play));
        findPreference(NOTIFICATIONS_SETTINGS).setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_notifications));
        findPreference("pref_category_signals").setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_rss_feed));
        findPreference(YOUTUBE_ACCOUNT_SETTINGS).setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_person));
        Preference adBlocking = findPreference(NATIVE_ADBLOCK_SETTINGS);
        adBlocking.setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_block));
        adBlocking.setOnPreferenceClickListener(preference -> {
            openNewSettingsSubFragment((ActivityMain) requireActivity(), NATIVE_ADBLOCK_SETTINGS);
            return true;
        });
        findPreference("manage_radio_alarms").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon.cmd_clock_outline));
        findPreference("manage_radio_alarms").setOnPreferenceClickListener(preference -> {
            ((ActivityMain) requireActivity()).openPage(new FragmentAlarm());
            return true;
        });
        findPreference("pref_category_alarm").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon.cmd_clock_outline));
        findPreference("pref_category_connectivity").setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_import_export));
        findPreference("pref_category_mpd").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_speaker_wireless));
        findPreference("pref_category_other").setIcon(Utils.IconicsIcon(getContext(), CommunityMaterial.Icon2.cmd_information_outline));
        findPreference("pref_category_advanced").setIcon(Utils.IconicsIcon(getContext(), GoogleMaterial.Icon.gmd_settings));
    }

    private void refreshToolbar() {
        ActivityMain activity = (ActivityMain) getActivity();
        final Toolbar myToolbar = activity.getToolbar(); //findViewById(R.id.my_awesome_toolbar);

        if (myToolbar == null || getPreferenceScreen() == null)
            return;

        myToolbar.setTitle(getPreferenceScreen().getTitle());

        if (Utils.bottomNavigationEnabled(activity)) {
            if (isToplevel()) {
                activity.getSupportActionBar().setDisplayHomeAsUpEnabled(false);
                activity.getSupportActionBar().setDisplayShowHomeEnabled(false);
                myToolbar.setNavigationOnClickListener(v -> activity.getOnBackPressedDispatcher().onBackPressed());
            } else {
                activity.getSupportActionBar().setDisplayHomeAsUpEnabled(true);
                activity.getSupportActionBar().setDisplayShowHomeEnabled(true);
                myToolbar.setNavigationOnClickListener(v -> activity.getOnBackPressedDispatcher().onBackPressed());
            }
        }
    }

    @Override
    public void onCreatePreferences(Bundle bundle, String s) {
        setPreferencesFromResource(R.xml.preferences, s);
        refreshToolbar();
        if (s == null) {
            refreshToplevelIcons();
            SearchPreference searchPreference = (SearchPreference) findPreference("searchPreference");
            SearchConfiguration config = searchPreference.getSearchConfiguration();
            config.setActivity((AppCompatActivity) getActivity());
            config.index(R.xml.preferences);
        } else if (s.equals("pref_category_signals")) {
            for (String key : new String[] {"signals_interval", "signals_default_lifetime", "signals_format", "signals_storage"}) {
                ListPreference preference = findPreference(key);
                preference.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
            }
            findPreference("signals_local_summary").setVisible(BuildConfig.FLAVOR.equals("play"));
        } else if (s.equals(NOTIFICATIONS_SETTINGS)) {
            findPreference("notify_youtube").setVisible(BuildConfig.FLAVOR.equals("play"));
            findPreference("notify_youtube_music").setVisible(BuildConfig.FLAVOR.equals("play"));
            ListPreference interval = findPreference(SubscriptionNotifications.INTERVAL);
            interval.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
            findPreference("notify_android_settings").setOnPreferenceClickListener(preference -> {
                openAndroidNotificationSettings();
                return true;
            });
        } else if (s.equals("pref_category_player")) {
            TwoStatePreference bluetoothResume = findPreference(BLUETOOTH_RESUME);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && bluetoothResume != null) {
                bluetoothResume.setOnPreferenceChangeListener((preference, enabled) -> {
                    if (Boolean.TRUE.equals(enabled) && ContextCompat.checkSelfPermission(requireContext(),
                            Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                        requestBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT);
                        return false;
                    }
                    return true;
                });
            }
            findPreference("equalizer").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    Intent intent = new Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);

                    if (getContext().getPackageManager().resolveActivity(intent, 0) == null) {
                        Toast.makeText(getContext(), R.string.error_no_equalizer_found, Toast.LENGTH_SHORT).show();
                    } else {
                        intent.putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC);
                        startActivityForResult(intent, ActivityMain.LAUNCH_EQUALIZER_REQUEST);
                    }

                    return false;
                }
            });
        } else if (s.equals("pref_category_alarm")) {
            TwoStatePreference external = findPreference("alarm_external");
            Preference player = findPreference("shareapp_package");
            player.setEnabled(external.isChecked());
            external.setOnPreferenceChangeListener((preference, enabled) -> {
                if (Boolean.TRUE.equals(enabled)) {
                    chooseAlarmPlayer();
                    return false;
                }
                player.setEnabled(false);
                return true;
            });
            player.setOnPreferenceClickListener(preference -> {
                chooseAlarmPlayer();
                return true;
            });
            getChildFragmentManager().setFragmentResultListener(ApplicationSelectorDialog.RESULT, this,
                    (key, choice) -> {
                        String name = choice.getString("package");
                        getPreferenceManager().getSharedPreferences().edit()
                                .putString("shareapp_package", name)
                                .putString("shareapp_activity", choice.getString("activity")).apply();
                        external.setChecked(true);
                        player.setEnabled(true);
                        player.setSummary(name);
                    });
        } else if (s.equals("pref_category_connectivity")) {
            Preference localNetwork = findPreference("settings_local_network");
            if (localNetwork != null) {
                localNetwork.setVisible(Build.VERSION.SDK_INT >= 37);
                showLocalNetworkAccess(localNetwork);
                localNetwork.setOnPreferenceClickListener(preference -> {
                    ((ActivityMain) requireActivity()).withLocalNetworkAccess(() -> showLocalNetworkAccess(preference));
                    return true;
                });
            }
            //final ListPreference servers = (ListPreference) findPreference("radiobrowser_server");
            //updateDnsList(servers);

            findPreference("settings_proxy").setOnPreferenceClickListener(new OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    ProxySettingsDialog proxySettingsDialog = new ProxySettingsDialog();
                    proxySettingsDialog.setCancelable(true);
                    proxySettingsDialog.show(getFragmentManager(), "");
                    return false;
                }
            });

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN) {
                findPreference("settings_retry_timeout").setVisible(false);
                findPreference("settings_retry_delay").setVisible(false);
            }
        } else if (s.equals("pref_category_mpd")) {
            findPreference("mpd_servers_viewer").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    RadioDroidApp radioDroidApp = (RadioDroidApp) requireActivity().getApplication();
                    Utils.showOutputPicker(requireActivity().getSupportFragmentManager(), null);
                    return false;
                }
            });
        } else if (s.equals("pref_category_other")) {
            findPreference("show_statistics").setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    ((ActivityMain) getActivity()).getToolbar().setTitle(R.string.settings_statistics);
                    FragmentServerInfo f = new FragmentServerInfo();
                    FragmentTransaction fragmentTransaction = getFragmentManager().beginTransaction();
                    fragmentTransaction.replace(R.id.containerView, f).addToBackStack(String.valueOf(FRAGMENT_FROM_BACKSTACK)).commit();
                    return false;
                }
            });

            findPreference("check_release").setOnPreferenceClickListener(pref -> { ReleaseCheck.check(requireActivity(), false); return true; });
            findPreference("show_about").setOnPreferenceClickListener(preference -> {
                getParentFragmentManager().beginTransaction()
                        .replace(R.id.containerView, new FragmentAbout())
                        .addToBackStack(String.valueOf(FRAGMENT_FROM_BACKSTACK))
                        .commit();
                return true;
            });
        }

        Preference batPref = getPreferenceScreen().findPreference(getString(R.string.key_ignore_battery_optimization));
        if (batPref != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                updateBatteryPrefDescription(batPref);
                batPref.setOnPreferenceClickListener(preference -> {
                    Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    startActivity(intent);
                    updateBatteryPrefDescription(batPref);
                    return true;
                });
            } else {
                batPref.getParent().removePreference(batPref);
            }
        }
    }

    private void showLocalNetworkAccess(Preference preference) {
        preference.setSummary(Utils.hasLocalNetworkAccess(requireContext())
                ? R.string.local_network_allowed : R.string.local_network_summary);
    }

    /*
    private void setServersData(String[] list, ListPreference servers) {
        servers.setEntries(list);
        if (list.length > 0){
            servers.setDefaultValue(list[0]);
        }
        servers.setEntryValues(list);
    }

    void updateDnsList(final ListPreference lp){
        final AsyncTask<Void, Void, String[]> xxx = new AsyncTask<Void, Void, String[]>() {
            @Override
            protected String[] doInBackground(Void... params) {
                return RadioBrowserServerManager.getServerList(false);
            }

            @Override
            protected void onPostExecute(String[] result) {
                setServersData(result, lp);
                super.onPostExecute(result);
            }
        }.execute();
    }
    */

    @Override
    public void onResume() {
        super.onResume();
        getPreferenceManager().getSharedPreferences().registerOnSharedPreferenceChangeListener(this);

        refreshToolbar();
        refreshNotificationPermission();

        if(isToplevel())
            refreshToplevelIcons();

        if(findPreference("shareapp_package") != null)
            findPreference("shareapp_package").setSummary(getPreferenceManager().getSharedPreferences().getString("shareapp_package", ""));

        Preference networkPref = findPreference("settings_local_network");
        if (networkPref != null) showLocalNetworkAccess(networkPref);

        Preference batPref = getPreferenceScreen().findPreference(getString(R.string.key_ignore_battery_optimization));
        if (batPref != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) { // the second condition should already follow from the first
            updateBatteryPrefDescription(batPref);
        }
    }

    private boolean canRequestSubscriptionNotifications() {
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(requireContext(),
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return false;
        return !getPreferenceManager().getSharedPreferences().getBoolean(ASKED_FOR_NOTIFICATIONS, false)
                || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS);
    }

    private void refreshNotificationPermission() {
        if (getContext() == null || getPreferenceScreen() == null) return;
        if (!NOTIFICATIONS_SETTINGS.equals(getPreferenceScreen().getKey())) return;
        findPreference("notify_android_settings").setTitle(canRequestSubscriptionNotifications()
                ? R.string.notify_android_enable : R.string.notify_android_settings);
    }

    private void openAndroidNotificationSettings() {
        if (canRequestSubscriptionNotifications()) {
            getPreferenceManager().getSharedPreferences().edit().putBoolean(ASKED_FOR_NOTIFICATIONS, true).apply();
            requestSubscriptionNotifications.launch(Manifest.permission.POST_NOTIFICATIONS);
        } else if (Build.VERSION.SDK_INT >= 26) {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().getPackageName()));
        } else {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(android.net.Uri.fromParts("package", requireContext().getPackageName(), null)));
        }
    }

    @Override
    public void onPause() {
        getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(this);
        super.onPause();
    }

    @RequiresApi(23)
    private void updateBatteryPrefDescription(Preference batPref) {
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        if (pm.isIgnoringBatteryOptimizations(getContext().getPackageName())) {
            batPref.setSummary(R.string.settings_ignore_battery_optimization_summary_on);
        } else {
            batPref.setSummary(R.string.settings_ignore_battery_optimization_summary_off);
        }
    }

    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences,
                                          String key) {
        if (BuildConfig.DEBUG) {
            Log.d("AAA", "changed key:" + key);
        }
        androidx.fragment.app.FragmentActivity activity = getActivity();
        if (!isResumed() || activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if ("theme_name".equals(key) || "circular_icons".equals(key) || "bottom_navigation".equals(key)) {
            if ("circular_icons".equals(key))
                ((RadioDroidApp) activity.getApplication()).getFavouriteManager().updateShortcuts();
            activity.recreate();
        }
    }

    private void chooseAlarmPlayer() {
        if (getChildFragmentManager().findFragmentByTag(ApplicationSelectorDialog.RESULT) == null) {
            new ApplicationSelectorDialog().show(getChildFragmentManager(), ApplicationSelectorDialog.RESULT);
        }
    }
}
