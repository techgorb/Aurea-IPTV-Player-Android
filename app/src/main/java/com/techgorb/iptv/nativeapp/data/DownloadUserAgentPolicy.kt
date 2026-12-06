package com.techgorb.iptv.nativeapp.data

/** Selects AUREA's User-Agent for app-owned transfers while respecting provider overrides. */
object DownloadUserAgentPolicy {
    const val DEFAULT_AUREA_USER_AGENT = "AUREA IPTV Player"
    const val MATCH_PLAYER_DOWNLOAD_AGENT = "@MATCH_PLAYER"

    data class Selection(val userAgent: String, val mode: String)

    fun select(
        preference: String?,
        sourceOrPlaylistUserAgent: String?,
        playerUserAgent: String?,
        defaultUserAgent: String = DEFAULT_AUREA_USER_AGENT
    ): Selection {
        val requested = preference.orEmpty().trim()
        val sourceAgent = valid(sourceOrPlaylistUserAgent)
        val playbackAgent = valid(playerUserAgent)
        val requestedAgent = valid(requested)
        val safeDefault = valid(defaultUserAgent) ?: DEFAULT_AUREA_USER_AGENT
        return when {
            requested == MATCH_PLAYER_DOWNLOAD_AGENT -> Selection(playbackAgent ?: safeDefault, "match_player")
            requestedAgent != null -> Selection(requestedAgent, "custom")
            sourceAgent != null -> Selection(sourceAgent, "source_or_playlist")
            else -> Selection(safeDefault, "app_default")
        }
    }

    /** Replace all case variants to prevent duplicate User-Agent headers. */
    fun apply(headers: MutableMap<String, String>, selection: Selection) {
        headers.keys.filter { it.equals("User-Agent", ignoreCase = true) }
            .toList().forEach(headers::remove)
        headers["User-Agent"] = selection.userAgent
    }

    private fun valid(value: String?): String? = value?.trim()?.takeIf {
        it.isNotEmpty() && it.length <= 150 && !it.contains('\r') && !it.contains('\n')
    }
}
