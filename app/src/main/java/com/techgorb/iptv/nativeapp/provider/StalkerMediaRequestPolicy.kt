package com.techgorb.iptv.nativeapp.provider

/** Safe request identity for provider-issued Stalker media URLs. Portal cookies and
 * bearer tokens are deliberately NOT copied to media/CDN requests. */
object StalkerMediaRequestPolicy {
    const val DEFAULT_USER_AGENT = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
    const val DEFAULT_X_USER_AGENT = "Model: MAG250; Link: WiFi"

    fun apply(rawUrl: String, userAgent: String = DEFAULT_USER_AGENT): String {
        val request = PlaylistUrls.parse(rawUrl)
        if (!request.url.startsWith("http://", true) && !request.url.startsWith("https://", true)) return rawUrl
        val headers = linkedMapOf<String, String>()
        request.headers.forEach { (name, value) -> headers[name] = value }
        if (headers.keys.none { it.equals("User-Agent", true) }) headers["User-Agent"] = userAgent
        if (headers.keys.none { it.equals("X-User-Agent", true) }) headers["X-User-Agent"] = DEFAULT_X_USER_AGENT
        return request.url + "|" + headers.entries.joinToString("&") {
            it.key + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
        }
    }
}
