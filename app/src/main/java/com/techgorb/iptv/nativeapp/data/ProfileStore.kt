package com.techgorb.iptv.nativeapp.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Up to 5 viewer profiles. Each profile has its own Continue Watching / resume
 * history. A Kids profile additionally hides adult-looking categories; leaving a
 * Kids profile asks for the parental PIN when one is set.
 */
object ProfileStore {
    const val STORE = "aurea_profiles"
    const val MAX_PROFILES = 5
    private const val BASE_HISTORY = "native_tv_watch_history"
    data class Profile(val id: Int, val name: String, val kids: Boolean)

    /** Fixed names so Backup & restore can include every profile's history. */
    fun historyStoreNamesForBackup(): List<String> = (1 until MAX_PROFILES).map { "${BASE_HISTORY}_p$it" }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun list(c: Context): List<Profile> {
        val raw = prefs(c).getString("profiles", null)
        val parsed = runCatching {
            val arr = JSONArray(raw ?: "[]")
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Profile(o.getInt("id"), o.getString("name"), o.optBoolean("kids")) } }
        }.getOrDefault(emptyList())
        return if (parsed.none { it.id == 0 }) listOf(Profile(0, "Main", false)) + parsed else parsed.sortedBy { it.id }
    }

    private fun write(c: Context, items: List<Profile>) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("kids", it.kids)) }
        prefs(c).edit().putString("profiles", arr.toString()).apply()
    }

    fun activeId(c: Context): Int = prefs(c).getInt("active", 0).takeIf { id -> list(c).any { it.id == id } } ?: 0
    fun active(c: Context): Profile = list(c).firstOrNull { it.id == activeId(c) } ?: Profile(0, "Main", false)
    fun isKids(c: Context): Boolean = active(c).kids

    fun setActive(c: Context, id: Int) {
        prefs(c).edit().putInt("active", id).apply()
        // Make every screen reload catalogue visibility and Continue Watching.
        c.applicationContext.getSharedPreferences("native_tv_sources", Context.MODE_PRIVATE).let { s ->
            s.edit().putLong("catalog_revision", s.getLong("catalog_revision", 0L) + 1L).apply()
        }
    }

    fun add(c: Context, name: String, kids: Boolean): Profile? {
        val items = list(c)
        val id = (1 until MAX_PROFILES).firstOrNull { candidate -> items.none { it.id == candidate } } ?: return null
        val p = Profile(id, name.trim().ifBlank { "Profile $id" }.take(24), kids)
        write(c, items + p)
        return p
    }

    fun remove(c: Context, id: Int) {
        if (id == 0) return
        write(c, list(c).filterNot { it.id == id })
        c.applicationContext.getSharedPreferences("${BASE_HISTORY}_p$id", Context.MODE_PRIVATE).edit().clear().apply()
        if (activeId(c) == id) setActive(c, 0)
    }

    fun historyStore(c: Context): String = activeId(c).let { if (it == 0) BASE_HISTORY else "${BASE_HISTORY}_p$it" }

    // Words providers use for adult groups and titles, in several languages. The
    // look-arounds stand in for \b so "18+" and "+18" match and "Essex" doesn't.
    private val adultWords = Regex("(?i)(?<![\\p{L}\\p{N}])(adults?|adults only|for adults|xxx+|18\\s?\\+|\\+\\s?18|18\\s?plus|x-?rated|" +
        "porno?|erotic[a]?|erotik|erotico|sex|sexy|nsfw|hentai|playboy|hustler|brazzers|penthouse|private|redlight|red light|" +
        "adulto|adultos|adulte|adultes|erwachsene|vixen|onlyfans)(?![\\p{L}\\p{N}])|🔞")

    /** True for a category or title that looks like adult (18+) content, whatever the profile. */
    fun looksAdult(text: String): Boolean = text.isNotBlank() && adultWords.containsMatchIn(text)

    /**
     * Kids profiles always hide adult content: by category name, by title, and by the
     * provider's own adult flag (Stalker "censored", Xtream "is_adult") when it sends one.
     */
    fun hiddenForKids(c: Context, categoryName: String, title: String, meta: String = ""): Boolean =
        isKids(c) && (looksAdult(categoryName) || looksAdult(title) || providerAdultFlag(meta))

    private fun providerAdultFlag(meta: String): Boolean {
        if (meta.isBlank() || (!meta.contains("censored") && !meta.contains("is_adult"))) return false
        val o = runCatching { JSONObject(meta) }.getOrNull() ?: return false
        return listOf("censored", "is_adult").any { k -> o.optString(k).let { it == "1" || it.equals("true", true) } }
    }

    // ---- Which profile opens when the app starts ----
    const val START_LAST = "last"
    const val START_ASK = "ask"
    const val START_FIXED = "fixed"
    fun startMode(c: Context): String = prefs(c).getString("start_mode", START_LAST) ?: START_LAST
    fun startProfileId(c: Context): Int = prefs(c).getInt("start_profile", 0).takeIf { id -> list(c).any { it.id == id } } ?: 0
    fun setStartMode(c: Context, mode: String, profileId: Int = startProfileId(c)) {
        prefs(c).edit().putString("start_mode", mode).putInt("start_profile", profileId).apply()
    }
    fun startLabel(c: Context): String = when (startMode(c)) {
        START_ASK -> "Ask who's watching"
        START_FIXED -> "Always open " + (list(c).firstOrNull { it.id == startProfileId(c) }?.name ?: "Main")
        else -> "Open the last used profile"
    }
}
