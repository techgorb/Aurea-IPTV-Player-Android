import com.techgorb.iptv.nativeapp.provider.PlaylistUrls

fun main() {
    val credentialUrl = "https://provider.example/get.php?username=test-user&password=test-pass&output=ts"
    val parsed = PlaylistUrls.parse(credentialUrl)
    check(parsed.url == credentialUrl) { "Credential-bearing M3U query was modified" }
    check(parsed.headers.isEmpty()) { "M3U query parameters must not be mistaken for pipe headers" }

    // Same source represented as an M3U export: credentials stay in the query,
    // and output=ts is canonicalized without rewriting other parameters.
    val sameProviderM3u = "http://provider.example/get.php?username=sample-user&password=sample-pass&type=m3u_plus&output=ts"
    val sameProviderParsed = PlaylistUrls.parse(PlaylistUrls.normalizeM3uEndpoint(sameProviderM3u))
    check(sameProviderParsed.url == sameProviderM3u)
    check(sameProviderParsed.headers.isEmpty())

    val trailingValue = "https://provider.example/get.php?username=test-user&password=abc%2F&token=ends%2F&output=ts/"
    check(PlaylistUrls.parse(trailingValue).url == trailingValue) { "Trailing slash in query value must be retained" }

    val normalized = PlaylistUrls.normalizeM3uEndpoint(
        "https://provider.example/get.php?username=test-user&password=test-pass&output=TS"
    )
    check(normalized == "https://provider.example/get.php?username=test-user&password=test-pass&output=ts") {
        "Only the output=ts value may be canonicalized; credentials and other parameters must remain unchanged"
    }

    val htmlEscaped = PlaylistUrls.normalizeM3uEndpoint(
        "https://provider.example/get.php?username=test-user&amp;password=a%26b&amp;type=m3u_plus&amp;output=TS"
    )
    check(htmlEscaped == "https://provider.example/get.php?username=test-user&password=a%26b&type=m3u_plus&output=ts") {
        "HTML-escaped query separators must be restored without decoding an encoded ampersand inside a password"
    }
    val numericEscaped = PlaylistUrls.normalizeM3uEndpoint(
        "https://provider.example/get.php?username=test-user&#38;password=test-pass&#x26;output=TS"
    )
    check(numericEscaped == "https://provider.example/get.php?username=test-user&password=test-pass&output=ts") {
        "Decimal and hexadecimal HTML query separators must be restored"
    }

    val headers = PlaylistUrls.parse("https://playlist.example/live.m3u|User-Agent=Example%20Player")
    check(headers.url == "https://playlist.example/live.m3u")
    check(headers.headers["User-Agent"] == "Example Player")

    val literalPipe = "https://provider.example/list.m3u?token=a%7Cb|not-a-header=x"
    check(PlaylistUrls.parse(literalPipe).url == literalPipe) { "Unknown pipe suffix must remain part of the URL" }

    println("PASS: credential-bearing M3U URLs, output=ts, signed query values, pipe headers and literal pipe handling")
}
