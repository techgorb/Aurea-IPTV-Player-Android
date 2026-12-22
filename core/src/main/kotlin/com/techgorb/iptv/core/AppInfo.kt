package com.techgorb.iptv.core

/** Names and wording that are the same on every platform. */
object AppInfo {
    const val NAME = "Aurea IPTV Player"
    const val DISCLAIMER_SHORT =
        "Media player only. No channels, playlists or providers are included. You add your own sources."

    /** The version as shown to people; a build run straight from the code has none. */
    fun versionLabel(version: String?): String =
        version?.trim().orEmpty().let { if (it.isEmpty()) "Development build" else "Version $it" }
}
