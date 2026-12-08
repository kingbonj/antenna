package net.programmierecke.radiodroid2.players.dlna;

import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import net.programmierecke.radiodroid2.RadioDroidApp;
import net.programmierecke.radiodroid2.Utils;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns the renderer connection independently of the output picker. Call on the main thread. */
public final class DlnaPlayback {
    public interface Listener {
        void onDlnaStarted(DataRadioStation station);
        void onDlnaChanged();
        void onDlnaError();
        void onDlnaStartFailed(DataRadioStation station);
    }

    private static final String TAG = "DlnaPlayback";
    private static final long POLL_MS = 4000;
    private static final long PAUSED_POLL_MS = 30_000;
    private final RadioDroidApp app;
    private final Handler main;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable poll = this::poll;
    private volatile Request pending;
    private Session active;
    private PlayState state = PlayState.Idle;
    private boolean stoppedForPause;
    private int consecutivePollFailures;
    private int volume = 50;
    private boolean muted;
    private boolean closed;

    public DlnaPlayback(RadioDroidApp app, Handler main, Listener listener) {
        this.app = app;
        this.main = main;
        this.listener = listener;
    }

    public boolean isPending() {
        return pending != null;
    }

    @Nullable
    public DataRadioStation pendingStation() {
        Request request = pending;
        return request == null ? null : request.station;
    }

    @Nullable
    public DlnaRenderer renderer() {
        return active == null ? null : active.renderer;
    }

    public PlayState state() {
        return state;
    }

    public int volume() {
        return volume;
    }

    public boolean isMuted() {
        return muted;
    }

    public void play(DlnaRenderer target, DataRadioStation station) {
        Request request = new Request(target, station);
        pending = request;
        Session previous = active;
        listener.onDlnaChanged();
        worker.execute(() -> {
            boolean started = false;
            AtomicBoolean committed = new AtomicBoolean();
            try {
                if (pending != request) {
                    return;
                }
                String url = Utils.getPlayableStationLink(app.getHttpClient(), app, station);
                if (pending != request) {
                    return;
                }
                if (url == null) {
                    throw new IOException("Station has no playable URL");
                }
                started = true;
                DlnaClient.start(target, station, url);
                long deadline = SystemClock.elapsedRealtime() + 6500;
                while (pending == request && DlnaClient.playbackState(target) != PlayState.Playing) {
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        throw new IOException("Renderer did not start the station");
                    }
                    Thread.sleep(250);
                }
                if (pending != request) {
                    stopQuietly(target);
                    return;
                }
                CountDownLatch decision = new CountDownLatch(1);
                main.post(() -> {
                    try {
                        if (pending != request) return;
                        pending = null;
                        active = new Session(target, station, url);
                        committed.set(true);
                        state = PlayState.Playing;
                        stoppedForPause = false;
                        consecutivePollFailures = 0;
                        volume = 50;
                        muted = false;
                        station.playableUrl = url;
                        if (previous != null && !previous.renderer.id.equals(target.id)) {
                            worker.execute(() -> stopQuietly(previous.renderer));
                        }
                        listener.onDlnaStarted(station);
                        schedulePoll(0);
                    } finally {
                        decision.countDown();
                    }
                });
                // Keep commands ordered until the main thread accepts or discards this handoff.
                decision.await();
                if (!committed.get()) stopQuietly(target);
            } catch (IOException | InterruptedException e) {
                if (started && !committed.get()) {
                    stopQuietly(target);
                }
                Log.w(TAG, "Renderer could not start playback", e);
                main.post(() -> {
                    if (pending == request) {
                        pending = null;
                        listener.onDlnaStartFailed(station);
                        listener.onDlnaChanged();
                    }
                });
            }
        });
    }

    public void cancelPending() {
        pending = null;
    }

    public void pause() {
        cancelPending();
        if (active == null) {
            return;
        }
        Session session = active;
        run(session, () -> {
            boolean stopped;
            try {
                DlnaClient.pause(session.renderer);
                stopped = false;
            } catch (IOException unsupportedPause) {
                // Some renderers can only stop a live stream.
                DlnaClient.stop(session.renderer);
                stopped = true;
            }
            boolean usedStop = stopped;
            return () -> {
                stoppedForPause = usedStop;
                state = PlayState.Paused;
            };
        });
    }

    public void resume() {
        if (active == null) {
            return;
        }
        Session session = active;
        boolean reload = state == PlayState.Idle || stoppedForPause;
        run(session, () -> {
            if (reload) {
                DlnaClient.start(session.renderer, session.station, session.url);
            } else {
                DlnaClient.play(session.renderer);
            }
            return () -> {
                stoppedForPause = false;
                state = PlayState.PrePlaying;
            };
        });
    }

    public void stop(@Nullable Runnable afterwards) {
        cancelPending();
        Session previous = active;
        active = null;
        state = PlayState.Idle;
        main.removeCallbacks(poll);
        if (previous == null && afterwards == null) {
            return;
        }
        worker.execute(() -> {
            if (previous != null) {
                stopQuietly(previous.renderer);
            }
            if (afterwards != null) {
                main.post(() -> {
                    if (!closed) afterwards.run();
                });
            }
        });
    }

    public void setVolume(int requested) {
        Session session = active;
        if (session != null && session.renderer.supportsVolume()) {
            int target = Math.max(0, Math.min(100, requested));
            run(session, () -> {
                DlnaClient.setVolume(session.renderer, target);
                return () -> volume = target;
            });
        }
    }

    public void setMuted(boolean requested) {
        Session session = active;
        if (session != null && session.renderer.supportsVolume()) {
            run(session, () -> {
                DlnaClient.setMuted(session.renderer, requested);
                return () -> muted = requested;
            });
        }
    }

    private interface Command {
        Runnable execute() throws IOException;
    }

    private void run(Session session, Command command) {
        worker.execute(() -> {
            try {
                Runnable change = command.execute();
                main.post(() -> {
                    if (active == session) {
                        change.run();
                        listener.onDlnaChanged();
                        schedulePoll(POLL_MS);
                    }
                });
            } catch (IOException e) {
                Log.w(TAG, "Renderer command failed", e);
                main.post(() -> {
                    if (active == session) listener.onDlnaError();
                });
            }
        });
    }

    private void schedulePoll(long delay) {
        main.removeCallbacks(poll);
        if (active != null) main.postDelayed(poll, state == PlayState.Paused ? PAUSED_POLL_MS : delay);
    }

    private void poll() {
        Session session = active;
        if (session == null) return;
        worker.execute(() -> {
            try {
                PlayState reported = DlnaClient.playbackState(session.renderer);
                int reportedVolume = -1;
                Boolean reportedMuted = null;
                if (session.renderer.supportsVolume()) {
                    try {
                        reportedVolume = DlnaClient.volume(session.renderer);
                        reportedMuted = DlnaClient.muted(session.renderer);
                    } catch (IOException ignored) {
                        // Some renderers expose only a subset of RenderingControl.
                    }
                }
                int newVolume = reportedVolume;
                Boolean newMuted = reportedMuted;
                main.post(() -> {
                    if (active != session) return;
                    consecutivePollFailures = 0;
                    state = stoppedForPause && reported == PlayState.Idle ? PlayState.Paused : reported;
                    if (state == PlayState.Idle) active = null;
                    if (newVolume >= 0) volume = Math.min(newVolume, 100);
                    if (newMuted != null) muted = newMuted;
                    listener.onDlnaChanged();
                    schedulePoll(POLL_MS);
                });
            } catch (IOException e) {
                main.post(() -> {
                    if (active != session) return;
                    if (++consecutivePollFailures >= 2) {
                        active = null;
                        state = PlayState.Idle;
                        listener.onDlnaError();
                        listener.onDlnaChanged();
                    } else {
                        schedulePoll(POLL_MS);
                    }
                });
            }
        });
    }

    private static void stopQuietly(DlnaRenderer renderer) {
        try {
            DlnaClient.stop(renderer);
        } catch (IOException e) {
            Log.d(TAG, "Could not stop renderer", e);
        }
    }

    public void close() {
        closed = true;
        cancelPending();
        active = null;
        main.removeCallbacks(poll);
        worker.shutdownNow();
    }

    private static class Request {
        final DlnaRenderer renderer;
        final DataRadioStation station;

        Request(DlnaRenderer renderer, DataRadioStation station) {
            this.renderer = renderer;
            this.station = station;
        }
    }

    private static final class Session extends Request {
        final String url;

        Session(DlnaRenderer renderer, DataRadioStation station, String url) {
            super(renderer, station);
            this.url = url;
        }
    }
}
