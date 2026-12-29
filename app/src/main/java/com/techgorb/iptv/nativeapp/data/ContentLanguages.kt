package com.techgorb.iptv.nativeapp.data

import android.content.Context

/**
 * Settings: the languages you watch in. Home gets a "Top rated" movie row for each one
 * (TMDB's highest-rated films in that original language that your sources have), plus top rated
 * films from other languages your provider has dubbed into it ("(Hindi)", "Hindi Dubbed"…).
 */
object ContentLanguages {
    data class Language(val code: String, val name: String, val minVotes: Int)

    /** TMDB language codes. Smaller film industries get far fewer TMDB votes: a lower bar. */
    val ALL = listOf(
        Language("hi", "Hindi", 150), Language("en", "English", 1500), Language("gu", "Gujarati", 10),
        Language("mr", "Marathi", 15), Language("pa", "Punjabi", 15), Language("bn", "Bengali", 20),
        Language("ta", "Tamil", 80), Language("te", "Telugu", 80), Language("ml", "Malayalam", 60),
        Language("kn", "Kannada", 40), Language("ur", "Urdu", 15), Language("es", "Spanish", 300),
        Language("fr", "French", 300), Language("ko", "Korean", 200), Language("ja", "Japanese", 300)
    )

    /** South Indian originals often offered dubbed in Hindi. */
    val HINDI_DUB_FROM = listOf("te", "ta", "ml", "kn")

    private const val PREFS = "aurea_content_languages"

    fun selected(context: Context): List<Language> {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("codes", "").orEmpty()
            .split(",").filter { it.isNotBlank() }
        return saved.mapNotNull { c -> ALL.firstOrNull { it.code == c } }
    }

    fun setSelected(context: Context, codes: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("codes", codes.filter { c -> ALL.any { it.code == c } }.joinToString(",")).apply()
    }

    /** Part of the Home rows' identity: changing languages rebuilds them. */
    fun signature(context: Context): String = selected(context).joinToString(",") { it.code }

    /** A provider copy that says it is in this language: "Pushpa (Hindi)", "… Hindi Dubbed", a "Hindi Dubbed" category. */
    fun saysLanguage(entry: MediaEntry, language: Language): Boolean {
        val text = (entry.name + " " + entry.categoryName).lowercase()
        val word = language.name.lowercase()
        return Regex("\\b$word\\b").containsMatchIn(text) || (word == "hindi" && Regex("\\bhin\\b").containsMatchIn(text))
    }
}
