package com.techgorb.iptv.nativeapp.ui

/** Episode labels in a series pane need not repeat its already visible title
 * or the season selected in the adjacent pane. No Android dependencies. */
object EpisodeDisplayNames {
    fun format(seriesTitle:String,name:String,fallback:String=""):String {
        fun cleaned(raw:String):String {
            var text=raw.trim()
            val title=seriesTitle.trim()
            if(title.isNotEmpty()) {
                val prefix=Regex("""^\s*${Regex.escape(title)}(?=$|[\s.,:|·–-])\s*[-,:|·–.]*\s*""",RegexOption.IGNORE_CASE)
                text=text.replace(prefix,"").trim()
            }
            text=text.replace(Regex("""(?i)^(?:season\s*\d+|s\d+)\s*(?:[-:|·–.,]+\s*|(?=episode\b))"""),"")
            text=text.replace(Regex("""(?i)^s\s*\d+\s*e\s*(\d{1,6})\b\s*[|:·–.-]?\s*""")) {match ->
                "Episode ${match.groupValues[1].toIntOrNull() ?: match.groupValues[1]} · "
            }
            text=text.replace(Regex("""(?i)^episode\s*(\d+)""")) {match ->
                "Episode ${match.groupValues[1]}"
            }
            return text.trim(' ','.','-',':','·','–')
        }
        val value=cleaned(name).ifBlank {cleaned(fallback)}.ifBlank {"Episode"}
        val show=seriesTitle.trim()
        // Some portals label everything "S01 E01 | Game of Thrones".
        // The title already fills the header and should not repeat in every row.
        val stripped=if(show.isNotBlank())value.replace(
            Regex("""(?i)\s*[|:·–-]\s*${Regex.escape(show)}\s*$"""), ""
        ).trim(' ','·','-',':','|','–') else value
        return stripped.ifBlank {value}
    }
}
