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
}
