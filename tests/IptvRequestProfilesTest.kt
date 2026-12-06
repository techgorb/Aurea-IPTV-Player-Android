import com.techgorb.iptv.nativeapp.provider.IptvRequestProfiles

fun main() {
    val expected15 = "AUREA IPTV Player (Android 15)"
    check(IptvRequestProfiles.aureaUserAgent("15") == expected15)
    check(IptvRequestProfiles.aureaUserAgent("17") == "AUREA IPTV Player (Android 17)")
    check(IptvRequestProfiles.aureaUserAgent("15;bad\r\n") == expected15)

    val api = IptvRequestProfiles.apiHeaders("15")
    check(api["User-Agent"] == expected15)
    check(api.keys.none { it.equals("Accept-Encoding", true) }) // OkHttp negotiates API compression.

    val media = IptvRequestProfiles.mediaHeaders("15")
    check(media["User-Agent"] == expected15)
    check(media["Accept-Encoding"] == "identity")
    check(media.keys.none { it.equals("Icy-MetaData", true) })

    val m3u = IptvRequestProfiles.m3uHeaders("15")
    check(m3u["User-Agent"] == expected15)
    check((api.values + media.values + m3u.values).none { it.contains("TiviMate", true) })
    println("PASS: AUREA-owned API, progressive media and M3U profiles; reference-app identity is not spoofed")
}
