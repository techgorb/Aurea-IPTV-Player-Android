package com.techgorb.iptv.nativeapp.provider

import java.util.Locale

/** Shared, conservative normalizer for M3U, Xtream and Stalker server endpoints. */
object ProviderUrlNormalizer {
    private val httpScheme = Regex("(?i)^https?://")
    private val anyExplicitScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")

    /**
     * Adds HTTP only when the user supplied a scheme-less host. Existing HTTP(S)
     * schemes are recognized case-insensitively and canonicalized to lowercase.
     * This specifically avoids turning Android keyboard input such as
     * `Https://portal.example` into the invalid `http://Https://portal.example`.
     * Unknown explicit schemes are preserved so validHttp() rejects them rather
     * than accidentally treating `ftp://host` as an HTTP host named `ftp`.
     */
    fun normalize(input: String): String {
        var value = input.trim().removePrefix("\uFEFF").trim()
        if (value.length >= 2 &&
            ((value.first() == '\"' && value.last() == '\"') ||
             (value.first() == '\'' && value.last() == '\''))) {
            value = value.substring(1, value.length - 1).trim()
        }
        if (value.isEmpty()) return ""

        val matchedHttpScheme = httpScheme.find(value)?.value
        val normalized = when {
            matchedHttpScheme != null -> matchedHttpScheme.lowercase(Locale.ROOT) + value.substring(matchedHttpScheme.length)
            anyExplicitScheme.containsMatchIn(value) -> value
            else -> "http://$value"
        }
        // Preserve the existing provider-base convention without rewriting
        // query parameters, fragments, signed tokens or path segments.
        if (!normalized.startsWith("http://", true) && !normalized.startsWith("https://", true)) return normalized
        val suffixIndex = listOf(normalized.indexOf('?'), normalized.indexOf('#')).filter { it >= 0 }.minOrNull()
            ?: normalized.length
        val head = normalized.substring(0, suffixIndex).trimEnd('/')
        return head + normalized.substring(suffixIndex)
    }

    /**
     * Accept either an Xtream server root or a copied Xtream API/export URL.
     * If the user pastes player_api.php/get.php with username/password query
     * parameters into the server field, strip only that known endpoint and
     * let the form reuse the supplied credentials. A normal path prefix such
     * as /iptv is retained.
     */
    fun normalizeXtreamServer(input: String): String {
        val normalized = normalize(input).substringBefore('|')
        val match = Regex("(?i)^(https?://[^/?#]+)([^?#]*)(?:\\?[^#]*)?(?:#.*)?$").find(normalized)
            ?: return normalized
        val authority = match.groupValues[1]
        val rawPath = match.groupValues[2].trimEnd('/')
        val lastSegment = rawPath.substringAfterLast('/', rawPath).substringAfterLast('\\').lowercase(Locale.ROOT)
        val apiEndpoints = setOf("player_api.php", "get.php", "xmltv.php", "panel_api.php")
        val basePath = if (lastSegment in apiEndpoints) rawPath.substringBeforeLast('/', "").trimEnd('/') else rawPath
        return authority + basePath
    }

    /** Extracts Xtream credentials only from conventional query parameter names. */
    fun xtreamCredentials(input: String): Pair<String, String> {
        val raw = normalize(input).substringBefore('|')
        val query = raw.substringAfter('?', "").substringBefore('#')
        if (query.isBlank()) return "" to ""
        val values = query.split('&').mapNotNull { part ->
            val at = part.indexOf('=')
            if (at <= 0) return@mapNotNull null
            val key = runCatching { java.net.URLDecoder.decode(part.substring(0, at), "UTF-8") }
                .getOrDefault(part.substring(0, at)).lowercase(Locale.ROOT)
            val value = runCatching { java.net.URLDecoder.decode(part.substring(at + 1), "UTF-8") }
                .getOrDefault(part.substring(at + 1))
            key to value
        }.toMap()
        return values["username"].orEmpty() to values["password"].orEmpty()
    }

    /**
     * Returns a minimal URL containing only the scheme and authority for endpoint
     * validation. Provider paths and query strings are deliberately not parsed here:
     * valid M3U links can contain credentials, signed values and output=ts parameters
     * that OkHttp's strict full-URL parser may reject before the provider is contacted.
     * The original normalized URL is retained unchanged for the actual request.
     */
    fun httpAuthorityForValidation(input: String): String? {
        val value = normalize(input).substringBefore('|')
        if (value.isBlank()) return null
        val match = Regex("(?i)^(https?)://([^/?#]+)").find(value) ?: return null
        val scheme = match.groupValues[1].lowercase(Locale.ROOT)
        val authority = match.groupValues[2]
        if (authority.isBlank() || authority.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        return "$scheme://$authority/"
    }

    /**
     * Validates only the transport authority. This deliberately ignores the
     * playlist path/query because Xtream-style M3U URLs may contain unusual but
     * valid encoded credentials, output=ts, signatures and provider parameters.
     * The original URL is not rewritten by this check.
     */
    fun isValidHttpEndpoint(input: String): Boolean {
        val authorityUrl = httpAuthorityForValidation(input) ?: return false
        val match = Regex("(?i)^(https?)://([^/]+?)/$").find(authorityUrl) ?: return false
        val rawAuthority = match.groupValues[2]
        val hostPort = rawAuthority.substringAfterLast('@')
        if (hostPort.isBlank()) return false
        val host: String
        val portText: String?
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close <= 1) return false
            host = hostPort.substring(1, close)
            val suffix = hostPort.substring(close + 1)
            if (suffix.isNotEmpty() && !suffix.startsWith(":")) return false
            portText = suffix.takeIf { it.isNotEmpty() }?.drop(1)
            if (!host.matches(Regex("[0-9A-Fa-f:.%]+"))) return false
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon >= 0) {
                if (hostPort.indexOf(':') != colon) return false // IPv6 must be bracketed.
                host = hostPort.substring(0, colon)
                portText = hostPort.substring(colon + 1)
            } else {
                host = hostPort
                portText = null
            }
            if (host.isBlank() || host.any { !(it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') }) return false
        }
        if (host.isBlank()) return false
        val port = portText?.toIntOrNull()
        if (portText != null && (port == null || port !in 1..65535)) return false
        return true
    }

}
