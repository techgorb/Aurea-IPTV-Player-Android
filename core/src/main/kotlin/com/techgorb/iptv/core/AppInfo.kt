package com.techgorb.iptv.core

/** Names and wording that are the same on every platform. */
object AppInfo {
    const val NAME = "Aurea IPTV Player"

    /** Shown once on first start and kept in Settings › About. */
    const val DISCLAIMER =
        "Aurea IPTV Player is a media player. It does not include, host, sell or link to any " +
        "channels, playlists, streams or IPTV services, and it is not affiliated with any IPTV provider.\n\n" +
        "You add your own sources (M3U playlist, Xtream or Stalker portal). You are responsible for " +
        "making sure you have the legal right to watch, download and cast the content you use with it.\n\n" +
        "Movie information and artwork come from TMDB and subtitles from OpenSubtitles, using your own " +
        "API keys. This product uses the TMDB API but is not endorsed or certified by TMDB."

    /** The version as shown to people; a build run straight from the code has none. */
    fun versionLabel(version: String?): String =
        version?.trim().orEmpty().let { if (it.isEmpty()) "Development build" else "Version $it" }
}
