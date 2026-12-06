import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion

fun main() {
    fun expect(value: Boolean, message: String) { check(value) { message } }
    val encoded = Source(
        id = 9L, name = "M3U account", type = SourceType.M3U,
        server = "http://provider.example/iptv/get.php?username=user%2Bwest&password=p%40ss%26word&type=m3u_plus&output=ts"
    )
    val companion = XtreamM3uCompanion.asXtreamSource(encoded)
        ?: error("Credential-bearing get.php should produce an Xtream companion")
    expect(companion.type == SourceType.XTREAM, "Derived source must use Xtream provider semantics")
    expect(companion.server == "http://provider.example/iptv", "Path prefix must be retained")
    expect(companion.username == "user+west", "Username must be query-decoded exactly once")
    expect(companion.password == "p@ss&word", "Password must be query-decoded exactly once")
    expect(!companion.server.contains("username", true) && !companion.server.contains("password", true),
        "Derived server root must not contain credentials")
    expect(encoded.type == SourceType.M3U && encoded.server.contains("get.php"),
        "Saved source must remain unchanged as M3U with original endpoint")

    val mixedCase = encoded.copy(server = "https://provider.example/get.php?USERNAME=U&PASSWORD=P&type=m3u_plus&output=ts")
    val mixed = XtreamM3uCompanion.asXtreamSource(mixedCase)
    expect(mixed?.username == "U" && mixed.password == "P", "Query parameter names must be case-insensitive")
    expect(mixed?.server == "https://provider.example", "Root endpoint must be normalized")

    val noCredentials = encoded.copy(server = "http://provider.example/get.php?type=m3u_plus&output=ts")
    expect(XtreamM3uCompanion.asXtreamSource(noCredentials) == null, "Credentials are required")
    val plainPlaylist = encoded.copy(server = "http://provider.example/list.m3u?username=U&password=P")
    expect(XtreamM3uCompanion.asXtreamSource(plainPlaylist) == null, "Only get.php endpoint is eligible")
    val localPlaylist = encoded.copy(server = "content://local/playlist.m3u")
    expect(XtreamM3uCompanion.asXtreamSource(localPlaylist) == null, "Local files must remain plain M3U")
    val unsafe = encoded.copy(server = "http://provider.example/get.php?username=U%0D%0AInjected&password=P")
    expect(XtreamM3uCompanion.asXtreamSource(unsafe) == null, "Control characters must be rejected")
    val htmlEscaped = encoded.copy(server = "http://provider.example/get.php?username=U&amp;password=P&amp;type=m3u_plus&amp;output=ts")
    val htmlDecoded = XtreamM3uCompanion.asXtreamSource(htmlEscaped)
    expect(htmlDecoded?.username == "U" && htmlDecoded.password == "P", "HTML-escaped query separators must be restored")
    val queryHasEncodedAmpersand = encoded.copy(server = "http://provider.example/get.php?username=U&password=p%26x%3Dy&type=m3u_plus&output=ts")
    expect(XtreamM3uCompanion.asXtreamSource(queryHasEncodedAmpersand)?.password == "p&x=y",
        "Encoded ampersands and equals signs inside the password must not split query fields")
    val urlWithPipeHeaders = encoded.copy(server = encoded.server + "|User-Agent=playlist-agent")
    expect(XtreamM3uCompanion.asXtreamSource(urlWithPipeHeaders)?.username == "user+west",
        "Optional playlist headers must not hide the embedded Xtream credentials")

    println("XtreamM3uCompanionTest: PASS")
}
