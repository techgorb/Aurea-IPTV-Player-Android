import com.techgorb.iptv.nativeapp.provider.XtreamMediaLocationPolicy
import com.techgorb.iptv.nativeapp.provider.XtreamMediaDetailsPolicy
import com.techgorb.iptv.nativeapp.provider.XtreamServerInfoPolicy

fun main() {
    check(XtreamMediaDetailsPolicy.firstNonBlank("", "  ", "  456  ", "789") == "456")
    check(XtreamMediaDetailsPolicy.firstNonBlank("", "null", null) == null)
    check(XtreamMediaDetailsPolicy.firstNonBlank("  ", ".MKV") == ".MKV")

    val refreshed = XtreamMediaLocationPolicy.resolve(
        requestedStreamId = "12345",
        providerStreamId = "67890",
        providerExtension = "mkv",
        fallbackExtension = "mp4"
    )
    check(refreshed?.streamId == "67890")
    check(refreshed?.extension == "mkv")

    val sameId = XtreamMediaLocationPolicy.resolve("12345", "12345", "MKV", "mp4")
    check(sameId?.streamId == "12345" && sameId.extension == "mkv")

    val providerOmittedId = XtreamMediaLocationPolicy.resolve("12345", "", "mkv", "mp4")
    check(providerOmittedId?.streamId == "12345")

    val invalidProviderIdUsesRequestedId = XtreamMediaLocationPolicy.resolve("12345", "../evil", "mkv", "mp4")
    check(invalidProviderIdUsesRequestedId?.streamId == "12345")

    val invalidFallbacks = XtreamMediaLocationPolicy.resolve("", "../evil", "../movie.mkv", "video/x-matroska")
    check(invalidFallbacks == null)

    val fallbackExtension = XtreamMediaLocationPolicy.resolve("12345", null, "../bad", ".MKV")
    check(fallbackExtension?.extension == "mkv")

    check(XtreamMediaLocationPolicy.normalizeStreamId("987654321") == "987654321")
    check(XtreamMediaLocationPolicy.normalizeStreamId("a-b_C9") == "a-b_C9")
    check(XtreamMediaLocationPolicy.normalizeStreamId("a/b") == null)
    check(XtreamMediaLocationPolicy.normalizeStreamId("..") == null)
    check(XtreamMediaLocationPolicy.normalizeStreamId(" ") == null)

    val separateHttpsMediaHost = XtreamServerInfoPolicy.resolve(
        "http://api.example.test:8080", "cdn.example.test/media", "https", "8080", "8443"
    )
    check(separateHttpsMediaHost == "https://cdn.example.test:8443/media")

    val explicitHttpsPortWins = XtreamServerInfoPolicy.resolve(
        "https://api.example.test:443", "https://cdn.example.test:9443/vod", "http", "8080", "9443"
    )
    check(explicitHttpsPortWins == "https://cdn.example.test:9443/vod")

    val httpsWithoutTlsPortMustNotInheritHttpPort = XtreamServerInfoPolicy.resolve(
        "https://api.example.test", "cdn.example.test", "https", "8080", ""
    )
    check(httpsWithoutTlsPortMustNotInheritHttpPort == "https://cdn.example.test")

    val apiEndpointIsStrippedButReverseProxyPrefixIsKept = XtreamServerInfoPolicy.resolve(
        "https://api.example.test", "https://cdn.example.test/custom/iptv/player_api.php", "https", "8080", "8443"
    )
    check(apiEndpointIsStrippedButReverseProxyPrefixIsKept == "https://cdn.example.test:8443/custom/iptv")

    val downgradeBlocked = XtreamServerInfoPolicy.resolve(
        "https://api.example.test", "cdn.example.test", "http", "8080", "", false
    )
    check(downgradeBlocked == "https://api.example.test")

    val downgradeAllowed = XtreamServerInfoPolicy.resolve(
        "https://api.example.test", "cdn.example.test", "http", "8080", "", true
    )
    check(downgradeAllowed == "http://cdn.example.test:8080")

    val unsafeProviderUrlFallsBack = XtreamServerInfoPolicy.resolve(
        "https://api.example.test", "https://user:pass@cdn.example.test/path", "https", "443", "443"
    )
    check(unsafeProviderUrlFallsBack == "https://api.example.test")

    val providerDirectUrl = XtreamMediaLocationPolicy.resolve(
        "12345", "67890", "mkv", "mp4", "https://cdn.example.test/media",
        "https://files.example.test/custom/vod/67890.mkv?signature=redacted"
    )
    check(providerDirectUrl?.directUrl == "https://files.example.test/custom/vod/67890.mkv?signature=redacted")

    val directUrlWithProviderHeaders = XtreamMediaLocationPolicy.resolve(
        "12345", "67890", "mkv", "mp4", "https://cdn.example.test/media",
        "https://files.example.test/custom/vod/67890.mkv?signature=redacted|User-Agent=ProviderClient%2F2.0&X-User-Agent=MAG250"
    )
    check(directUrlWithProviderHeaders?.directUrl ==
        "https://files.example.test/custom/vod/67890.mkv?signature=redacted|User-Agent=ProviderClient%2F2.0&X-User-Agent=MAG250")

    val relativeDirectUrl = XtreamMediaLocationPolicy.resolve(
        "12345", "67890", "mkv", "mp4", "https://cdn.example.test/media", "vod/67890.mkv"
    )
    check(relativeDirectUrl?.directUrl == "https://cdn.example.test/media/vod/67890.mkv")

    val unsafeDirectUrl = XtreamMediaLocationPolicy.resolve(
        "12345", "67890", "mkv", "mp4", "https://cdn.example.test/media", "file:///sdcard/private.mkv"
    )
    check(unsafeDirectUrl?.directUrl == "")

    val directUrlDowngradeBlocked = XtreamMediaLocationPolicy.resolve(
        "12345", "67890", "mkv", "mp4", "https://cdn.example.test/media", "http://files.example.test/vod/67890.mkv"
    )
    check(directUrlDowngradeBlocked?.directUrl == "")

    println("PASS: Xtream server_info host/protocol/port and provider direct_source recovery with URL safety")
}
