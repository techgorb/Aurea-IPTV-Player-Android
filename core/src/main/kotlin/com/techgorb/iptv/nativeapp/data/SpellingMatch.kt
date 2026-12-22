package com.techgorb.iptv.nativeapp.data

/**
 * Spelling-tolerant title search for the Windows app, by the rules of Android's LibraryMatch.fuzzySearch:
 * "pathan" finds "Pathaan", because only the consonants have to agree.
 */
object SpellingMatch {
    /** The consonants of each typed word; empty when there is nothing long enough to go by. */
    fun words(term: String): List<String> = norm(term).split(' ').filter { it.length >= 3 }.map(::skeleton)

    /** Every word of [wanted] starts some word of the name, in order. */
    fun matches(name: String, wanted: List<String>): Boolean {
        val words = norm(name).split(' ').filter { it.isNotBlank() }.map(::skeleton)
        var at = 0
        return wanted.all { w ->
            val i = (at until words.size).firstOrNull { words[it] == w || w.length >= 3 && words[it].startsWith(w) }
            if (i == null) false else { at = i + 1; true }
        }
    }

    private fun skeleton(word: String): String {
        val collapsed = word.replace(Regex("(.)\\1+"), "$1")
        return collapsed.first() + collapsed.drop(1).replace(Regex("[aeiouyh]"), "")
    }
    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{Nd}]+"), " ").trim().replace(Regex("^the\\s+"), "").replace(Regex("\\s+"), " ")
}
