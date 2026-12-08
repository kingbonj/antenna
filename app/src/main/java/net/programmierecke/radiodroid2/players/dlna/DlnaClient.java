package net.programmierecke.radiodroid2.players.dlna;

import android.text.TextUtils;
import android.util.Xml;

import net.programmierecke.radiodroid2.cast.CastStream;
import net.programmierecke.radiodroid2.players.PlayState;
import net.programmierecke.radiodroid2.station.DataRadioStation;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.StringReader;
import java.net.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class DlnaClient {
    private static final MediaType SOAP_XML = MediaType.parse("text/xml; charset=utf-8");
    private static final long MAX_BODY_BYTES = 256 * 1024;
    private static final String INSTANCE = "<InstanceID>0</InstanceID>";
    private static final String MASTER = "<Channel>Master</Channel>";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(2500, TimeUnit.MILLISECONDS)
            .build();

    private DlnaClient() {}

    static String getDescription(String url) throws IOException {
        return send(new Request.Builder().url(url).build(), 1400);
    }

    static void start(DlnaRenderer renderer, DataRadioStation station, String url) throws IOException {
        String mime = CastStream.mimeType(url, station.Codec, station.Hls);
        String metadata = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
                + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"station\" parentID=\"0\" restricted=\"1\">"
                + "<dc:title>" + TextUtils.htmlEncode(station.Name) + "</dc:title>"
                + "<upnp:class>object.item.audioItem.audioBroadcast</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + (mime == null ? "*" : mime) + ":*\">"
                + TextUtils.htmlEncode(url) + "</res></item></DIDL-Lite>";
        transport(renderer, "SetAVTransportURI", tag("CurrentURI", url)
                + tag("CurrentURIMetaData", metadata));
        play(renderer);
    }

    static void play(DlnaRenderer renderer) throws IOException {
        transport(renderer, "Play", tag("Speed", "1"));
    }

    static void pause(DlnaRenderer renderer) throws IOException {
        transport(renderer, "Pause", "");
    }

    static void stop(DlnaRenderer renderer) throws IOException {
        transport(renderer, "Stop", "");
    }

    static PlayState playbackState(DlnaRenderer renderer) throws IOException {
        String state = transport(renderer, "GetTransportInfo", "").get("CurrentTransportState");
        if (state == null) {
            throw new IOException("Missing UPnP transport state");
        }
        switch (state) {
            case "PLAYING":
                return PlayState.Playing;
            case "PAUSED_PLAYBACK":
                return PlayState.Paused;
            case "TRANSITIONING":
                return PlayState.PrePlaying;
            default:
                return PlayState.Idle;
        }
    }

    static int volume(DlnaRenderer renderer) throws IOException {
        String value = rendering(renderer, "GetVolume", "").get("CurrentVolume");
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IOException("Missing UPnP volume", e);
        }
    }

    static void setVolume(DlnaRenderer renderer, int volume) throws IOException {
        rendering(renderer, "SetVolume", tag("DesiredVolume", Integer.toString(volume)));
    }

    static boolean muted(DlnaRenderer renderer) throws IOException {
        String muted = rendering(renderer, "GetMute", "").get("CurrentMute");
        return "1".equals(muted) || "true".equalsIgnoreCase(muted);
    }

    static void setMuted(DlnaRenderer renderer, boolean muted) throws IOException {
        rendering(renderer, "SetMute", tag("DesiredMute", muted ? "1" : "0"));
    }

    private static Map<String, String> transport(DlnaRenderer renderer, String action, String args)
            throws IOException {
        return call(renderer.transportUrl, renderer.transportType, action, INSTANCE + args);
    }

    private static Map<String, String> rendering(DlnaRenderer renderer, String action, String args)
            throws IOException {
        if (renderer.renderingUrl == null) {
            throw new IOException("Renderer does not expose volume controls");
        }
        return call(renderer.renderingUrl, renderer.renderingType, action, INSTANCE + MASTER + args);
    }

    private static Map<String, String> call(String url, String type, String action, String args)
            throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:" + action
                + " xmlns:u=\"" + type + "\">" + args + "</u:" + action + "></s:Body></s:Envelope>";
        Request request = new Request.Builder().url(url)
                .header("SOAPACTION", "\"" + type + "#" + action + "\"")
                .post(RequestBody.create(SOAP_XML, xml)).build();
        String body = send(request, 2500);
        Map<String, String> result = new HashMap<>();
        if (body.trim().isEmpty()) {
            return result;
        }
        try {
            XmlPullParser parser = xmlParser(body);
            for (int event = parser.next(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
                if (event != XmlPullParser.START_TAG) {
                    continue;
                }
                String key = parser.getName();
                if (key.equals("Fault")) {
                    throw new IOException("UPnP renderer reported a SOAP fault");
                }
                if (key.equals("CurrentTransportState") || key.equals("CurrentVolume")
                        || key.equals("CurrentMute")) {
                    result.put(key, parser.nextText().trim());
                }
            }
        } catch (XmlPullParserException e) {
            throw new IOException("Invalid UPnP SOAP response", e);
        }
        return result;
    }

    static XmlPullParser xmlParser(String body) throws XmlPullParserException {
        if (body.contains("<!DOCTYPE")) {
            throw new XmlPullParserException("Document type declarations are not supported");
        }
        XmlPullParser parser = Xml.newPullParser();
        parser.setInput(new StringReader(body));
        return parser;
    }

    private static String send(Request request, long timeoutMs) throws IOException {
        okhttp3.Call call = HTTP.newCall(request);
        call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS);
        try (Response response = call.execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("UPnP HTTP " + response.code());
            }
            try (ResponseBody limited = response.peekBody(MAX_BODY_BYTES + 1)) {
                if (limited.contentLength() > MAX_BODY_BYTES) {
                    throw new IOException("UPnP response too large");
                }
                return limited.string();
            }
        }
    }

    private static String tag(String key, String text) {
        return "<" + key + ">" + TextUtils.htmlEncode(text) + "</" + key + ">";
    }
}
