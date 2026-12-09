package net.programmierecke.radiodroid2;

import android.accounts.Account;
import android.app.Application;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.util.AtomicFile;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.MutableLiveData;

import com.google.android.gms.auth.api.identity.AuthorizationClient;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.auth.api.identity.RevokeAccessRequest;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.CommonStatusCodes;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.common.api.ResolvableApiException;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

/**
 * Links a Google account for read-only YouTube Data API access. Google manages the OAuth grant.
 * Only the account label is kept on disk, outside Android backup.
 */
public final class YouTubeAccountViewModel extends AndroidViewModel {
    static final String YOUTUBE_READ_ONLY = "https://www.googleapis.com/auth/youtube.readonly";
    private static final List<Scope> SCOPES = Collections.singletonList(new Scope(YOUTUBE_READ_ONLY));
    private static final String PENDING_ACCOUNT = "youtube_pending_account";

    private static final String RETRIED_INTERNAL_ERROR = "youtube_retried_internal_error";
    private static final String RESOLVING_SERVICES = "youtube_resolving_services";

    static final class State {
        final String account;
        final boolean busy;
        final boolean canForget;
        @StringRes final int message;
        @Nullable final Integer googleStatus;

        State(@Nullable String account, boolean busy, boolean canForget, @StringRes int message) {
            this(account, busy, canForget, message, null);
        }

        State(String account, boolean busy, boolean canForget, int message, @Nullable Integer googleStatus) {
            this.googleStatus = googleStatus;
            this.account = account;
            this.busy = busy;
            this.canForget = canForget;
            this.message = message;
        }
    }

    private final MutableLiveData<State> state = new MutableLiveData<>();
    private final MutableLiveData<PendingIntent> consent = new MutableLiveData<>();
    private final AuthorizationClient client;
    private final SavedStateHandle saved;
    private final AtomicFile link;
    private boolean active = true;

    public YouTubeAccountViewModel(@NonNull Application app, @NonNull SavedStateHandle saved) {
        this(app, saved, Identity.getAuthorizationClient(app.getApplicationContext()));
    }

    YouTubeAccountViewModel(Application app, SavedStateHandle saved, AuthorizationClient client) {
        super(app);
        this.client = client;
        this.saved = saved;
        link = new AtomicFile(new File(app.getNoBackupFilesDir(), "youtube-account"));
        state.setValue(new State(readLink(link), false, false, 0));
    }

    LiveData<State> getState() {
        return state;
    }

    LiveData<PendingIntent> getConsent() {
        return consent;
    }

    boolean isAvailable() {
        return GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(getApplication())
                == ConnectionResult.SUCCESS;
    }

    void connect(String email) {
        State current = state.getValue();
        if (current == null || current.busy) return;
        if (!isAvailable()) {
            setMessage(R.string.youtube_account_services_unavailable);
            return;
        }
        state.setValue(new State(current.account, true, false, R.string.youtube_account_loading));
        saved.remove(RETRIED_INTERNAL_ERROR);
        saved.set(PENDING_ACCOUNT, email);
        authorizeSelected(email, true, true);
    }

    private void authorizeSelected(String email, boolean allowConsent, boolean allowServicesResolution) {
        AuthorizationRequest.Builder request = AuthorizationRequest.builder().setRequestedScopes(SCOPES);
        request.setAccount(new Account(email, "com.google"));
        client.authorize(request.build())
                .addOnSuccessListener(result -> {
                    if (!email.equals(saved.get(PENDING_ACCOUNT))) return;
                    if (!allowConsent && result.hasResolution()) setMessage(R.string.youtube_account_no_result);
                    else handleAuthorization(result);
                })
                .addOnFailureListener(error -> {
                    if (!active || !email.equals(saved.get(PENDING_ACCOUNT))) return;
                    if (allowServicesResolution && error instanceof ResolvableApiException recoverable
                            && recoverable.getResolution() != null) {
                        saved.set(RESOLVING_SERVICES, true);
                        consent.setValue(recoverable.getResolution());
                    } else handleAuthorizationFailure(error, allowConsent);
                });
    }

    void consentLaunched() {
        consent.setValue(null);
    }

    void consentFailed() {
        consentLaunched();
        setMessage(R.string.youtube_account_connect_failed);
    }

    void consentFinished(int resultCode, @Nullable Intent result) {
        if (result != null && result.hasExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION)) {
            consentFailed();
            return;
        }
        if (Boolean.TRUE.equals(saved.remove(RESOLVING_SERVICES))) {
            String selected = saved.get(PENDING_ACCOUNT);
            if (resultCode == Activity.RESULT_OK && selected != null) authorizeSelected(selected, true, false);
            else setMessage(R.string.youtube_account_cancelled);
            return;
        }
        if (result == null) {
            // Some devices close the consent activity without a result after granting access.
            // Check the selected account once. A second consent prompt requires another user tap.
            String selected = saved.get(PENDING_ACCOUNT);
            if (selected == null) setMessage(R.string.youtube_account_no_result);
            else authorizeSelected(selected, false, false);
            return;
        }
        try {
            handleAuthorization(client.getAuthorizationResultFromIntent(result));
        } catch (ApiException error) {
            handleAuthorizationFailure(error, false);
        }
    }

    void handleAuthorization(AuthorizationResult result) {
        if (!active) return;
        if (result.hasResolution()) {
            PendingIntent resolution = result.getPendingIntent();
            if (resolution == null) consentFailed();
            else consent.setValue(resolution);
            return;
        }
        String token = result.getAccessToken();
        List<String> grants = result.getGrantedScopes();
        if (token == null || token.isEmpty() || grants == null || !grants.contains(YOUTUBE_READ_ONLY)) {
            setMessage(R.string.youtube_account_scope_missing);
            return;
        }
        String email = saved.remove(PENDING_ACCOUNT);
        if (email == null) setMessage(R.string.youtube_account_no_result);
        else if (writeLink(email)) {
            state.setValue(new State(email, false, false, 0));
            SubscriptionNotifications.get(getApplication()).accountChanged();
        }
        else setMessage(R.string.youtube_account_storage_failed);
    }

    void disconnect() {
        State current = state.getValue();
        if (current == null || current.busy || current.account == null) return;
        if (!isAvailable()) {
            revokeFailed();
            return;
        }
        state.setValue(new State(current.account, true, false, R.string.youtube_account_removing));
        RevokeAccessRequest request = RevokeAccessRequest.builder()
                .setAccount(new Account(current.account, "com.google"))
                .setScopes(SCOPES)
                .build();
        client.revokeAccess(request)
                .addOnSuccessListener(ignored -> removeLocalLink(R.string.youtube_account_disconnected_notice))
                .addOnFailureListener(error -> revokeFailed());
    }

    private void revokeFailed() {
        State current = state.getValue();
        if (active && current != null) {
            state.setValue(new State(current.account, false, true, R.string.youtube_account_disconnect_failed));
        }
    }

    void forgetLocalLink() {
        State current = state.getValue();
        if (current != null && current.canForget && !current.busy) {
            removeLocalLink(R.string.youtube_account_forgotten);
        }
    }

    private void removeLocalLink(@StringRes int message) {
        link.delete();
        if (!active) return;
        if (link.getBaseFile().exists()) {
            setMessage(R.string.youtube_account_storage_failed);
        } else {
            state.setValue(new State(null, false, false, message));
            SubscriptionNotifications.get(getApplication()).accountChanged();
        }
    }

    private void handleAuthorizationFailure(Exception error, boolean allowConsent) {
        if (!(error instanceof ApiException api)) {
            setMessage(R.string.youtube_account_connect_failed);
            return;
        }
        int code = api.getStatusCode();
        String selected = saved.get(PENDING_ACCOUNT);
        if (code == CommonStatusCodes.INTERNAL_ERROR && active && selected != null
                && !Boolean.TRUE.equals(saved.get(RETRIED_INTERNAL_ERROR))) {
            saved.set(RETRIED_INTERNAL_ERROR, true);
            // After consent, Google may already hold the grant. Check without another prompt.
            authorizeSelected(selected, allowConsent, false);
            return;
        }
        int message = switch (code) {
            case CommonStatusCodes.INTERNAL_ERROR -> R.string.youtube_account_internal_error;
            case CommonStatusCodes.DEVELOPER_ERROR -> R.string.youtube_account_setup_needed;
            case CommonStatusCodes.CANCELED, 12501 -> R.string.youtube_account_cancelled;
            case CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> R.string.youtube_account_network;
            default -> R.string.youtube_account_connect_failed;
        };
        setMessage(message, code);
    }

    private void setMessage(@StringRes int message) {
        setMessage(message, null);
    }

    private void setMessage(@StringRes int message, @Nullable Integer googleStatus) {
        saved.remove(PENDING_ACCOUNT);
        saved.remove(RESOLVING_SERVICES);
        State current = state.getValue();
        if (active && current != null) {
            state.setValue(new State(current.account, false, current.canForget, message, googleStatus));
        }
    }

    @Nullable
    static String readLinkedAccount(android.content.Context context) {
        return readLink(new AtomicFile(new File(context.getNoBackupFilesDir(), "youtube-account")));
    }

    @Nullable
    private static String readLink(AtomicFile link) {
        try {
            String email = new String(link.readFully(), StandardCharsets.UTF_8).trim();
            return email.isEmpty() ? null : email;
        } catch (IOException error) {
            return null;
        }
    }

    private boolean writeLink(String email) {
        FileOutputStream output = null;
        try {
            output = link.startWrite();
            output.write(email.getBytes(StandardCharsets.UTF_8));
            link.finishWrite(output);
            return true;
        } catch (IOException error) {
            if (output != null) link.failWrite(output);
            return false;
        }
    }

    @Override
    protected void onCleared() {
        active = false;
        super.onCleared();
    }
}
