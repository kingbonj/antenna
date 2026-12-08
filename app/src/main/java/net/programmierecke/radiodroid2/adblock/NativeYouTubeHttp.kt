package net.programmierecke.radiodroid2.adblock

import android.content.Context
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Native YouTube HTTP requests carry their site and content type through redirects. */
object NativeYouTubeHttp {
    private val base = OkHttpClient.Builder().followSslRedirects(false).build()
    private val playback = YouTubeSite.entries.associateWith { site ->
        filtered(base.newBuilder()) { YouTubeRequest(site, RequestKind.MEDIA) }.build()
    }

    @JvmStatic
    fun extractorClient(): OkHttpClient =
        filtered(base.newBuilder().callTimeout(15, TimeUnit.SECONDS)) { request ->
            val url = request.url
            val origin = request.header("Origin") ?: request.header("Referer")
            val site = siteFor(origin ?: url.toString())
            val path = url.encodedPath
            val kind = when {
                path == "/watch" || path == "/results" -> RequestKind.DOCUMENT
                path.endsWith(".js") -> RequestKind.SCRIPT
                path.startsWith("/api/stats/") -> RequestKind.PING
                else -> RequestKind.XMLHTTPREQUEST
            }
            YouTubeRequest(site, kind)
        }.build()

    @JvmStatic
    fun mediaClient(pageUrl: String?): OkHttpClient = playback.getValue(siteFor(pageUrl))

    @JvmStatic
    fun mediaDataSource(context: Context, pageUrl: String?): DefaultDataSource.Factory =
        DefaultDataSource.Factory(context, OkHttpDataSource.Factory(mediaClient(pageUrl)))

    private fun siteFor(url: String?): YouTubeSite = if (url != null && url.toHttpUrlOrNull()?.host == YouTubeSite.MUSIC.host) {
        YouTubeSite.MUSIC
    } else {
        YouTubeSite.VIDEO
    }

    private fun filtered(builder: OkHttpClient.Builder, scope: (Request) -> YouTubeRequest): OkHttpClient.Builder =
        builder.addInterceptor { chain ->
            val request = chain.request()
            val target = scope(request)
            NativeAdBlocking.rejectBlocked(request.url, target)
            chain.proceed(request.newBuilder().tag(YouTubeRequest::class.java, target).build())
        }.addNetworkInterceptor { chain ->
            val request = chain.request()
            val response = chain.proceed(request)
            val redirect = if (response.isRedirect) response.header("Location")?.let(request.url::resolve) else null
            if (redirect != null) {
                try {
                    NativeAdBlocking.rejectBlocked(redirect, request.tag(YouTubeRequest::class.java) ?: scope(request))
                } catch (error: IOException) {
                    response.close()
                    throw error
                }
            }
            response
        }
}
