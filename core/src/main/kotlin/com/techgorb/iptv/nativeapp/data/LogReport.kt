package com.techgorb.iptv.nativeapp.data

/** A report small enough for a QR code. */
object LogReport {
    /** [head], the last crash in full, then as many of the newest lines of the cleaned [log] as fit. */
    fun short(head: String, log: String, maxChars: Int = 1800): String {
        val crash = lastCrash(log)?.take(900)
        val out = StringBuilder(head)
        if (crash != null) out.append("LAST CRASH: ").append(crash).append("\n")
        out.append("--- newest lines ---\n")
        // Shorten each line (dates to time only, runs of spaces to one) to fit more of them.
        val lines = log.lines().filter { it.isNotBlank() && !it.contains("APP_CRASHED") }
            .map { it.replace(Regex("^\\d{4}-\\d{2}-\\d{2} "), "").replace(Regex(" {2,}"), " ").take(160) }
        val tail = ArrayList<String>()
        var room = maxChars - out.length
        for (line in lines.asReversed()) {
            if (line.length + 1 > room) break
            tail.add(line); room -= line.length + 1
        }
        tail.asReversed().forEach { out.append(it).append('\n') }
        return out.toString().take(maxChars)
    }

    fun lastCrash(log: String): String? = log.lineSequence().lastOrNull { it.contains("APP_CRASHED") }?.trim()
}
