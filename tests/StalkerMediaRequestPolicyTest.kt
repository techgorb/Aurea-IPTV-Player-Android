import com.techgorb.iptv.nativeapp.provider.StalkerMediaRequestPolicy
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls

fun main() {
    val direct = StalkerMediaRequestPolicy.apply("https://cdn.example.test/movie/123.mkv")
    val parsed = PlaylistUrls.parse(direct)
    check(parsed.url == "https://cdn.example.test/movie/123.mkv")
    check(parsed.headers["User-Agent"] == StalkerMediaRequestPolicy.DEFAULT_USER_AGENT)
    check(parsed.headers["X-User-Agent"] == StalkerMediaRequestPolicy.DEFAULT_X_USER_AGENT)

    val existing = StalkerMediaRequestPolicy.apply(
        "https://cdn.example.test/movie/123.mkv|User-Agent=Custom%2F1.0&Authorization=media-token"
    )
    val preserved = PlaylistUrls.parse(existing)
    check(preserved.headers["User-Agent"] == "Custom/1.0")
    check(preserved.headers["X-User-Agent"] == StalkerMediaRequestPolicy.DEFAULT_X_USER_AGENT)
    check(preserved.headers["Authorization"] == "media-token")

    val noPortalSecrets = PlaylistUrls.parse(StalkerMediaRequestPolicy.apply("https://cdn.example.test/file.ts"))
    check(noPortalSecrets.headers.keys.none { it.equals("Cookie", true) || it.equals("Authorization", true) })
    println("StalkerMediaRequestPolicyTest: PASS")
}
