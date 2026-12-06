package com.techgorb.iptv.nativeapp.provider

/** Redirect rules shared by every online media request (manifests and child segments). */
object ProviderMediaRedirectPolicy {
    private val crossOriginSafeHeaders = setOf(
        "user-agent", "x-user-agent", "accept", "accept-language",
        "accept-encoding", "icy-metadata", "range", "if-range"
    )

    fun sameOrigin(fromScheme: String, fromHost: String, fromPort: Int,
                   toScheme: String, toHost: String, toPort: Int): Boolean =
        fromScheme.equals(toScheme, true) && fromHost.equals(toHost, true) && fromPort == toPort

    fun isAllowedTransition(fromScheme: String, toScheme: String, allowHttpsDowngrade: Boolean): Boolean = when {
        toScheme.equals("https", true) -> true
        toScheme.equals("http", true) && fromScheme.equals("http", true) -> true
        toScheme.equals("http", true) && fromScheme.equals("https", true) -> allowHttpsDowngrade
        else -> false
    }

    fun headersForRedirect(headers: Map<String, String>, sameOrigin: Boolean): Map<String, String> =
        if (sameOrigin) headers.toMap() else headers.filterKeys { it.lowercase() in crossOriginSafeHeaders }
}
