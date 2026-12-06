package com.techgorb.iptv.nativeapp.provider

import java.security.MessageDigest

/** Deterministic identity, independent of a line's position in a playlist. */
object StableM3uIdentity {
    /** Safe for URLs with unescaped spaces/braces/pipes found in IPTV playlists. */
    fun mediaPath(url:String):String {
        val withoutFragment=PlaylistUrls.parse(url).url.substringBefore('#').substringBefore('?')
        val afterScheme=withoutFragment.substringAfter("://",withoutFragment)
        return afterScheme.substringAfter('/',"").let {if(it.isEmpty())"/" else "/$it"}
    }
    fun base(kind:String,name:String,tvgId:String,url:String):String {
        val rawPath=mediaPath(url)
        val segments=rawPath.split('/').filter {it.isNotBlank()}
        // Many M3U lists contain Xtream-style /live/user/password/streamId
        // links. Credential rotations must not renumber the user's favorites.
        val path=if(segments.size>=4 && segments.first().lowercase() in setOf("live","movie","series"))
            segments.first().lowercase()+"/"+segments.last() else rawPath
        // Group/category metadata is presentation-only and deliberately excluded.
        val identity=listOf(kind,name.trim().lowercase(),
            tvgId.trim().lowercase(),path).joinToString("\u001f")
        val digest=MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
        return "m3u:"+digest.take(16).joinToString("") {"%02x".format(it.toInt() and 255)}
    }
}
