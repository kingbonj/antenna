package net.programmierecke.radiodroid2.tests.utils.http;

import java.io.IOException;
import java.io.InputStream;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import okhttp3.mockwebserver.MockResponse;
import okio.Buffer;

public class IcyStreamGenerator {
    public static MockResponse generateIcyStream(@Nonnull Class clazz, @Nonnull String sourceFile) {
        return generateIcyStream(clazz, sourceFile, null);
    }

    public static MockResponse generateIcyStream(Class<?> clazz, String sourceFile, @Nullable String title) {
        try (InputStream audio = clazz.getResourceAsStream(sourceFile)) {
            Buffer bytes = new Buffer().readFrom(audio);
            MockResponse response = new MockResponse().setHeader("Content-Type", "audio/mpeg");
            if (title == null) {
                return response.setBody(bytes);
            }
            int interval = 4096;
            Buffer metadata = new Buffer().writeUtf8("StreamTitle='" + title + "';");
            int blocks = (int) (metadata.size() + 15) / 16;
            metadata.write(new byte[blocks * 16 - (int) metadata.size()]);
            Buffer stream = new Buffer();
            while (bytes.size() >= interval) {
                stream.write(bytes, interval);
                stream.writeByte(blocks);
                metadata.copyTo(stream, 0, metadata.size());
            }
            stream.writeAll(bytes);
            return response.setHeader("icy-metaint", interval).setBody(stream);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
