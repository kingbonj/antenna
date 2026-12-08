package net.programmierecke.radiodroid2;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.webkit.MimeTypeMap;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceManager;

import com.mikepenz.iconics.IconicsColor;
import com.mikepenz.iconics.IconicsDrawable;
import com.mikepenz.iconics.IconicsSize;
import com.mikepenz.iconics.typeface.IIcon;

import net.programmierecke.radiodroid2.players.dlna.DlnaRenderer;
import net.programmierecke.radiodroid2.players.selector.PlayerSelectorDialog;
import net.programmierecke.radiodroid2.players.selector.PlayerType;
import net.programmierecke.radiodroid2.service.ConnectivityChecker;
import net.programmierecke.radiodroid2.service.PlayerServiceUtil;
import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.podcast.PodcastLibrary;

import net.programmierecke.radiodroid2.proxy.ProxySettings;
import net.programmierecke.radiodroid2.utils.Tls12SocketFactory;
import net.programmierecke.radiodroid2.youtube.YouTubeAudio;

import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import okhttp3.Authenticator;
import okhttp3.ConnectionSpec;
import okhttp3.Credentials;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.Route;
import okhttp3.TlsVersion;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class Utils {
    private static int loadIcons = -1;

    public static int parseIntWithDefault(String number, int defaultVal) {
        try {
            return Integer.parseInt(number);
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }

    public static String downloadFeedRelative(OkHttpClient httpClient, Context context,
                                              String path, boolean forceUpdate,
                                              Map<String, String> params) {
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        RadioBrowserDirectory.Result result = app.getDirectory().fetch(httpClient, path, forceUpdate, params);
        return result == null ? null : result.body;
    }

    public static String getPlayableStationLink(OkHttpClient httpClient, Context context, DataRadioStation station) {
        String id = station.StationUuid;
        if (station.isYouTube()) {
            return YouTubeAudio.resolvePlayableUrl(station, false);
        }
        if (station.isPodcast()) return isStreamUrl(station.StreamUrl) ? station.StreamUrl : null;
        if (!TextUtils.isEmpty(id) && !id.startsWith(DataRadioStation.LOCAL_STATION_PREFIX)) {
            String resolved = getRealStationLink(httpClient, context, id);
            if (isStreamUrl(resolved)) {
                return resolved;
            }
        }
        if (isStreamUrl(station.StreamUrl)) {
            return station.StreamUrl;
        }
        RadioDroidApp app = (RadioDroidApp) context.getApplicationContext();
        String bundled = app.getFallbackStationsManager().getStreamUrl(id);
        return isStreamUrl(bundled) ? bundled : null;
    }

    private static boolean isStreamUrl(String url) {
        return !TextUtils.isEmpty(url) && HttpUrl.parse(url) != null;
    }

    private static String getRealStationLink(OkHttpClient httpClient, Context ctx, String stationId) {
        Log.i("UTIL", "StationUUID:" + stationId);
        String result = Utils.downloadFeedRelative(httpClient, ctx, "json/url/" + stationId, true, null);
        if (result != null) {
            Log.i("UTIL", result);
            JSONObject jsonObj;
            try {
                jsonObj = new JSONObject(result);
                return jsonObj.getString("url");
            } catch (Exception e) {
                Log.e("UTIL", "getRealStationLink() " + e);
            }
        }
        return null;
    }

    public static DataRadioStation getStationByUuid(OkHttpClient httpClient, Context ctx, String stationUuid) {
        String result = downloadFeedRelative(httpClient, ctx, "json/stations/byuuid/" + stationUuid,
                true, null);
        List<DataRadioStation> stations = DataRadioStation.DecodeJson(result);
        return stations.size() == 1 ? stations.get(0) : null;
    }

    public static List<DataRadioStation> getStationsByUuid(OkHttpClient httpClient, Context ctx,
                                                           Iterable<String> ids) {
        return getStationsByUuid(httpClient, ctx, ids, false);
    }

    public static List<DataRadioStation> getLiveStationsByUuid(OkHttpClient httpClient, Context ctx,
                                                               Iterable<String> ids) {
        return getStationsByUuid(httpClient, ctx, ids, true);
    }

    private static List<DataRadioStation> getStationsByUuid(OkHttpClient httpClient, Context ctx,
                                                            Iterable<String> ids, boolean liveOnly) {
        RadioDroidApp app = (RadioDroidApp) ctx.getApplicationContext();
        HashMap<String, String> params = new HashMap<>();
        params.put("uuids", TextUtils.join(",", ids));
        RadioBrowserDirectory.Result result = app.getDirectory().fetch(
                httpClient, "json/stations/byuuid", true, params);
        if (result == null || (liveOnly && result.source != RadioBrowserDirectory.Source.LIVE)) {
            return null;
        }
        return DataRadioStation.DecodeJson(result.body);
    }

    public static @Nullable
    DataRadioStation getCurrentOrLastStation(@NonNull Context ctx) {
        DataRadioStation station = PlayerServiceUtil.getCurrentStation();
        if (station == null) {
            RadioDroidApp radioDroidApp = (RadioDroidApp) ctx.getApplicationContext();
            HistoryManager historyManager = radioDroidApp.getHistoryManager();
            station = historyManager.getFirst();
        }

        return station;
    }

    public static void showOutputPicker(FragmentManager fragmentManager, @Nullable DataRadioStation station) {
        Fragment oldFragment = fragmentManager.findFragmentByTag(PlayerSelectorDialog.FRAGMENT_TAG);
        if (oldFragment != null && oldFragment.isVisible()) {
            return;
        }

        PlayerSelectorDialog playerSelectorDialogFragment = PlayerSelectorDialog.forStation(station);
        playerSelectorDialogFragment.show(fragmentManager, PlayerSelectorDialog.FRAGMENT_TAG);
    }

    public static void showPlaySelection(final RadioDroidApp radioDroidApp, final DataRadioStation station, final FragmentManager fragmentManager) {
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(radioDroidApp);
        final boolean externalAvailable = sharedPref.getBoolean("play_external", false);

        CastHandler castHandler = radioDroidApp.getCastHandler();
        final boolean castAvailable = castHandler.isCastSessionAvailable();

        final boolean mpdAvailable = radioDroidApp.getMpdClient().isMpdEnabled();

        DlnaRenderer renderer = PlayerServiceUtil.getDlnaRenderer();
        if (renderer != null && !externalAvailable && !mpdAvailable) {
            PlayerServiceUtil.playDlna(station, renderer);
        } else if (castAvailable && !externalAvailable && !mpdAvailable) {
            PlayerServiceUtil.playCast(station);
        } else if (externalAvailable || mpdAvailable) {
            showOutputPicker(fragmentManager, station);
        } else {
            playAndWarnIfMetered(radioDroidApp, station, PlayerType.RADIODROID, () -> play(radioDroidApp, station));
        }
    }

    public static void playAndWarnIfMetered(RadioDroidApp radioDroidApp, DataRadioStation station, PlayerType playerType, Runnable playFunc) {
        playAndWarnIfMetered(radioDroidApp, station, playerType, playFunc,
                (station1, playerType1) -> {
                    // Making sure that resuming from notification or some external event will actually resume
                    // and not issue warning a second time.
                    PlayerServiceUtil.setStation(station1);
                    PlayerServiceUtil.warnAboutMeteredConnection(playerType1);
                });
    }

    public static boolean urlIndicatesHlsStream(String streamUrl) {
        final Pattern p = Pattern.compile(".*\\.m3u8([#?\\s].*)?$");
        return p.matcher(streamUrl).matches();
    }

    public interface MeteredWarningCallback {
        void warn(DataRadioStation station, PlayerType playerType);
    }

    // TODO: Sort out the indirection when PlayerService won't need aidl and we won't need to have
    //  PlayerServiceUtil as a proxy between common code and the service.
    public static void playAndWarnIfMetered(RadioDroidApp radioDroidApp, DataRadioStation station, PlayerType playerType,
                                            Runnable playFunc, MeteredWarningCallback warningCallback) {
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(radioDroidApp);
        final boolean warnOnMetered = sharedPref.getBoolean("warn_no_wifi", false);

        boolean offlineEpisode = playerType == PlayerType.RADIODROID && ((station.isPodcast()
                && new PodcastLibrary(radioDroidApp).localUri(station) != null) || (station.isYouTube()
                && new OfflineYouTube(radioDroidApp).localUri(station) != null));
        if (warnOnMetered && !offlineEpisode
                && ConnectivityChecker.getCurrentConnectionType(radioDroidApp) == ConnectivityChecker.ConnectionType.METERED) {
            warningCallback.warn(station, playerType);
        } else {
            playFunc.run();
        }
    }

    public static void play(final RadioDroidApp radioDroidApp, final DataRadioStation station) {
        PlayerServiceUtil.play(station);
    }

    public static boolean shouldLoadIcons(final Context context) {
        switch (loadIcons) {
            case -1:
                if (PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext()).getBoolean("load_icons", false)) {
                    loadIcons = 1;
                    return true;
                } else {
                    loadIcons = 0;
                    return true;
                }
            case 0:
                return false;
            case 1:
                return true;
        }
        return false;
    }

    public static String getTheme(final Context context) {
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        String saved = sharedPref.getString("theme_name", "light");
        if (java.util.Arrays.asList(context.getResources().getStringArray(R.array.theme_values)).contains(saved)) return saved;

        // Older builds stored translated labels in this preference.
        boolean dark = "Dark".equals(saved) || context.getString(R.string.theme_dark).equals(saved);
        if (!dark && !"Light".equals(saved) && !context.getString(R.string.theme_light).equals(saved)) {
            Configuration translated = new Configuration(context.getResources().getConfiguration());
            for (String language : context.getAssets().getLocales()) {
                translated.setLocale(Locale.forLanguageTag(language));
                if (context.createConfigurationContext(translated).getString(R.string.theme_dark).equals(saved)) {
                    dark = true;
                    break;
                }
            }
        }
        String theme = dark ? "dark" : "light";
        sharedPref.edit().putString("theme_name", theme).apply();
        return theme;
    }

    public static int getThemeResId(final Context context) {
        return switch (getTheme(context)) {
            case "light_soft" -> R.style.MyMaterialTheme_LightSoft;
            case "light_red" -> R.style.MyMaterialTheme_LightRed;
            case "light_green" -> R.style.MyMaterialTheme_LightGreen;
            case "light_yellow" -> R.style.MyMaterialTheme_LightYellow;
            case "light_blue" -> R.style.MyMaterialTheme_LightBlue;
            case "light_purple" -> R.style.MyMaterialTheme_LightPurple;
            case "light_aqua" -> R.style.MyMaterialTheme_LightAqua;
            case "light_gray" -> R.style.MyMaterialTheme_LightGray;
            case "light_cream" -> R.style.MyMaterialTheme_LightCream;
            case "light_orange" -> R.style.MyMaterialTheme_LightOrange;
            case "dark_orange" -> R.style.MyMaterialTheme_DarkOrange;
            case "light_hard" -> R.style.MyMaterialTheme_LightHard;
            case "dark_soft" -> R.style.MyMaterialTheme_DarkSoft;
            case "dark_red" -> R.style.MyMaterialTheme_DarkRed;
            case "dark_green" -> R.style.MyMaterialTheme_DarkGreen;
            case "dark_yellow" -> R.style.MyMaterialTheme_DarkYellow;
            case "dark_blue" -> R.style.MyMaterialTheme_DarkBlue;
            case "dark_purple" -> R.style.MyMaterialTheme_DarkPurple;
            case "dark_aqua" -> R.style.MyMaterialTheme_DarkAqua;
            case "dark_gray" -> R.style.MyMaterialTheme_DarkGray;
            case "dark_cream" -> R.style.MyMaterialTheme_DarkCream;
            case "dark_hard" -> R.style.MyMaterialTheme_DarkHard;
            case "dark" -> R.style.MyMaterialTheme_Dark;
            default -> R.style.MyMaterialTheme;
        };
    }

    public static boolean isDarkTheme(final Context context) {
        return getTheme(context).startsWith("dark");
    }

    public static int getTimePickerThemeResId(final Context context) {
        int theme;
        if (isDarkTheme(context))
            theme = R.style.DialogTheme_Dark;
        else
            theme = R.style.DialogTheme;
        return theme;
    }

    public static boolean useCircularIcons(final Context context) {
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        return sharedPref.getBoolean("circular_icons", false);
    }

    public static boolean hasLocalNetworkAccess(Context context) {
        return Build.VERSION.SDK_INT < 37
                || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static String getReadableBytes(double bytes) {
        String[] str = new String[]{"B", "KB", "MB", "GB", "TB"};
        for (String aStr : str) {
            if (bytes < 1024) {
                return String.format(Locale.getDefault(), "%1$,.1f %2$s", bytes, aStr);
            }
            bytes = bytes / 1024;
        }
        return String.format(Locale.getDefault(), "%1$,.1f %2$s", bytes * 1024, str[str.length - 1]);
    }

    public static String sanitizeName(String str) {
        return str.replaceAll("\\W+", "_").replaceAll("^_+", "").replaceAll("_+$", "");
    }

    public static boolean hasWifiConnection(Context context) {
        ConnectivityManager connManager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo mWifi = connManager.getNetworkInfo(ConnectivityManager.TYPE_WIFI);

        return mWifi.isConnected();
    }

    public static boolean hasAnyConnection(Context context) {
        ConnectivityManager connManager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        NetworkInfo netInfo = connManager.getActiveNetworkInfo();
        //should check null because in airplane mode it will be null
        return (netInfo != null && netInfo.isConnected());
    }

    public static boolean bottomNavigationEnabled(Context context) {
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(context);
        return sharedPref.getBoolean("bottom_navigation", true);
    }

    public static String formatStringWithNamedArgs(String format, Map<String, String> args) {
        StringBuilder builder = new StringBuilder(format);
        for (Map.Entry<String, String> entry : args.entrySet()) {
            final String key = "${" + entry.getKey() + "}";
            int startIdx = 0;
            while (true) {
                final int keyIdx = builder.indexOf(key, startIdx);

                if (keyIdx == -1) {
                    break;
                }

                builder.replace(keyIdx, keyIdx + key.length(), entry.getValue());
                startIdx = keyIdx + entry.getValue().length();
            }
        }

        return builder.toString();
    }

    public static int themeAttributeToColor(int themeAttributeId, Context context, int fallbackColorId) {
        TypedValue outValue = new TypedValue();
        Resources.Theme theme = context.getTheme();
        boolean wasResolved = theme.resolveAttribute(themeAttributeId, outValue, true);
        if (wasResolved) {
            return outValue.resourceId == 0 ? outValue.data : ContextCompat.getColor(context, outValue.resourceId);
        } else {
            return fallbackColorId;
        }
    }

    public static int getIconColor(Context context) {
        return themeAttributeToColor(R.attr.menuTextColorDefault, context, Color.LTGRAY);
    }

    public static int getAccentColor(Context context) {
        return themeAttributeToColor(androidx.appcompat.R.attr.colorAccent, context, Color.LTGRAY);
    }

    /**
     * Add proxy to an okhttp builder.
     *
     * @return true if successful, false otherwise
     */
    public static boolean setOkHttpProxy(@NonNull OkHttpClient.Builder builder, @NonNull final ProxySettings proxySettings) {
        if (proxySettings.type == Proxy.Type.DIRECT) {
            return true;
        }
        if (proxySettings.type == null || TextUtils.isEmpty(proxySettings.host) || proxySettings.host.trim().isEmpty()) {
            return false;
        }
        if (proxySettings.port < 1 || proxySettings.port > 65535) {
            return false;
        }
        InetSocketAddress proxyAddress = InetSocketAddress.createUnresolved(proxySettings.host, proxySettings.port);
        Proxy proxy = new Proxy(proxySettings.type, proxyAddress);

        builder.proxy(proxy);

        if (proxySettings.type == Proxy.Type.HTTP && !TextUtils.isEmpty(proxySettings.login)) {
            Authenticator proxyAuthenticator = new Authenticator() {
                @Override
                public Request authenticate(Route route, Response response) throws IOException {
                    if (response.request().header("Proxy-Authorization") != null) return null;
                    String credential = Credentials.basic(proxySettings.login,
                            proxySettings.password == null ? "" : proxySettings.password);
                    return response.request().newBuilder()
                            .header("Proxy-Authorization", credential)
                            .build();
                }
            };

            builder.proxyAuthenticator(proxyAuthenticator);
        }

        return true;
    }

    public static Uri resourceToUri(Resources resources, int resID) {
        return Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" +
                resources.getResourcePackageName(resID) + '/' +
                resources.getResourceTypeName(resID) + '/' +
                resources.getResourceEntryName(resID));
    }

    public static IconicsDrawable IconicsIcon(Context context, IIcon icon) {
        return new IconicsDrawable(context, icon).size(IconicsSize.TOOLBAR_ICON_SIZE).padding(IconicsSize.TOOLBAR_ICON_PADDING).color(IconicsColor.colorInt(getIconColor(context)));
    }

    public static String getMimeType(String url, String defaultMimeType) {
        String type = defaultMimeType;
        String extension = MimeTypeMap.getFileExtensionFromUrl(url);
        if (extension != null) {
            type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        }
        return type;
    }

    public static OkHttpClient.Builder enableTls12OnPreLollipop(OkHttpClient.Builder client) {
        if (Build.VERSION.SDK_INT >= 16 && Build.VERSION.SDK_INT < 22) {
            try {
                TrustManagerFactory trustManagerFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                trustManagerFactory.init((KeyStore)null);
                TrustManager[] tmList = trustManagerFactory.getTrustManagers();
                Log.i("OkHttpTLSCompat", "Found trustmanagers:"+tmList.length);
                X509TrustManager tm = (X509TrustManager)tmList[0];

                SSLContext sc = SSLContext.getInstance("TLSv1.2");
                sc.init(null, null, null);
                client.sslSocketFactory(new Tls12SocketFactory(sc.getSocketFactory()), tm);

                ConnectionSpec cs = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                        .tlsVersions(TlsVersion.TLS_1_2)
                        .build();

                List<ConnectionSpec> specs = new ArrayList<>();
                specs.add(cs);
                specs.add(ConnectionSpec.COMPATIBLE_TLS);
                specs.add(ConnectionSpec.CLEARTEXT);

                client.connectionSpecs(specs);
            } catch (Exception exc) {
                Log.e("OkHttpTLSCompat", "Error while setting TLS 1.2", exc);
            }
        }

        return client;
    }
}
