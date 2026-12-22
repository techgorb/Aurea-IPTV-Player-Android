package com.techgorb.iptv.nativeapp.provider

import java.net.URI
import java.net.URLDecoder

/** Provider playlist links may carry optional HTTP headers after a pipe.
 * The pipe is not part of the actual HTTP URL. Never log these values. */
object PlaylistUrls {
    data class Request(val url:String, val headers:Map<String,String>)
    private val allowed=mapOf(
        "user-agent" to "User-Agent", "x-user-agent" to "X-User-Agent",
        "referer" to "Referer", "referrer" to "Referer",
        "origin" to "Origin", "cookie" to "Cookie", "authorization" to "Authorization"
    )
    /** Inverse of [parse]: url|Header=value&… (values URL-encoded). */
    /** A playlist file on the phone (picked document, or AUREA's own saved copy). */
    fun isLocalFile(value: String): Boolean =
        value.startsWith("content://", true) || value.startsWith("file://", true)

    fun withHeaders(url:String,headers:Map<String,String>):String =
        if(headers.isEmpty())url else url+"|"+headers.entries.joinToString("&") { (k,v) -> "$k="+java.net.URLEncoder.encode(v,"UTF-8") }

    fun parse(input:String):Request {
        val normalized=input.trim()
        val delimiter=normalized.indexOf('|')
        if(delimiter<0)return Request(normalized,emptyMap())
        val suffix=normalized.substring(delimiter+1)
        val pairs=suffix.split('&').mapNotNull {part ->
            val key=part.substringBefore('=',"").trim().lowercase()
            val header=allowed[key] ?: return@mapNotNull null
            if(!part.contains('='))return@mapNotNull null
            val value=runCatching {URLDecoder.decode(part.substringAfter('='),"UTF-8")}.getOrNull()
                ?.takeIf {it.isNotBlank() && it.length<=2048 && '\r' !in it && '\n' !in it}
                ?: return@mapNotNull null
            header to value
        }
        // A literal pipe in a playlist URL must not be removed unless the
        // suffix actually contains at least one recognized header.
        return if(pairs.isEmpty())Request(normalized,emptyMap())
            else Request(normalized.substring(0,delimiter),pairs.toMap())
    }

    /**
     * Normalizes the output-format value used by common Xtream-compatible M3U
     * export URLs. Some providers generate `output=TS`; others compare the value
     * case-sensitively and expect `output=ts`. All other query parameters, their
     * ordering, encoded credentials, fragments and optional pipe headers remain
     * untouched. This is deliberately not a general URL re-encoder because these
     * URLs can contain provider signatures or password tokens.
     */
    fun normalizeM3uEndpoint(input:String):String {
        // Provider links are sometimes copied from HTML/email where query
        // separators are escaped as &amp;, &#38; or &#x26;. Restore separators
        // without URL-decoding credential values (notably %26 inside passwords).
        val original=input.trim()
            .replace(Regex("(?i)&amp;"), "&")
            .replace(Regex("(?i)&#0*38;"), "&")
            .replace(Regex("(?i)&#x0*26;"), "&")
        val parsed=parse(original)
        val url=parsed.url
        val fragmentAt=url.indexOf('#')
        val beforeFragment=if(fragmentAt>=0) url.substring(0,fragmentAt) else url
        val fragment=if(fragmentAt>=0) url.substring(fragmentAt) else ""
        val queryAt=beforeFragment.indexOf('?')
        if(queryAt<0) return original
        val base=beforeFragment.substring(0,queryAt)
        val query=beforeFragment.substring(queryAt+1)
        val normalizedQuery=query.split('&').joinToString("&") { part ->
            val equalsAt=part.indexOf('=')
            if(equalsAt<0) part else {
                val rawKey=part.substring(0,equalsAt)
                val rawValue=part.substring(equalsAt+1)
                val decodedKey=runCatching { URLDecoder.decode(rawKey,"UTF-8") }.getOrDefault(rawKey)
                if(decodedKey.equals("output",ignoreCase=true)) {
                    val decodedValue=runCatching { URLDecoder.decode(rawValue,"UTF-8") }.getOrDefault(rawValue)
                    val canonical=when(decodedValue.lowercase()) { "ts" -> "ts"; "m3u8" -> "m3u8"; else -> rawValue }
                    "$rawKey=$canonical"
                } else part
            }
        }
        val normalizedUrl="$base?$normalizedQuery$fragment"
        if(parsed.headers.isEmpty()) return normalizedUrl
        return normalizedUrl+"|"+parsed.headers.entries.joinToString("&") {
            it.key+"="+java.net.URLEncoder.encode(it.value,"UTF-8")
        }
    }

    fun resolve(baseUrl:String,entry:String):String {
        val parsed=parse(entry)
        val absolute=runCatching {URI(baseUrl).resolve(parsed.url).toString()}.getOrDefault(parsed.url)
        return if(parsed.headers.isEmpty())absolute else absolute+"|"+parsed.headers.entries.joinToString("&") {
            it.key+"="+java.net.URLEncoder.encode(it.value,"UTF-8")
        }
    }
}
