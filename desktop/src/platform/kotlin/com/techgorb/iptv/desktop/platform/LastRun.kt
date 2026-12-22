package com.techgorb.iptv.desktop.platform

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * A crash inside VLC or a driver ends Aurea before it can write anything down. Windows and Java each keep
 * a note of their own; at the next start the useful part of it (which file crashed, no names or folders) goes in the log.
 */
class LastRun(private val settings: KeyValueStore, private val folders: List<File> = listOfNotNull(System.getProperty("user.dir"), System.getProperty("java.io.tmpdir")).map(::File)) {
    private val before = settings.getLong(OPEN)
    val usedCard = settings.getBoolean(CARD)

    fun started() { settings.put(OPEN, System.currentTimeMillis()); settings.remove(CARD) }
    fun usingCard() = settings.put(CARD, true)
    fun ended() { settings.remove(OPEN); settings.remove(CARD) }

    /** What crashed the last time, or null when it closed normally. Takes a moment. */
    fun crash(): String? {
        if (before == 0L) return null
        return fromJava() ?: runCatching {
            // Newest first; only the fields that name the part that failed are read.
            val query = ProcessBuilder("wevtutil", "qe", "Application", "/q:*[System[Provider[@Name='Application Error']]]", "/c:10", "/rd:true", "/f:xml")
                .redirectErrorStream(true).start()
            query.outputStream.close()
            val text = query.inputStream.bufferedReader().readText()
            query.waitFor(10, TimeUnit.SECONDS)
            fromWindows(text, before)
        }.getOrNull()
    }

    private fun fromJava(): String? = folders.flatMap { it.listFiles { file -> file.name.matches(Regex("hs_err_pid\\d+\\.log")) }.orEmpty().toList() }
        .filter { it.lastModified() >= before }.maxByOrNull { it.lastModified() }?.let { file ->
            runCatching { file.useLines { javaCrash(it.take(400).toList()) }.also { file.delete() } }.getOrNull()
        }

    companion object {
        private const val OPEN = "app.open_since"
        private const val CARD = "app.used_card"

        internal fun fromWindows(xml: String, since: Long): String? = Regex("<Event .*?</Event>", RegexOption.DOT_MATCHES_ALL).findAll(xml).firstNotNullOfOrNull { event ->
            val time = Regex("SystemTime=['\"]([^'\"]+)").find(event.value)?.groupValues?.get(1)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            val data = Regex("<Data(?: [^>]*)?>([^<]*)</Data>").findAll(event.value).map { it.groupValues[1] }.toList()
            if (time == null || time < since || data.size < 8 || !data[0].equals("Aurea.exe", true)) null
            else "file=${data[3]} version=${data[4]} code=${data[6]} at=${data[7]}"
        }

        /** The failing file and the calls that led there, from Java's crash note. */
        internal fun javaCrash(lines: List<String>): String? {
            val frame = lines.indexOf("# Problematic frame:").takeIf { it >= 0 }?.let { lines.getOrNull(it + 1) }?.removePrefix("#")?.trim() ?: return null
            val thread = lines.firstOrNull { it.startsWith("Current thread") }?.let { Regex("\"([^\"]*)\"").find(it)?.groupValues?.get(1) }
            val calls = lines.filter { it.matches(Regex("[CVJjv] +.*")) }.map { it.replace(Regex("0x[0-9a-f]{8,}"), "").trim() }.distinct().take(14)
            return "frame=\"$frame\" thread=\"${thread ?: "VLC"}\" calls=${calls.joinToString(" | ") { it.take(110) }}"
        }
    }
}
