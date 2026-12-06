package com.techgorb.iptv.nativeapp.ui

/** Focused TV pane already names the show. Keep only the season identifier. */
object SeasonDisplayNames {
    fun format(series:String,season:String,number:Int):String {
        var label=season.trim()
        val title=series.trim()
        if(title.isNotBlank())label=label.replace(
            Regex("""^\s*${Regex.escape(title)}(?:\s*[-:|·.,–]\s*|\s+)(?=season\b|s\d+\b|\d+\b)""",RegexOption.IGNORE_CASE),"").trim()
        val numberInLabel=Regex("""(?i)\b(?:season\s*|s)(\d{1,3})\b""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return when {
            label.equals("All episodes",true) || label.equals("All seasons",true)->"All episodes"
            numberInLabel!=null->"Season $numberInLabel"
            label.matches(Regex("""\d{1,3}"""))->"Season $label"
            number>0 && (label.isBlank() || label.equals(series,true))->"Season $number"
            label.isBlank()->"Season"
            else->label
        }
    }
}
