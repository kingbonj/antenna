package net.programmierecke.radiodroid2.adblock

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.StringReader

class NetworkFiltersTest {
    @Test
    fun appliesDomainAnchorsWithoutMatchingLookalikeHosts() {
        val filters = rules("||ads.example.net^")
        assertEquals(NetworkFilters.Decision.BLOCK, filters.match("https://a.ads.example.net/ad"))
        assertEquals(NetworkFilters.Decision.NONE, filters.match("https://ads.example.net.other.net/ad"))
        assertEquals(NetworkFilters.Decision.NONE, filters.match("https://other.net/path/ads.example.net"))
    }

    @Test
    fun respectsYouTubeMusicScopeAndRequestType() {
        val filters = rules("||ads.example.net^\$media,third-party,domain=youtube.com|~music.youtube.com")
        assertEquals(NetworkFilters.Decision.BLOCK, filters.match("https://ads.example.net/ad.mp4"))
        assertEquals(NetworkFilters.Decision.NONE,
            filters.match("https://ads.example.net/ad.mp4", YouTubeSite.MUSIC))
        assertEquals(NetworkFilters.Decision.NONE,
            filters.match("https://ads.example.net/icon.png", kind = RequestKind.IMAGE))
    }

    @Test
    fun allowsNetworkExceptionsAndRetainsEssentialYouTubeMedia() {
        val filters = rules("""
            ||ads.example.net^
            @@||ads.example.net/editorial^
            @@||music.youtube.com^${'$'}document
        """)
        assertEquals(NetworkFilters.Decision.ALLOW, filters.match("https://ads.example.net/editorial"))
        assertEquals(NetworkFilters.Decision.ALLOW, filters.match("https://ads.example.net/ad", YouTubeSite.MUSIC))
        assertEquals(NetworkFilters.Decision.NONE, filters.match("https://r1.googlevideo.com/videoplayback?itag=140"))
    }

    @Test
    fun ignoresBrowserRulesAndRespectsBadfilterAndCase() {
        val filters = rules("""
            example.net##.sponsor
            ||other.net^${'$'}redirect=noop.js
            ||ads.example.net^
            ||ads.example.net^${'$'}badfilter
            |https://example.net/Ad*^|${'$'}match-case
        """)
        assertEquals(NetworkFilters.Decision.NONE, filters.match("https://example.net/anything"))
        assertEquals(NetworkFilters.Decision.NONE, filters.match("https://other.net/audio"))
        assertEquals(NetworkFilters.Decision.NONE, filters.match("https://ads.example.net/ad"))
        assertEquals(NetworkFilters.Decision.BLOCK, filters.match("https://example.net/Ad1/"))
        assertEquals(NetworkFilters.Decision.NONE, filters.match("https://example.net/ad1/"))
    }

    private fun rules(text: String) = NetworkFilters.compile(StringReader(text.trimIndent()))

    private fun NetworkFilters.match(
        url: String,
        site: YouTubeSite = YouTubeSite.VIDEO,
        kind: RequestKind = RequestKind.MEDIA
    ) = decide(url.toHttpUrl(), YouTubeRequest(site, kind))
}
