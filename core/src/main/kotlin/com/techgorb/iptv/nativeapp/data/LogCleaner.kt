package com.techgorb.iptv.nativeapp.data

import java.util.Locale

/**
 * What the app log never keeps. The rules are the same on Android and Windows: full URLs are reduced
 * to their host, and usernames, passwords, tokens, MAC addresses, serials/device IDs, e-mail addresses,
 * cookies/authorization values and the credentials of every saved source are removed.
 */
object LogCleaner {
    private const val MAX_LINE = 2_000

    private val urlPattern = Regex("""(?i)\b(https?|rtsps?|rtmp|udp|ftp)://([^/\s"'<>|?#]+)[^\s"'<>|]*""")
    private val keyValue = Regex("""(?i)\b(user(name)?|pass(word|wd)?|token|access_token|refresh_token|auth(orization)?|cookie|set-cookie|mac|sn|serial|device_?id2?|signature|api[_-]?key|key|email|stb_?id|prehash|random)\s*([=:])\s*[^\s&;,|]+""")
    private val macAddress = Regex("""(?i)\b([0-9a-f]{2}[:-]){5}[0-9a-f]{2}\b""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val bearer = Regex("""(?i)bearer\s+[A-Za-z0-9._~+/-]+=*""")
    private val longToken = Regex("""\b[A-Za-z0-9+/_-]{32,}={0,2}\b""")
    private val headerSuffix = Regex("""/…\|\S*""")
    private val titleFields = Regex("""\b(title|searched|name)="[^"]*"|->\s*"[^"]*"|\btitle=(?!["<])[^·]*""")
    private val plainEvent = Regex("[A-Z0-9_]{1,80}")

    /** The logins to look for in every line, longest first. */
    fun secretsOf(sources: List<Source>): List<String> =
        sources.flatMap { s -> listOf(s.username, s.password, s.mac) }
            .map { it.trim() }.filter { it.length >= 3 }.distinct()
            .sortedByDescending { it.length }

    /** One finished log line. [secrets] is only asked for when there is text to clean. */
    fun line(time: String, area: String, event: String, details: String, includeTitles: Boolean, secrets: () -> List<String>): String =
        "$time  ${area.uppercase(Locale.ROOT).take(10).padEnd(8)}  ${eventName(event, secrets).take(80)}" +
            (redact(if (includeTitles) details else hideTitles(details), secrets).replace('\n', ' ').replace('\r', ' ').take(MAX_LINE)
                .let { if (it.isBlank()) "" else "  ·  $it" })

    /** What you watch stays out of the log unless you turn titles on for troubleshooting. */
    fun hideTitles(details: String): String = titleFields.replace(details) { m ->
        when {
            m.value.startsWith("->") -> "-> <title>"
            m.groupValues[1].isEmpty() -> "title=<title>"
            else -> "${m.groupValues[1]}=<title>"
        }
    }

    /** Event names are our own UPPER_SNAKE constants: keep them readable, redact anything else. */
    private fun eventName(event: String, secrets: () -> List<String>): String =
        if (event.matches(plainEvent)) event else redact(event, secrets)

    fun redact(value: String, secrets: () -> List<String>): String {
        if (value.isEmpty()) return value
        var safe = value
        secrets().forEach { secret -> if (safe.contains(secret)) safe = safe.replace(secret, "<hidden>") }
        // Keep only scheme + host: Xtream URLs carry username/password in the path.
        safe = urlPattern.replace(safe) { m ->
            val host = m.groupValues[2].substringAfterLast('@')
            "${m.groupValues[1].lowercase(Locale.ROOT)}://$host/…"
        }
        // Drop "|User-Agent=…&Cookie=…" request headers appended to stream URLs (may carry tokens).
        safe = headerSuffix.replace(safe, "/…")
        safe = bearer.replace(safe, "Bearer <hidden>")
        safe = keyValue.replace(safe) { m -> "${m.groupValues[1]}${m.groupValues[m.groupValues.size - 1].ifEmpty { "=" }}<hidden>" }
        safe = macAddress.replace(safe, "<mac>")
        safe = email.replace(safe, "<email>")
        safe = longToken.replace(safe, "<token>")
        return safe
    }

    /** The error and its causes, for a log line. */
    fun errorChain(error: Throwable): String = generateSequence(error) { it.cause }.take(4)
        .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message.orEmpty().take(200)}" }

    /** Where a crash happened: class and method names only, never the error's own text. */
    fun crashDetails(screen: String, thread: String, error: Throwable): String {
        val root = generateSequence(error) { it.cause }.last()
        val frames = (error.stackTrace.take(8) + root.stackTrace.take(4))
            .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        return "screen=$screen thread=$thread error=${error.javaClass.simpleName} root=${root.javaClass.simpleName} at=$frames"
    }

    private val safeHosts = setOf("api.themoviedb.org", "image.tmdb.org", "api.opensubtitles.com", "api.github.com",
        "github.com", "objects.githubusercontent.com", "generativelanguage.googleapis.com")
    private val anyUrl = Regex("""(?i)\b(https?|rtsps?|rtmp|udp|ftp)://([^/\s"'<>|?#]+)""")
    private val ipv4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b""")

    /** The log as it leaves the device: provider servers replaced by source names, other servers hidden. */
    fun forSharing(log: String, sources: List<Source>): String {
        var text = log
        sources.forEach { s ->
            val host = runCatching { java.net.URI(s.server.trim().let { if ("://" in it) it else "http://$it" }).host }.getOrNull()
            if (!host.isNullOrBlank()) text = text.replace(host, "[source: ${s.name}]", ignoreCase = true)
        }
        text = anyUrl.replace(text) { m ->
            val host = m.groupValues[2].substringAfterLast('@').substringBefore(':').lowercase(Locale.ROOT)
            if (host in safeHosts || host.startsWith("[source:")) m.value else "${m.groupValues[1]}://[server hidden]"
        }
        return ipv4.replace(text, "[ip hidden]")
    }
}
