package com.techgorb.iptv.nativeapp.provider

import java.io.IOException

/**
 * Pure Kotlin response classification. Do not include server response bodies in
 * exceptions: portal responses may contain tokens, cookies or credentials.
 */
object ProviderResponseGuard {
    fun requireJsonContainer(body: String, expected: Char, operation: String): String {
        val data = body.trim().trimStart('\uFEFF').trim()
        if (data.isEmpty()) throw IOException("$operation: provider returned an empty response")
        if (data.first() == expected) return data
        val normalized = data.trim('"', '\'', ' ', '\r', '\n', '\t').lowercase()
        val message = when {
            normalized.contains("authorization") || normalized.contains("unauthorized") ||
            normalized.contains("access denied") || normalized.contains("forbidden") ||
            normalized.contains("invalid token") || normalized.contains("not authorized") ->
                "provider rejected authorization. Verify the portal address and account/MAC authorization"
            normalized.startsWith("<") || normalized.startsWith("<!doctype") ->
                "provider returned an HTML page instead of API data. Check the portal path or login redirect"
            data.first() == '{' || data.first() == '[' ->
                "provider returned the wrong JSON type (expected ${if(expected=='{') "object" else "array"})"
            else -> "provider returned a non-JSON API response. Check the source type and endpoint"
        }
        throw IOException("$operation: $message")
    }
}
