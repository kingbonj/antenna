package net.programmierecke.radiodroid2.players.dlna;

import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.Nullable;

public final class DlnaRenderer implements Parcelable {
    public final String id;
    public final String name;
    final String transportUrl;
    final String transportType;
    @Nullable final String renderingUrl;
    @Nullable final String renderingType;

    DlnaRenderer(String id, String name, String transportUrl, String transportType,
                 @Nullable String renderingUrl, @Nullable String renderingType) {
        this.id = id;
        this.name = name;
        this.transportUrl = transportUrl;
        this.transportType = transportType;
        this.renderingUrl = renderingUrl;
        this.renderingType = renderingType;
    }

    public boolean supportsVolume() {
        return renderingUrl != null;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(id);
        dest.writeString(name);
        dest.writeString(transportUrl);
        dest.writeString(transportType);
        dest.writeString(renderingUrl);
        dest.writeString(renderingType);
    }

    @Override
    public int describeContents() {
        return 0;
    }

    public static final Creator<DlnaRenderer> CREATOR = new Creator<DlnaRenderer>() {
        @Override
        public DlnaRenderer createFromParcel(Parcel in) {
            return new DlnaRenderer(in.readString(), in.readString(), in.readString(), in.readString(),
                    in.readString(), in.readString());
        }

        @Override
        public DlnaRenderer[] newArray(int size) {
            return new DlnaRenderer[size];
        }
    };
}
