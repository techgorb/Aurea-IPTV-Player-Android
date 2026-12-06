package com.techgorb.iptv.nativeapp.provider

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.ProtocolException

/**
 * AUREA's media redirect handler. Media3's default HttpURLConnection source reuses
 * configured request headers while following redirects. IPTV playlists may contain
 * per-account cookies, authorization or referrer headers, so media redirects must be
 * handled explicitly and secrets must not leave the original origin.
 */
class ProviderMediaRedirectInterceptor(
    private val allowCrossProtocol: Boolean,
    private val maxRedirects: Int = 8
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        val visited = LinkedHashSet<String>()
        var hops = 0
        while (true) {
            val suppliedUrl = request.url
            if (suppliedUrl.scheme !in setOf("http", "https")) {
                throw ProtocolException("Unsupported provider media URL")
            }
            // M3U URLs sometimes carry RFC 3986 user-info. Convert it to a
            // Basic header for the first origin, then remove it from the URL.
            // The redirect policy strips Authorization on every cross-origin hop.
            val from = suppliedUrl.newBuilder().username("").password("").build()
            if (suppliedUrl.username.isNotEmpty() || suppliedUrl.password.isNotEmpty()) {
                val authorization = request.header("Authorization")
                    ?: ProviderBasicAuthPolicy.authorizationHeader(suppliedUrl.username, suppliedUrl.password)
                request = request.newBuilder().url(from).apply {
                    if (request.header("Authorization") == null && authorization != null) header("Authorization", authorization)
                }.build()
            }
            if (!visited.add(from.toString())) throw ProtocolException("Provider media redirect loop detected")
            val response = chain.proceed(request)
            if (request.method !in setOf("GET", "HEAD") || response.code !in REDIRECT_CODES) return response
            val location = response.header("Location") ?: return response
            val target = from.resolve(location)
            if (target == null || target.scheme !in setOf("http", "https") ||
                target.username.isNotEmpty() || target.password.isNotEmpty() || target.fragment != null) {
                response.close()
                throw ProtocolException("Provider returned an unsupported media redirect")
            }
            if (!ProviderMediaRedirectPolicy.isAllowedTransition(from.scheme, target.scheme, allowCrossProtocol)) {
                response.close()
                throw ProtocolException("Insecure HTTPS-to-HTTP media redirect blocked")
            }
            if (++hops > maxRedirects) {
                response.close()
                throw ProtocolException("Too many provider media redirects")
            }
            val sameOrigin = ProviderMediaRedirectPolicy.sameOrigin(
                from.scheme, from.host, from.port, target.scheme, target.host, target.port
            )
            val currentHeaders = request.headers.names().associateWith { request.header(it).orEmpty() }
            val allowedHeaders = ProviderMediaRedirectPolicy.headersForRedirect(currentHeaders, sameOrigin)
            response.close()
            request = request.newBuilder().url(target).headers(okhttp3.Headers.Builder().apply {
                allowedHeaders.forEach { (name, value) -> add(name, value) }
            }.build()).build()
        }
    }

    companion object {
        private val REDIRECT_CODES = setOf(300, 301, 302, 303, 307, 308)
    }
}
