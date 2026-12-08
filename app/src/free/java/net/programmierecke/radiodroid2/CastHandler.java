package net.programmierecke.radiodroid2;

import android.content.Context;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import net.programmierecke.radiodroid2.cast.CastAwareActivity;
import net.programmierecke.radiodroid2.cast.CastRouteListener;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import java.util.function.Consumer;

public class CastHandler {
    public boolean isReal() { return false; }
    public boolean isCastAvailable() { return false; }
    public boolean isCastSessionAvailable() { return false; }

    public void setActivity(CastAwareActivity activity) {}
    public void setListener(CastRouteListener listener) {}
    public void onCreate(Context context) {}
    public boolean isInitializing() { return false; }
    public MediaRouteSelector getRouteSelector() { return null; }
    public String getDeviceName() { return null; }
    public DataRadioStation takeRequestedStation() { return null; }
    public void selectOutput(MediaRouter.RouteInfo route, DataRadioStation station) {}

    public void load(DataRadioStation station, String url, Consumer<Boolean> result) {
        result.accept(false);
    }

    public String getStationId() { return null; }
    public PlayState getPlayState() { return PlayState.Idle; }

    public void play() {}
    public void pause() {}
    public void stop() {}

    public int getVolume() { return 0; }
    public boolean isMuted() { return false; }
    public void setVolume(int volume) {}
    public void setMuted(boolean muted) {}
}
