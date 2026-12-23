package com.techgorb.iptv.desktop.data

import java.math.BigInteger
import java.net.URI
import java.security.MessageDigest

/** The provider sent something that can't be kept as a film. [message] is for the user. */
class NotSavable(message: String) : java.io.IOException(message)

/**
 * What to fetch for a title that comes in parts (HLS): the best picture with all its sound tracks and subtitles.
 * [playlists] are the ones to play later; instead of addresses they have "part:3.ts" and "list:1". The first one opens the title.
 */
class HlsPlan private constructor(val playlists: List<String>, val parts: List<Part>) {
    class Part(val url: String, val range: String?, val key: Key?, val seconds: Double)
    class Key(val url: String, val iv: ByteArray)

    /** The same title gives the same mark, also with new links. */
    val mark: String = MessageDigest.getInstance("SHA-256").digest(playlists.joinToString("\u0000").toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    companion object {
        /** [fetch] gets another playlist: its text and its final address. */
        suspend fun of(text: String, address: String, fetch: suspend (String) -> Pair<String, String>): HlsPlan {
            val parts = mutableListOf<Part>()
            if ("#EXT-X-STREAM-INF" !in text) return HlsPlan(listOf(media(text, address, parts)), parts)
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            lines.filter { it.startsWith("#EXT-X-SESSION-KEY:") }.forEach(::refuseDrm)
            val best = lines.withIndex().filter { it.value.startsWith("#EXT-X-STREAM-INF:") && lines.getOrNull(it.index + 1)?.startsWith("#") == false }
                .maxByOrNull { attribute(it.value, "BANDWIDTH")?.toLongOrNull() ?: 0 } ?: throw NotSavable("The provider's playlist for this title is empty.")
            val groups = listOf("AUDIO", "SUBTITLES").mapNotNull { type -> attribute(best.value, type)?.let { type to it } }
            val lists = mutableListOf<String>()
            suspend fun add(url: String): Int { val (body, final) = fetch(resolve(address, url)); lists += media(body, final, parts); return lists.size }
            add(lines[best.index + 1])
            val others = lines.filter { line -> line.startsWith("#EXT-X-MEDIA:") && groups.any { (type, id) -> attribute(line, "TYPE") == type && attribute(line, "GROUP-ID") == id } }.take(24).mapNotNull { line ->
                val url = attribute(line, "URI") ?: return@mapNotNull line
                // One language that is missing doesn't stop the film.
                val number = try { add(url) } catch (_: MediaDownload.Refused) { return@mapNotNull null }
                line.replace(Regex("URI=\"[^\"]*\""), "URI=\"list:$number\"")
            }
            if (lists.size == 1) return HlsPlan(lists, parts)
            return HlsPlan(listOf((listOf("#EXTM3U", "#EXT-X-VERSION:7") + others + best.value + "list:1").joinToString("\n", postfix = "\n")) + lists, parts)
        }

        private fun media(text: String, address: String, parts: MutableList<Part>): String {
            if (!text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) throw NotSavable("The provider sent something else instead of the film.")
            if ("#EXT-X-ENDLIST" !in text && !text.contains("#EXT-X-PLAYLIST-TYPE:VOD", true)) throw NotSavable("This is a live stream, not a film that ends, so it can't be downloaded.")
            var sequence = Regex("#EXT-X-MEDIA-SEQUENCE:(\\d+)").find(text)?.groupValues?.get(1)?.toBigInteger() ?: BigInteger.ZERO
            var keyLine: String? = null; var range: String? = null; var seconds = 0.0; var last = 0L; var segments = 0
            fun part(url: String, bytes: String?, length: Double): String {
                val full = resolve(address, url)
                // "length@start"; without a start it goes on where the one before ended.
                val asked = bytes?.let { val size = it.substringBefore('@').toLong(); val from = it.substringAfter('@', "").toLongOrNull() ?: last; last = from + size; "bytes=$from-${from + size - 1}" }
                val key = keyLine?.let { line -> Key(resolve(address, attribute(line, "URI") ?: throw NotSavable(DRM)), attribute(line, "IV")?.let { iv(BigInteger(it.drop(2), 16)) } ?: iv(sequence)) }
                parts += Part(full, asked, key, length)
                return "part:${parts.lastIndex}.${extension(full)}"
            }
            val out = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { line -> when {
                line.startsWith("#EXT-X-KEY:") -> { refuseDrm(line); keyLine = line.takeIf { attribute(it, "METHOD").equals("AES-128", true) }; null }
                line.startsWith("#EXT-X-BYTERANGE:") -> { range = line.substringAfter(':'); null }
                line.startsWith("#EXT-X-MAP:") -> "#EXT-X-MAP:URI=\"${part(attribute(line, "URI") ?: throw NotSavable("The provider's playlist for this title is damaged."), attribute(line, "BYTERANGE"), 0.0)}\""
                line.startsWith("#EXTINF:") -> { seconds = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0; "#EXTINF:$seconds," }
                line.startsWith("#") -> line.takeIf { it.startsWith("#EXTM3U") || KEPT.any(it::startsWith) }
                else -> part(line, range, seconds).also { range = null; sequence = sequence.add(BigInteger.ONE); segments++ }
            } }
            if (segments == 0) throw NotSavable("The provider's playlist for this title is empty.")
            return (out.filterNot { it == "#EXT-X-ENDLIST" } + "#EXT-X-ENDLIST").joinToString("\n", postfix = "\n")
        }

        private fun refuseDrm(line: String) {
            val method = attribute(line, "METHOD"); val format = attribute(line, "KEYFORMAT")
            val fine = method.equals("NONE", true) || !line.startsWith("#EXT-X-SESSION-KEY") && method.equals("AES-128", true) && (format == null || format.equals("identity", true))
            if (!fine) throw NotSavable(DRM)
        }

        internal fun attribute(line: String, name: String) = Regex("(?:^|[:,])\\s*$name=(?:\"([^\"]*)\"|([^,]*))").find(line)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.takeIf { it.isNotBlank() }
        private fun iv(number: BigInteger) = ByteArray(16).also { all -> number.toByteArray().takeLast(16).toByteArray().let { it.copyInto(all, 16 - it.size) } }
        private fun resolve(base: String, url: String) = runCatching { URI(base).resolve(url).toString() }.getOrElse { throw NotSavable("The provider's playlist for this title is damaged.") }
        private fun extension(url: String) = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "ts"
        private val KEPT = listOf("#EXT-X-VERSION", "#EXT-X-TARGETDURATION", "#EXT-X-MEDIA-SEQUENCE", "#EXT-X-DISCONTINUITY", "#EXT-X-PLAYLIST-TYPE", "#EXT-X-INDEPENDENT", "#EXT-X-ENDLIST")
        private const val DRM = "The provider protects this title (DRM), so it can't be downloaded."
    }
}
