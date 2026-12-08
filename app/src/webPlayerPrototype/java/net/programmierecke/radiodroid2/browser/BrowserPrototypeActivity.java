package net.programmierecke.radiodroid2.browser;

import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import net.programmierecke.radiodroid2.R;
import net.programmierecke.radiodroid2.Utils;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.MediaSession;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebExtensionController;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class BrowserPrototypeActivity extends AppCompatActivity {
    private static final String TAG = "AntennaWebPlayer";
    private static final String YOUTUBE = "https://www.youtube.com";
    private static final String MUSIC = "https://music.youtube.com";
    private static final String ADBLOCK_ID = "{d10d0bf8-f5b5-c8b4-a8b2-2b9879e08c5d}";
    private static final String ADBLOCK_DOWNLOAD =
            "https://addons.mozilla.org/firefox/downloads/file/5336349/adblock_plus-4.54.0.xpi";

    private static GeckoRuntime runtime;
    private final GeckoSession session = new GeckoSession();
    private GeckoView browser;
    private View controls;
    private EditText address;
    private TextView filterStatus;
    private View filterButton;
    private WebExtensionController extensions;
    private WebExtension adblock;
    private boolean music;
    private boolean canGoBack;
    private boolean fullScreen;
    private String pageHost;
    private String pageUrl;
    private long lastPositionLog;

    private final WebExtension.ActionDelegate filterActions = new WebExtension.ActionDelegate() {
        @Override
        public void onBrowserAction(@NonNull WebExtension extension, @Nullable GeckoSession tab,
                                    @NonNull WebExtension.Action action) {
            if (tab != session || adblock == null || !adblock.metaData.enabled) return;
            showFilterStatus(action.badgeText);
            if (action.badgeText != null && !action.badgeText.isEmpty() && pageHost != null) {
                Log.d(TAG, "Adblock Plus badge " + pageHost + ": " + action.badgeText);
            }
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle state) {
        setTheme(Utils.getThemeResId(this));
        super.onCreate(state);
        setContentView(R.layout.activity_browser_prototype);
        browser = findViewById(R.id.browser_web);
        controls = findViewById(R.id.browser_controls);
        address = findViewById(R.id.browser_address);
        filterStatus = findViewById(R.id.browser_filter_status);
        filterButton = findViewById(R.id.browser_filter);
        View root = findViewById(R.id.browser_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        if (runtime == null) runtime = createBrowserRuntime();
        extensions = runtime.getWebExtensionController();
        extensions.setAddonManagerDelegate(new WebExtensionController.AddonManagerDelegate() {
            @Override
            public void onReady(@NonNull WebExtension extension) {
                if (ADBLOCK_ID.equals(extension.id)) setFilter(extension);
            }
        });
        configureSession();
        session.open(runtime);
        browser.setSession(session);
        extensions.setTabActive(session, true);

        findViewById(R.id.browser_close).setOnClickListener(view -> finish());
        findViewById(R.id.browser_youtube).setOnClickListener(view -> openService(false));
        findViewById(R.id.browser_music).setOnClickListener(view -> openService(true));
        findViewById(R.id.browser_go).setOnClickListener(view -> openAddress());
        findViewById(R.id.browser_reload).setOnClickListener(view -> session.reload());
        filterButton.setOnClickListener(view -> showFilterMenu());
        address.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            openAddress();
            return true;
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (fullScreen) session.exitFullScreen();
                else if (canGoBack) session.goBack();
                else finish();
            }
        });
        loadExtension();
        openService(false);
    }

    private GeckoRuntime createBrowserRuntime() {
        GeckoRuntimeSettings.Builder settings = new GeckoRuntimeSettings.Builder();
        if ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)) {
            File config = new File(getFilesDir(), "browser-emulator.yaml");
            // The Android emulator's virtual video codecs can leave YouTube buffering at 0:00.
            try (FileOutputStream stream = new FileOutputStream(config)) {
                stream.write("prefs:\n  media.hardware-video-decoding.enabled: false\n"
                        .getBytes(StandardCharsets.UTF_8));
                settings.configFilePath(config.getAbsolutePath());
            } catch (IOException error) {
                Log.w(TAG, "Could not configure emulator decoding", error);
            }
        }
        return GeckoRuntime.create(getApplicationContext(), settings.build());
    }

    private void configureSession() {
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onLocationChange(@NonNull GeckoSession tab, @Nullable String url,
                                         @NonNull List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                                         @NonNull Boolean userGesture) {
                pageUrl = url;
                pageHost = url == null ? null : Uri.parse(url).getHost();
                lastPositionLog = 0;
                showFilterStatus(null);
                if (isWebUrl(url)) {
                    music = MUSIC.equals("https://" + pageHost);
                    if (!address.hasFocus()) address.setText(url);
                }
            }

            @Override
            public void onCanGoBack(@NonNull GeckoSession tab, boolean canGoBackNow) {
                canGoBack = canGoBackNow;
            }

            @Override
            public GeckoResult<AllowOrDeny> onLoadRequest(@NonNull GeckoSession tab,
                                                         @NonNull LoadRequest request) {
                if (isWebUrl(request.uri) || isFilterPage(request.uri)
                        || request.uri.equals("about:blank")) {
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW);
                }
                if (request.hasUserGesture) {
                    Toast.makeText(BrowserPrototypeActivity.this, R.string.browser_unavailable_link,
                            Toast.LENGTH_SHORT).show();
                }
                return GeckoResult.fromValue(AllowOrDeny.DENY);
            }

            @Override
            public GeckoResult<GeckoSession> onNewSession(@NonNull GeckoSession tab, @NonNull String uri) {
                if (isWebUrl(uri) || isFilterPage(uri)) browser.post(() -> session.loadUri(uri));
                return GeckoResult.fromValue(null);
            }
        });

        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onFullScreen(@NonNull GeckoSession tab, boolean requested) {
                fullScreen = requested;
                controls.setVisibility(requested ? View.GONE : View.VISIBLE);
                WindowInsetsControllerCompat bars = ViewCompat.getWindowInsetsController(browser);
                if (bars != null) {
                    if (requested) bars.hide(WindowInsetsCompat.Type.systemBars());
                    else bars.show(WindowInsetsCompat.Type.systemBars());
                }
            }
        });
        session.setMediaSessionDelegate(new MediaSession.Delegate() {
            @Override
            public void onPlay(@NonNull GeckoSession tab, @NonNull MediaSession media) {
                Log.d(TAG, "Media playing: " + pageHost);
            }

            @Override
            public void onPositionState(@NonNull GeckoSession tab, @NonNull MediaSession media,
                                        @NonNull MediaSession.PositionState state) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastPositionLog < 5000) return;
                lastPositionLog = now;
                Log.d(TAG, "Media position " + pageHost + ": " + state.position + "s / " + state.duration + "s");
            }
        });
    }

    private void openService(boolean isMusic) {
        music = isMusic;
        WindowInsetsControllerCompat keyboard = ViewCompat.getWindowInsetsController(address);
        if (keyboard != null) keyboard.hide(WindowInsetsCompat.Type.ime());
        address.clearFocus();
        browser.requestFocus();
        session.loadUri(isMusic ? MUSIC + "/" : YOUTUBE + "/");
    }

    private void openAddress() {
        String input = address.getText().toString().trim();
        if (input.isEmpty()) return;
        String target = input;
        if (!isWebUrl(target)) {
            if (input.matches("(?i)(?:www\\.|m\\.|music\\.)?(?:youtube\\.com|youtu\\.be)(?:[/?#].*)?")) {
                target = "https://" + input;
            } else {
                Uri.Builder search = Uri.parse(music ? MUSIC : YOUTUBE).buildUpon();
                target = search.appendPath(music ? "search" : "results")
                        .appendQueryParameter(music ? "q" : "search_query", input).build().toString();
            }
        }
        WindowInsetsControllerCompat keyboard = ViewCompat.getWindowInsetsController(address);
        if (keyboard != null) keyboard.hide(WindowInsetsCompat.Type.ime());
        address.clearFocus();
        browser.requestFocus();
        session.loadUri(target);
    }

    private static boolean isWebUrl(@Nullable String url) {
        if (url == null) return false;
        Uri uri = Uri.parse(url);
        return uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme())
                || "http".equalsIgnoreCase(uri.getScheme()));
    }

    private boolean isFilterPage(String url) {
        return adblock != null && adblock.metaData.baseUrl != null && url.startsWith(adblock.metaData.baseUrl);
    }

    private void openFilterOptions(boolean advanced) {
        if (adblock == null || !adblock.metaData.enabled || adblock.metaData.baseUrl == null) return;
        // The signed extension routes Android to mobile-options.html by default.
        // Its desktop page exposes both Acceptable Ads and the filter-list update tools.
        String section = advanced ? "advanced" : "general";
        String options = Uri.parse(adblock.metaData.baseUrl).buildUpon().appendPath("desktop-options.html")
                .appendQueryParameter("section", section).fragment(section).build().toString();
        // Reopen the document when changing sections so it can query the add-on's current state.
        if (options.equals(pageUrl)) session.reload();
        else session.loadUri(options);
        findViewById(R.id.browser_reload).setVisibility(View.VISIBLE);
    }

    private void loadExtension() {
        extensions.list().accept(installed -> {
            if (isDestroyed()) return;
            for (WebExtension extension : installed) {
                if (ADBLOCK_ID.equals(extension.id)) {
                    setFilter(extension);
                    return;
                }
            }
            showFilterStatus(null);
        }, this::extensionError);
    }

    private void showFilterMenu() {
        if (adblock == null) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.browser_filter)
                    .setMessage(R.string.browser_install_prompt)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> installFilter())
                    .show();
            return;
        }
        PopupMenu menu = new PopupMenu(this, filterButton);
        if (adblock.metaData.baseUrl != null && adblock.metaData.enabled) {
            menu.getMenu().add(R.string.browser_filter_settings).setOnMenuItemClickListener(item -> {
                openFilterOptions(false);
                return true;
            });
            menu.getMenu().add(R.string.browser_filter_refresh).setOnMenuItemClickListener(item -> {
                openFilterOptions(true);
                return true;
            });
        }
        menu.getMenu().add(adblock.metaData.enabled ? R.string.browser_filter_pause
                : R.string.browser_filter_resume).setOnMenuItemClickListener(item -> {
            GeckoResult<WebExtension> result = adblock.metaData.enabled
                    ? extensions.disable(adblock, WebExtensionController.EnableSource.USER)
                    : extensions.enable(adblock, WebExtensionController.EnableSource.USER);
            result.accept(updated -> {
                setFilter(updated);
                if (!isDestroyed()) session.reload();
            }, this::extensionError);
            return true;
        });
        menu.show();
    }

    private void installFilter() {
        filterButton.setEnabled(false);
        filterStatus.setText(R.string.browser_installing);
        extensions.setPromptDelegate(new WebExtensionController.PromptDelegate() {
            @Override
            public GeckoResult<WebExtension.PermissionPromptResponse> onInstallPromptRequest(
                    @NonNull WebExtension extension, @NonNull String[] permissions,
                    @NonNull String[] origins, @NonNull String[] dataCollectionPermissions) {
                return GeckoResult.fromValue(new WebExtension.PermissionPromptResponse(
                        ADBLOCK_ID.equals(extension.id), false, false));
            }
        });
        extensions.install(ADBLOCK_DOWNLOAD, WebExtensionController.INSTALLATION_METHOD_MANAGER)
                .accept(extension -> {
                    extensions.setPromptDelegate(null);
                    if (adblock == null || extension.metaData.optionsPageUrl != null) setFilter(extension);
                    if (!isDestroyed()) session.reload();
                }, error -> {
                    extensions.setPromptDelegate(null);
                    extensionError(error);
                });
    }

    private void setFilter(@NonNull WebExtension extension) {
        if (isDestroyed()) return;
        adblock = extension;
        session.getWebExtensionController().setActionDelegate(extension, filterActions);
        filterButton.setEnabled(true);
        showFilterStatus(null);
        Log.d(TAG, "Adblock Plus " + extension.metaData.version + " enabled=" + extension.metaData.enabled);
    }

    private void showFilterStatus(@Nullable String badge) {
        if (adblock == null) filterStatus.setText(R.string.browser_filter_missing);
        else if (!adblock.metaData.enabled) filterStatus.setText(R.string.browser_filter_disabled);
        else if (badge == null || badge.isEmpty()) {
            filterStatus.setText(getString(R.string.browser_filter_ready, adblock.metaData.version));
        } else {
            filterStatus.setText(getString(R.string.browser_filter_count, badge));
        }
    }

    private void extensionError(@NonNull Throwable error) {
        Log.w(TAG, "Adblock Plus setup failed", error);
        if (isDestroyed()) return;
        filterButton.setEnabled(true);
        filterStatus.setText(R.string.browser_filter_error);
    }

    @Override
    protected void onDestroy() {
        extensions.setAddonManagerDelegate(null);
        extensions.setTabActive(session, false);
        browser.releaseSession();
        session.close();
        super.onDestroy();
    }
}
