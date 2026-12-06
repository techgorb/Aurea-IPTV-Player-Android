import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer

fun main() {
    val m3u = "https://provider.example:8443/get.php?username=user%2Bname&password=p%40ss%2Fword&type=m3u_plus&output=ts"
    val parsed = PlaylistUrls.parse(m3u)
    check(parsed.url == m3u) { "M3U URL query parameters must remain unchanged" }
    val normalizedM3u = ProviderUrlNormalizer.normalize(PlaylistUrls.normalizeM3uEndpoint(parsed.url))
    check(ProviderUrlNormalizer.isValidHttpEndpoint(normalizedM3u)) { "Credential-bearing M3U output=ts URL was rejected" }
    check("username=user%2Bname" in normalizedM3u && "password=p%40ss%2Fword" in normalizedM3u && "output=ts" in normalizedM3u)

    val xtreamHost = ProviderUrlNormalizer.normalize("https://provider.example:8443/")
    val xtreamApi = "$xtreamHost/player_api.php?username=user&password=secret"
    check(ProviderUrlNormalizer.isValidHttpEndpoint(xtreamHost)) { "Xtream base URL was rejected" }
    check(ProviderUrlNormalizer.isValidHttpEndpoint(xtreamApi)) { "Xtream API URL with credentials was rejected" }

    val pipe = "http://provider.example/list.m3u?token=abc|User-Agent=Example%2F1.0&Referer=https%3A%2F%2Fprovider.example%2F"
    val request = PlaylistUrls.parse(pipe)
    check(request.url == "http://provider.example/list.m3u?token=abc")
    check(ProviderUrlNormalizer.isValidHttpEndpoint(ProviderUrlNormalizer.normalize(request.url)))
    check(request.headers.keys.containsAll(listOf("User-Agent", "Referer")))

    println("PASS: credential-bearing M3U output=ts, Xtream host/API URL, query preservation and optional playlist headers pass shared URL validation")
}
