package com.techgorb.iptv.nativeapp.ui

import android.content.Context

/** Small, persistent TV presentation preferences (no global static Activity state). */
object TvPreferences {
    private const val STORE="native_tv_display"
    private const val CATEGORY_OPACITY="category_opacity"
    fun categoryOpacity(context:Context):Int = context.getSharedPreferences(STORE,Context.MODE_PRIVATE)
        .getInt(CATEGORY_OPACITY,88).coerceIn(25,100)
    // 0: solid lightweight surfaces; 1: translucent; 2: enhanced tonal depth.
    // Deliberately no real-time blur over video or old TV hardware.
    private const val GLASS_MODE="aurea_glass_mode"
    fun glassMode(context:Context):Int = context.getSharedPreferences(STORE,Context.MODE_PRIVATE)
        .getInt(GLASS_MODE,0).coerceIn(0,2)
    fun setGlassMode(context:Context,mode:Int) {
        context.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit()
            .putInt(GLASS_MODE,mode.coerceIn(0,2)).apply()
    }
    private const val PICTURE_MODE="default_picture_mode"
    fun pictureMode(context:Context):Int = context.getSharedPreferences(STORE,Context.MODE_PRIVATE)
        .getInt(PICTURE_MODE,0).coerceIn(0,2)
    fun setPictureMode(context:Context,mode:Int) {
        context.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit()
            .putInt(PICTURE_MODE,mode.coerceIn(0,2)).apply()
    }
    // Only settings selected by the viewer are remembered; no credentials or stream URLs.
    private fun prefs(context:Context)=context.getSharedPreferences(STORE,Context.MODE_PRIVATE)
    /** 0 = resume; 1 = ask on initial playback; 2 = start from beginning. */
    fun resumeMode(context:Context):Int=prefs(context).getInt("resume_mode",0).coerceIn(0,2)
    fun setResumeMode(context:Context,value:Int) {prefs(context).edit().putInt("resume_mode",value.coerceIn(0,2)).apply()}
    fun autoNextEpisode(context:Context):Boolean=prefs(context).getBoolean("auto_next_episode",false)
    fun setAutoNextEpisode(context:Context,value:Boolean) {prefs(context).edit().putBoolean("auto_next_episode",value).apply()}
    /** Minutes for a NEW playback session; 0 disables the timer. */
    fun sleepMinutes(context:Context):Int=prefs(context).getInt("sleep_minutes",0).takeIf {it in listOf(0,15,30,60,90,120)} ?: 0
    fun setSleepMinutes(context:Context,value:Int) {prefs(context).edit().putInt("sleep_minutes",value).apply()}
    /** Language codes or empty for automatic source selection. */
    fun audioLanguage(context:Context):String=prefs(context).getString("preferred_audio","").orEmpty()
    fun subtitleLanguage(context:Context):String=prefs(context).getString("preferred_subtitle","").orEmpty()
    fun setAudioLanguage(context:Context,value:String) {prefs(context).edit().putString("preferred_audio",value).apply()}
    fun setSubtitleLanguage(context:Context,value:String) {prefs(context).edit().putString("preferred_subtitle",value).apply()}
    fun homeContinue(context:Context):Boolean=prefs(context).getBoolean("home_continue",true)
    fun homeRecent(context:Context):Boolean=prefs(context).getBoolean("home_recent",true)
    fun homeSettingsRevision(context:Context):Long=prefs(context).getLong("home_settings_revision",0L)
    fun setHomeSection(context:Context,section:String,show:Boolean) {
        if(section!="home_continue" && section!="home_recent")return
        val preferences=prefs(context)
        preferences.edit().putBoolean(section,show)
            .putLong("home_settings_revision",preferences.getLong("home_settings_revision",0L)+1L).apply()
    }
    fun setCategoryOpacity(context:Context,percent:Int) {
        context.getSharedPreferences(STORE,Context.MODE_PRIVATE).edit()
            .putInt(CATEGORY_OPACITY,percent.coerceIn(25,100)).apply()
    }
}
