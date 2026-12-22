package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer

/** What is typed into "Add source". */
data class SourceForm(
    val id: Long = 0,
    val type: SourceType = SourceType.M3U,
    val name: String = "",
    val address: String = "",
    val username: String = "",
    val password: String = "",
    /** The box address a Stalker portal knows its customers by. */
    val mac: String = "",
    /** auto, live or vod: what a playlist holds. */
    val content: String = "auto",
) {
    val isFile get() = type == SourceType.M3U && address.startsWith(DataFolder.PLAYLIST_PREFIX)

    sealed interface Result
    data class Ready(val source: Source) : Result
    data class Problem(val message: String) : Result

    /** The same rules as on Android. An Xtream link with the login in it fills in the login by itself. */
    fun check(): Result {
        val typed = address.trim()
        if (typed.isEmpty()) return Problem(if (type == SourceType.M3U) "Enter the playlist link or choose a file." else if (type == SourceType.STALKER) "Enter the portal address." else "Enter the server address.")
        val link = if (type == SourceType.M3U && !isFile) PlaylistUrls.parse(typed).url else typed
        // The user's own copy, not any file on the PC: a pasted file:// address must go through the file picker.
        if (!isFile && !ProviderUrlNormalizer.isValidHttpEndpoint(link)) return Problem("Enter an address starting with http:// or https://")
        val (linkUser, linkPassword) = if (type == SourceType.XTREAM) ProviderUrlNormalizer.xtreamCredentials(typed) else "" to ""
        val user = username.trim().ifBlank { linkUser }
        val pass = password.ifBlank { linkPassword }
        if (type == SourceType.XTREAM && (user.isBlank() || pass.isBlank())) return Problem("Enter the user name and password.")
        val box = if (type == SourceType.STALKER) normalMac(mac) ?: return Problem("Enter the MAC address, such as 00:1A:79:12:34:56.") else ""
        val server = when {
            isFile -> typed
            type == SourceType.XTREAM -> ProviderUrlNormalizer.normalizeXtreamServer(typed)
            type == SourceType.STALKER -> ProviderUrlNormalizer.normalize(typed)
            else -> ProviderUrlNormalizer.normalize(PlaylistUrls.normalizeM3uEndpoint(typed))
        }
        val xtream = type == SourceType.XTREAM
        return Ready(Source(
            id = id,
            name = name.trim().ifBlank { if (xtream) "Xtream" else if (type == SourceType.STALKER) "Stalker" else "M3U playlist" },
            type = type, server = server,
            username = if (xtream) user else "", password = if (xtream) pass else "",
            mac = box, m3uMode = if (type == SourceType.M3U) content else "auto",
            allowInsecureHttp = !isFile,
        ))
    }

    companion object {
        fun of(source: Source) = SourceForm(source.id, source.type, source.name, source.server, source.username, source.password, source.mac, source.m3uMode)

        /** The spellings Android accepts, as AA:BB:CC:DD:EE:FF; null when it isn't one. */
        fun normalMac(value: String): String? {
            val typed = value.replace(Regex("[\\p{Z}\\s\\u200B-\\u200D\\uFEFF]"), "").uppercase()
            if (!Regex("[0-9A-F]{12}|[0-9A-F]{2}([:-][0-9A-F]{2}){5}|[0-9A-F]{4}(\\.[0-9A-F]{4}){2}").matches(typed)) return null
            return typed.filter { it.isLetterOrDigit() }.chunked(2).joinToString(":")
        }

        /** A new address in the form of a MAG box, for a provider that registers whatever the app shows. */
        fun newMac(): String { val random = java.security.SecureRandom(); return "00:1A:79:" + (1..3).joinToString(":") { "%02X".format(random.nextInt(256)) } }
    }
}
