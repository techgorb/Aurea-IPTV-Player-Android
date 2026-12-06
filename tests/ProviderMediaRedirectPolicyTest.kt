import com.techgorb.iptv.nativeapp.provider.ProviderMediaRedirectPolicy

fun main() {
    check(ProviderMediaRedirectPolicy.sameOrigin("https", "CDN.EXAMPLE", 443, "https", "cdn.example", 443))
    check(!ProviderMediaRedirectPolicy.sameOrigin("https", "cdn.example", 443, "https", "cdn.example", 8443))
    check(!ProviderMediaRedirectPolicy.sameOrigin("https", "cdn.example", 443, "http", "cdn.example", 80))

    check(ProviderMediaRedirectPolicy.isAllowedTransition("http", "http", false))
    check(ProviderMediaRedirectPolicy.isAllowedTransition("http", "https", false))
    check(!ProviderMediaRedirectPolicy.isAllowedTransition("https", "http", false))
    check(ProviderMediaRedirectPolicy.isAllowedTransition("https", "http", true))
    check(!ProviderMediaRedirectPolicy.isAllowedTransition("https", "file", true))

    val headers = linkedMapOf(
        "User-Agent" to "Player/1",
        "X-User-Agent" to "MAG/1",
        "Accept" to "*/*",
        "Accept-Language" to "en-CA",
        "Accept-Encoding" to "identity",
        "Icy-MetaData" to "1",
        "Range" to "bytes=100-",
        "If-Range" to "etag-1",
        "Referer" to "https://portal.example/",
        "Origin" to "https://portal.example",
        "Cookie" to "session=secret",
        "Authorization" to "Bearer secret"
    )
    check(ProviderMediaRedirectPolicy.headersForRedirect(headers, true) == headers)
    val safe = ProviderMediaRedirectPolicy.headersForRedirect(headers, false)
    check(safe.keys == setOf("User-Agent", "X-User-Agent", "Accept", "Accept-Language", "Accept-Encoding", "Icy-MetaData", "Range", "If-Range"))
    check(safe.values.none { it.contains("secret") || it.contains("portal.example") })
    println("ProviderMediaRedirectPolicyTest: PASS")
}
