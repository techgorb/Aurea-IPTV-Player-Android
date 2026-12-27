package com.techgorb.iptv.nativeapp.data

/**
 * Providers list one film several times (4K, FHD, HD; English, Hindi…). [key] is the same for
 * those versions, so a row can show each title once. Nothing is merged or hidden in the
 * catalogue itself: the other versions stay in Movies / Series and in search.
 */
object TitleVariants {
    private val year = Regex("""(?<!\d)(19[2-9]\d|20[0-4]\d)(?!\d)""")
    // A short country / language tag in front: "EN - ", "IN| ", "[HIN] ".
    private val prefixTag = Regex("""^\s*[A-Za-z]{2,4}\s*[|:\-–]\s+""")
    private val qualityWords = Regex(
        """(?i)\b(8k|4k|uhd|fhd|hd|sd|hq|hdr|hdr10|dv|dolby\s*vision|2160p|1080p|720p|480p|hevc|x265|x264|h265|h264|10bit|web[- .]?dl|webrip|bluray|remux|multi|dual|dubbed|subbed|esub|esubs)\b""")
    private val languages = setOf(
        "english", "eng", "en", "hindi", "hin", "hi", "tamil", "tam", "telugu", "tel", "malayalam", "mal",
        "kannada", "kan", "bengali", "bangla", "marathi", "punjabi", "gujarati", "urdu", "arabic", "ar",
        "french", "fr", "german", "de", "spanish", "es", "italian", "it", "turkish", "tr", "portuguese", "pt",
        "korean", "japanese", "chinese", "russian", "audio", "dub", "org", "original")

    fun key(entry: MediaEntry): String {
        val raw = entry.name
        var t = raw.replace(prefixTag, " ")
        // Brackets hold the version: (2024), [4K], (Hindi), {FHD}.
        t = t.replace(Regex("""\[[^\]]{0,40}]|\([^)]{0,40}\)|\{[^}]{0,40}}"""), " ")
        t = t.replace(qualityWords, " ")
        // A trailing " - Hindi" / " | 4K" part, when it only names a language or quality.
        val parts = t.split(Regex("""\s+[|\-–:]\s+""")).toMutableList()
        while (parts.size > 1 && parts.last().trim().lowercase().split(Regex("""[\s/,+&]+""")).filter { it.isNotBlank() }
                .all { it in languages || it.matches(Regex("""\d{4}""")) }) parts.removeAt(parts.size - 1)
        t = parts.joinToString(" ")
        t = year.replace(t, " ")
        val words = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{Mn}+"""), "")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim().split(' ').filter { it.isNotBlank() }
            .toMutableList()
        // Trailing language words with no separator: "Pathaan Hindi".
        while (words.size > 1 && words.last() in languages) words.removeAt(words.size - 1)
        if (words.isEmpty()) return "${entry.sourceId}:${entry.kind}:${entry.uid}"
        // The year isn't part of the key: one version often has it ("Pathaan (2023) 4K") and
        // another not ("Pathaan - Hindi").
        return "${entry.kind}:${words.joinToString(" ")}"
    }

    /** One entry per title, the first (newest / best placed) version kept. */
    fun unique(entries: List<MediaEntry>): List<MediaEntry> = entries.distinctBy { key(it) }
}
