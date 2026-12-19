package com.techgorb.iptv.nativeapp.ui

import android.content.Context

/** Per-series audio / subtitle choice, so every episode opens with the same language. */
object SeriesTrackMemory {
    data class Choice(val audio: String, val subtitle: String, val subtitleOff: Boolean)
    private const val STORE = "aurea_series_tracks"
    private fun prefs(c: Context) = c.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private fun key(sourceId: Long, seriesId: String) = "$sourceId:$seriesId"

    fun get(c: Context, sourceId: Long, seriesId: String): Choice? {
        if (seriesId.isBlank()) return null
        val p = prefs(c); val k = key(sourceId, seriesId)
        if (!p.contains("$k|a") && !p.contains("$k|s")) return null
        return Choice(p.getString("$k|a", "").orEmpty(), p.getString("$k|s", "").orEmpty(), p.getBoolean("$k|off", false))
    }
    fun setAudio(c: Context, sourceId: Long, seriesId: String, label: String) {
        if (seriesId.isBlank() || label.isBlank()) return
        prefs(c).edit().putString("${key(sourceId, seriesId)}|a", label).apply()
    }
    /** This title's own subtitle choice ("lang:xx", "any", "downloaded"; off), so resuming keeps it. */
    fun titleSubtitle(c: Context, sourceId: Long, uid: String): Choice? {
        if (uid.isBlank()) return null
        val p = prefs(c); val k = "t:" + key(sourceId, uid)
        if (!p.contains("$k|s")) return null
        return Choice("", p.getString("$k|s", "").orEmpty(), p.getBoolean("$k|off", false))
    }
    fun setTitleSubtitle(c: Context, sourceId: Long, uid: String, label: String, off: Boolean) {
        if (uid.isBlank()) return
        val k = "t:" + key(sourceId, uid)
        prefs(c).edit().putString("$k|s", label).putBoolean("$k|off", off).apply()
    }

    fun setSubtitle(c: Context, sourceId: Long, seriesId: String, label: String, off: Boolean) {
        if (seriesId.isBlank()) return
        prefs(c).edit().putString("${key(sourceId, seriesId)}|s", label).putBoolean("${key(sourceId, seriesId)}|off", off).apply()
    }
}
