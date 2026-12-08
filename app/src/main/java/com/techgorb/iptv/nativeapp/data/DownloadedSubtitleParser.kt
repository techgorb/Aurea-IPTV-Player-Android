package com.techgorb.iptv.nativeapp.data

import java.io.BufferedReader
import java.io.File
import java.io.StringReader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Regex-free parser for app-managed text subtitles. Android's regex implementation
 * rejected valid-looking provider subtitle patterns on some devices (PatternNative
 * / PatternSyntaxException). All downloaded subtitle sniffing and parsing therefore
 * uses bounded character scanners rather than java.util.regex.
 */
object DownloadedSubtitleParser {
    data class Cue(val startMs: Long, val endMs: Long, val text: String)
    private data class TimingLine(val start: String, val end: String)
    private data class NumberPair(val first: Long, val second: Long, val rest: String)
    private data class SamiSync(val startMs: Long, val tagStart: Int, val bodyStart: Int)

    fun parse(file: File, offsetMs: Long = 0L): List<Cue> {
        require(file.isFile) { "The subtitle file is missing." }
        require(file.length() in 1..(8L * 1024L * 1024L)) { "The subtitle file is empty or exceeds the 8 MB playback-safe limit." }
        return parseBytes(file.readBytes(), offsetMs)
    }

    /** Detect a text subtitle directly from its bytes, including UTF-16 and legacy encodings. */
    fun detectFormat(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > 8 * 1024 * 1024) return null
        return runCatching { detectFormat(decode(bytes)) }.getOrNull()
    }

    /** Decode common UTF-8/UTF-16/Windows subtitle encodings and parse without regex. */
    fun parseBytes(bytes: ByteArray, offsetMs: Long = 0L): List<Cue> {
        require(bytes.size in 1..(8 * 1024 * 1024)) { "The subtitle file is empty or exceeds the 8 MB playback-safe limit." }
        return parseText(decode(bytes), offsetMs)
    }

    /** Return a recognized text subtitle extension without compiling any patterns. */
    fun detectFormat(raw: String): String? {
        val text = raw.removePrefix("\uFEFF").trimStart()
        if (text.isBlank()) return null
        if (text.startsWith("WEBVTT", true)) return "vtt"
        if (text.contains("[Events]", true) && text.contains("Dialogue:", true)) return "ass"
        if (text.contains("<SAMI", true) || (text.contains("<SYNC", true) && text.contains("Start", true))) return "smi"
        if (text.startsWith("<?xml", true) || text.startsWith("<tt", true) || text.contains("<tt:", true)) return "ttml"
        val lines = text.lineSequence().take(300).toList()
        if (lines.any { parseNumberPair(it.trim(), '{', '}') != null }) return "sub"
        if (lines.any { parseNumberPair(it.trim(), '[', ']') != null }) return "mpl"
        if (lines.any { parseCommaTimingLine(it) != null }) return "sbv"
        if (lines.any { parseLrcTags(it) .isNotEmpty() }) return "lrc"
        if (lines.any { parseTimingLine(it) != null }) return "srt"
        return null
    }

    fun parseText(raw: String, offsetMs: Long = 0L): List<Cue> {
        val normalized = raw.removePrefix("\uFEFF").replace("\r", "")
        val iterator = BufferedReader(StringReader(normalized)).lineSequence().iterator()
        val cues = ArrayList<Cue>()
        var pendingLine: String? = null
        while ((iterator.hasNext() || pendingLine != null) && cues.size < 8_000) {
            val line = pendingLine ?: iterator.next()
            pendingLine = null
            val timing = parseTimingLine(line) ?: continue
            val start = parseTimestamp(timing.start) ?: continue
            val end = parseTimestamp(timing.end) ?: continue
            val payload = StringBuilder()
            var payloadLines = 0
            while (iterator.hasNext()) {
                val next = iterator.next()
                if (next.isBlank()) break
                if (parseTimingLine(next) != null) {
                    pendingLine = next
                    break
                }
                if (payloadLines < 5 && payload.length < 640 &&
                    !next.startsWith("NOTE ", true) && !next.equals("STYLE", true) && !next.equals("REGION", true)) {
                    if (payload.isNotEmpty()) payload.append('\n')
                    payload.append(next.take(512))
                    payloadLines++
                }
            }
            addCue(cues, start, end, payload.toString(), offsetMs)
        }
        val ordered = sorted(cues)
        if (ordered.isNotEmpty()) return ordered
        if (detectFormat(normalized) == "ttml") {
            parseTtml(normalized, offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        }
        parseAss(normalized.lineSequence(), offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        parseMicroDvd(normalized.lineSequence(), offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        parseMpl2(normalized.lineSequence(), offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        parseSami(normalized, offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        parseCommaTimed(normalized.lineSequence(), offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        return parseLrc(normalized.lineSequence(), offsetMs)
    }

    private fun parseTimingLine(line: String): TimingLine? {
        val trimmed = line.trim()
        val arrow = trimmed.indexOf("-->")
        if (arrow < 0) return null
        val start = trimmed.substring(0, arrow).trim()
        val right = trimmed.substring(arrow + 3).trim()
        val end = right.takeWhile { !it.isWhitespace() }
        if (parseTimestamp(start) == null || parseTimestamp(end) == null) return null
        return TimingLine(start, end)
    }

    private fun parseTimestamp(value: String): Long? = runCatching {
        val normalized = value.trim().replace(',', '.')
        val dot = normalized.lastIndexOf('.')
        if (dot <= 0) return null
        val whole = normalized.substring(0, dot).split(':')
        val fractionText = normalized.substring(dot + 1)
        if (fractionText.isEmpty() || fractionText.length > 9 || !fractionText.all(Char::isDigit)) return null
        if (whole.size !in 2..3 || whole.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
        val values = whole.map { it.toLong() }
        val seconds = values.last()
        val minutes = values[values.lastIndex - 1]
        if (seconds > 59 || minutes > 59) return null
        val hours = if (whole.size == 3) values[0] else 0L
        val fraction = fractionText.take(3).padEnd(3, '0').toLong()
        hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + fraction
    }.getOrNull()

    private fun addCue(target: MutableList<Cue>, start: Long, end: Long, rawText: String, offsetMs: Long) {
        val shiftedStart = (start + offsetMs).coerceAtLeast(0L)
        val shiftedEnd = end + offsetMs
        if (shiftedEnd <= shiftedStart) return
        val cueText = cleanText(rawText).take(640)
        if (cueText.isNotBlank() && target.size < 8_000) target += Cue(shiftedStart, shiftedEnd, cueText)
    }

    /** Binary search for the caption active at a playback position. */
    /** WebVTT for the Cast receiver (cues already carry the sync offset). */
    fun toWebVtt(cues: List<Cue>): String {
        fun t(ms: Long): String {
            val v = ms.coerceAtLeast(0L)
            return "%02d:%02d:%02d.%03d".format(v / 3_600_000L, (v / 60_000L) % 60, (v / 1000L) % 60, v % 1000L)
        }
        val out = StringBuilder("WEBVTT\n\n")
        cues.filter { it.endMs > 0L && it.endMs > it.startMs && it.text.isNotBlank() }.forEach { cue ->
            out.append(t(cue.startMs)).append(" --> ").append(t(cue.endMs)).append('\n')
                // A blank line ends a cue, and "-->" would be read as timing.
                .append(cue.text.replace("-->", "→").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").lines().filter { it.isNotBlank() }.joinToString("\n"))
                .append("\n\n")
        }
        return out.toString()
    }

    fun cueAt(cues: List<Cue>, positionMs: Long): Cue? {
        var low = 0
        var high = cues.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            val cue = cues[middle]
            when {
                positionMs < cue.startMs -> high = middle - 1
                positionMs >= cue.endMs -> low = middle + 1
                else -> return cue
            }
        }
        return null
    }

    private fun sorted(cues: List<Cue>): List<Cue> =
        cues.sortedWith(compareBy<Cue> { it.startMs }.thenBy { it.endMs })

    /** TTML/DFXP is parsed with a hardened XML parser; external entities and DTDs are disabled. */
    private fun parseTtml(raw: String, offsetMs: Long): List<Cue> = runCatching {
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "") }
            runCatching { setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "") }
        }
        val document = factory.newDocumentBuilder().parse(org.xml.sax.InputSource(StringReader(raw)))
        val nodes = document.getElementsByTagNameNS("*", "p")
        val result = ArrayList<Cue>()
        for (index in 0 until nodes.length.coerceAtMost(8_000)) {
            val element = nodes.item(index) as? org.w3c.dom.Element ?: continue
            fun attribute(name: String): String? {
                val direct = element.getAttribute(name).takeIf { it.isNotBlank() }
                if (direct != null) return direct
                val attributes = element.attributes
                for (i in 0 until attributes.length) {
                    val item = attributes.item(i)
                    if ((item.localName ?: item.nodeName.substringAfter(':')).equals(name, true)) {
                        return item.nodeValue?.takeIf { it.isNotBlank() }
                    }
                }
                return null
            }
            val start = parseTtmlTime(attribute("begin") ?: continue) ?: continue
            val end = attribute("end")?.let(::parseTtmlTime)
                ?: attribute("dur")?.let(::parseTtmlTime)?.let { start + it }
                ?: continue
            val text = collectTtmlText(element)
            addCue(result, start, end, text, offsetMs)
        }
        sorted(result)
    }.getOrDefault(emptyList())

    private fun parseTtmlTime(raw: String): Long? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        val lower = value.lowercase(Locale.ROOT)
        fun numeric(): Double? = lower.dropLast(when {
            lower.endsWith("ms") -> 2
            lower.endsWith("s") || lower.endsWith("m") || lower.endsWith("h") -> 1
            else -> 0
        }).toDoubleOrNull()
        return when {
            lower.endsWith("ms") -> numeric()?.takeIf { it >= 0.0 }?.toLong()
            lower.endsWith("s") -> numeric()?.takeIf { it >= 0.0 }?.let { (it * 1000.0).toLong() }
            lower.endsWith("m") -> numeric()?.takeIf { it >= 0.0 }?.let { (it * 60_000.0).toLong() }
            lower.endsWith("h") -> numeric()?.takeIf { it >= 0.0 }?.let { (it * 3_600_000.0).toLong() }
            value.contains(':') -> parseTimestamp(value)
            else -> null
        }
    }

    private fun collectTtmlText(element: org.w3c.dom.Element): String {
        val out = StringBuilder()
        fun visit(node: org.w3c.dom.Node) {
            when (node.nodeType) {
                org.w3c.dom.Node.TEXT_NODE, org.w3c.dom.Node.CDATA_SECTION_NODE -> out.append(node.nodeValue.orEmpty())
                org.w3c.dom.Node.ELEMENT_NODE -> {
                    val tag = (node.localName ?: node.nodeName.substringAfter(':')).lowercase(Locale.ROOT)
                    if (tag == "br") out.append('\n') else {
                        val children = node.childNodes
                        for (i in 0 until children.length) visit(children.item(i))
                    }
                }
            }
        }
        val children = element.childNodes
        for (i in 0 until children.length) visit(children.item(i))
        return cleanText(out.toString())
    }

    private fun parseCommaTimingLine(line: String): Pair<Long, Long>? {
        val trimmed = line.trim()
        val comma = trimmed.indexOf(',')
        if (comma <= 0 || comma >= trimmed.lastIndex) return null
        val start = parseTimestamp(trimmed.substring(0, comma).trim()) ?: return null
        val end = parseTimestamp(trimmed.substring(comma + 1).trim().takeWhile { !it.isWhitespace() }) ?: return null
        return (start to end).takeIf { end > start }
    }

    /** SubViewer 1/2 and YouTube SBV use comma-separated start/end timing lines. */
    private fun parseCommaTimed(lines: Sequence<String>, offsetMs: Long): List<Cue> {
        val result = ArrayList<Cue>()
        val iterator = lines.iterator()
        var pending: String? = null
        while ((iterator.hasNext() || pending != null) && result.size < 8_000) {
            val line = pending ?: iterator.next()
            pending = null
            val timing = parseCommaTimingLine(line) ?: continue
            val payload = StringBuilder()
            var lineCount = 0
            while (iterator.hasNext()) {
                val next = iterator.next()
                if (next.isBlank()) break
                if (parseCommaTimingLine(next) != null || parseTimingLine(next) != null) {
                    pending = next
                    break
                }
                if (lineCount < 6 && payload.length < 640 &&
                    !next.trimStart().startsWith("[INFORMATION]", true) &&
                    !next.trimStart().startsWith("[SUBTITLE]", true)) {
                    if (payload.isNotEmpty()) payload.append('\n')
                    payload.append(next.take(512))
                    lineCount++
                }
            }
            addCue(result, timing.first, timing.second, payload.toString(), offsetMs)
        }
        return sorted(result)
    }

    /** LRC lyrics use one timestamp per line; each cue ends at the next timestamp. */
    private fun parseLrc(lines: Sequence<String>, offsetMs: Long): List<Cue> {
        val timed = ArrayList<Pair<Long, String>>()
        for (line in lines) {
            val stamps = parseLrcTags(line)
            if (stamps.isEmpty()) continue
            val lyric = line.substringAfterLast(']').trim()
            if (lyric.isBlank()) continue
            stamps.forEach { timed += it to lyric }
            if (timed.size >= 8_000) break
        }
        val ordered = timed.sortedBy { it.first }
        val result = ArrayList<Cue>()
        for (index in ordered.indices) {
            val start = ordered[index].first
            val naturalEnd = ordered.getOrNull(index + 1)?.first ?: (start + 5_000L)
            val end = if (naturalEnd > start) naturalEnd else start + 5_000L
            addCue(result, start, end, ordered[index].second, offsetMs)
        }
        return sorted(result)
    }

    private fun parseLrcTags(line: String): List<Long> {
        val result = ArrayList<Long>()
        var cursor = 0
        while (cursor < line.length && result.size < 20) {
            val open = line.indexOf('[', cursor)
            if (open < 0) break
            val close = line.indexOf(']', open + 1)
            if (close < 0) break
            val value = line.substring(open + 1, close).trim()
            val colon = value.indexOf(':')
            if (colon > 0) {
                val minutes = value.substring(0, colon).toLongOrNull()
                val secondsText = value.substring(colon + 1)
                val dot = secondsText.indexOf('.')
                val seconds = (if (dot >= 0) secondsText.substring(0, dot) else secondsText).toLongOrNull()
                val fraction = if (dot >= 0) secondsText.substring(dot + 1) else "0"
                if (minutes != null && seconds != null && seconds in 0..59 && fraction.isNotEmpty() &&
                    fraction.length <= 3 && fraction.all(Char::isDigit)) {
                    val millis = fraction.padEnd(3, '0').toLongOrNull() ?: 0L
                    result += minutes * 60_000L + seconds * 1_000L + millis
                }
            }
            cursor = close + 1
        }
        return result
    }

    /** ASS/SSA stores timings in Dialogue records with a configurable comma-separated format. */
    private fun parseAss(lines: Sequence<String>, offsetMs: Long): List<Cue> {
        val result = ArrayList<Cue>()
        var eventSection = false
        var format = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("[")) {
                eventSection = trimmed.equals("[Events]", ignoreCase = true)
                continue
            }
            if (!eventSection) continue
            if (trimmed.startsWith("Format:", ignoreCase = true)) {
                format = trimmed.substringAfter(':').split(',').map { it.trim().lowercase(Locale.ROOT) }
                continue
            }
            if (!trimmed.startsWith("Dialogue:", ignoreCase = true)) continue
            val payload = trimmed.substringAfter(':').trimStart()
            val fields = splitAssFields(payload, format.size)
            if (fields.size != format.size) continue
            val startText = fields.getOrNull(format.indexOf("start")) ?: continue
            val endText = fields.getOrNull(format.indexOf("end")) ?: continue
            val textIndex = format.indexOf("text").takeIf { it >= 0 } ?: fields.lastIndex
            val start = parseAssTimestamp(startText) ?: continue
            val end = parseAssTimestamp(endText) ?: continue
            addCue(result, start, end, fields[textIndex]
                .replace("\\N", "\n", true)
                .replace("\\n", "\n", true)
                .replace("\\h", " ", true), offsetMs)
            if (result.size >= 8_000) break
        }
        return sorted(result)
    }

    /** MicroDVD .sub subtitles use frame numbers: {start}{end}caption. */
    private fun parseMicroDvd(lines: Sequence<String>, offsetMs: Long): List<Cue> {
        val result = ArrayList<Cue>()
        var fps = 25.0
        for (line in lines) {
            val pair = parseNumberPair(line.trim(), '{', '}') ?: continue
            val payload = pair.rest.trim()
            if (pair.first == 1L && pair.second == 1L && isFrameRate(payload)) {
                payload.replace(',', '.').toDoubleOrNull()?.takeIf { it in 1.0..120.0 }?.let { fps = it }
                continue
            }
            val start = (pair.first.toDouble() * 1000.0 / fps).toLong()
            val end = (pair.second.toDouble() * 1000.0 / fps).toLong()
            addCue(result, start, end, payload.replace('|', '\n'), offsetMs)
            if (result.size >= 8_000) break
        }
        return sorted(result)
    }

    /** MPL2 .mpl subtitles express timestamps in tenths of a second: [start][end]text. */
    private fun parseMpl2(lines: Sequence<String>, offsetMs: Long): List<Cue> {
        val result = ArrayList<Cue>()
        for (line in lines) {
            val pair = parseNumberPair(line.trim(), '[', ']') ?: continue
            if (pair.first > Long.MAX_VALUE / 100L || pair.second > Long.MAX_VALUE / 100L) continue
            addCue(result, pair.first * 100L, pair.second * 100L, pair.rest.replace('|', '\n'), offsetMs)
            if (result.size >= 8_000) break
        }
        return sorted(result)
    }

    /** SAMI uses <SYNC Start=milliseconds> markers; scan tags without regular expressions. */
    private fun parseSami(raw: String, offsetMs: Long): List<Cue> {
        val syncs = ArrayList<SamiSync>()
        var searchFrom = 0
        while (syncs.size < 8_001) {
            val tagStart = raw.indexOf("<SYNC", searchFrom, ignoreCase = true)
            if (tagStart < 0) break
            val tagEnd = raw.indexOf('>', tagStart + 5)
            if (tagEnd < 0) break
            val start = readHtmlAttribute(raw.substring(tagStart, tagEnd + 1), "Start")?.toLongOrNull()
            if (start != null) syncs += SamiSync(start, tagStart, tagEnd + 1)
            searchFrom = tagEnd + 1
        }
        val result = ArrayList<Cue>()
        for (index in 0 until minOf(syncs.size - 1, 8_000)) {
            val current = syncs[index]
            val next = syncs[index + 1]
            if (next.tagStart <= current.bodyStart) continue
            var body = raw.substring(current.bodyStart, next.tagStart)
            val pStart = body.indexOf("<P", ignoreCase = true)
            if (pStart >= 0) {
                val pOpenEnd = body.indexOf('>', pStart)
                val pClose = if (pOpenEnd >= 0) body.indexOf("</P>", pOpenEnd, ignoreCase = true) else -1
                if (pOpenEnd >= 0 && pClose >= 0) body = body.substring(pOpenEnd + 1, pClose)
            }
            body = replaceSamiBreakTags(body).replace("&nbsp;", " ", true)
            addCue(result, current.startMs, next.startMs, body, offsetMs)
        }
        return sorted(result)
    }

    private fun readHtmlAttribute(tag: String, attribute: String): String? {
        var index = 0
        while (index < tag.length) {
            val found = tag.indexOf(attribute, index, ignoreCase = true)
            if (found < 0) return null
            val beforeOk = found == 0 || tag[found - 1].isWhitespace()
            var cursor = found + attribute.length
            while (cursor < tag.length && tag[cursor].isWhitespace()) cursor++
            if (beforeOk && cursor < tag.length && tag[cursor] == '=') {
                cursor++
                while (cursor < tag.length && tag[cursor].isWhitespace()) cursor++
                if (cursor >= tag.length) return null
                val quote = tag[cursor].takeIf { it == '\'' || it == '"' }
                if (quote != null) cursor++
                val start = cursor
                while (cursor < tag.length && (if (quote != null) tag[cursor] != quote else tag[cursor].isDigit())) cursor++
                return tag.substring(start, cursor).takeIf { it.isNotBlank() }
            }
            index = found + attribute.length
        }
        return null
    }

    private fun replaceSamiBreakTags(value: String): String {
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            if (value[index] == '<') {
                val end = value.indexOf('>', index + 1)
                if (end >= 0) {
                    val tag = value.substring(index + 1, end).trim().trimStart('/')
                    if (tag.startsWith("BR", true) && (tag.length == 2 || tag[2].isWhitespace() || tag[2] == '/')) out.append('\n')
                    else out.append(value, index, end + 1)
                    index = end + 1
                    continue
                }
            }
            out.append(value[index++])
        }
        return out.toString()
    }

    private fun parseNumberPair(value: String, open: Char, close: Char): NumberPair? {
        var cursor = 0
        while (cursor < value.length && value[cursor].isWhitespace()) cursor++
        if (cursor >= value.length || value[cursor++] != open) return null
        val firstStart = cursor
        while (cursor < value.length && value[cursor].isDigit()) cursor++
        if (cursor == firstStart || cursor >= value.length || value[cursor++] != close) return null
        val first = value.substring(firstStart, cursor - 1).toLongOrNull() ?: return null
        if (cursor >= value.length || value[cursor++] != open) return null
        val secondStart = cursor
        while (cursor < value.length && value[cursor].isDigit()) cursor++
        if (cursor == secondStart || cursor >= value.length || value[cursor++] != close) return null
        val second = value.substring(secondStart, cursor - 1).toLongOrNull() ?: return null
        return NumberPair(first, second, value.substring(cursor))
    }

    private fun isFrameRate(value: String): Boolean {
        val normalized = value.trim().replace(',', '.')
        val dot = normalized.indexOf('.')
        val whole = if (dot >= 0) normalized.substring(0, dot) else normalized
        val fraction = if (dot >= 0) normalized.substring(dot + 1) else ""
        return whole.length in 1..2 && whole.all(Char::isDigit) &&
            (dot < 0 || (fraction.length in 1..3 && fraction.all(Char::isDigit)))
    }

    private fun splitAssFields(value: String, count: Int): List<String> {
        if (count <= 1) return listOf(value)
        val fields = ArrayList<String>(count)
        var start = 0
        for (index in 0 until count - 1) {
            val comma = value.indexOf(',', start)
            if (comma < 0) return emptyList()
            fields += value.substring(start, comma)
            start = comma + 1
        }
        fields += value.substring(start)
        return fields
    }

    private fun parseAssTimestamp(value: String): Long? {
        val parts = value.trim().split(':')
        if (parts.size != 3) return null
        val hours = parts[0].toLongOrNull() ?: return null
        val minutes = parts[1].toLongOrNull() ?: return null
        val secondsText = parts[2]
        val dot = secondsText.indexOf('.')
        if (dot < 0) return null
        val seconds = secondsText.substring(0, dot).toLongOrNull() ?: return null
        val centiseconds = secondsText.substring(dot + 1).take(2).padEnd(2, '0').toLongOrNull() ?: return null
        if (minutes > 59 || seconds > 59) return null
        return hours * 3_600_000L + minutes * 60_000L + seconds * 1_000L + centiseconds * 10L
    }

    private fun decode(bytes: ByteArray): String {
        val sample = bytes.copyOfRange(0, minOf(bytes.size, 8192))
        return when {
            sample.size >= 3 && sample[0] == 0xEF.toByte() && sample[1] == 0xBB.toByte() && sample[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
            sample.size >= 2 && sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
            sample.size >= 2 && sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
            sample.count { it == 0.toByte() } > sample.size / 8 -> {
                val evenNulls = sample.indices.count { it % 2 == 0 && sample[it] == 0.toByte() }
                val oddNulls = sample.indices.count { it % 2 == 1 && sample[it] == 0.toByte() }
                when {
                    oddNulls > evenNulls * 2 -> String(bytes, StandardCharsets.UTF_16LE)
                    evenNulls > oddNulls * 2 -> String(bytes, StandardCharsets.UTF_16BE)
                    else -> String(bytes, Charsets.ISO_8859_1)
                }
            }
            else -> {
                val utf8 = runCatching {
                    StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                        .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                }.getOrNull()
                utf8 ?: String(bytes, Charset.forName("windows-1252"))
            }
        }
    }

    private fun stripMarkup(value: String): String {
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            if (ch == '<') {
                val end = value.indexOf('>', index + 1)
                if (end >= 0) { index = end + 1; continue }
            }
            if (ch == '{') {
                val end = value.indexOf('}', index + 1)
                if (end > index + 1) {
                    val tag = value.substring(index + 1, end)
                    if (tag.startsWith("\\") || tag.startsWith("y:", true)) { index = end + 1; continue }
                }
            }
            out.append(ch)
            index++
        }
        return out.toString()
    }

    private fun cleanText(value: String): String = stripMarkup(value)
        .replace("\\N", "\n", true)
        .replace("\\n", "\n", true)
        .replace("\\h", " ", true)
        .replace("&nbsp;", " ", true)
        .replace("&amp;", "&", true)
        .replace("&lt;", "<", true)
        .replace("&gt;", ">", true)
        .replace("&quot;", "\"", true)
        .replace("&#39;", "'", true)
        .replace("[br]", "\n", true)
        .trim()
}
