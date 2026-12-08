package net.programmierecke.radiodroid2;

import android.os.Bundle;

public class YouTubeAccountSettingsFragment extends FragmentSettings {
    @Override
    public void onCreatePreferences(Bundle state, String rootKey) {
        super.onCreatePreferences(state, rootKey);
        findPreference("youtube_account_status").setSummary(R.string.youtube_account_play_build);
        findPreference("youtube_start").setVisible(false);
        findPreference("youtube_music_start").setVisible(false);
        findPreference("youtube_account_connect").setVisible(false);
        findPreference("youtube_account_disconnect").setVisible(false);
        findPreference("youtube_account_forget").setVisible(false);
    }
}
