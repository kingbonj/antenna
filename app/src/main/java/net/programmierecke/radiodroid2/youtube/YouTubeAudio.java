package net.programmierecke.radiodroid2.youtube;

import androidx.annotation.Nullable;

import net.programmierecke.radiodroid2.station.DataRadioStation;
import net.programmierecke.radiodroid2.adblock.NativeYouTubeHttp;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.AudioTrackType;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;

/** Public YouTube search and audio-only resolution. This client never receives account credentials. */
public final class YouTubeAudio {
    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Comparator<AudioStream> AUDIO_PREFERENCE = Comparator
            .comparing((AudioStream stream) -> stream.getAudioTrackType() == null
                    || stream.getAudioTrackType() == AudioTrackType.ORIGINAL)
            .thenComparing(stream -> stream.getFormat() == MediaFormat.M4A)
            .thenComparingInt(AudioStream::getAverageBitrate);

    static {
        NewPipe.init(new PublicDownloader());
    }

    private YouTubeAudio() {}

    @Nullable
    public static DataRadioStation fromLink(String link) {
        HttpUrl url = HttpUrl.parse(link);
        if (url == null) return null;
        String host = url.host();
        List<String> path = url.pathSegments();
        String id = null;
        if (host.equals("youtu.be") && path.size() == 1) {
            id = path.get(0);
        } else if (host.equals("youtube.com") || host.equals("www.youtube.com")
                || host.equals("m.youtube.com") || host.equals("music.youtube.com")) {
            if (path.size() == 1 && path.get(0).equals("watch")) {
                id = url.queryParameter("v");
            } else if (path.size() == 2 && (path.get(0).equals("live") || path.get(0).equals("shorts"))) {
                id = path.get(1);
            }
        }
        if (id == null || !VIDEO_ID.matcher(id).matches()) return null;
        DataRadioStation source = new DataRadioStation();
        source.StationUuid = DataRadioStation.YOUTUBE_PREFIX + id;
        source.StreamUrl = watchUrl(id, host.equals("music.youtube.com"));
        source.HomePageUrl = source.StreamUrl;
        return source;
    }

    public static List<DataRadioStation> search(String query, boolean music, Locale locale)
            throws IOException, ExtractionException {
        String filter = music ? YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
                : YoutubeSearchQueryHandlerFactory.VIDEOS;
        String country = locale.getCountry();
        SearchExtractor search = ServiceList.YouTube.getSearchExtractor(query, Collections.singletonList(filter), "");
        search.forceLocalization(Localization.fromLocale(locale));
        search.forceContentCountry(country.isEmpty() ? ContentCountry.DEFAULT : new ContentCountry(country));
        search.fetchPage();
        SearchInfo info = SearchInfo.getInfo(search);
        Map<String, DataRadioStation> results = new LinkedHashMap<>();
        for (InfoItem result : info.getRelatedItems()) {
            if (!(result instanceof StreamInfoItem)) continue;
            StreamInfoItem item = (StreamInfoItem) result;
            DataRadioStation source = fromLink(item.getUrl());
            if (source == null) continue;
            source.Name = item.getName();
            source.State = item.getUploaderName();
            source.IconUrl = thumbnail(item.getThumbnails());
            source.StreamUrl = watchUrl(source.StationUuid.substring(DataRadioStation.YOUTUBE_PREFIX.length()), music);
            source.HomePageUrl = source.StreamUrl;
            results.putIfAbsent(source.StationUuid, source);
        }
        return new ArrayList<>(results.values());
    }

    @Nullable
    public static String resolvePlayableUrl(DataRadioStation source, boolean allowLive) {
        try {
            return resolve(source, allowLive);
        } catch (IOException | ExtractionException | RuntimeException exception) {
            // Exception messages can contain signed playback URLs.
            android.util.Log.w("YouTubeAudio", "Audio resolution failed: " + exception.getClass().getSimpleName());
            return null;
        }
    }

    @Nullable
    private static String resolve(DataRadioStation source, boolean allowLive) throws IOException, ExtractionException {
        DataRadioStation link = fromLink(source.StreamUrl);
        if (link == null) return null;
        StreamInfo info = streamInfo(link);
        boolean live = info.getStreamType() == StreamType.LIVE_STREAM;
        if (live && !allowLive) return null;
        AudioStream audio = info.getAudioStreams().stream()
                .filter(AudioStream::isUrl)
                .filter(stream -> isAudioCdnUrl(stream.getContent()))
                .filter(stream -> !live || stream.getFormat() == MediaFormat.M4A && segmentSeconds(stream) > 0)
                .max(AUDIO_PREFERENCE)
                .orElse(null);
        if (audio == null) return null;
        setMetadata(source, info);
        source.youtubeLiveSegmentSeconds = live ? segmentSeconds(audio) : 0;
        return audio.getContent();
    }

    public static void describe(DataRadioStation source) throws IOException, ExtractionException {
        DataRadioStation link = fromLink(source.StreamUrl);
        if (link != null) setMetadata(source, streamInfo(link));
    }

    private static StreamInfo streamInfo(DataRadioStation link) throws IOException, ExtractionException {
        String id = link.StationUuid.substring(DataRadioStation.YOUTUBE_PREFIX.length());
        return StreamInfo.getInfo(ServiceList.YouTube, watchUrl(id, false));
    }

    private static void setMetadata(DataRadioStation source, StreamInfo info) {
        source.Name = info.getName();
        source.State = info.getUploaderName();
        source.IconUrl = thumbnail(info.getThumbnails());
    }

    private static int segmentSeconds(AudioStream stream) {
        return stream.getItagItem() == null ? 0 : stream.getItagItem().getTargetDurationSec();
    }

    private static boolean isAudioCdnUrl(String content) {
        HttpUrl url = HttpUrl.parse(content);
        return url != null && url.isHttps()
                && (url.host().equals("googlevideo.com") || url.host().endsWith(".googlevideo.com"));
    }

    private static String watchUrl(String id, boolean music) {
        return (music ? "https://music.youtube.com" : "https://www.youtube.com") + "/watch?v=" + id;
    }

    private static String thumbnail(List<Image> images) {
        if (images.isEmpty()) return "";
        return images.get(images.size() - 1).getUrl();
    }

    private static final class PublicDownloader extends Downloader {
        private final OkHttpClient client = NativeYouTubeHttp.extractorClient();

        @Override
        public Response execute(Request request) throws IOException {
            byte[] data = request.dataToSend();
            okhttp3.Request.Builder outbound = new okhttp3.Request.Builder().url(request.url())
                    .method(request.httpMethod(), data == null ? null : RequestBody.create(null, data));
            for (Map.Entry<String, List<String>> header : request.headers().entrySet()) {
                for (String value : header.getValue()) outbound.addHeader(header.getKey(), value);
            }
            try (okhttp3.Response response = client.newCall(outbound.build()).execute()) {
                ResponseBody body = response.body();
                return new Response(response.code(), response.message(), response.headers().toMultimap(),
                        body == null ? "" : body.string(), response.request().url().toString());
            }
        }
    }
}
