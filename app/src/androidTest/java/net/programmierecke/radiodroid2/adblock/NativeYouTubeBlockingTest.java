package net.programmierecke.radiodroid2.adblock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.net.UnknownHostException;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

@RunWith(AndroidJUnit4.class)
public class NativeYouTubeBlockingTest {
    private static final String AD = "https://googleads.g.doubleclick.net/pagead/id";

    @Test
    public void extractorAndBothMediaClientsRejectAdRequestsBeforeConnecting() {
        assertBlocked(NativeYouTubeHttp.extractorClient(), new Request.Builder().url(AD).build());
        assertBlocked(NativeYouTubeHttp.mediaClient("https://www.youtube.com/watch?v=jNQXAC9IVRw"),
                new Request.Builder().url(AD).build());
        assertBlocked(NativeYouTubeHttp.mediaClient("https://music.youtube.com/watch?v=YQHsXMglC9A"),
                new Request.Builder().url(AD).build());
    }

    @Test
    public void allowedAudioRequestReachesServerAndBlockedRedirectDoesNotConnect() throws IOException {
        try (MockWebServer server = new MockWebServer()) {
            server.enqueue(new MockResponse().setHeader("Content-Type", "audio/mp4").setBody("test audio"));
            server.enqueue(new MockResponse().setResponseCode(302).setHeader("Location", AD));
            OkHttpClient client = NativeYouTubeHttp.mediaClient("https://music.youtube.com");
            Request request = new Request.Builder().url(server.url("/audio")).build();
            try (okhttp3.Response response = client.newCall(request).execute()) {
                assertEquals(200, response.code());
            }
            assertBlocked(client, request);
            assertEquals(2, server.getRequestCount());
        }
    }

    private static void assertBlocked(OkHttpClient client, Request request) {
        OkHttpClient noAdNetwork = client.newBuilder().dns(host -> {
            if (host.equals("googleads.g.doubleclick.net")) throw new UnknownHostException("Ad host reached DNS");
            return okhttp3.Dns.SYSTEM.lookup(host);
        }).build();
        IOException error = assertThrows(IOException.class, () -> {
            try (okhttp3.Response ignored = noAdNetwork.newCall(request).execute()) {
                // A blocked request must never return a response.
            }
        });
        assertEquals("Blocked by Antenna’s YouTube ad filters", error.getMessage());
    }
}
