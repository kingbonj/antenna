package net.programmierecke.radiodroid2;

import android.accounts.AccountManager;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;
import androidx.preference.Preference;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public class YouTubeAccountSettingsFragment extends FragmentSettings {
    private YouTubeAccountViewModel account;

    private final ActivityResultLauncher<Intent> selectAccount = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK) return;
                Intent data = result.getData();
                String email = data == null ? null : data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
                if (email == null || email.isEmpty() || !"com.google".equals(data.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE))) {
                    account.consentFailed();
                    return;
                }
                account.connect(email);
            });

    private final ActivityResultLauncher<IntentSenderRequest> googleConsent = registerForActivityResult(
            new ActivityResultContracts.StartIntentSenderForResult(), result -> account.consentFinished(result.getResultCode(), result.getData()));

    @Override
    public void onCreatePreferences(Bundle state, String rootKey) {
        super.onCreatePreferences(state, rootKey);
        account = new ViewModelProvider(requireActivity()).get(YouTubeAccountViewModel.class);
        Preference connect = findPreference("youtube_account_connect");
        Preference disconnect = findPreference("youtube_account_disconnect");
        Preference forget = findPreference("youtube_account_forget");
        connect.setOnPreferenceClickListener(preference -> {
            YouTubeAccountViewModel.State current = account.getState().getValue();
            if (current != null && current.account != null) account.connect(current.account);
            else {
                try {
                    selectAccount.launch(AccountManager.newChooseAccountIntent(null, null,
                            new String[]{"com.google"}, null, null, null, null));
                } catch (ActivityNotFoundException error) {
                    account.consentFailed();
                }
            }
            return true;
        });
        disconnect.setOnPreferenceClickListener(preference -> {
            YouTubeAccountViewModel.State current = account.getState().getValue();
            if (current != null && current.account != null) {
                confirm(R.string.youtube_account_disconnect,
                        getString(R.string.youtube_account_disconnect_confirm, current.account), account::disconnect);
            }
            return true;
        });
        forget.setOnPreferenceClickListener(preference -> {
            confirm(R.string.youtube_account_forget, getString(R.string.youtube_account_forget_confirm),
                    account::forgetLocalLink);
            return true;
        });
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        super.onViewCreated(view, state);
        account.getState().observe(getViewLifecycleOwner(), this::render);
        account.getConsent().observe(getViewLifecycleOwner(), pending -> {
            if (pending == null) return;
            account.consentLaunched();
            try {
                googleConsent.launch(new IntentSenderRequest.Builder(pending).build());
            } catch (IllegalStateException error) {
                account.consentFailed();
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        YouTubeAccountViewModel.State current = account.getState().getValue();
        if (current != null) render(current);
    }

    private void render(YouTubeAccountViewModel.State state) {
        Preference status = findPreference("youtube_account_status");
        Preference connect = findPreference("youtube_account_connect");
        Preference disconnect = findPreference("youtube_account_disconnect");
        Preference forget = findPreference("youtube_account_forget");
        boolean available = account.isAvailable();
        CharSequence description = state.account == null
                ? getString(R.string.youtube_account_disconnected)
                : getString(R.string.youtube_account_connected, state.account);
        if (state.message != 0) description = description + "\n" + getString(state.message);
        else if (!available) description = description + "\n" + getString(R.string.youtube_account_services_unavailable);
        if (state.googleStatus != null) {
            description = description + "\n" + getString(R.string.youtube_google_status, state.googleStatus);
        }
        status.setSummary(description);
        status.setCopyingEnabled(state.googleStatus != null);
        connect.setTitle(state.account == null ? R.string.youtube_account_connect : R.string.youtube_reconnect);
        connect.setEnabled(available && !state.busy);
        disconnect.setEnabled(state.account != null && !state.busy);
        forget.setVisible(state.canForget && state.account != null);
        forget.setEnabled(!state.busy);
    }

    private void confirm(int title, String message, Runnable action) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> action.run())
                .show();
    }
}
