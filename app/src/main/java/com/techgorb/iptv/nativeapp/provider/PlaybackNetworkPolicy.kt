package com.techgorb.iptv.nativeapp.provider

/** Per-source URL scheme policy for every Media3 resource, including HLS/DASH children. */
object PlaybackNetworkPolicy {
    fun isAllowedScheme(scheme: String?, allowInsecureHttp: Boolean): Boolean = when (scheme?.lowercase()) {
        "https" -> true
        "http" -> allowInsecureHttp
        else -> false
    }
}
