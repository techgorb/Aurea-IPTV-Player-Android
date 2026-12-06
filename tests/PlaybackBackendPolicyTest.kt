import com.techgorb.iptv.nativeapp.provider.PlaybackBackendPolicy
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls

fun main() {
    check(PlaybackBackendPolicy.canUseLibVlc("https://cdn.example.test/movie.mp4"))
    check(PlaybackBackendPolicy.canUseLibVlc(
        "https://cdn.example.test/movie.mp4|User-Agent=Player%2F1",
        "https://portal.example.test/get.php|User-Agent=Portal%2F1"
    ))
    check(!PlaybackBackendPolicy.canUseLibVlc(
        "https://cdn.example.test/movie.mp4|Referer=https%3A%2F%2Fportal.example.test%2F"
    ))
    check(!PlaybackBackendPolicy.canUseLibVlc(
        "https://cdn.example.test/movie.mp4|X-User-Agent=MAG%2F1"
    ))
    check(!PlaybackBackendPolicy.canUseLibVlc(
        "https://cdn.example.test/movie.mp4|Cookie=session%3Dsecret"
    ))
    check(!PlaybackBackendPolicy.canUseLibVlc(
        "https://cdn.example.test/movie.mp4|Authorization=Bearer%20secret"
    ))

    val merged = PlaybackBackendPolicy.withSourceHeaders(
        "https://cdn.example.test/movie.mp4|Referer=https%3A%2F%2Fitem.example.test%2F",
        "https://portal.example.test/get.php|User-Agent=Portal%2F1"
    )
    val parsed = PlaylistUrls.parse(merged)
    check(parsed.url == "https://cdn.example.test/movie.mp4")
    check(parsed.headers["User-Agent"] == "Portal/1")
    check(parsed.headers.keys.none { it.equals("Referer", true) })
    check(!PlaybackBackendPolicy.canUseLibVlc("http://media-user:media-pass@host.example/movie.mkv"))
    println("PlaybackBackendPolicyTest: PASS")
}
