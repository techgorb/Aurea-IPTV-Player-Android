package com.techgorb.iptv.nativeapp.provider

import java.nio.charset.StandardCharsets
import java.util.Base64

/** Builds an initial-origin HTTP Basic header for URLs containing user-info.
 * The caller must remove user-info from the URL and rely on redirect policy to
 * strip Authorization whenever the destination origin changes.
 */
object ProviderBasicAuthPolicy {
    fun authorizationHeader(username: String, password: String): String? {
        if (username.isEmpty() && password.isEmpty()) return null
        val credentials = "$username:$password".toByteArray(StandardCharsets.UTF_8)
        return "Basic ${Base64.getEncoder().encodeToString(credentials)}"
    }
}
