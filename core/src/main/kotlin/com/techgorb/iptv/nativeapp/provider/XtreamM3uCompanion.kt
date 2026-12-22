package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import java.net.URLDecoder
import java.util.Locale

/**
 * Parses an Xtream-compatible M3U export into a transient Xtream source view.
 *
 * A get.php URL contains the same username/password accepted by player_api.php.
 * Keep the saved source as M3U and the full URL as its source of truth. This
 * pure parser never persists or logs the extracted credentials. The separate
 * XtreamM3uApiCapability controls whether a successfully verified API should
 * actually be used for a source.
 */
object XtreamM3uCompanion {
    fun asXtreamSource(source: Source): Source? {
        if (source.type != SourceType.M3U || PlaylistUrls.isLocalFile(source.server)) return null
        val normalized = PlaylistUrls.normalizeM3uEndpoint(source.server)
        val request = PlaylistUrls.parse(normalized)
        val rawUrl = request.url.substringBefore('#')
        val queryAt = rawUrl.indexOf('?')
        if (queryAt < 0) return null
        val endpoint = rawUrl.substring(0, queryAt)
        val path = endpoint.substringAfter("://", "").substringAfter('/', "")
        if (!path.substringAfterLast('/').equals("get.php", ignoreCase = true)) return null

        val parameters = linkedMapOf<String, String>()
        rawUrl.substring(queryAt + 1).split('&').forEach { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@forEach
            val key = decode(part.substring(0, separator)).lowercase(Locale.ROOT)
            if (key.isNotBlank() && key !in parameters) {
                parameters[key] = decode(part.substring(separator + 1))
            }
        }
        val username = parameters["username"].orEmpty()
        val password = parameters["password"].orEmpty()
        if (username.isBlank() || password.isBlank()) return null
        if (username.length > 1024 || password.length > 1024 ||
            username.any { it.isISOControl() } || password.any { it.isISOControl() }) return null

        val serverRoot = ProviderUrlNormalizer.normalizeXtreamServer(endpoint)
        if (serverRoot.isBlank() || !ProviderUrlNormalizer.isValidHttpEndpoint(serverRoot)) return null
        return source.copy(
            type = SourceType.XTREAM,
            server = serverRoot,
            username = username,
            password = password
        )
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)
}
