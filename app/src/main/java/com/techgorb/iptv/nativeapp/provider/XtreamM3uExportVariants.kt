package com.techgorb.iptv.nativeapp.provider

import java.net.URLDecoder

/** Builds bounded, credential-preserving Xtream get.php export alternatives. */
object XtreamM3uExportVariants {
    fun candidates(url: String): List<String> {
        val cleanUrl = url.substringBefore('#')
        val queryAt = cleanUrl.indexOf('?')
        val path = (if (queryAt >= 0) cleanUrl.substring(0, queryAt) else cleanUrl)
            .substringAfterLast('/')
        if (!path.equals("get.php", ignoreCase = true)) return emptyList()
        val rawParts = if (queryAt >= 0) {
            cleanUrl.substring(queryAt + 1).split('&').filter(String::isNotBlank)
        } else emptyList()

        fun decodedKey(part: String): String = runCatching {
            URLDecoder.decode(part.substringBefore('='), "UTF-8")
        }.getOrDefault(part.substringBefore('='))

        fun decodedValue(name: String): String = rawParts.firstOrNull {
            decodedKey(it).equals(name, ignoreCase = true)
        }?.substringAfter('=', "")?.let {
            runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
        }.orEmpty()

        if (decodedValue("username").isBlank() || decodedValue("password").isBlank()) return emptyList()
        val originalType = decodedValue("type")
        val originalOutput = decodedValue("output")
        val types = (listOf("m3u_plus", "m3u", originalType).filter(String::isNotBlank)).distinct()
        val outputs = (listOf("ts", "m3u8", originalOutput).filter(String::isNotBlank)).distinct()

        fun setParameter(rawUrl: String, name: String, value: String): String {
            val fragmentAt = rawUrl.indexOf('#')
            val beforeFragment = if (fragmentAt >= 0) rawUrl.substring(0, fragmentAt) else rawUrl
            val fragment = if (fragmentAt >= 0) rawUrl.substring(fragmentAt) else ""
            val currentQueryAt = beforeFragment.indexOf('?')
            val base = if (currentQueryAt >= 0) beforeFragment.substring(0, currentQueryAt) else beforeFragment
            val query = if (currentQueryAt >= 0) beforeFragment.substring(currentQueryAt + 1) else ""
            val kept = query.split('&').filter {
                it.isNotBlank() && !decodedKey(it).equals(name, ignoreCase = true)
            }
            return base + "?" + (kept + "$name=$value").joinToString("&") + fragment
        }

        return types.flatMap { type -> outputs.map { output ->
            setParameter(setParameter(url, "type", type), "output", output)
        } }.filterNot { it == url }.distinct().take(6)
    }
}
