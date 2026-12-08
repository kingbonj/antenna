package net.programmierecke.radiodroid2.cast;

import androidx.annotation.Nullable;

import java.util.Locale;

import okhttp3.HttpUrl;

public final class CastStream {
    private CastStream() {}

    @Nullable
    public static String mimeType(String url, @Nullable String codec, boolean hls) {
        HttpUrl stream = HttpUrl.parse(url);
        String path = stream == null ? "" : stream.encodedPath().toLowerCase(Locale.ROOT);
        if (path.endsWith(".m3u8")) {
            return "application/x-mpegURL";
        }
        if (path.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (path.endsWith(".aac") || path.endsWith(".adts")) {
            return "audio/aac";
        }
        if (path.endsWith(".ogg") || path.endsWith(".opus")) {
            return "audio/ogg";
        }
        if (path.endsWith(".flac")) {
            return "audio/flac";
        }
        if (hls) {
            return "application/x-mpegURL";
        }

        String format = codec == null ? "" : codec.trim().toUpperCase(Locale.ROOT);
        if (format.contains("AAC")) {
            return "audio/aac";
        }
        switch (format) {
            case "MP3":
                return "audio/mpeg";
            case "OGG":
            case "VORBIS":
            case "OPUS":
                return "audio/ogg";
            case "FLAC":
                return "audio/flac";
            default:
                return null;
        }
    }
}
