package com.techgorb.iptv.nativeapp.data

import org.json.JSONObject

/** Which of a person's TMDB acting credits really count as "their" films and shows. */
object TmdbCredits {
    private const val DOCUMENTARY = 99
    private val notARole = Regex(
        "\\b(himself|herself|themselves|self|cameo|special appearance|guest appearance|guest|uncredited|narrator|voice|host|archive footage)\\b"
    )

    /**
     * A role that makes it their title: not a cameo, guest or special appearance, not
     * playing themselves (talk shows, award nights, documentaries), not a dubbed voice
     * (e.g. the Hindi dub of The Lion King) and not a bit part far down the billing.
     * [series]: the credit is a TV show (from tv_credits, or media_type "tv").
     */
    fun isRealRole(row: JSONObject, series: Boolean, documentariesWanted: Boolean = false): Boolean {
        if (notARole.containsMatchIn(row.optString("character").lowercase())) return false
        val genres = row.optJSONArray("genre_ids")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
        if (DOCUMENTARY in genres && !documentariesWanted) return false
        // TV: one-off guest spots show up as credits with only an episode or two.
        if (series && row.optInt("episode_count", 99) < 3) return false
        return row.optInt("order", 0) <= 15
    }
}
