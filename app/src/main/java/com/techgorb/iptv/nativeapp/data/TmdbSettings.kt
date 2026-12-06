package com.techgorb.iptv.nativeapp.data

import android.content.Context

/** Secure, explicit opt-in storage for the TMDB v3 API key. */
object TmdbSettings {
    private const val PREFS = "third_party_services"
    private const val KEY = "tmdb_api_key"
    private const val ENABLED = "tmdb_enabled"

    fun apiKey(context: Context): String = runCatching {
        CredentialVault.decrypt(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, "").orEmpty()
        )
    }.getOrDefault("")

    /** Synchronous and read-back verified. Call from Dispatchers.IO, never the main thread. */
    fun saveApiKey(context: Context, value: String): Boolean = runCatching {
        val clean = value.trim()
        val stored = if (clean.isBlank()) "" else CredentialVault.encrypt(clean)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.edit().putString(KEY, stored).commit()) return@runCatching false
        apiKey(context) == clean
    }.getOrDefault(false)

    /** On by default once a key is saved, unless the user turned it off. */
    fun enabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (prefs.contains(ENABLED)) prefs.getBoolean(ENABLED, false) else apiKey(context).isNotBlank()
    }

    /** Returns false if the preference could not be persisted. */
    fun setEnabled(context: Context, enabled: Boolean): Boolean = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(ENABLED, enabled).commit() && prefs.getBoolean(ENABLED, !enabled) == enabled
    }.getOrDefault(false)
}
