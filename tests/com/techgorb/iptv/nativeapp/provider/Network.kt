package com.techgorb.iptv.nativeapp.provider

object Network {
    var mockPlaylist: String = ""
    var responseUrl: String? = null
    var lastFollowRedirects: Boolean = true
    var lastAllowInsecureHttp: Boolean = false
    var lastUrl: String? = null
    var lastHeaders: Map<String, String> = emptyMap()
    suspend fun lines(
        url: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false,
        onResponseUrl: ((String) -> Unit)? = null,
        onLine: suspend (String) -> Unit
    ) {
        lastFollowRedirects = followRedirects
        lastAllowInsecureHttp = allowInsecureHttp
        lastUrl = url
        lastHeaders = headers
        onResponseUrl?.invoke(responseUrl ?: url)
        mockPlaylist.lineSequence().forEach { onLine(it) }
    }
}
