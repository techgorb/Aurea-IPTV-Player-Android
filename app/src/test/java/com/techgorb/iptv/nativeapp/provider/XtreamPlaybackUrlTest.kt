package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.*
import org.junit.Assert.*
import org.junit.Test

class XtreamPlaybackUrlTest {
    private val source=Source(1,"Test",SourceType.XTREAM,"https://example.com","user","secret")
    @Test fun liveStreamIsGeneratedOnlyAtPlayback() {
        val row=MediaEntry(1,"42",Kind.LIVE,"1","Sports","Test Live",extension="m3u8")
        assertEquals("",row.url)
        assertEquals("https://example.com/live/user/secret/42.m3u8",
            XtreamProvider(source).playbackUrl(row))
    }
    @Test fun liveWithoutExtensionDefaultsToTransportStream() {
        val row=MediaEntry(1,"42",Kind.LIVE,"1","Sports","Test Live")
        assertEquals("https://example.com/live/user/secret/42.ts",
            XtreamProvider(source).playbackUrl(row))
        assertEquals(listOf("https://example.com/live/user/secret/42.ts",
            "https://example.com/live/user/secret/42.m3u8"),
            LiveStreamPolicy.candidates(source.type,row,XtreamProvider(source).playbackUrl(row)))
    }
    @Test fun episodeUsesRawEpisodeIdentifierNotSeriesPrefix() {
        val row=MediaEntry(1,"series123/550",Kind.SERIES,"1","Drama","E1",
            extension="mkv",parentId="series123")
        assertTrue(XtreamProvider(source).playbackUrl(row).endsWith("/550.mkv"))
    }

    @Test fun credentialsAndStreamIdUseRfc3986PathSegments() {
        val specialSource = source.copy(
            server = "https://example.com/iptv",
            username = "user name+a",
            password = "p@ss/word?x=1"
        )
        val row = MediaEntry(1,"42 7+",Kind.MOVIE,"1","Movies","Encoded path test")
        assertEquals(
            "https://example.com/iptv/movie/user%20name%2Ba/p%40ss%2Fword%3Fx%3D1/42%207%2B.mp4",
            XtreamProvider(specialSource).playbackUrl(row)
        )
    }

    @Test fun copiedXtreamGetPhpEndpointIsReducedToItsServerRoot() {
        val copiedEndpoint = source.copy(
            server = "https://example.com:8080/iptv/get.php?username=old&password=old&type=m3u_plus&output=ts"
        )
        val row = MediaEntry(1,"42",Kind.MOVIE,"1","Movies","Copied endpoint test")
        assertEquals(
            "https://example.com:8080/iptv/movie/user/secret/42.mp4",
            XtreamProvider(copiedEndpoint).playbackUrl(row)
        )
    }
}
