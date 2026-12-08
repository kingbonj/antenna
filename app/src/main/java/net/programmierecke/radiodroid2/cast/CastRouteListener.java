package net.programmierecke.radiodroid2.cast;

/** Notifications from the Cast SDK, delivered on the main thread. */
public interface CastRouteListener {
    void onCastConnectionChanged(boolean connected);
    void onCastStatusChanged();
    void onCastPlaybackFailed();
    void onCastReturnStarted();
    void onCastReturnFinished(boolean succeeded);
}
