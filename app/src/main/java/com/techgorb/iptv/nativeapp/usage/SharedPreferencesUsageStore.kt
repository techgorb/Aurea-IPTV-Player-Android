package com.techgorb.iptv.nativeapp.usage

import android.content.Context

class SharedPreferencesUsageStore(context: Context) : UsageKeyValueStore {
    private val preferences = context.getSharedPreferences("iptv_data_usage", Context.MODE_PRIVATE)
    override fun getLong(key: String, defaultValue: Long): Long = preferences.getLong(key, defaultValue)
    override fun putLong(key: String, value: Long) { preferences.edit().putLong(key, value).apply() }
    override fun getString(key: String, defaultValue: String): String = preferences.getString(key, defaultValue) ?: defaultValue
    override fun putString(key: String, value: String) { preferences.edit().putString(key, value).apply() }
}
