package com.techgorb.iptv.nativeapp.security

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Local app-lock preferences. PINs are never stored in plaintext. */
object SecurityPrefs {
    private const val PREFS = "iptv_app_security"
    private const val SALT = "pin_salt"
    private const val HASH = "pin_hash"
    private const val ITERATIONS = 160_000
    private const val KEY_BITS = 256

    fun isPinEnabled(context: Context): Boolean = prefs(context).contains(HASH)
    fun biometricEnabled(context: Context): Boolean = prefs(context).getBoolean("biometric", false)
    fun setBiometricEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("biometric", enabled).apply()
    fun hideRecentPreviews(context: Context): Boolean = prefs(context).getBoolean("hide_recent_previews", true)
    fun setHideRecentPreviews(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean("hide_recent_previews", enabled).apply()
    fun timeoutMillis(context: Context): Long = prefs(context).getLong("idle_timeout_ms", 300_000L)
    fun setTimeoutMillis(context: Context, value: Long) = prefs(context).edit().putLong("idle_timeout_ms", value.coerceAtLeast(0L)).apply()

    fun setPin(context: Context, pin: CharArray) {
        require(pin.size in 4..8 && pin.all { it.isDigit() }) { "PIN must contain 4–8 digits" }
        try {
            val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val hash = derive(pin, salt)
            prefs(context).edit().putString(SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(HASH, Base64.encodeToString(hash, Base64.NO_WRAP)).apply()
            clearFailures(context)
        } finally { pin.fill('\u0000') }
    }

    fun verifyPin(context: Context, candidate: CharArray): Boolean {
        if (candidate.size !in 4..8 || !candidate.all { it.isDigit() }) { candidate.fill('\u0000'); return false }
        try {
            val p = prefs(context)
            val salt = runCatching { Base64.decode(p.getString(SALT, "") ?: "", Base64.NO_WRAP) }.getOrNull()
            val expected = runCatching { Base64.decode(p.getString(HASH, "") ?: "", Base64.NO_WRAP) }.getOrNull()
            val actual = if (salt != null && expected != null) derive(candidate, salt) else ByteArray(0)
            return expected != null && MessageDigest.isEqual(expected, actual)
        } finally { candidate.fill('\u0000') }
    }

    fun recordFailedAttempt(context: Context): Int {
        val p = prefs(context)
        if (p.getLong("pin_lockout_until", 0L) > System.currentTimeMillis()) return 0
        val count = p.getInt("pin_failures", 0) + 1
        if (count >= 5) {
            p.edit().putInt("pin_failures", 0).putLong("pin_lockout_until", System.currentTimeMillis() + 30_000L).apply()
            return 0
        }
        p.edit().putInt("pin_failures", count).apply()
        return 5 - count
    }

    fun lockoutRemainingMillis(context: Context): Long = (prefs(context).getLong("pin_lockout_until", 0L) - System.currentTimeMillis()).coerceAtLeast(0L)
    fun clearFailures(context: Context) { prefs(context).edit().remove("pin_failures").remove("pin_lockout_until").apply() }
    fun clearPin(context: Context) { prefs(context).edit().remove(SALT).remove(HASH).putBoolean("biometric", false).apply(); clearFailures(context) }
    private fun derive(pin: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin, salt, ITERATIONS, KEY_BITS)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
