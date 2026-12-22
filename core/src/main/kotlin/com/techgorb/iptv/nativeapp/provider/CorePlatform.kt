package com.techgorb.iptv.nativeapp.provider

import org.xmlpull.v1.XmlPullParser
import java.io.Closeable
import java.io.Reader

/** What the shared code needs from the system it runs on. Each app installs its own at start-up. */
interface CorePlatform {
    /** How Aurea names itself to providers, for example "AUREA IPTV Player (Android 14)". */
    val userAgent: String
    fun jsonReader(input: Reader): JsonStreamReader
    fun xmlPullParser(): XmlPullParser
    /** Skips characters that aren't Base64, such as line breaks; throws IllegalArgumentException if the rest can't be decoded. */
    fun decodeBase64(value: String): ByteArray

    companion object {
        @Volatile private var installed: CorePlatform? = null
        val current: CorePlatform
            get() = installed ?: error("CorePlatform.install() must be called when the app starts")
        fun install(platform: CorePlatform) { installed = platform }
    }
}

/** Reads JSON piece by piece, so huge provider lists never sit in memory. Same behaviour as Android's JsonReader. */
interface JsonStreamReader : Closeable {
    fun peek(): JsonStreamToken
    fun beginArray()
    fun endArray()
    fun beginObject()
    fun endObject()
    fun hasNext(): Boolean
    fun nextName(): String
    fun nextString(): String
    fun nextBoolean(): Boolean
    fun nextNull()
    fun skipValue()
}

enum class JsonStreamToken { BEGIN_ARRAY, END_ARRAY, BEGIN_OBJECT, END_OBJECT, NAME, STRING, NUMBER, BOOLEAN, NULL, END_DOCUMENT }
