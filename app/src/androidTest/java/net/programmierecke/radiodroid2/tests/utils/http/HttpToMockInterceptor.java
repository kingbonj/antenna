package net.programmierecke.radiodroid2.tests.utils.http;

import androidx.annotation.NonNull;

import java.io.IOException;

import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.mockwebserver.MockWebServer;

public class HttpToMockInterceptor implements Interceptor {

    private final int port;

    public HttpToMockInterceptor(MockWebServer mockWebServer) {
        port = mockWebServer.getPort();
    }

    @NonNull
    @Override
    public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();

        HttpUrl httpUrl = new HttpUrl.Builder().scheme("http")
                .host("127.0.0.1")
                .port(port)
                .addQueryParameter("url", request.url().toString())
                .build();

        Request mockRequest = request.newBuilder()
                .url(httpUrl)
                .build();

        // Keep the publisher URL as the base for resolving relative links in fixture responses.
        return chain.proceed(mockRequest).newBuilder().request(request).build();
    }
}
