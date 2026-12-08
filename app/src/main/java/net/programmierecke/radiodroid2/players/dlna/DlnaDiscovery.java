package net.programmierecke.radiodroid2.players.dlna;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import okhttp3.HttpUrl;

public final class DlnaDiscovery {
    private static final String RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:";
    private static final String TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:";
    private static final String RENDERING = "urn:schemas-upnp-org:service:RenderingControl:";
    private final InetSocketAddress target;

    public DlnaDiscovery() {
        this(new InetSocketAddress("239.255.255.250", 1900));
    }

    public DlnaDiscovery(InetSocketAddress target) {
        this.target = target;
    }

    public List<DlnaRenderer> scan(Context context) throws IOException {
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi != null && wifi.isWifiEnabled()
                ? wifi.createMulticastLock("Antenna DLNA discovery") : null;
        Set<HttpUrl> locations = new HashSet<>();
        try (MulticastSocket socket = new MulticastSocket(0)) {
            if (lock != null) {
                lock.acquire();
            }
            socket.setTimeToLive(2);
            socket.setSoTimeout(250);
            byte[] query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n"
                    + "MAN: \"ssdp:discover\"\r\nMX: 1\r\nST: " + RENDERER + "1\r\n"
                    + "USER-AGENT: Android UPnP/1.1 Antenna/0.86\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII);
            socket.send(new DatagramPacket(query, query.length, target));
            long deadline = SystemClock.elapsedRealtime() + 2100;
            byte[] buffer = new byte[8192];
            boolean retried = false;
            while (SystemClock.elapsedRealtime() < deadline && locations.size() < 24
                    && !Thread.currentThread().isInterrupted()) {
                if (!retried && SystemClock.elapsedRealtime() >= deadline - 1400) {
                    socket.send(new DatagramPacket(query, query.length, target));
                    retried = true;
                }
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException ignored) {
                    continue;
                }
                HttpUrl location = readLocation(packet);
                if (location != null) {
                    locations.add(location);
                }
            }
        } finally {
            if (lock != null && lock.isHeld()) {
                lock.release();
            }
        }

        Map<String, DlnaRenderer> renderers = new LinkedHashMap<>();
        long descriptionDeadline = SystemClock.elapsedRealtime() + 4200;
        for (HttpUrl location : locations) {
            if (Thread.currentThread().isInterrupted() || SystemClock.elapsedRealtime() >= descriptionDeadline) {
                break;
            }
            try {
                for (DlnaRenderer renderer : parseDescription(location, DlnaClient.getDescription(location.toString()))) {
                    renderers.putIfAbsent(renderer.id, renderer);
                }
            } catch (IOException | XmlPullParserException ignored) {
                // A renderer may have left the network or returned a broken description.
            }
        }
        List<DlnaRenderer> results = new ArrayList<>(renderers.values());
        results.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return results;
    }

    @Nullable
    private static HttpUrl readLocation(DatagramPacket packet) {
        String response = new String(packet.getData(), packet.getOffset(), packet.getLength(),
                StandardCharsets.US_ASCII);
        String[] lines = response.split("\\r?\\n");
        if (lines.length == 0 || !lines[0].matches("HTTP/1\\.[01] 200(?: .*)?")) {
            return null;
        }
        for (String line : lines) {
            int separator = line.indexOf(':');
            if (separator > 0 && line.substring(0, separator).trim().equalsIgnoreCase("LOCATION")) {
                HttpUrl location = HttpUrl.parse(line.substring(separator + 1).trim());
                String sender = packet.getAddress().getHostAddress();
                // Limit the follow-up request to the device that answered this search.
                if (location != null && location.host().equals(sender) && hasNoCredentials(location)) {
                    return location;
                }
            }
        }
        return null;
    }

    static List<DlnaRenderer> parseDescription(HttpUrl description, String text)
            throws IOException, XmlPullParserException {
        XmlPullParser parser = DlnaClient.xmlParser(text);
        ArrayDeque<Device> open = new ArrayDeque<>();
        List<Device> devices = new ArrayList<>();
        HttpUrl base = description;
        for (int event = parser.next(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
            if (event == XmlPullParser.START_TAG) {
                String tag = parser.getName();
                if (tag.equals("URLBase") && parser.getDepth() == 2) {
                    HttpUrl candidate = sameDevice(description, parser.nextText().trim());
                    if (candidate != null) {
                        base = candidate;
                    }
                } else if (tag.equals("device")) {
                    open.push(new Device(parser.getDepth()));
                } else if (!open.isEmpty()) {
                    Device device = open.peek();
                    if (parser.getDepth() == device.depth + 1) {
                        if (tag.equals("deviceType")) device.type = parser.nextText().trim();
                        if (tag.equals("friendlyName")) device.name = parser.nextText().trim();
                        if (tag.equals("UDN")) device.id = parser.nextText().trim();
                    } else if (tag.equals("service") && parser.getDepth() == device.depth + 2) {
                        Service service = parseService(parser);
                        if (service.type.matches(TRANSPORT + "[1-9][0-9]*")) device.transport = service;
                        if (service.type.matches(RENDERING + "[1-9][0-9]*")) device.rendering = service;
                    }
                }
            } else if (event == XmlPullParser.END_TAG && parser.getName().equals("device")) {
                devices.add(open.pop());
            }
        }

        List<DlnaRenderer> results = new ArrayList<>();
        for (Device device : devices) {
            if (!device.type.matches(RENDERER + "[1-9][0-9]*") || device.transport == null
                    || device.id.isEmpty() || device.name.isEmpty()) {
                continue;
            }
            HttpUrl endpoint = sameDevice(base, device.transport.path);
            if (endpoint != null) {
                HttpUrl rendering = device.rendering == null ? null : sameDevice(base, device.rendering.path);
                results.add(new DlnaRenderer(device.id, device.name, endpoint.toString(), device.transport.type,
                        rendering == null ? null : rendering.toString(),
                        rendering == null ? null : device.rendering.type));
            }
        }
        return results;
    }

    private static Service parseService(XmlPullParser parser) throws IOException, XmlPullParserException {
        Service service = new Service();
        int depth = parser.getDepth();
        for (int event = parser.next(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
            if (event == XmlPullParser.END_TAG && parser.getDepth() == depth) {
                break;
            }
            if (event == XmlPullParser.START_TAG && parser.getDepth() == depth + 1) {
                if (parser.getName().equals("serviceType")) service.type = parser.nextText().trim();
                else if (parser.getName().equals("controlURL")) service.path = parser.nextText().trim();
            }
        }
        return service;
    }

    @Nullable
    private static HttpUrl sameDevice(HttpUrl base, String path) {
        HttpUrl url = path.isEmpty() ? null : base.resolve(path);
        return url != null && base.host().equals(url.host()) && hasNoCredentials(url) ? url : null;
    }

    private static boolean hasNoCredentials(HttpUrl url) {
        return url.encodedUsername().isEmpty() && url.encodedPassword().isEmpty();
    }

    private static final class Device {
        final int depth;
        String type = "";
        String id = "";
        String name = "";
        Service transport;
        Service rendering;

        Device(int depth) {
            this.depth = depth;
        }
    }

    private static final class Service {
        String type = "";
        String path = "";
    }
}
