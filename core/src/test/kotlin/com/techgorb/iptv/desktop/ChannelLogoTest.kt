package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.data.ChannelLogo.links
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelLogoTest {
    @Test fun findsTheLogosOfAPortal() {
        assertEquals("http://a.example:80/stalker_portal/misc/logos/320/5.png\nhttp://a.example:80/misc/logos/320/5.png", links("5.png", "http://a.example:80/stalker_portal/c/"))
        assertEquals("http://a.example/misc/logos/320/my%20tv.png\nhttp://a.example/stalker_portal/misc/logos/320/my%20tv.png", links("my tv.png", "http://a.example/c/"))
        assertEquals("http://a.example/misc/logos/320/5.png\nhttp://a.example/stalker_portal/misc/logos/320/5.png", links("5.png", "a.example"))
        assertEquals("http://a.example/logos/5.png\nhttp://a.example/stalker_portal/logos/5.png", links("/logos/5.png", "http://a.example/c"))
        assertEquals("https://b.example/5.png", links("//b.example/5.png", "https://a.example/c/"))
        assertEquals("https://b.example/5.png", links("https://b.example/5.png", "")); assertEquals("", links("null", "http://a.example")); assertEquals("", links("", "")); assertEquals("", links("5.png", ""))
    }
}
