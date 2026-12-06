import com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer

fun main() {
    val cases = listOf(
        "https://portal.example/stalker_portal/c/" to "https://portal.example/stalker_portal/c",
        "Https://portal.example/stalker_portal/c/" to "https://portal.example/stalker_portal/c",
        "HTTPS://portal.example:8443/path?token=A%2Fb&x=1" to "https://portal.example:8443/path?token=A%2Fb&x=1",
        "HtTp://xtream.example:8080" to "http://xtream.example:8080",
        "provider.example:8080/get.php?username=u&password=p&output=ts" to "http://provider.example:8080/get.php?username=u&password=p&output=ts",
        "https://provider.example/get.php?username=user&password=value%2F&output=ts/" to "https://provider.example/get.php?username=user&password=value%2F&output=ts/",
        "  \"https://playlist.example/get.php?output=m3u_plus\"  " to "https://playlist.example/get.php?output=m3u_plus",
        "\uFEFFhttps://portal.example/c/" to "https://portal.example/c",
        "" to "",
        "ftp://files.example/list.m3u" to "ftp://files.example/list.m3u"
    )
    cases.forEach { (input, expected) ->
        val actual = ProviderUrlNormalizer.normalize(input)
        check(actual == expected) { "Unexpected normalization for '$input': '$actual' (expected '$expected')" }
    }
    check(ProviderUrlNormalizer.normalize("portal.example").startsWith("http://"))
    check(!ProviderUrlNormalizer.normalize("ftp://files.example/list.m3u").startsWith("http://"))
    val validEndpoints = listOf(
        "https://playlist.example/get.php?username=demo&password=secret&type=m3u_plus&output=ts",
        "http://provider.example:8080/player_api.php?username=demo&password=secret",
        "https://portal.example/stalker_portal/c/",
        "HTTPS://provider.example/get.php?username=demo&password=value%2F&output=ts/",
        "https://user:password@provider.example:8443/playlist.m3u?output=ts"
    )
    validEndpoints.forEach { check(ProviderUrlNormalizer.isValidHttpEndpoint(it)) { "Valid provider URL rejected: $it" } }
    listOf("ftp://provider.example/list.m3u", "https:///get.php", "http://:8080/get.php", "http://provider.example:70000").forEach {
        check(!ProviderUrlNormalizer.isValidHttpEndpoint(it)) { "Invalid provider URL accepted: $it" }
    }

    val sameProviderXtreamRoot = ProviderUrlNormalizer.normalizeXtreamServer("http://provider.example")
    check(sameProviderXtreamRoot == "http://provider.example")
    check(ProviderUrlNormalizer.isValidHttpEndpoint(sameProviderXtreamRoot))

    val fullXtreamApi = "https://provider.example:8080/iptv/player_api.php?username=demo&password=p%40ss%2Bword"
    check(ProviderUrlNormalizer.normalizeXtreamServer(fullXtreamApi) == "https://provider.example:8080/iptv")
    check(ProviderUrlNormalizer.xtreamCredentials(fullXtreamApi) == ("demo" to "p@ss+word"))
    val fullXtreamExport = "http://provider.example:80/get.php?username=user&password=secret&type=m3u_plus&output=ts"
    check(ProviderUrlNormalizer.normalizeXtreamServer(fullXtreamExport) == "http://provider.example:80")
    check(ProviderUrlNormalizer.xtreamCredentials(fullXtreamExport) == ("user" to "secret"))
    check(ProviderUrlNormalizer.normalizeXtreamServer("https://provider.example:8080/iptv/") == "https://provider.example:8080/iptv")
    println("PASS: mixed-case schemes, Stalker portal paths, Xtream roots/full API URLs and embedded credentials, credential-bearing M3U output=ts query strings, copied quotes/BOM, scheme-less hosts and invalid endpoints")
}
