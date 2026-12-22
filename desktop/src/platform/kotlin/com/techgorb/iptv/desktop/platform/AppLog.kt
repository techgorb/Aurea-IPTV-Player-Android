package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.LogCleaner
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Settings › App log. Lines are cleaned with the Android rules before they are written, and provider
 * servers are already replaced by the source's name in the file, not only when the log is shared.
 */
class AppLog(folder: File, private val settings: KeyValueStore, private val home: String = System.getProperty("user.home")) {
    val file = File(folder, "app.log")
    /** The saved sources, whose logins and servers are removed. Set once the library is open. */
    @Volatile var sources: () -> List<Source> = { emptyList() }
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val writer = Executors.newSingleThreadExecutor {
        Thread(it, "aurea-app-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    var includeTitles: Boolean
        get() = settings.getBoolean("log.include_titles")
        set(value) = settings.put("log.include_titles", value)

    fun record(area: String, event: String, details: String = "") {
        val time = LocalDateTime.now().format(stamp)
        runCatching { writer.execute { write(time, area, event, details) } }
    }

    fun recordError(area: String, event: String, error: Throwable, details: String = "") =
        record(area, event, (if (details.isBlank()) "" else "$details  ") + "error=${hideServers(LogCleaner.errorChain(error))}")

    /** Written before returning: the app may be closing. */
    fun recordCrash(screen: String, thread: String, error: Throwable) =
        write(LocalDateTime.now().format(stamp), "CRASH", "APP_CRASHED", LogCleaner.crashDetails(screen, thread, error))

    @Synchronized
    private fun write(time: String, area: String, event: String, details: String) {
        runCatching {
            file.parentFile.mkdirs()
            if (file.length() > MAX_BYTES)
                file.writeText(file.readLines().takeLast(2_500).joinToString("\n", postfix = "\n"))
            val saved = runCatching { sources() }.getOrDefault(emptyList())
            val line = LogCleaner.line(time, area, event, hideHome(details), includeTitles) { LogCleaner.secretsOf(saved) }
            file.appendText(LogCleaner.forSharing(nameServers(line, saved), emptyList()) + "\n")
        }
    }

    /** A saved source's server is written as the source's name. */
    private fun nameServers(line: String, sources: List<Source>) = sources.fold(line) { text, source ->
        val host = ProviderUrlNormalizer.httpAuthorityForValidation(source.server)
            ?.substringAfter("://")?.substringAfterLast('@')?.trimEnd('/')?.replace(Regex(":\\d+$"), "")
        if (host.isNullOrBlank()) text
        else Regex("(?i)(?:https?://)?${Regex.escape(host)}(?::\\d+)?").replace(text) { "[source: ${source.name}]" }
    }

    /** Error messages can name a server without http:// in front, which the shared rules don't look for. */
    private fun hideServers(text: String): String {
        val known = runCatching { sources() }.getOrDefault(emptyList()).map { it.server.lowercase() }
        return serverName.replace(text) { m -> if (known.any { m.value.lowercase() in it }) m.value else "[server hidden]" }
    }

    /** A folder path holds the Windows user name. */
    private fun hideHome(text: String) = if (home.length < 4) text else text.replace(home, "%USERPROFILE%", ignoreCase = true)

    /** The log, ready to show, copy or save: every line was cleaned when it was written. */
    @Synchronized
    fun read(): String = runCatching {
        if (file.isFile) file.readText().takeLast(MAX_BYTES) else ""
    }.getOrDefault("")

    @Synchronized
    fun clear() { file.delete() }

    /** Waits for lines still being written. */
    fun flush() { runCatching { writer.submit {}.get(2, TimeUnit.SECONDS) } }

    private companion object {
        const val MAX_BYTES = 768 * 1024
        val serverName = Regex("""(?i)\b(?:[a-z0-9_-]+\.)+[a-z]{2,}\b""")
    }
}
