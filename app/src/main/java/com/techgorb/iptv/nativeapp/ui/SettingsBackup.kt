package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.BackgroundPlaybackPreferences
import com.techgorb.iptv.nativeapp.data.Kind
import org.json.JSONObject

/** Explicitly excludes provider credentials, MAC addresses, tokens and stream URLs. */
object SettingsBackup {
    fun export(context:Context):String = JSONObject().apply {
        put("format","aurea-preferences")
        put("version",1)
        put("glassMode",TvPreferences.glassMode(context))
        put("categoryOpacity",TvPreferences.categoryOpacity(context))
        put("pictureMode",TvPreferences.pictureMode(context))
        put("resumeMode",TvPreferences.resumeMode(context))
        put("autoNextEpisode",TvPreferences.autoNextEpisode(context))
        put("backgroundKindDefaults",JSONObject(BackgroundPlaybackPreferences.kindDefaults(context)))
        put("backgroundCategoryOverrides",JSONObject(BackgroundPlaybackPreferences.categoryOverrides(context)))
        put("sleepMinutes",TvPreferences.sleepMinutes(context))
        put("audioLanguage",TvPreferences.audioLanguage(context))
        put("subtitleLanguage",TvPreferences.subtitleLanguage(context))
        put("homeContinue",TvPreferences.homeContinue(context))
        put("homeRecent",TvPreferences.homeRecent(context))
    }.toString(2)

    private fun isValidBackgroundOverrideKey(key: String): Boolean {
        val match = Regex("^category_([1-9][0-9]*)_(live|movie|series)_([A-Za-z0-9_-]+)$").matchEntire(key)
            ?: return false
        if (match.groupValues[1].toLongOrNull()?.let { it > 0L } != true) return false
        val category = runCatching {
            String(android.util.Base64.decode(
                match.groupValues[3], android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
            ), Charsets.UTF_8)
        }.getOrNull()
        return !category.isNullOrBlank() && category.length <= 2048
    }

    fun import(context:Context,content:String):Boolean {
        if(content.length>32_768)return false
        val value=runCatching {JSONObject(content)}.getOrNull() ?:return false
        if(value.optString("format")!="aurea-preferences" || value.optInt("version")!=1)return false
        // Validate all fields before mutating a single preference.
        val opacity=value.optInt("categoryOpacity",-1)
        val glass=value.optInt("glassMode",-1)
        val picture=value.optInt("pictureMode",-1)
        val resume=value.optInt("resumeMode",-1)
        val sleep=value.optInt("sleepMinutes",-1)
        val audio=value.optString("audioLanguage")
        val subtitles=value.optString("subtitleLanguage")
        val kindDefaultsObject = value.optJSONObject("backgroundKindDefaults")
        val kindDefaults = linkedMapOf<String, Boolean>()
        if (kindDefaultsObject != null) {
            val keys = kindDefaultsObject.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = kindDefaultsObject.opt(key)
                if (raw !is Boolean) return false
                kindDefaults[key] = raw
            }
            if (kindDefaults.keys != Kind.values().map { it.name.lowercase() }.toSet()) return false
        }
        val categoryOverridesObject = value.optJSONObject("backgroundCategoryOverrides")
        val categoryOverrides = linkedMapOf<String, Boolean>()
        if (categoryOverridesObject != null) {
            val keys = categoryOverridesObject.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = categoryOverridesObject.opt(key)
                if (raw !is Boolean) return false
                categoryOverrides[key] = raw
            }
            if (categoryOverrides.size > 20_000 || categoryOverrides.keys.any { !isValidBackgroundOverrideKey(it) }) return false
        }
        if(opacity !in 25..100 || glass !in 0..2 || picture !in 0..2 || resume !in 0..2 ||
            sleep !in listOf(0,15,30,60,90,120) ||
            audio !in listOf("","en","hi","es","fr","ar","ta","gu","pa") ||
            subtitles !in listOf("","en","hi","es","fr","ar","ta","gu","pa") ||
            (value.has("autoNextEpisode") && value.opt("autoNextEpisode") !is Boolean) ||
            value.opt("homeContinue") !is Boolean || value.opt("homeRecent") !is Boolean)return false
        TvPreferences.setGlassMode(context,glass)
        TvPreferences.setCategoryOpacity(context,opacity)
        TvPreferences.setPictureMode(context,picture)
        TvPreferences.setResumeMode(context,resume)
        TvPreferences.setAutoNextEpisode(context,value.optBoolean("autoNextEpisode", false))
        if (kindDefaultsObject != null && !BackgroundPlaybackPreferences.replaceKindDefaults(context, kindDefaults)) return false
        if (categoryOverridesObject != null && !BackgroundPlaybackPreferences.replaceCategoryOverrides(context, categoryOverrides)) return false
        TvPreferences.setSleepMinutes(context,sleep)
        TvPreferences.setAudioLanguage(context,audio)
        TvPreferences.setSubtitleLanguage(context,subtitles)
        TvPreferences.setHomeSection(context,"home_continue",value.getBoolean("homeContinue"))
        TvPreferences.setHomeSection(context,"home_recent",value.getBoolean("homeRecent"))
        return true
    }
}
