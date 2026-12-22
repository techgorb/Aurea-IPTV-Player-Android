package com.techgorb.iptv.nativeapp.provider

/**
 * Some Xtream get.php endpoints return a valid M3U body with a generic or
 * incorrect Content-Type (including video/mp2t for output=ts). GPTv50 parsed
 * the response body directly, so recognize playlist text before trusting MIME.
 */
object M3uResponsePolicy {
    fun looksLikePlaylistText(preview: String): Boolean {
        val lines = preview.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            .lineSequence().map { it.trimStart('\uFEFF', ' ', '\t', '\r') }
            .filter { it.isNotBlank() }.take(8)
        return lines.any { line ->
            line.startsWith("#EXTM3U", true) ||
                line.startsWith("#EXTINF", true) ||
                line.startsWith("#EXTGRP", true) ||
                line.startsWith("#EXTVLCOPT", true) ||
                line.startsWith("#EXTHTTP", true)
        }
    }

    fun isHtmlLoginResponse(mimeType: String, preview: String): Boolean {
        if (looksLikePlaylistText(preview)) return false
        val mime = mimeType.lowercase()
        val first = preview.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return mime in setOf("text/html", "application/xhtml+xml") ||
            first.startsWith("<!doctype html", true) || first.startsWith("<html", true) ||
            first.startsWith("<head", true) || first.startsWith("<form", true)
    }

    fun isSingleTransportStream(mimeType: String, preview: String): Boolean =
        !looksLikePlaylistText(preview) && mimeType.lowercase() in setOf("video/mp2t", "video/mpegts")

    fun isJsonErrorResponse(mimeType: String, preview: String): Boolean {
        if (looksLikePlaylistText(preview)) return false
        val first = preview.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return mimeType.equals("application/json", true) ||
            first.startsWith("{\"", true) || first.startsWith("{\n", true) || first.startsWith("[\n", true)
    }
}
