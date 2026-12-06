package com.techgorb.iptv.nativeapp.provider

/**
 * LibVLC's HTTP access module supports a small fixed set of request options. It
 * cannot apply arbitrary playlist headers to every HLS/DASH child request or
 * strip sensitive headers on each redirected CDN hop. Only User-Agent is safe
 * here; route all other custom-header streams through the header-aware path.
 */
object PlaybackBackendPolicy {
    private val libVlcHttpHeaders = setOf("user-agent")

    fun canUseLibVlc(rawUrl: String, sourceUrl: String = ""): Boolean {
        val media = PlaylistUrls.parse(rawUrl)
        val parsedUri = runCatching { java.net.URI(media.url) }.getOrNull()
        val scheme = parsedUri?.scheme?.lowercase().orEmpty()
        // URL user-info is converted to an Authorization header by the
        // header-aware HTTP path; keep it off LibVLC, which cannot enforce
        // per-origin credential stripping across CDN redirects.
        if (parsedUri?.rawUserInfo != null) return false
        val sourceHeaders = PlaylistUrls.parse(sourceUrl).headers
        val mergedKeys = (sourceHeaders.keys + media.headers.keys).map { it.lowercase() }.toSet()
        if (scheme !in setOf("http", "https", "rtsp", "rtsps", "file", "content")) return false
        return mergedKeys.all { it in libVlcHttpHeaders }
    }

    /**
     * Apply supported source-level defaults to a LibVLC URL. M3U item headers have
     * precedence over source defaults; unsupported headers are rejected by
     * canUseLibVlc() and therefore stay on the header-aware Media3 path.
     */
    fun withSourceHeaders(rawUrl: String, sourceUrl: String = ""): String {
        val media = PlaylistUrls.parse(rawUrl)
        val source = PlaylistUrls.parse(sourceUrl)
        val merged = (source.headers + media.headers).filterKeys { it.lowercase() in libVlcHttpHeaders }
        if (merged.isEmpty()) return rawUrl
        val suffix = merged.entries.joinToString("&") { (name, value) ->
            name + "=" + java.net.URLEncoder.encode(value, "UTF-8")
        }
        return media.url + "|" + suffix
    }
}
