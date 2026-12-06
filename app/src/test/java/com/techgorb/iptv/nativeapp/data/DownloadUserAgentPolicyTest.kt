package com.techgorb.iptv.nativeapp.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadUserAgentPolicyTest {
    @Test fun allProviderTypesUseAureaDefaultInsteadOfReferenceClientIdentity() {
        val result = DownloadUserAgentPolicy.select(null, null, null)
        assertEquals(DownloadUserAgentPolicy.DEFAULT_AUREA_USER_AGENT, result.userAgent)
        assertEquals("app_default", result.mode)
    }

    @Test fun dynamicAureaDefaultCanBePassedByAndroidCaller() {
        val result = DownloadUserAgentPolicy.select(null, null, null,
            defaultUserAgent = "AUREA IPTV Player (Android 17)")
        assertEquals("AUREA IPTV Player (Android 17)", result.userAgent)
    }

    @Test fun sourceOrPlaylistAgentIsPreservedByDefault() {
        val result = DownloadUserAgentPolicy.select(null, "ProviderClient/2.0", null)
        assertEquals("ProviderClient/2.0", result.userAgent)
        assertEquals("source_or_playlist", result.mode)
    }

    @Test fun customDownloadAgentOverridesSourceOrPlaylistAgent() {
        val result = DownloadUserAgentPolicy.select("MyDownloader/1.0", "ProviderClient/2.0", null)
        assertEquals("MyDownloader/1.0", result.userAgent)
        assertEquals("custom", result.mode)
    }

    @Test fun matchPlayerOverridesSourceAgentAndUsesPlayerSetting() {
        val result = DownloadUserAgentPolicy.select(
            DownloadUserAgentPolicy.MATCH_PLAYER_DOWNLOAD_AGENT,
            "ProviderClient/2.0", "PlayerClient/9.0")
        assertEquals("PlayerClient/9.0", result.userAgent)
        assertEquals("match_player", result.mode)
    }

    @Test fun matchPlayerUsesSafeAureaDefaultWhenPlayerSettingIsInvalid() {
        val result = DownloadUserAgentPolicy.select(
            DownloadUserAgentPolicy.MATCH_PLAYER_DOWNLOAD_AGENT,
            null, "bad\nInjected: true")
        assertEquals(DownloadUserAgentPolicy.DEFAULT_AUREA_USER_AGENT, result.userAgent)
    }

    @Test fun invalidCustomAgentFallsBackToAureaDefault() {
        val result = DownloadUserAgentPolicy.select("bad\r\nCookie: stolen", null, null)
        assertEquals(DownloadUserAgentPolicy.DEFAULT_AUREA_USER_AGENT, result.userAgent)
    }

    @Test fun applyRemovesCaseVariantDuplicates() {
        val headers = linkedMapOf("user-agent" to "old", "User-Agent" to "older", "Accept" to "*/*")
        val result = DownloadUserAgentPolicy.select("Custom/1", null, null)
        DownloadUserAgentPolicy.apply(headers, result)
        assertEquals(1, headers.keys.count { it.equals("User-Agent", true) })
        assertEquals("Custom/1", headers.entries.single { it.key.equals("User-Agent", true) }.value)
        assertEquals("*/*", headers["Accept"])
    }
}
