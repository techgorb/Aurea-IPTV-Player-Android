package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.SourceType
import java.net.URI

/** Small deterministic rules for the authoritative media format returned by Xtream detail APIs. */
object XtreamVodExtensionPolicy {
    /** Normalize only a simple file-extension token; never accept paths, URLs or MIME strings. */
    fun normalize(raw: String?): String? = raw.orEmpty()
        .trim()
        .trimStart('.')
        .lowercase()
        .takeIf { it.matches(Regex("[a-z0-9]{1,12}")) }

    /** VOD movie details are queried off the playback thread to learn the container before Play. */
    fun shouldPrefetch(sourceType: SourceType, kind: Kind): Boolean =
        sourceType == SourceType.XTREAM && kind == Kind.MOVIE

    /** Also prefetch for a saved M3U source when its embedded API was successfully verified. */
    fun shouldPrefetch(verifiedXtreamApi: Boolean, kind: Kind): Boolean =
        verifiedXtreamApi && kind == Kind.MOVIE
}


/** A validated provider-owned Xtream VOD location, independent of the local catalogue identity. */
data class XtreamMediaLocation(
    val streamId: String,
    val extension: String,
    val serverBase: String = "",
    /** Provider-supplied direct media URL; never persisted or written to diagnostics. */
    val directUrl: String = ""
)

/**
 * Resolves only the two authoritative fields returned by get_vod_info / get_series_info.
 * The stream ID is intentionally kept separate from MediaEntry.id/uid: changing a provider
 * playback locator must never change favourites, history, subtitles or local database identity.
 */
object XtreamMediaLocationPolicy {
    fun normalizeStreamId(raw: String?): String? = raw.orEmpty().trim().takeIf {
        it.length in 1..128 && it != "." && it != ".." &&
            it.matches(Regex("[A-Za-z0-9_-]{1,128}"))
    }

    fun resolve(
        requestedStreamId: String,
        providerStreamId: String?,
        providerExtension: String?,
        fallbackExtension: String?,
        serverBase: String = "",
        providerDirectUrl: String? = null,
        allowInsecureHttp: Boolean = false
    ): XtreamMediaLocation? {
        val streamId = normalizeStreamId(providerStreamId)
            ?: normalizeStreamId(requestedStreamId)
            ?: return null
        val extension = XtreamVodExtensionPolicy.normalize(providerExtension)
            ?: XtreamVodExtensionPolicy.normalize(fallbackExtension)
            ?: return null
        val normalizedBase = serverBase.trim().trimEnd('/')
        val directUrl = resolveDirectUrl(normalizedBase, providerDirectUrl, allowInsecureHttp)
        return XtreamMediaLocation(streamId, extension, normalizedBase, directUrl)
    }

    /** Resolve provider direct_source without accepting non-HTTP schemes, user-info or TLS downgrade. */
    private fun resolveDirectUrl(serverBase: String, rawDirectUrl: String?, allowInsecureHttp: Boolean): String {
        val raw = rawDirectUrl.orEmpty().trim()
        if (raw.isBlank() || raw.equals("null", true)) return ""
        return runCatching {
            // Some panels return a full direct_source plus the same pipe-header
            // suffix supported by M3U entries. Validate only the URL portion and
            // retain its headers for the shared player/download request pipeline.
            val request = PlaylistUrls.parse(raw)
            val base = URI(if (serverBase.endsWith('/')) serverBase else "$serverBase/")
            val direct = URI(request.url)
            val resolved = if (direct.isAbsolute) direct else base.resolve(direct)
            val scheme = resolved.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return@runCatching ""
            if (resolved.host.isNullOrBlank() || resolved.rawUserInfo != null || resolved.rawFragment != null) return@runCatching ""
            if (base.scheme.equals("https", true) && scheme == "http" && !allowInsecureHttp) return@runCatching ""
            val url = resolved.toASCIIString()
            if (request.headers.isEmpty()) url else url + "|" + request.headers.entries.joinToString("&") {
                it.key + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
            }
        }.getOrDefault("")
    }
}

/** Parses the non-secret fields of Xtream server_info without trusting arbitrary URL text. */
object XtreamServerInfoPolicy {
    fun resolve(
        configuredServer: String,
        serverUrl: String?,
        serverProtocol: String?,
        portValue: String?,
        httpsPortValue: String?,
        allowInsecureHttp: Boolean = false
    ): String {
        val fallback = configuredServer.trim().trimEnd('/')
        val rawUrl = serverUrl.orEmpty().trim().trimEnd('/')
        if (rawUrl.isBlank() || rawUrl.equals("null", true)) return fallback
        return runCatching {
            val configured = URI(fallback)
            val configuredScheme = configured.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: "http"
            val advertisedProtocol = serverProtocol.orEmpty().trim().lowercase()
            val protocol = when (advertisedProtocol) {
                "http", "https" -> advertisedProtocol
                else -> configuredScheme
            }
            val hasExplicitScheme = Regex("(?i)^https?://").containsMatchIn(rawUrl)
            val candidate = when {
                rawUrl.startsWith("//") -> URI("$protocol:$rawUrl")
                hasExplicitScheme -> URI(rawUrl)
                else -> URI("$protocol://$rawUrl")
            }
            val host = candidate.host?.takeIf { it.isNotBlank() } ?: return@runCatching fallback
            if (candidate.rawUserInfo != null || candidate.rawQuery != null || candidate.rawFragment != null) return@runCatching fallback
            val chosenProtocol = if (hasExplicitScheme) {
                candidate.scheme.lowercase().takeIf { it == "http" || it == "https" } ?: protocol
            } else protocol
            if (configuredScheme == "https" && chosenProtocol == "http" && !allowInsecureHttp) return@runCatching fallback

            // HTTPS has its own port field. Never accidentally attach the HTTP
            // port (often 80) to an HTTPS media hostname when https_port is absent.
            val providerPortText = if (chosenProtocol == "https") httpsPortValue.orEmpty() else portValue.orEmpty()
            val providerPort = providerPortText.toIntOrNull()?.takeIf { it in 1..65535 }
            val inheritedPort = configured.port.takeIf {
                it in 1..65535 && host.equals(configured.host, true) &&
                    chosenProtocol.equals(configuredScheme, true)
            }
            val port = candidate.port.takeIf { it in 1..65535 } ?: providerPort ?: inheritedPort ?: -1

            // Providers sometimes copy their API endpoint into server_info.url.
            // Strip only known endpoint suffixes; preserve custom base prefixes.
            var path = candidate.path.orEmpty().trimEnd('/')
            path = path.replace(
                Regex("(?i)/(?:player_api\\.php|get\\.php|xmltv\\.php|panel_api\\.php|server/load\\.php|portal\\.php|c)$"),
                ""
            ).trimEnd('/')
            URI(chosenProtocol, null, host, port, path.ifBlank { null }, null, null).toASCIIString().trimEnd('/')
        }.getOrDefault(fallback)
    }
}

/** Selects the first usable provider detail value, not merely the first non-null JSON field.
 * Panels often return empty strings in one object while populating the same field in another. */
object XtreamMediaDetailsPolicy {
    fun firstNonBlank(vararg values: String?): String? = values.firstNotNullOfOrNull { value ->
        value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}
