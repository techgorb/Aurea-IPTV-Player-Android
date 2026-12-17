package com.techgorb.iptv.nativeapp.data

import java.text.Normalizer
import java.util.Locale

/**
 * Parse a six-byte STB/MAG MAC without guessing or replacing any of its digits.
 * Accept the conventional colon notation as well as formats commonly pasted
 * from IPTV applications; always send a canonical AA:BB:CC:DD:EE:FF string.
 */
object MacAddress {
    private val compact = Regex("^[0-9A-F]{12}$")
    private val pairs = Regex("^[0-9A-F]{2}(?:[:-][0-9A-F]{2}){5}$")
    private val cisco = Regex("^[0-9A-F]{4}(?:\\.[0-9A-F]{4}){2}$")
    private val separatorsAndInvisible = Regex("[\\p{Z}\\s\\u200B-\\u200D\\uFEFF]")

    fun normalize(value: String): String? {
        val input = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .replace(separatorsAndInvisible, "")
            .uppercase(Locale.ROOT)
        val hex = when {
            compact.matches(input) -> input
            pairs.matches(input) -> input.replace(":", "").replace("-", "")
            cisco.matches(input) -> input.replace(".", "")
            else -> return null
        }
        return hex.chunked(2).joinToString(":")
    }

    /**
     * This device's MAC for Stalker portals: a MAG-style address (00:1A:79:…) made once and kept,
     * so it stays the same for every portal and after updates. Android doesn't let apps read the
     * real hardware MAC, so this is what the provider registers (or the user types their own).
     */
    fun deviceDefault(context: android.content.Context): String {
        val prefs = context.getSharedPreferences("aurea_device", android.content.Context.MODE_PRIVATE)
        prefs.getString("stalker_mac", null)?.let { saved -> normalize(saved)?.let { return it } }
        val random = java.security.SecureRandom()
        val made = "00:1A:79:" + (1..3).joinToString(":") { String.format(Locale.ROOT, "%02X", random.nextInt(256)) }
        prefs.edit().putString("stalker_mac", made).apply()
        return made
    }
}
