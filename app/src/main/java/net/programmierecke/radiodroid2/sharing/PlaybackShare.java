package net.programmierecke.radiodroid2.sharing;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import net.programmierecke.radiodroid2.R;

import okhttp3.HttpUrl;

public final class PlaybackShare {
    private PlaybackShare() {}

    @Nullable
    public static String link(String... urls) {
        for (String url : urls) {
            HttpUrl parsed = url == null ? null : HttpUrl.parse(url);
            if (parsed != null) {
                return parsed.newBuilder().username("").password("").build().toString();
            }
        }
        return null;
    }

    public static void show(Context context, String title, String... urls) {
        String url = link(urls);
        if (url == null) {
            Toast.makeText(context, R.string.playback_share_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.playback_share)
                .setMessage(url)
                .setNeutralButton(android.R.string.cancel, null)
                .setNegativeButton(R.string.playback_copy_link, (dialog, which) -> copyLink(context, title, url))
                .setPositiveButton(R.string.playback_share_to_app, (dialog, which) -> {
                    String text = TextUtils.isEmpty(title) ? url : title + "\n" + url;
                    shareText(context, title, text);
                })
                .show();
    }

    public static void copyLink(Context context, String title, String... urls) {
        String url = link(urls);
        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
        if (url == null || clipboard == null) {
            Toast.makeText(context, R.string.playback_share_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(title, url));
        if (android.os.Build.VERSION.SDK_INT < 33) {
            Toast.makeText(context, R.string.playback_link_copied, Toast.LENGTH_SHORT).show();
        }
    }

    public static void shareText(Context context, String title, String text) {
        Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, title)
                .putExtra(Intent.EXTRA_TEXT, text);
        context.startActivity(Intent.createChooser(share, context.getString(R.string.playback_share)));
    }
}
