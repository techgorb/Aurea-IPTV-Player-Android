package com.techgorb.iptv.nativeapp.provider

import org.junit.Assert.*
import org.junit.Test

class PlaylistUrlsTest {
    @Test fun xtreamPlaylistQueryIsNotCorrupted() {
        val url="https://iptv.example/get.php?username=u&password=p&type=m3u_plus&output=ts"
        assertEquals(url,PlaylistUrls.parse(url).url)
        assertTrue(PlaylistUrls.parse(url).headers.isEmpty())
    }

    @Test fun pipeHeadersDoNotBecomePartOfHttpUrl() {
        val parsed=PlaylistUrls.parse("https://iptv.example/get.php?token=t|User-Agent=VLC%2F3.0&Referer=https%3A%2F%2Fiptv.example")
        assertEquals("https://iptv.example/get.php?token=t",parsed.url)
        assertEquals("VLC/3.0",parsed.headers["User-Agent"])
        assertEquals("https://iptv.example",parsed.headers["Referer"])
    }

    @Test fun relativeChannelLinksResolveAgainstPlaylistAddress() {
        val resolved=PlaylistUrls.resolve("https://iptv.example/sub/playlist.m3u?key=123","../live/5.ts")
        assertEquals("https://iptv.example/live/5.ts",resolved)
    }

    @Test fun unknownPipeSuffixIsPreserved() {
        assertEquals("https://iptv.example/a|b",PlaylistUrls.parse("https://iptv.example/a|b").url)
    }

    @Test fun headersRejectLineBreakInjection() {
        assertTrue(PlaylistUrls.parse("https://iptv.example/a|Cookie=x%0D%0AInjected%3Ayes").headers.isEmpty())
    }
}
