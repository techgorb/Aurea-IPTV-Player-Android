package com.techgorb.iptv.nativeapp.data

/** Settings kept between runs. Saving happens in the background; reading is instant. */
interface KeyValueStore {
    fun getString(key: String, default: String = ""): String
    fun getBoolean(key: String, default: Boolean = false): Boolean
    fun getLong(key: String, default: Long = 0L): Long
    fun put(key: String, value: String)
    fun put(key: String, value: Boolean)
    fun put(key: String, value: Long)
    fun remove(key: String)
}

/** Encrypts passwords, keys and logins for storage on this device. There is no plain-text fallback. */
interface SecretStore {
    fun encrypt(plain: String): String
    /** Fails when the text was encrypted on another device or for another user. */
    fun decrypt(stored: String): String
}
