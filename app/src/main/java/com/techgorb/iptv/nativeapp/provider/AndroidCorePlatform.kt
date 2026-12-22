package com.techgorb.iptv.nativeapp.provider

import android.os.Build
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.Reader

/** Gives the shared code in core/ Android's own JSON, XML and Base64 readers. */
object AndroidCorePlatform : CorePlatform {
    override val userAgent: String get() = IptvRequestProfiles.aureaUserAgent(Build.VERSION.RELEASE)
    override fun jsonReader(input: Reader): JsonStreamReader = AndroidJsonStreamReader(JsonReader(input))
    override fun xmlPullParser(): XmlPullParser = Xml.newPullParser()
    override fun decodeBase64(value: String): ByteArray = Base64.decode(value, Base64.DEFAULT)
}

private class AndroidJsonStreamReader(private val reader: JsonReader) : JsonStreamReader {
    override fun peek(): JsonStreamToken = when (reader.peek()!!) {
        JsonToken.BEGIN_ARRAY -> JsonStreamToken.BEGIN_ARRAY
        JsonToken.END_ARRAY -> JsonStreamToken.END_ARRAY
        JsonToken.BEGIN_OBJECT -> JsonStreamToken.BEGIN_OBJECT
        JsonToken.END_OBJECT -> JsonStreamToken.END_OBJECT
        JsonToken.NAME -> JsonStreamToken.NAME
        JsonToken.STRING -> JsonStreamToken.STRING
        JsonToken.NUMBER -> JsonStreamToken.NUMBER
        JsonToken.BOOLEAN -> JsonStreamToken.BOOLEAN
        JsonToken.NULL -> JsonStreamToken.NULL
        JsonToken.END_DOCUMENT -> JsonStreamToken.END_DOCUMENT
    }
    override fun beginArray() = reader.beginArray()
    override fun endArray() = reader.endArray()
    override fun beginObject() = reader.beginObject()
    override fun endObject() = reader.endObject()
    override fun hasNext(): Boolean = reader.hasNext()
    override fun nextName(): String = reader.nextName()
    override fun nextString(): String = reader.nextString()
    override fun nextBoolean(): Boolean = reader.nextBoolean()
    override fun nextNull() = reader.nextNull()
    override fun skipValue() = reader.skipValue()
    override fun close() = reader.close()
}
