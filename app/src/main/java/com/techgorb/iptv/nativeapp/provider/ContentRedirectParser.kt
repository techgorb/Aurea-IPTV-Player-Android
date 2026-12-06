package com.techgorb.iptv.nativeapp.provider

/** Extracts explicit HTML navigation directives; ordinary URLs in page text are ignored. */
object ContentRedirectParser {
    fun findTarget(content: String): String? {
        // Meta refresh permits quoted and unquoted content attributes and either attribute order.
        val metaTag = Regex("""(?is)<meta\b[^>]*>""").findAll(content)
            .firstOrNull { tag -> Regex("""(?is)http-equiv\s*=\s*['\"]?refresh""").containsMatchIn(tag.value) }
            ?.value
        if (metaTag != null) {
            val attr = Regex("""(?is)content\s*=\s*(?:\"([^\"]*)\"|'([^']*)'|([^\s>]+))""").find(metaTag)
            val body = attr?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }.orEmpty()
            val target = Regex("""(?is)\burl\s*=\s*(.+)$""").find(body)
                ?.groupValues?.getOrNull(1)?.trim()?.trim(' ', '\'', '"')
            if (!target.isNullOrBlank()) return decodeBasicHtmlEntities(target)
        }
        val patterns = listOf(
            Regex("""(?is)(?:(?:window|parent|top|document)\.)?location(?:\.href)?\s*=\s*['\"]([^'\"]+)['\"]"""),
            Regex("""(?is)(?:(?:window|parent|top|document)\.)?location\.replace\(\s*['\"]([^'\"]+)['\"]\s*\)"""),
            Regex("""(?is)(?:(?:window|parent|top|document)\.)?location\.assign\(\s*['\"]([^'\"]+)['\"]\s*\)"""),
            Regex("""(?is)window\.open\(\s*['\"]([^'\"]+)['\"]""")
        )
        return patterns.firstNotNullOfOrNull { it.find(content)?.groupValues?.getOrNull(1) }
            ?.trim()?.takeIf { it.isNotBlank() }?.let(::decodeBasicHtmlEntities)
    }

    private fun decodeBasicHtmlEntities(value: String): String = value
        .replace("&amp;", "&", ignoreCase = true)
        .replace("&#x2F;", "/", ignoreCase = true)
        .replace("&#47;", "/")

    fun isAllowedSchemeTransition(fromScheme: String, toScheme: String, allowInsecureHttp: Boolean): Boolean =
        toScheme.equals("https", true) ||
            (toScheme.equals("http", true) && allowInsecureHttp && fromScheme.lowercase() in setOf("http", "https"))
}
