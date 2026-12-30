package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The one app-wide activity log (Settings > App log). Covers sources (add, edit,
 * refresh), playback (start, engine, errors, recovery) and downloads (start, resume,
 * reconnect, finish). It stays on the device and is cleared only by the user.
 *
 * Privacy: before anything is written, full URLs are reduced to their host, and
 * usernames, passwords, tokens, MAC addresses, serials/device IDs, e-mail addresses,
 * cookies/authorization values and the credentials of every saved source are removed.
 */
object AppLog {
    private const val DIRECTORY = "diagnostics"
    private const val FILE = "app.log"
    private const val MAX_BYTES = 768L * 1024L
    private const val MAX_LINE = 2_000
    private val stamp = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    @Volatile private var secrets: List<String> = emptyList()
    @Volatile private var secretsLoadedAt = 0L
    @Volatile private var legacyRemoved = false

    private fun file(context: Context) = File(File(context.applicationContext.filesDir, DIRECTORY), FILE)

    // Log lines are written on one background thread: never file work on the main thread.
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "aurea-app-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    /** Set once at start-up, for code without a Context (provider requests). */
    @Volatile var appContext: Context? = null
    fun recordApp(area: String, event: String, details: String = "") { appContext?.let { record(it, area, event, details) } }

    fun record(context: Context, area: String, event: String, details: String = "") {
        val app = context.applicationContext
        val time = stamp.get()?.format(Date()) ?: ""
        runCatching { writer.execute { write(app, time, area, event, details) } }
    }

    @Synchronized
    private fun write(app: Context, time: String, area: String, event: String, details: String) {
        runCatching {
            removeLegacyLogs(app)
            val f = file(app)
            f.parentFile?.mkdirs()
            if (f.exists() && f.length() > MAX_BYTES) {
                val tail = f.readLines(Charsets.UTF_8).takeLast(2_500)
                f.writeText(tail.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            }
            val line = "$time  ${area.uppercase(Locale.ROOT).take(10).padEnd(8)}  ${eventName(app, event).take(80)}" +
                (redact(app, hideTitles(app, details)).replace('\n', ' ').replace('\r', ' ').take(MAX_LINE).let { if (it.isBlank()) "" else "  ·  $it" })
            f.appendText(line + "\n", Charsets.UTF_8)
        }
    }

    fun recordError(context: Context, area: String, event: String, error: Throwable, details: String = "") {
        val chain = generateSequence(error) { it.cause }.take(4)
            .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message.orEmpty().take(200)}" }
        record(context, area, event, (if (details.isBlank()) "" else "$details  ") + "error=$chain")
    }

    fun read(context: Context): String = runCatching {
        val f = file(context)
        if (!f.isFile || f.length() == 0L) "" else f.readText(Charsets.UTF_8).takeLast(MAX_BYTES.toInt())
    }.getOrDefault("")

    @Synchronized
    fun clear(context: Context) { runCatching { file(context).delete() } }

    /** Older builds kept separate download/playback logs; they are retired. */
    private fun removeLegacyLogs(app: Context) {
        if (legacyRemoved) return
        legacyRemoved = true
        runCatching { File(File(app.filesDir, DIRECTORY), "download-debug.log").delete() }
        runCatching { File(app.filesDir, "playback-diagnostics.log").delete() }
    }

    private fun sourceSecrets(context: Context): List<String> {
        val now = System.currentTimeMillis()
        if (now - secretsLoadedAt < 5 * 60_000L) return secrets
        secretsLoadedAt = now
        secrets = runCatching {
            CatalogDatabase(context).use { db ->
                db.sources().flatMap { s -> listOf(s.username, s.password, s.mac) }
                    .map { it.trim() }.filter { it.length >= 3 }.distinct()
                    .sortedByDescending { it.length }
            }
        }.getOrDefault(secrets)
        return secrets
    }

    /** Called when a source is saved, so new credentials are redacted immediately. */
    fun refreshSecrets() { secretsLoadedAt = 0L }

    private val urlPattern = Regex("""(?i)\b(https?|rtsps?|rtmp|udp|ftp)://([^/\s"'<>|?#]+)[^\s"'<>|]*""")
    private val keyValue = Regex("""(?i)\b(user(name)?|pass(word|wd)?|token|access_token|refresh_token|auth(orization)?|cookie|set-cookie|mac|sn|serial|device_?id2?|signature|api[_-]?key|key|email|stb_?id|prehash|random)\s*([=:])\s*[^\s&;,|]+""")
    private val macAddress = Regex("""(?i)\b([0-9a-f]{2}[:-]){5}[0-9a-f]{2}\b""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val bearer = Regex("""(?i)bearer\s+[A-Za-z0-9._~+/-]+=*""")
    private val longToken = Regex("""\b[A-Za-z0-9+/_-]{32,}={0,2}\b""")

    private val headerSuffix = Regex("""/…\|\S*""")
    /** What you watch stays out of the log unless you turn titles on for troubleshooting. */
    fun includeTitles(context: Context): Boolean =
        context.applicationContext.getSharedPreferences("aurea_app_log", Context.MODE_PRIVATE).getBoolean("include_titles", false)
    fun setIncludeTitles(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences("aurea_app_log", Context.MODE_PRIVATE).edit().putBoolean("include_titles", on).apply()
    }
    // Search words count as titles too (what you look for says what you watch).
    private val titleFields = Regex("""\b(title|searched|name|term|query|words)="[^"]*"|->\s*"[^"]*"|\btitle=(?!["<])[^·]*""")
    private fun hideTitles(context: Context, details: String): String =
        if (includeTitles(context)) details else titleFields.replace(details) { m ->
            when {
                m.value.startsWith("->") -> "-> <title>"
                m.groupValues[1].isEmpty() -> "title=<title>"
                else -> "${m.groupValues[1]}=<title>"
            }
        }

    /** Event names are our own UPPER_SNAKE constants: keep them readable, redact anything else. */
    private fun eventName(context: Context, event: String): String =
        if (event.matches(Regex("[A-Z0-9_]{1,80}"))) event else redact(context, event)

    private fun redact(context: Context, value: String): String {
        if (value.isEmpty()) return value
        var safe = value
        sourceSecrets(context).forEach { secret -> if (safe.contains(secret)) safe = safe.replace(secret, "<hidden>") }
        // Keep only the scheme: Xtream URLs carry username/password in the path, and the
        // provider's server name is private too. Only the app's own local relay stays visible.
        safe = urlPattern.replace(safe) { m ->
            val host = m.groupValues[2].substringAfterLast('@')
            val local = host.substringBefore(':').let { it == "127.0.0.1" || it == "localhost" || it == "10.0.2.2" }
            "${m.groupValues[1].lowercase(Locale.ROOT)}://${if (local) host else "<server>"}/…"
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
}
