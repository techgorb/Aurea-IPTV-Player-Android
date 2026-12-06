package com.techgorb.iptv.nativeapp.provider

import java.util.Locale

/** Container/protocol hints for Media3's extractor and media-source selection. */
object PlaybackFormatPolicy {
    /**
     * Returns a Media3 MIME hint for recognized progressive/adaptive containers.
     * Unknown extensions deliberately return null so Media3 can sniff the response.
     */
    fun mimeType(url: String, explicitHint: String = ""): String? {
        explicitHint.trim().takeIf { it.isNotBlank() }?.let { return it }
        val clean = url.substringBefore('|').substringBefore('#').substringBefore('?').trim()
        val lower = clean.lowercase(Locale.ROOT)
        if (lower.startsWith("rtsp://")) return null
        if (lower.endsWith(".ism/manifest") || lower.endsWith(".isml/manifest")) return "application/vnd.ms-sstr+xml"
        val extension = lower.substringAfterLast('.', "")
        return when (extension) {
            "m3u8" -> "application/x-mpegURL"
            "mpd" -> "application/dash+xml"
            "ts", "m2ts", "mts", "m2t" -> "video/mp2t"
            "mkv" -> "video/x-matroska"
            "mka" -> "audio/x-matroska"
            "webm" -> "video/webm"
            "weba" -> "audio/webm"
            "mp4", "m4v", "f4v" -> "video/mp4"
            "3gp", "3g2" -> "video/3gpp"
            "flv" -> "video/x-flv"
            "mpg", "mpeg", "mpe", "vob", "m2p" -> "video/mp2p"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac", "adts" -> "audio/aac"
            "ac3" -> "audio/ac3"
            "eac3" -> "audio/eac3"
            "flac" -> "audio/flac"
            "ogg", "oga" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wav" -> "audio/wav"
            "amr" -> "audio/amr"
            else -> null
        }
    }

    fun isRtsp(url: String): Boolean = url.substringBefore('|').trim().startsWith("rtsp://", true)
}
