package net.programmierecke.radiodroid2.youtube;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import net.programmierecke.radiodroid2.adblock.NativeYouTubeHttp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Feeds Media3 a rolling playlist of the separately served audio fragments of a live stream. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class YouTubeLiveAudio {
    private static final Uri PLAYLIST_URI = Uri.parse("https://localhost/antenna-live-audio.m3u8");
    private static final int WINDOW_SEGMENTS = 8;

    private YouTubeLiveAudio() {}

    public static HlsMediaSource create(Context context, HttpUrl audioUrl, int segmentSeconds, String pageUrl) {
        DataSource.Factory media = NativeYouTubeHttp.mediaDataSource(context, pageUrl);
        OkHttpClient http = NativeYouTubeHttp.mediaClient(pageUrl);
        return new HlsMediaSource.Factory(type -> type == C.DATA_TYPE_MANIFEST
                ? new Playlist(http, audioUrl, segmentSeconds) : media.createDataSource())
                .createMediaSource(MediaItem.fromUri(PLAYLIST_URI));
    }

    private static final class Playlist extends BaseDataSource {
        private final OkHttpClient http;
        private final HttpUrl audioUrl;
        private final int segmentSeconds;
        private byte[] content;
        private int offset;

        Playlist(OkHttpClient http, HttpUrl audioUrl, int segmentSeconds) {
            super(false);
            this.http = http;
            this.audioUrl = audioUrl;
            this.segmentSeconds = segmentSeconds;
        }

        @Override
        public long open(@NonNull DataSpec request) throws IOException {
            transferInitializing(request);
            if (!PLAYLIST_URI.equals(request.uri)) throw new IOException("Unexpected live playlist URI");
            long head = getHeadSequence();
            // Keep the newest segment out of the window until the CDN has finished publishing it.
            long first = Math.max(0, head - WINDOW_SEGMENTS);
            StringBuilder playlist = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:")
                    .append(segmentSeconds).append("\n#EXT-X-MEDIA-SEQUENCE:").append(first).append('\n');
            for (long sequence = first; sequence < head; sequence++) {
                playlist.append("#EXTINF:").append(segmentSeconds).append(",\n")
                        .append(audioUrl.newBuilder().setQueryParameter("sq", Long.toString(sequence)).build())
                        .append('\n');
            }
            content = playlist.toString().getBytes(StandardCharsets.UTF_8);
            offset = 0;
            transferStarted(request);
            return content.length;
        }

        private long getHeadSequence() throws IOException {
            Request request = new Request.Builder().url(audioUrl).header("Range", "bytes=0-0").build();
            try (Response response = http.newCall(request).execute()) {
                String head = response.header("X-Head-Seqnum");
                if (response.isSuccessful() && head != null) {
                    try {
                        long sequence = Long.parseLong(head);
                        if (sequence > 0) return sequence;
                    } catch (NumberFormatException ignored) {
                        // A live track without a usable sequence cannot be played as fragments.
                    }
                }
            }
            throw new IOException("YouTube live audio sequence unavailable");
        }

        @Override
        public int read(@NonNull byte[] buffer, int start, int length) {
            if (length == 0) return 0;
            if (content == null || offset == content.length) return C.RESULT_END_OF_INPUT;
            int count = Math.min(length, content.length - offset);
            System.arraycopy(content, offset, buffer, start, count);
            offset += count;
            bytesTransferred(count);
            return count;
        }

        @Nullable
        @Override
        public Uri getUri() {
            return content == null ? null : PLAYLIST_URI;
        }

        @Override
        public void close() {
            if (content == null) return;
            content = null;
            transferEnded();
        }
    }
}
