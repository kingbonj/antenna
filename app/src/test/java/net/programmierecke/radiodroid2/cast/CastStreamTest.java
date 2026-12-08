package net.programmierecke.radiodroid2.cast;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class CastStreamTest {
    @Test
    public void resolvedStreamPathTakesPrecedenceOverDirectoryMetadata() {
        assertEquals("audio/mpeg", CastStream.mimeType(
                "https://radio.example/Live.MP3?token=abc", "OGG", true));
        assertEquals("application/x-mpegURL", CastStream.mimeType(
                "https://radio.example/live.m3u8?token=abc", "AAC", false));
    }

    @Test
    public void usesKnownMetadataForExtensionlessStreams() {
        assertEquals("audio/aac", CastStream.mimeType("https://radio.example/live", "AAC+", false));
        assertEquals("application/x-mpegURL", CastStream.mimeType("https://radio.example/live", null, true));
        assertNull(CastStream.mimeType("https://radio.example/live?old=stream.ogg", "", false));
    }
}
