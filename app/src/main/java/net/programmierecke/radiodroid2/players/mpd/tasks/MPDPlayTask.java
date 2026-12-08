package net.programmierecke.radiodroid2.players.mpd.tasks;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.programmierecke.radiodroid2.players.mpd.MPDAsyncTask;
import net.programmierecke.radiodroid2.players.mpd.MPDServerData;

import java.io.IOException;

public class MPDPlayTask extends MPDAsyncTask {
    private int songId = -1;
    private volatile boolean playbackRequested;

    public boolean hasRequestedPlayback() {
        return playbackRequested;
    }

    public MPDPlayTask(final @NonNull String url, @Nullable FailureCallback failureCallback) {
        this(url, failureCallback, null);
    }

    public MPDPlayTask(@NonNull String url, @Nullable FailureCallback failureCallback, @Nullable Runnable onPlaying) {
        setStages(
                new MPDAsyncTask.ReadStage[]{
                        okReadStage(),
                        (task, result) -> {
                            if (result.startsWith("Id:")) {
                                MPDPlayTask.this.songId = Integer.parseInt(result.substring(3, result.indexOf("\n")).trim());
                                return true;
                            }

                            MPDPlayTask.this.fail();
                            return false;
                        },
                        (task, result) -> {
                            if (result.startsWith("ACK ") || !result.contains("state: play\n")) {
                                fail();
                                return false;
                            }
                            task.getMpdServerData().updateStatus(result);
                            task.notifyServerUpdated();
                            if (task.getMpdServerData().status == MPDServerData.Status.Playing && onPlaying != null) {
                                onPlaying.run();
                            }
                            return false;
                        }
                },
                new MPDAsyncTask.WriteStage[]{
                        (task, bufferedWriter) -> {
                            if (url.contains("\r") || url.contains("\n")) throw new IOException("Invalid MPD stream URL");
                            bufferedWriter.write("addid \"" + url.replace("\\", "\\\\").replace("\"", "\\\"") + "\"\n");
                            return true;
                        },
                        (task, bufferedWriter) -> {
                            playbackRequested = true;
                            bufferedWriter.write(String.format("command_list_begin\nplayid %s\nstatus\ncommand_list_end\n", MPDPlayTask.this.songId));
                            return true;
                        },
                }, failureCallback);
    }

}
