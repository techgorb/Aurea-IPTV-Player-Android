package com.techgorb.iptv.desktop.data

import java.net.URI

/**
 * Where the logo of a channel can be. Many Stalker portals send only its file name; the portal's own
 * page then looks in its folder for logos. One link on each line, the most likely one first.
 */
object ChannelLogo {
    fun links(raw: String, server: String): String {
        val name = raw.trim()
        if (name.isEmpty() || name == "null" || name.startsWith("http://", true) || name.startsWith("https://", true)) return if (name == "null") "" else name
        val portal = runCatching { URI(if ("://" in server) server.trim() else "http://${server.trim()}") }.getOrNull()?.takeIf { it.rawAuthority != null } ?: return ""
        if (name.startsWith("//")) return "${portal.scheme}:$name"
        val home = "${portal.scheme}://${portal.rawAuthority}"
        val file = name.trimStart('/').replace(" ", "%20")
        if ('/' in name) return listOf("$home/$file", "$home/stalker_portal/$file").distinct().joinToString("\n")
        // "/stalker_portal/c/" and "/c/" are the page itself; the logos are beside it.
        val folder = portal.rawPath.orEmpty().substringBefore("/c/").removeSuffix("/c").substringBefore("/portal.php").substringBefore("/server/").trimEnd('/')
        return listOf(folder, "/stalker_portal", "").distinct().joinToString("\n") { "$home$it/misc/logos/320/$file" }
    }
}
