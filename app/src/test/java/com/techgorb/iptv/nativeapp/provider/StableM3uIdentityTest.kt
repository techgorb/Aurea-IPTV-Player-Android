package com.techgorb.iptv.nativeapp.provider

import org.junit.Assert.*
import org.junit.Test

class StableM3uIdentityTest {
    @Test fun sameChannelUnaffectedByPlaylistPositionOrQueryToken() {
        val a=StableM3uIdentity.base("LIVE","Channel A","station.1",
            "https://example.com/live/station/25.ts?token=old")
        val b=StableM3uIdentity.base("LIVE","Channel A","station.1",
            "https://example.com/live/station/25.ts?token=new")
        assertEquals(a,b)
        assertTrue(a.startsWith("m3u:"))
        assertFalse(a.contains("token"))
    }
    @Test fun sameIdentityInputsHaveSameKeyAndDifferentUrlGetsDistinctIdentity() {
        val a=StableM3uIdentity.base("LIVE","News","","https://host/4.ts")
        val b=StableM3uIdentity.base("LIVE","News","","https://host/4.ts")
        val c=StableM3uIdentity.base("LIVE","News","","https://host/5.ts")
        assertEquals(a,b)
        assertNotEquals(a,c)
    }
    @Test fun malformedUnescapedPlaylistUrlStillUsesStablePath() {
        val a=StableM3uIdentity.base("LIVE","Channel","", "http://host/live/abc|def {x}.m3u8?token=old")
        val b=StableM3uIdentity.base("LIVE","Channel","", "http://host/live/abc|def {x}.m3u8?token=new")
        assertEquals(a,b)
        assertNotEquals(a,StableM3uIdentity.base("LIVE","Channel","", "http://host/live/another.m3u8"))
    }
    @Test fun deterministicAcrossRuns() {
        assertEquals(StableM3uIdentity.base("MOVIE","A","", "https://host/clip.mp4"),
            StableM3uIdentity.base("MOVIE","A","", "https://host/clip.mp4"))
    }
    @Test fun changingRequestHeadersDoesNotRenumberFavorites() {
        val first=StableM3uIdentity.base("LIVE","Channel A","station.1",
            "https://host/live/42.ts|User-Agent=ClientA")
        val second=StableM3uIdentity.base("LIVE","Channel A","station.1",
            "https://host/live/42.ts|User-Agent=ClientB")
        assertEquals(first,second)
    }
}
