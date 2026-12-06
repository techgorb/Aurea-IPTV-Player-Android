import com.techgorb.iptv.nativeapp.data.DownloadUserAgentPolicy

fun main() {
    val default = DownloadUserAgentPolicy.select(null, null, null)
    check(default.userAgent == "AUREA IPTV Player")
    check(default.mode == "app_default")

    val source = DownloadUserAgentPolicy.select(null, "ProviderClient/2.0", null)
    check(source.userAgent == "ProviderClient/2.0")
    check(source.mode == "source_or_playlist")

    val custom = DownloadUserAgentPolicy.select("Custom/1", "ProviderClient/2.0", null)
    check(custom.userAgent == "Custom/1")
    check(custom.mode == "custom")

    val matchPlayer = DownloadUserAgentPolicy.select(
        DownloadUserAgentPolicy.MATCH_PLAYER_DOWNLOAD_AGENT, "ProviderClient/2.0", "PlayerClient/9.0")
    check(matchPlayer.userAgent == "PlayerClient/9.0")

    val fallback = DownloadUserAgentPolicy.select(
        DownloadUserAgentPolicy.MATCH_PLAYER_DOWNLOAD_AGENT, null, "bad\r\nInjected: true")
    check(fallback.userAgent == "AUREA IPTV Player")

    val headers = linkedMapOf("user-agent" to "old", "User-Agent" to "older")
    DownloadUserAgentPolicy.apply(headers, custom)
    check(headers.keys.count { it.equals("User-Agent", true) } == 1)
    check(headers.entries.single { it.key.equals("User-Agent", true) }.value == "Custom/1")
    println("PASS: AUREA identity, source/custom overrides and case-insensitive header replacement")
}
