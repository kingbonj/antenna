package net.programmierecke.radiodroid2;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.AsyncTask;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.view.MenuItemCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.PreferenceManager;

import com.bytehamster.lib.preferencesearch.SearchPreferenceResult;
import com.bytehamster.lib.preferencesearch.SearchPreferenceResultListener;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.navigation.NavigationView;
import com.mikepenz.iconics.Iconics;

import net.programmierecke.radiodroid2.alarm.FragmentAlarm;
import net.programmierecke.radiodroid2.alarm.AlarmEditorDialog;
import net.programmierecke.radiodroid2.players.selector.AudioOutputs;
import net.programmierecke.radiodroid2.cast.CastAwareActivity;
import net.programmierecke.radiodroid2.interfaces.IFragmentSearchable;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.players.PlayStationTask;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import net.programmierecke.radiodroid2.service.PlayerService;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.station.StationEditorDialog;
import net.programmierecke.radiodroid2.podcast.PodcastFragment;
import net.programmierecke.radiodroid2.signals.SignalArticleFragment;
import net.programmierecke.radiodroid2.signals.SignalsFragment;
import net.programmierecke.radiodroid2.station.StationsFilter;

import java.util.Date;
import java.util.ArrayList;
import java.util.List;

import okhttp3.OkHttpClient;


@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class ActivityMain extends AppCompatActivity implements SearchView.OnQueryTextListener,
        NavigationView.OnNavigationItemSelectedListener,
        BottomNavigationView.OnNavigationItemSelectedListener,
        SearchPreferenceResultListener,
        CastAwareActivity {

    public static final String EXTRA_SEARCH_TAG = "search_tag";
    public static final String ACTION_PLAY_STATION_BY_UUID = "PLAY_STATION_BY_UUID";
    public static final String EXTRA_STATION_UUID = "STATION_UUID";

    public static final int LAUNCH_EQUALIZER_REQUEST = 1;

    public final static int MAX_DYNAMIC_LAUNCHER_SHORTCUTS = 4;

    public static final int FRAGMENT_FROM_BACKSTACK = 777;

    public static final String ACTION_SHOW_LOADING = "net.programmierecke.radiodroid2.show_loading";
    public static final String ACTION_HIDE_LOADING = "net.programmierecke.radiodroid2.hide_loading";

    private static final String TAG = "RadioDroid";

    private final String TAG_SEARCH_URL = "json/stations/bytagexact";
    private final String SAVE_LAST_MENU_ITEM = "LAST_MENU_ITEM";

    private static final String PLAYLIST_MIME = "audio/x-mpegurl";

    private final ActivityResultLauncher<String> exportFavorites = registerForActivityResult(
            new ActivityResultContracts.CreateDocument(PLAYLIST_MIME), uri -> {
                if (uri != null) {
                    ((RadioDroidApp) getApplication()).getFavouriteManager().exportPlaylist(uri);
                }
            });
    private final ActivityResultLauncher<String> exportHistory = registerForActivityResult(
            new ActivityResultContracts.CreateDocument(PLAYLIST_MIME), uri -> {
                if (uri != null) {
                    ((RadioDroidApp) getApplication()).getHistoryManager().exportPlaylist(uri);
                }
            });
    private final ActivityResultLauncher<String[]> importFavorites = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    ((RadioDroidApp) getApplication()).getFavouriteManager().importPlaylist(uri);
                }
            });
    private final ActivityResultLauncher<String> requestAlarmNotifications = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {});
    private Runnable pendingLocalNetworkAction;
    private final ActivityResultLauncher<String> localNetworkPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable action = pendingLocalNetworkAction;
                pendingLocalNetworkAction = null;
                if (granted) {
                    CastHandler cast = ((RadioDroidApp) getApplication()).getCastHandler();
                    cast.onCreate(this);
                    cast.setActivity(this);
                    invalidateOptionsMenu();
                    if (action != null) {
                        action.run();
                    }
                } else {
                    if (Build.VERSION.SDK_INT >= 37 && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK)) {
                        com.google.android.material.snackbar.Snackbar.make(findViewById(R.id.coordinatorLayout),
                                R.string.local_network_denied, com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                                .setAnchorView(findViewById(R.id.fragment_player_small))
                                .setAction(R.string.local_network_open_settings, view -> startActivity(new Intent(
                                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.fromParts("package", getPackageName(), null))))
                                .show();
                    } else {
                        Toast.makeText(this, R.string.local_network_denied, Toast.LENGTH_LONG).show();
                    }
                }
            });

    public void withLocalNetworkAccess(@NonNull Runnable action) {
        if (Utils.hasLocalNetworkAccess(this)) {
            action.run();
        } else if (pendingLocalNetworkAction == null) {
            pendingLocalNetworkAction = action;
            localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
        }
    }

    private SearchView mSearchView;
    private boolean toolbarCanDownload;
    private View subscriptionBell;

    private AppBarLayout appBarLayout;

    DrawerLayout mDrawerLayout;
    NavigationView mNavigationView;
    BottomNavigationView mBottomNavigationView;
    FragmentManager mFragmentManager;

    private BottomSheetBehavior playerBottomSheet;

    private FragmentPlayerSmall smallPlayerFragment;
    private FragmentPlayerFull fullPlayerFragment;

    BroadcastReceiver broadcastReceiver;

    MenuItem menuItemSearch;
    MenuItem menuItemDelete;
    MenuItem menuItemSleepTimer;
    MenuItem menuItemSave;
    MenuItem menuItemLoad;
    MenuItem menuItemIconsView;
    MenuItem menuItemListView;
    MenuItem menuItemAddAlarm;

    private SharedPreferences sharedPref;

    private int selectedMenuItem;

    private boolean instanceStateWasSaved;

    private Date lastExitTry;

    private AlertDialog meteredConnectionAlertDialog;
    private AlertDialog missingFavouritesDialog;
    private PictureInPicturePlayer floatingPlayer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Iconics.init(this);
        setTheme(Utils.getThemeResId(this));
        super.onCreate(savedInstanceState);

        if (sharedPref == null) {
            PreferenceManager.setDefaultValues(this, R.xml.preferences, false);
            sharedPref = PreferenceManager.getDefaultSharedPreferences(this);
        }
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Build.VERSION.SDK_INT >= 26 ? Color.TRANSPARENT : Color.BLACK);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        boolean darkIcons = !Utils.isDarkTheme(this);
        bars.setAppearanceLightStatusBars(darkIcons);
        bars.setAppearanceLightNavigationBars(darkIcons);
        setContentView(R.layout.layout_main);
        if (isInPictureInPictureMode() && PictureInPicturePlayer.isSupported(this)) {
            floatingPlayer = new PictureInPicturePlayer(this);
            floatingPlayer.onModeChanged(true);
        }
        FavouriteManager favourites = ((RadioDroidApp) getApplication()).getFavouriteManager();
        favourites.getMissingFavourites().observe(this, missing -> {
            if (missing.isEmpty() && missingFavouritesDialog != null) {
                missingFavouritesDialog.dismiss();
            } else if (getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                reviewMissingFavourites(favourites, missing);
            }
        });

        View content = findViewById(R.id.main_content);
        ViewCompat.setOnApplyWindowInsetsListener(content, (view, insets) -> {
            Insets safeArea = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(content);

        final Toolbar myToolbar = findViewById(R.id.my_awesome_toolbar);
        setSupportActionBar(myToolbar);
        SubscriptionNotifications.get(this).getUnread().observe(this, this::updateSubscriptionBell);

        selectedMenuItem = sharedPref.getInt("last_selectedMenuItem", -1);
        instanceStateWasSaved = savedInstanceState != null;
        mFragmentManager = getSupportFragmentManager();
        mFragmentManager.addOnBackStackChangedListener(this::invalidateOptionsMenu);

        appBarLayout = findViewById(R.id.app_bar_layout);
        mDrawerLayout = findViewById(R.id.drawerLayout);
        mNavigationView = findViewById(R.id.my_navigation_view);
        mBottomNavigationView = findViewById(R.id.bottom_navigation);

        if (Utils.bottomNavigationEnabled(this)) {
            // The Signals mark colors its two paths independently. Tint the other navigation icons as a whole.
            mBottomNavigationView.setItemIconTintList(null);
            ColorStateList bottomIconTint = ContextCompat.getColorStateList(this, R.color.menu_bottom_text_color);
            Menu bottomMenu = mBottomNavigationView.getMenu();
            for (int i = 0; i < bottomMenu.size(); i++) {
                int itemId = bottomMenu.getItem(i).getItemId();
                if (itemId != R.id.nav_item_podcasts) {
                    ImageView icon = mBottomNavigationView.findViewById(itemId)
                            .findViewById(com.google.android.material.R.id.navigation_bar_item_icon_view);
                    icon.setImageTintList(bottomIconTint);
                }
            }
            mBottomNavigationView.setOnNavigationItemSelectedListener(this);
            mBottomNavigationView.setOnNavigationItemReselectedListener(item -> {
                if (hasSecondaryPage()) onNavigationItemSelected(item);
            });
            mNavigationView.setVisibility(View.GONE);
            mNavigationView.getLayoutParams().width = 0;
        } else {
            mNavigationView.setNavigationItemSelectedListener(this);
            mBottomNavigationView.setVisibility(View.GONE);

            ActionBarDrawerToggle mDrawerToggle = new ActionBarDrawerToggle(this, mDrawerLayout, R.string.app_name, R.string.app_name);
            mDrawerLayout.addDrawerListener(mDrawerToggle);
            mDrawerToggle.syncState();

            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }

        smallPlayerFragment = (FragmentPlayerSmall) mFragmentManager.findFragmentById(R.id.fragment_player_small);
        fullPlayerFragment = (FragmentPlayerFull) mFragmentManager.findFragmentById(R.id.fragment_player_full);

        if (smallPlayerFragment == null || fullPlayerFragment == null) {
            smallPlayerFragment = new FragmentPlayerSmall();
            fullPlayerFragment = new FragmentPlayerFull();

            FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
            // Hide it at start to make .onHiddenChanged be called on first show
            fragmentTransaction.hide(fullPlayerFragment);
            fragmentTransaction.replace(R.id.fragment_player_small, smallPlayerFragment);
            fragmentTransaction.replace(R.id.fragment_player_full, fullPlayerFragment);
            fragmentTransaction.commit();
        }

        smallPlayerFragment.setCallback(new FragmentPlayerSmall.Callback() {
            @Override
            public void onToggle() {
                toggleBottomSheetState();
            }
        });
        // Keep the toolbar from reacting to scroll gestures within Now Playing.
        CoordinatorLayout.LayoutParams coordinatorLayoutParams = (CoordinatorLayout.LayoutParams) appBarLayout.getLayoutParams();
        AppBarLayout.Behavior appBarLayoutBehavior = new AppBarLayout.Behavior() {
            @Override
            public boolean onStartNestedScroll(CoordinatorLayout parent, AppBarLayout child, View directTargetChild, View target, int nestedScrollAxes, int type) {
                return playerBottomSheet.getState() == BottomSheetBehavior.STATE_COLLAPSED;
            }
        };

        coordinatorLayoutParams.setBehavior(appBarLayoutBehavior);

        playerBottomSheet = BottomSheetBehavior.from(findViewById(R.id.bottom_sheet));
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                navigateBack();
            }
        });
        playerBottomSheet.setBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            private int oldState = BottomSheetBehavior.STATE_COLLAPSED;

            @Override
            public void onStateChanged(@NonNull View bottomSheet, int newState) {
                // Prevent bottom sheet from minimizing if its content isn't scrolled to the top
                // Essentially this is a cheap hack to prevent bottom sheet from being dragged by non-scrolling elements.
                if (newState == BottomSheetBehavior.STATE_DRAGGING && oldState == BottomSheetBehavior.STATE_EXPANDED) {
                    if (fullPlayerFragment.isScrolled()) {
                        playerBottomSheet.setState(BottomSheetBehavior.STATE_EXPANDED);
                        return;
                    }
                }

                // Small player should serve as header if full screen player is expanded.
                // Hide full screen player's fragment if it is not visible to reduce resource usage.

                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    if (smallPlayerFragment.getContext() == null)
                        return;

                    appBarLayout.setExpanded(false);
                    smallPlayerFragment.setRole(FragmentPlayerSmall.Role.HEADER);

                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    fragmentTransaction.hide(mFragmentManager.findFragmentById(R.id.containerView));
                    fragmentTransaction.commit();
                } else if (newState == BottomSheetBehavior.STATE_COLLAPSED) {
                    appBarLayout.setExpanded(true);
                    smallPlayerFragment.setRole(FragmentPlayerSmall.Role.PLAYER);
                    fullPlayerFragment.resetScroll();

                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    fragmentTransaction.hide(fullPlayerFragment);
                    fragmentTransaction.commit();
                }

                if (oldState == BottomSheetBehavior.STATE_EXPANDED && newState != BottomSheetBehavior.STATE_EXPANDED) {
                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    fragmentTransaction.show(mFragmentManager.findFragmentById(R.id.containerView));
                    fragmentTransaction.commit();
                }

                if (oldState == BottomSheetBehavior.STATE_COLLAPSED && newState != oldState) {
                    fullPlayerFragment.init();

                    FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
                    fragmentTransaction.show(fullPlayerFragment);
                    fragmentTransaction.commit();
                }

                oldState = newState;
            }

            @Override
            public void onSlide(@NonNull View bottomSheet, float slideOffset) {

            }
        });

        if (Utils.hasLocalNetworkAccess(this)) {
            ((RadioDroidApp) getApplication()).getCastHandler().onCreate(this);
        }

        setupStartUpFragment();
    }

    @Override
    public boolean onNavigationItemSelected(MenuItem menuItem) {
        // If menuItem == null method was executed manually
        if (menuItem != null)
            selectedMenuItem = menuItem.getItemId();

        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
        }

        if (mSearchView != null) {
            mSearchView.clearFocus();
        }

        mDrawerLayout.closeDrawers();
        Fragment f = null;
        String backStackTag = String.valueOf(selectedMenuItem);

        if (selectedMenuItem == R.id.nav_item_stations) {
            f = new FragmentTabs();
        } else if (selectedMenuItem == R.id.nav_item_starred) {
            f = new FragmentStarred();
        } else if (selectedMenuItem == R.id.nav_item_history) {
            f = new FragmentHistory();
        } else if (selectedMenuItem == R.id.nav_item_podcasts) {
            f = switch (sharedPref.getString("signals_section", "podcasts")) {
                case "all" -> SignalsFragment.forAll();
                case "feeds" -> SignalsFragment.forSection(false);
                case "saved" -> SignalsFragment.forSection(true);
                default -> new PodcastFragment();
            };
        } else if (selectedMenuItem == R.id.nav_item_youtube) {
            f = new YouTubeFragment();
        } else if (selectedMenuItem == R.id.nav_item_settings) {
            f = new FragmentSettings();
        }

        // Without "Immediate", "Settings" fragment may become forever stuck in limbo receiving onResume.
        // I'm not sure why.
        mFragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
        if (Utils.bottomNavigationEnabled(this))
            fragmentTransaction.replace(R.id.containerView, f)
                    .runOnCommit(this::invalidateOptionsMenu).commit();
        else
            fragmentTransaction.replace(R.id.containerView, f).addToBackStack(backStackTag).commit();

        // User selected a menuItem. Let's hide progressBar
        LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(ActivityMain.ACTION_HIDE_LOADING));
        invalidateOptionsMenu();
        checkMenuItems();

        appBarLayout.setExpanded(true);

        return false;
    }

    private void navigateBack() {
        if (mDrawerLayout.isDrawerOpen(GravityCompat.START)) {
            mDrawerLayout.closeDrawer(GravityCompat.START);
            return;
        }
        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
            return;
        }
        Fragment current = mFragmentManager.findFragmentById(R.id.containerView);
        if (mSearchView != null && !mSearchView.isIconified() && currentSearch() != null) {
            clearStationSearch();
            if (current instanceof FragmentTabs) ((FragmentTabs) current).closeDiscoveryDetail();
            return;
        }
        if (current instanceof FragmentTabs && ((FragmentTabs) current).closeDiscoveryDetail()) return;
        if (current instanceof YouTubeFragment && ((YouTubeFragment) current).closeCollection()) return;

        int backStackCount = mFragmentManager.getBackStackEntryCount();
        FragmentManager.BackStackEntry backStackEntry;

        if (backStackCount > 0) {
            // FRAGMENT_FROM_BACKSTACK is used for screens opened from a main section.
            backStackEntry = mFragmentManager.getBackStackEntryAt(mFragmentManager.getBackStackEntryCount() - 1);
            if (backStackEntry.getName().equals("SearchPreferenceFragment")) {
                mFragmentManager.popBackStack();
                return;
            }
            int parsedId = Integer.parseInt(backStackEntry.getName());
            if (parsedId == FRAGMENT_FROM_BACKSTACK) {
                mFragmentManager.popBackStack();
                invalidateOptionsMenu();
                return;
            }
        }

        // Don't support backstack with BottomNavigationView
        if (Utils.bottomNavigationEnabled(this)) {
            // I'm giving 3 seconds on making a choice
            if (lastExitTry != null && new Date().getTime() < lastExitTry.getTime() + 3 * 1000) {
                PlayerServiceUtil.shutdownService();
                finish();
            } else {
                Toast.makeText(this, R.string.alert_press_back_to_exit, Toast.LENGTH_SHORT).show();
                lastExitTry = new Date();
                return;
            }
        }

        if (backStackCount > 1) {
            backStackEntry = mFragmentManager.getBackStackEntryAt(mFragmentManager.getBackStackEntryCount() - 2);

            selectedMenuItem = Integer.parseInt(backStackEntry.getName());

            if (!Utils.bottomNavigationEnabled(this)) {
                mNavigationView.setCheckedItem(selectedMenuItem);
            }
            invalidateOptionsMenu();

        } else {
            finish();
            return;
        }
        mFragmentManager.popBackStack();
    }

    private boolean hasSecondaryPage() {
        int entries = mFragmentManager.getBackStackEntryCount();
        if (entries == 0) return false;
        String name = mFragmentManager.getBackStackEntryAt(entries - 1).getName();
        return String.valueOf(FRAGMENT_FROM_BACKSTACK).equals(name) || "SearchPreferenceFragment".equals(name);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    public void onDestroy() {
        if (floatingPlayer != null) floatingPlayer.release();
        if (missingFavouritesDialog != null) missingFavouritesDialog.dismiss();
        super.onDestroy();

    }

    @Override
    protected void onStart() {
        super.onStart();
        PlayerServiceUtil.activityStarted(this);
        SubscriptionNotifications.get(this).activityStarted();
    }

    @Override
    protected void onStop() {
        SubscriptionNotifications.get(this).activityStopped();
        PlayerServiceUtil.activityStopped();
        super.onStop();
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        ReleaseCheck.check(this, true);
        FavouriteManager favourites = ((RadioDroidApp) getApplication()).getFavouriteManager();
        reviewMissingFavourites(favourites, favourites.getMissingFavourites().getValue());
    }

    void enterPlayerPictureInPicture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && PictureInPicturePlayer.isSupported(this)) {
            if (floatingPlayer == null) floatingPlayer = new PictureInPicturePlayer(this);
            floatingPlayer.enter();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPictureInPicture, @NonNull Configuration configuration) {
        super.onPictureInPictureModeChanged(inPictureInPicture, configuration);
        if (floatingPlayer != null) floatingPlayer.onModeChanged(inPictureInPicture);
    }

    private void reviewMissingFavourites(FavouriteManager favourites, List<DataRadioStation> missing) {
        if (missing == null || missing.isEmpty() || missingFavouritesDialog != null || isInPictureInPictureMode()) return;
        CharSequence[] names = new CharSequence[missing.size()];
        for (int i = 0; i < missing.size(); i++) names[i] = missing.get(i).Name;
        List<DataRadioStation> selected = new ArrayList<>();
        missingFavouritesDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.missing_favourites_title)
                .setMultiChoiceItems(names, null, (dialog, which, checked) -> {
                    if (checked) selected.add(missing.get(which));
                    else selected.remove(missing.get(which));
                    ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!selected.isEmpty());
                })
                .setPositiveButton(R.string.missing_favourites_remove, (dialog, which) ->
                        favourites.finishMissingReview(missing, selected))
                .setNegativeButton(R.string.missing_favourites_keep, (dialog, which) ->
                        favourites.finishMissingReview(missing, java.util.Collections.emptyList()))
                .setOnCancelListener(dialog -> favourites.finishMissingReview(missing, java.util.Collections.emptyList()))
                .setOnDismissListener(dialog -> missingFavouritesDialog = null)
                .show();
        missingFavouritesDialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    }

    @Override
    protected void onPause() {
        SharedPreferences.Editor ed = sharedPref.edit();
        ed.putInt("last_selectedMenuItem", selectedMenuItem);
        ed.apply();

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "PAUSED");
        }

        LocalBroadcastManager.getInstance(this).unregisterReceiver(broadcastReceiver);

        super.onPause();

        CastHandler castHandler = ((RadioDroidApp) getApplication()).getCastHandler();
        castHandler.setActivity(null);
    }

    private void handleIntent(@NonNull Intent intent) {
        String action = intent.getAction();
        if (SubscriptionNotifications.OPEN_INBOX.equals(action)) {
            showSubscriptionInbox();
            intent.setAction(null);
            return;
        }
        if (SubscriptionNotifications.OPEN_SIGNAL.equals(action)) {
            String id = intent.getStringExtra(SubscriptionNotifications.SIGNAL_ID);
            if (id != null && id.matches("[0-9a-f]{64}")) openPage(SignalArticleFragment.forId(id));
            intent.setAction(null);
            return;
        }
        if (Intent.ACTION_SEND.equals(action)) {
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (text != null) openPage(SignalsFragment.forShared(text.toString()));
            intent.setAction(null);
            return;
        }
        final Bundle extras = intent.getExtras();
        if (extras == null) {
            return;
        }

        if (ACTION_PLAY_STATION_BY_UUID.equals(action)) {
            final Context context = getApplicationContext();
            final String stationUUID = extras.getString(EXTRA_STATION_UUID);
            if (TextUtils.isEmpty(stationUUID))
                return;
            intent.removeExtra(EXTRA_STATION_UUID); // mark intent as consumed
            RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
            final OkHttpClient httpClient = radioDroidApp.getHttpClient();

            new AsyncTask<Void, Void, DataRadioStation>() {
                @Override
                protected DataRadioStation doInBackground(Void... params) {
                    return Utils.getStationByUuid(httpClient, context, stationUUID);
                }

                @Override
                protected void onPostExecute(DataRadioStation station) {
                    if (!isFinishing()) {
                        if (station != null) {
                            Utils.showPlaySelection(radioDroidApp, station, getSupportFragmentManager());

                            Fragment currentFragment = mFragmentManager.getFragments().get(mFragmentManager.getFragments().size() - 1);
                            if (currentFragment instanceof FragmentHistory) {
                                ((FragmentHistory) currentFragment).RefreshListGui();
                            }
                        }
                    }
                }
            }.execute();
        } else {
            final String searchTag = extras.getString(EXTRA_SEARCH_TAG);
            Log.d("MAIN","received search request for tag 1: "+searchTag);
            if (searchTag != null) {
                Log.d("MAIN","received search request for tag 2: "+searchTag);
                Search(StationsFilter.SearchStyle.ByTagExact, searchTag);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (BuildConfig.DEBUG) {
            Log.d(TAG, "RESUMED");
        }

        setupBroadcastReceiver();

        CastHandler castHandler = ((RadioDroidApp) getApplication()).getCastHandler();
        castHandler.onCreate(this);
        castHandler.setActivity(this);

        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            appBarLayout.setExpanded(false);
        }

        Intent intent = getIntent();
        if (intent != null) {
            handleIntent(intent);
            setIntent(null);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        super.onCreateOptionsMenu(menu);
        // Inflate the menu; this adds items to the action bar if it is present.
        getMenuInflater().inflate(R.menu.menu_main, menu);

        final Toolbar myToolbar = (Toolbar) findViewById(R.id.my_awesome_toolbar);
        int toolbarInk = Utils.themeAttributeToColor(android.R.attr.textColorPrimary, this, Color.BLACK);
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.getIcon() != null) MenuItemCompat.setIconTintList(item, ColorStateList.valueOf(toolbarInk));
        }
        Drawable overflow = myToolbar.getOverflowIcon();
        if (overflow != null) {
            overflow = overflow.mutate();
            overflow.setTint(toolbarInk);
            myToolbar.setOverflowIcon(overflow);
        }
        menuItemSleepTimer = menu.findItem(R.id.action_set_sleep_timer);
        menuItemSearch = menu.findItem(R.id.action_search);
        menuItemDelete = menu.findItem(R.id.action_delete);
        menuItemSave = menu.findItem(R.id.action_save);
        menuItemLoad = menu.findItem(R.id.action_load);
        menuItemListView = menu.findItem(R.id.action_list_view);
        menuItemIconsView = menu.findItem(R.id.action_icons_view);
        menuItemAddAlarm = menu.findItem(R.id.action_add_alarm);
        mSearchView = (SearchView) MenuItemCompat.getActionView(menuItemSearch);
        Fragment current = mFragmentManager.findFragmentById(R.id.containerView);
        MenuItem inbox = menu.findItem(R.id.action_subscription_inbox);
        inbox.setVisible(current instanceof FragmentSettings);
        subscriptionBell = inbox.isVisible() ? inbox.getActionView() : null;
        if (subscriptionBell != null) {
            subscriptionBell.setOnClickListener(view -> showSubscriptionInbox());
            updateSubscriptionBell(SubscriptionNotifications.get(this).getUnreadCount());
        }
        boolean searchingFavorites = current instanceof FragmentStarred;
        boolean stations = current instanceof FragmentTabs;
        ToolbarSearch search = currentSearch();
        String restoredQuery = search == null ? "" : search.getSearchQuery();
        if (search != null) mSearchView.setQueryHint(getString(search.getSearchHint()));
        if (!TextUtils.equals(restoredQuery, mSearchView.getQuery())) {
            mSearchView.setOnQueryTextListener(null);
            if (!restoredQuery.isEmpty()) mSearchView.setIconified(false);
            mSearchView.setQuery(restoredQuery, false);
            mSearchView.clearFocus();
        }
        mSearchView.setOnQueryTextListener(this);
        mSearchView.setOnQueryTextFocusChangeListener((view, focused) -> {
            if (current instanceof SignalsFragment signal) signal.onSearchFocusChanged(focused);
            if (Utils.bottomNavigationEnabled(this)) {
                mBottomNavigationView.setVisibility(focused ? View.GONE : View.VISIBLE);
            }
        });
        if (Utils.bottomNavigationEnabled(this)) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(hasSecondaryPage());
            myToolbar.setNavigationOnClickListener(view -> navigateBack());
        }
        View header = findViewById(R.id.collapsible_toolbar);
        AppBarLayout.LayoutParams params = (AppBarLayout.LayoutParams) header.getLayoutParams();
        int scrollFlags = stations ? 0 : AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
                | AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS;
        if (params.getScrollFlags() != scrollFlags) {
            params.setScrollFlags(scrollFlags);
            header.setLayoutParams(params);
        }

        menuItemSleepTimer.setVisible(false);
        menuItemSearch.setVisible(search != null);
        menuItemDelete.setVisible(false);
        menuItemSave.setVisible(false);
        menuItemLoad.setVisible(false);
        menuItemListView.setVisible(false);
        menuItemIconsView.setVisible(false);
        if (current instanceof MediaView media) {
            menuItemIconsView.setVisible(!media.coversEnabled());
            menuItemListView.setVisible(media.coversEnabled());
        }
        menuItemAddAlarm.setVisible(false);
        boolean video = current instanceof YouTubeFragment;
        boolean podcasts = current instanceof PodcastFragment podcast && podcast.isSearchAvailable();
        boolean manageFeeds = current instanceof SignalsFragment feedManager && feedManager.getManagementSelected();
        boolean topicMode = current instanceof SignalsFragment topics && topics.getTopicMode();
        boolean signals = current instanceof SignalsFragment && !manageFeeds && !topicMode;
        boolean feedList = current instanceof SignalsFragment feeds && !feeds.getSavedSelected() && !topicMode;
        SignalArticleFragment article = current instanceof SignalArticleFragment reader ? reader : null;
        MenuItem sections = menu.findItem(R.id.media_navigation);
        boolean showAntennaMark = (podcasts && !((PodcastFragment) current).downloadsSelected()) || (signals && feedList);
        if (showAntennaMark) MenuItemCompat.setIconTintList(sections, null);
        sections.setVisible(video || podcasts || signals);
        menu.findItem(R.id.page_youtube_all).setVisible(video);
        menu.findItem(R.id.page_video).setVisible(video);
        menu.findItem(R.id.page_music).setVisible(video);
        menu.findItem(R.id.offlineTracks).setVisible(video);
        menu.findItem(R.id.page_subscriptions).setVisible(podcasts);
        menu.findItem(R.id.page_downloads).setVisible(podcasts);
        menu.findItem(R.id.podcastAddFeed).setVisible(podcasts);
        menu.findItem(R.id.page_signal_podcasts).setVisible(signals);
        menu.findItem(R.id.page_signal_all).setVisible(podcasts || signals);
        menu.findItem(R.id.page_signal_feeds).setVisible(podcasts || signals);
        menu.findItem(R.id.page_signal_saved).setVisible(podcasts || signals);
        menu.findItem(R.id.page_signal_topics).setVisible(podcasts || signals);
        menu.findItem(R.id.signalMarkAllRead).setVisible(current instanceof SignalsFragment timeline && timeline.canMarkAllRead());
        menu.findItem(R.id.signalShare).setVisible(article != null && article.hasLink());
        menu.findItem(R.id.signalBrowser).setVisible(article != null && article.hasLink());
        menu.findItem(R.id.action_mpd).setVisible(article == null);
        menu.findItem(R.id.signalSave).setVisible(article != null && article.hasArticle())
                .setTitle(article != null && article.isSaved() ? R.string.signals_remove_download : R.string.signals_save_offline);
        menu.findItem(R.id.signalListen).setVisible(article != null && article.hasArticle())
                .setTitle(article != null && article.isListening() ? R.string.signals_stop_listening : R.string.signals_listen);
        menu.findItem(R.id.signalSummarize).setVisible(article != null && article.canSummarize());
        menu.findItem(R.id.signalAddFeed).setVisible(feedList && !manageFeeds);
        menu.findItem(R.id.signalWatchPage).setVisible(feedList);
        menu.findItem(R.id.signalCheckNow).setVisible(feedList && !manageFeeds);
        menu.findItem(R.id.signalFeedSettings).setVisible(feedList && !manageFeeds && ((SignalsFragment) current).hasFeedSelected());
        menu.findItem(R.id.signalBrowse).setVisible(feedList && !manageFeeds);
        menu.findItem(R.id.signalRefreshDirectory).setVisible(feedList && !manageFeeds);
        menu.findItem(R.id.signalImport).setVisible(feedList);
        menu.findItem(R.id.signalExport).setVisible(feedList);
        if (current instanceof YouTubeFragment yt) {
            sections.setIcon(yt.isMusicMode() ? R.drawable.ic_music_mode : R.drawable.ic_youtube_24dp);
            menu.findItem(yt.isAllMode() ? R.id.page_youtube_all : yt.isMusicMode() ? R.id.page_music : R.id.page_video).setChecked(true);
        } else if (current instanceof PodcastFragment podcast) {
            sections.setIcon(podcast.downloadsSelected() ? R.drawable.ic_download_mode : R.drawable.ic_signals_toolbar_24dp);
            menu.findItem(podcast.downloadsSelected() ? R.id.page_downloads : R.id.page_subscriptions).setChecked(true);
        } else if (signals && current instanceof SignalsFragment feeds) {
            sections.setIcon(feeds.getSavedSelected() ? R.drawable.ic_download_mode : R.drawable.ic_signals_toolbar_24dp);
            menu.findItem(feeds.getAllSelected() ? R.id.page_signal_all
                    : feeds.getSavedSelected() ? R.id.page_signal_saved : R.id.page_signal_feeds).setChecked(true);
        }
        menu.findItem(R.id.action_station_filters).setVisible(stations);
        menu.findItem(R.id.nav_item_history).setVisible(searchingFavorites || stations);
        menu.findItem(R.id.action_add_station).setVisible(searchingFavorites || stations);
        menu.findItem(R.id.action_browser_prototype).setVisible(BuildConfig.WEB_PLAYER_PROTOTYPE);

        toolbarCanDownload = OfflineAudioActions.canDownload(AudioOutputs.currentStation(this));
        menu.findItem(R.id.action_download_current).setVisible(toolbarCanDownload && article == null);
        if (toolbarCanDownload && video) {
            // Leave room for the download, section, view and output icons while search is expanded.
            float density = getResources().getDisplayMetrics().density;
            int searchWidthDp = Math.max(96, getResources().getConfiguration().screenWidthDp - 224);
            mSearchView.setMaxWidth(Math.round(searchWidthDp * density));
        }

        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();

        if (current instanceof SubscriptionInboxFragment) {
            myToolbar.setTitle(R.string.notify_inbox_title);
        } else if (current instanceof OfflineAudioFragment) {
            myToolbar.setTitle(R.string.offline_audio_title);
        } else if (manageFeeds) {
            myToolbar.setTitle(R.string.signals_manage_feeds);
        } else if (topicMode && current instanceof SignalsFragment topics) {
            String title = topics.getTopicTitle();
            myToolbar.setTitle(title == null ? getString(R.string.signals_topics) : title);
        } else if (signals && current instanceof SignalsFragment feeds) {
            myToolbar.setTitle(feeds.getAllSelected() ? R.string.signals_all
                    : feedList ? R.string.signals : R.string.signals_saved);
        } else if (article != null) {
            myToolbar.setTitle(R.string.signals);
        } else if (current instanceof PodcastFragment) {
            menuItemSleepTimer.setVisible(true);
            myToolbar.setTitle(podcasts ? R.string.signals : R.string.podcasts);
        } else if (current instanceof YouTubeFragment youtube) {
            myToolbar.setTitle(youtube.isAllMode() ? R.string.youtube_all
                    : youtube.isMusicMode() ? R.string.youtube_music : R.string.nav_item_youtube);
        } else if (stations) {
            menuItemSleepTimer.setVisible(true);
            myToolbar.setTitle(R.string.nav_item_stations);
        } else if (searchingFavorites) {
            menuItemSleepTimer.setVisible(true);
            menuItemSave.setVisible(true);
            menuItemLoad.setVisible(true);
            menuItemSave.setTitle(R.string.nav_item_save_playlist);

            if (sharedPref.getBoolean("icons_only_favorites_style", false)) {
                menuItemListView.setVisible(true);
            } else if (sharedPref.getBoolean("load_icons", false)) {
                menuItemIconsView.setVisible(true);
            }
            if (radioDroidApp.getFavouriteManager().isEmpty()) {
                menuItemDelete.setVisible(false);
            } else {
                menuItemDelete.setVisible(true).setTitle(R.string.action_delete_favorites);
            }
            myToolbar.setTitle(R.string.nav_item_starred);
        } else if (current instanceof FragmentHistory) {
            menuItemSleepTimer.setVisible(true);
            menuItemSave.setVisible(true);
            menuItemSave.setTitle(R.string.nav_item_save_history_playlist);

            if (!radioDroidApp.getHistoryManager().isEmpty()) {
                menuItemDelete.setVisible(true).setTitle(R.string.action_delete_history);
            }
            myToolbar.setTitle(R.string.nav_item_history);
        } else if (current instanceof FragmentAlarm) {
            menuItemAddAlarm.setVisible(true);
            myToolbar.setTitle(R.string.settings_manage_alarms);
        }

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem menuItem) {
        int itemId = menuItem.getItemId();
        Fragment current = mFragmentManager.findFragmentById(R.id.containerView);
        if (itemId == R.id.action_download_current) {
            OfflineAudioActions.enqueue(this, AudioOutputs.currentStation(this));
            return true;
        }
        if (current instanceof PodcastFragment || current instanceof SignalsFragment) {
            if (itemId == R.id.page_signal_podcasts || itemId == R.id.page_signal_all
                    || itemId == R.id.page_signal_feeds || itemId == R.id.page_signal_saved) {
                if (mSearchView != null) mSearchView.clearFocus();
                String section = itemId == R.id.page_signal_all ? "all" : itemId == R.id.page_signal_podcasts ? "podcasts"
                        : itemId == R.id.page_signal_feeds ? "feeds" : "saved";
                sharedPref.edit().putString("signals_section", section).apply();
                Fragment next = switch (section) {
                    case "all" -> SignalsFragment.forAll();
                    case "feeds" -> SignalsFragment.forSection(false);
                    case "saved" -> SignalsFragment.forSection(true);
                    default -> new PodcastFragment();
                };
                mFragmentManager.beginTransaction().replace(R.id.containerView, next)
                        .runOnCommit(this::invalidateOptionsMenu).commit();
                return true;
            }
        }
        if (itemId == R.id.page_signal_topics) {
            openPage(SignalsFragment.forTopics());
            return true;
        }
        if (current instanceof SignalsFragment feeds) {
            if (itemId == R.id.signalMarkAllRead) { feeds.markAllRead(); return true; }
            if (itemId == R.id.signalAddFeed) { feeds.addFeed(); return true; }
            if (itemId == R.id.signalWatchPage) { feeds.watchPage(); return true; }
            if (itemId == R.id.signalCheckNow) { feeds.refresh(); return true; }
            if (itemId == R.id.signalFeedSettings) { feeds.configureFeed(); return true; }
            if (itemId == R.id.signalBrowse) { feeds.browse(); return true; }
            if (itemId == R.id.signalRefreshDirectory) { feeds.refreshDirectory(); return true; }
            if (itemId == R.id.signalImport) { feeds.importSubscriptions(); return true; }
            if (itemId == R.id.signalExport) { feeds.exportSubscriptions(); return true; }
        } else if (current instanceof SignalArticleFragment article) {
            if (itemId == R.id.signalShare) { article.share(); return true; }
            if (itemId == R.id.signalBrowser) { article.openBrowser(); return true; }
            if (itemId == R.id.signalSave) { article.toggleOffline(); return true; }
            if (itemId == R.id.signalListen) { article.listen(); return true; }
            if (itemId == R.id.signalSummarize) { article.summarize(); return true; }
        }
        if (current instanceof YouTubeFragment yt) {
            if (itemId == R.id.offlineTracks) {
                openPage(new OfflineAudioFragment());
                return true;
            }
            if (itemId == R.id.page_youtube_all) {
                yt.selectAllMode();
                return true;
            }
            if (itemId == R.id.page_video || itemId == R.id.page_music) {
                yt.selectMusicMode(itemId == R.id.page_music);
                return true;
            }
        } else if (current instanceof PodcastFragment podcast) {
            if (itemId == R.id.podcastAddFeed) { podcast.addFeed(); return true; }
            if (itemId == R.id.page_subscriptions || itemId == R.id.page_downloads) {
                podcast.selectDownloads(itemId == R.id.page_downloads);
                return true;
            }
        }
        if (itemId == android.R.id.home) {
            if (hasSecondaryPage()) navigateBack();
            else mDrawerLayout.openDrawer(GravityCompat.START);
            return true;
        }
        if (itemId == R.id.nav_item_history) {
            openPage(new FragmentHistory());
            return true;
        }
        if (itemId == R.id.action_station_filters && current instanceof FragmentTabs) {
            ((FragmentTabs) current).showFilterMenu();
            return true;
        }
        if (itemId == R.id.action_save) {
            if (current instanceof FragmentHistory) {
                exportHistory.launch("history.m3u");
            } else {
                exportFavorites.launch("playlist.m3u");
            }
            return true;
        }
        if (itemId == R.id.action_load) {
            importFavorites.launch(new String[]{"*/*"});
            return true;
        }
        if (itemId == R.id.action_set_sleep_timer) {
            changeTimer();
            return true;
        }
        if (itemId == R.id.action_mpd) {
            showAudioOutput();
            return true;
        }
        if (itemId == R.id.action_delete) {
            if (current instanceof FragmentHistory) {
                new AlertDialog.Builder(this)
                        .setMessage(this.getString(R.string.alert_delete_history))
                        .setCancelable(true)
                        .setPositiveButton(this.getString(R.string.yes), new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int id) {
                                RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                                HistoryManager historyManager = radioDroidApp.getHistoryManager();

                                historyManager.clear();

                                Toast toast = Toast.makeText(getApplicationContext(), getString(R.string.notify_deleted_history), Toast.LENGTH_SHORT);
                                toast.show();
                                recreate();
                            }
                        })
                        .setNegativeButton(this.getString(R.string.no), null)
                        .show();
            }
            if (selectedMenuItem == R.id.nav_item_starred) {
                new AlertDialog.Builder(this)
                        .setMessage(this.getString(R.string.alert_delete_favorites))
                        .setCancelable(true)
                        .setPositiveButton(this.getString(R.string.yes), new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int id) {
                                RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
                                FavouriteManager favouriteManager = radioDroidApp.getFavouriteManager();

                                favouriteManager.clear();

                                Toast toast = Toast.makeText(getApplicationContext(), getString(R.string.notify_deleted_favorites), Toast.LENGTH_SHORT);
                                toast.show();
                                recreate();
                            }
                        })
                        .setNegativeButton(this.getString(R.string.no), null)
                        .show();
            }
            return true;
        }
        if ((itemId == R.id.action_list_view || itemId == R.id.action_icons_view)
                && mFragmentManager.findFragmentById(R.id.containerView) instanceof MediaView media) {
            media.setCovers(itemId == R.id.action_icons_view);
            return true;
        }
        if (itemId == R.id.action_list_view) {
            sharedPref.edit().putBoolean("icons_only_favorites_style", false).apply();
            recreate();
            return true;
        }
        if (itemId == R.id.action_icons_view) {
            sharedPref.edit().putBoolean("icons_only_favorites_style", true).apply();
            recreate();
            return true;
        }
        if (itemId == R.id.action_add_alarm) {
            AlarmEditorDialog.open(this);
            return true;
        }
        if (itemId == R.id.action_add_station) {
            StationEditorDialog.open(this, null);
            return true;
        }
        if (itemId == R.id.action_browser_prototype && BuildConfig.WEB_PLAYER_PROTOTYPE) {
            startActivity(new Intent().setClassName(this, getPackageName() + ".browser.BrowserPrototypeActivity"));
            return true;
        }
        return super.onOptionsItemSelected(menuItem);
    }

    private void updateSubscriptionBell(int unread) {
        if (subscriptionBell == null) return;
        TextView count = subscriptionBell.findViewById(R.id.subscriptionUnreadCount);
        count.setVisibility(unread == 0 ? View.GONE : View.VISIBLE);
        count.setText(unread > 99 ? getString(R.string.notify_badge_overflow)
                : java.text.NumberFormat.getIntegerInstance().format(unread));
        subscriptionBell.setContentDescription(unread == 0 ? getString(R.string.notify_inbox_title)
                : getString(R.string.notify_bell_label,
                getResources().getQuantityString(R.plurals.notification_unread, unread, unread)));
    }

    private void showSubscriptionInbox() {
        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) toggleBottomSheetState();
        if (!(mFragmentManager.findFragmentById(R.id.containerView) instanceof SubscriptionInboxFragment)) {
            openPage(new SubscriptionInboxFragment());
        }
    }

    public void updateSignalReadAction(SignalsFragment timeline) {
        if (mFragmentManager.findFragmentById(R.id.containerView) != timeline) return;
        Toolbar toolbar = findViewById(R.id.my_awesome_toolbar);
        MenuItem item = toolbar.getMenu().findItem(R.id.signalMarkAllRead);
        if (item != null) item.setVisible(timeline.canMarkAllRead());
    }

    public void openPage(Fragment page) {
        if (mFragmentManager.isStateSaved()) return;
        if (mSearchView != null) mSearchView.clearFocus();
        mFragmentManager.beginTransaction().replace(R.id.containerView, page)
                .addToBackStack(String.valueOf(FRAGMENT_FROM_BACKSTACK)).commit();
        invalidateOptionsMenu();
        appBarLayout.setExpanded(true);
    }

    public void toggleBottomSheetState() {
        if (playerBottomSheet.getState() == BottomSheetBehavior.STATE_EXPANDED) {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_COLLAPSED);
        } else {
            playerBottomSheet.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
    }

    public void requestAlarmNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !sharedPref.getBoolean("asked_for_alarm_notifications", false)) {
            sharedPref.edit().putBoolean("asked_for_alarm_notifications", true).apply();
            requestAlarmNotifications.launch(Manifest.permission.POST_NOTIFICATIONS);
        }
    }

    private void setupStartUpFragment() {
        // This will restore fragment that was shown before activity was recreated
        if (instanceStateWasSaved) {
            invalidateOptionsMenu();
            checkMenuItems();
            return;
        }

        RadioDroidApp radioDroidApp = (RadioDroidApp) getApplication();
        HistoryManager hm = radioDroidApp.getHistoryManager();
        FavouriteManager fm = radioDroidApp.getFavouriteManager();

        final String startupAction = sharedPref.getString("startup_action", getString(R.string.startup_show_history));

        if (startupAction.equals(getResources().getString(R.string.startup_show_history)) && hm.isEmpty()) {
            selectMenuItem(R.id.nav_item_stations);
            return;
        }

        if (startupAction.equals(getResources().getString(R.string.startup_show_favorites)) && fm.isEmpty()) {
            selectMenuItem(R.id.nav_item_stations);
            return;
        }

        if (startupAction.equals(getResources().getString(R.string.startup_show_history))) {
            if (Utils.bottomNavigationEnabled(this)) {
                selectMenuItem(R.id.nav_item_stations);
                openPage(new FragmentHistory());
            } else {
                selectMenuItem(R.id.nav_item_history);
            }
        } else if (startupAction.equals(getResources().getString(R.string.startup_show_favorites))) {
            selectMenuItem(R.id.nav_item_starred);
        } else if (startupAction.equals(getResources().getString(R.string.startup_show_all_stations)) || selectedMenuItem < 0) {
            selectMenuItem(R.id.nav_item_stations);
        } else {
            selectMenuItem(selectedMenuItem);
        }
    }

    private void selectMenuItem(int itemId) {
        MenuItem item;
        if (Utils.bottomNavigationEnabled(this))
            item = mBottomNavigationView.getMenu().findItem(itemId);
        else
            item = mNavigationView.getMenu().findItem(itemId);

        if (item != null) {
            onNavigationItemSelected(item);
        } else {
            selectedMenuItem = R.id.nav_item_stations;
            onNavigationItemSelected(null);
        }
    }

    void showStationDirectory() {
        selectMenuItem(R.id.nav_item_stations);
    }

    private void checkMenuItems() {
        if (mBottomNavigationView.getMenu().findItem(selectedMenuItem) != null)
            mBottomNavigationView.getMenu().findItem(selectedMenuItem).setChecked(true);

        if (mNavigationView.getMenu().findItem(selectedMenuItem) != null)
            mNavigationView.getMenu().findItem(selectedMenuItem).setChecked(true);
    }

    public void Search(StationsFilter.SearchStyle searchStyle, String query) {
        Log.d("MAIN", "Search() searchstyle=" + searchStyle + " query=" + query);
        Fragment currentFragment = mFragmentManager.findFragmentById(R.id.containerView);
        if (currentFragment instanceof FragmentTabs) {
            ((FragmentTabs) currentFragment).Search(searchStyle, query);
        } else {
            String backStackTag = String.valueOf(R.id.nav_item_stations);
            FragmentTabs f = new FragmentTabs();
            FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
            if (Utils.bottomNavigationEnabled(this)) {
                fragmentTransaction.replace(R.id.containerView, f)
                        .runOnCommit(this::invalidateOptionsMenu).commit();
                mBottomNavigationView.getMenu().findItem(R.id.nav_item_stations).setChecked(true);
            } else {
                fragmentTransaction.replace(R.id.containerView, f).addToBackStack(backStackTag).commit();
                mNavigationView.getMenu().findItem(R.id.nav_item_stations).setChecked(true);
            }

            f.Search(searchStyle, query);
            selectedMenuItem = R.id.nav_item_stations;
            invalidateOptionsMenu();
        }

    }

    public void SearchStations(@NonNull String query) {
        Log.d("MAIN", "SearchStations() " + query);
        Fragment currentFragment = mFragmentManager.findFragmentById(R.id.containerView);
        if (currentFragment instanceof IFragmentSearchable) {
            ((IFragmentSearchable) currentFragment).Search(StationsFilter.SearchStyle.ByName, query);
        }
    }

    void clearStationSearch() {
        if (mSearchView != null) {
            mSearchView.setQuery("", false);
            mSearchView.setIconified(true);
        }
    }

    public void finishSearchInput() {
        if (mSearchView != null) mSearchView.clearFocus();
    }

//    public void togglePlayer() {
//        FragmentTransaction fragmentTransaction = mFragmentManager.beginTransaction();
//        if (smallPlayerFragment.isDetached()) {
//            fragmentTransaction.attach(smallPlayerFragment);
//            fragmentTransaction.detach(fullPlayerFragment);
//        } else {
//            fragmentTransaction.attach(fullPlayerFragment);
//            fragmentTransaction.detach(smallPlayerFragment);
//        }
//
//        fragmentTransaction.commit();
//    }

    private ToolbarSearch currentSearch() {
        Fragment current = mFragmentManager.findFragmentById(R.id.containerView);
        if (!(current instanceof ToolbarSearch) || current.getView() == null) return null;
        ToolbarSearch search = (ToolbarSearch) current;
        return search.isSearchAvailable() ? search : null;
    }

    @Override
    public boolean onQueryTextSubmit(String query) {
        ToolbarSearch search = currentSearch();
        if (search != null) search.onSearchSubmitted(query);
        mSearchView.clearFocus();
        return true;
    }

    @Override
    public boolean onQueryTextChange(String newText) {
        ToolbarSearch search = currentSearch();
        if (search != null) search.onSearchChanged(newText);
        return true;
    }

    private void showMeteredConnectionDialog(@NonNull Runnable playFunc) {
        Resources res = this.getResources();
        String title = res.getString(R.string.alert_metered_connection_title);
        String text = res.getString(R.string.alert_metered_connection_message);
        meteredConnectionAlertDialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(text)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> playFunc.run())
                .setOnDismissListener(dialog -> meteredConnectionAlertDialog = null)
                .create();

        meteredConnectionAlertDialog.show();
    }

    private void setupBroadcastReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_HIDE_LOADING);
        filter.addAction(ACTION_SHOW_LOADING);
        filter.addAction(PlayerService.PLAYER_SERVICE_STATE_CHANGE);
        filter.addAction(PlayerService.PLAYER_SERVICE_META_UPDATE);
        filter.addAction(PlayerService.PLAYER_SERVICE_BOUND);
        filter.addAction(PlayerService.PLAYER_SERVICE_METERED_CONNECTION);
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                boolean canDownload = OfflineAudioActions.canDownload(AudioOutputs.currentStation(ActivityMain.this));
                if (toolbarCanDownload != canDownload) invalidateOptionsMenu();
                if (intent.getAction().equals(ACTION_HIDE_LOADING)) {
                    hideLoadingIcon();
                } else if (intent.getAction().equals(ACTION_SHOW_LOADING)) {
                    showLoadingIcon();
                } else if (intent.getAction().equals(PlayerService.PLAYER_SERVICE_METERED_CONNECTION)) {
                    if (meteredConnectionAlertDialog != null) {
                        meteredConnectionAlertDialog.cancel();
                        meteredConnectionAlertDialog = null;
                    }

                    PlayerType playerType = intent.getParcelableExtra(PlayerService.PLAYER_SERVICE_METERED_CONNECTION_PLAYER_TYPE);

                    switch (playerType) {
                        case RADIODROID:
                            showMeteredConnectionDialog(() -> Utils.play((RadioDroidApp) getApplication(), PlayerServiceUtil.getCurrentStation()));
                            break;
                        case EXTERNAL:
                            DataRadioStation currentStation = PlayerServiceUtil.getCurrentStation();
                            if (currentStation != null) {
                                showMeteredConnectionDialog(() -> PlayStationTask.playExternal(currentStation, ActivityMain.this).execute());
                            }
                            break;
                        default:
                            Log.e(TAG, String.format("broadcastReceiver unexpected PlayerType '%s'", playerType.toString()));
                    }
                } else if (intent.getAction().equals(PlayerService.PLAYER_SERVICE_STATE_CHANGE)) {
                    if (PlayerServiceUtil.isPlaying()) {
                        if (meteredConnectionAlertDialog != null) {
                            meteredConnectionAlertDialog.cancel();
                            meteredConnectionAlertDialog = null;
                        }
                    }
                }
            }
        };

        LocalBroadcastManager.getInstance(this).registerReceiver(broadcastReceiver, filter);
    }

    // Loading listener
    private void showLoadingIcon() {
        findViewById(R.id.progressBarLoading).setVisibility(View.VISIBLE);
    }

    private void hideLoadingIcon() {
        findViewById(R.id.progressBarLoading).setVisibility(View.GONE);
    }

    private void changeTimer() {
        final AlertDialog.Builder seekDialog = new AlertDialog.Builder(this);
        View seekView = View.inflate(this, R.layout.layout_timer_chooser, null);

        seekDialog.setTitle(R.string.sleep_timer_title);
        seekDialog.setView(seekView);

        final TextView seekTextView = (TextView) seekView.findViewById(R.id.timerTextView);
        final SeekBar seekBar = (SeekBar) seekView.findViewById(R.id.timerSeekBar);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                seekTextView.setText(String.valueOf(progress));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {

            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {

            }
        });

        long currenTimerSeconds = PlayerServiceUtil.getTimerSeconds();
        long currentTimer;
        if (currenTimerSeconds <= 0) {
            currentTimer = sharedPref.getInt("sleep_timer_default_minutes", 10);
        } else if (currenTimerSeconds < 60) {
            currentTimer = 1;
        } else {
            currentTimer = currenTimerSeconds / 60;
        }
        seekBar.setProgress((int) currentTimer);
        seekDialog.setPositiveButton(R.string.sleep_timer_apply, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                PlayerServiceUtil.clearTimer();
                PlayerServiceUtil.addTimer(seekBar.getProgress() * 60);
                sharedPref.edit().putInt("sleep_timer_default_minutes", seekBar.getProgress()).apply();
            }
        });

        seekDialog.setNegativeButton(R.string.sleep_timer_clear, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                PlayerServiceUtil.clearTimer();
            }
        });

        seekDialog.create();
        seekDialog.show();
    }

    private void showAudioOutput() {
        Utils.showOutputPicker(getSupportFragmentManager(),
                AudioOutputs.currentStation(this));
    }

    public final Toolbar getToolbar() {
        return (Toolbar) findViewById(R.id.my_awesome_toolbar);
    }

    @Override
    public void onSearchResultClicked(SearchPreferenceResult result) {
        result.closeSearchPage(this);
        getSupportFragmentManager().popBackStack();
        FragmentSettings f = FragmentSettings.openNewSettingsSubFragment(this, result.getScreen());
        result.highlight(f);
    }

    @Override
    public void invalidateOptionsMenuForCast() {
        LocalBroadcastManager.getInstance(this).sendBroadcast(new Intent(AudioOutputs.ACTION_DEVICES_CHANGED));
        invalidateOptionsMenu();
    }
}
