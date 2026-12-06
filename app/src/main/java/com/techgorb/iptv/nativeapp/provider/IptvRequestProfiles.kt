package com.techgorb.iptv.nativeapp.provider

/** AUREA-owned request defaults. Provider-supplied and per-source headers override these. */
object IptvRequestProfiles {
    private const val PRODUCT_NAME = "AUREA IPTV Player"

    /** Identify the actual client and Android release; never impersonate a reference app. */
    fun aureaUserAgent(androidRelease: String): String {
        val safeRelease = Regex("[A-Za-z0-9.-]{1,20}")
            .find(androidRelease)
            ?.value
            ?: "unknown"
        return "$PRODUCT_NAME (Android $safeRelease)"
    }

    fun apiHeaders(androidRelease: String): Map<String, String> = mapOf(
        "User-Agent" to aureaUserAgent(androidRelease)
    )

    /** Identity encoding keeps progressive media lengths and byte-range offsets stable. */
    fun mediaHeaders(androidRelease: String): Map<String, String> = mapOf(
        "User-Agent" to aureaUserAgent(androidRelease),
        "Accept-Encoding" to "identity"
    )

    fun m3uHeaders(androidRelease: String): Map<String, String> = mapOf(
        "User-Agent" to aureaUserAgent(androidRelease)
    )
}
