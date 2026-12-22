package com.techgorb.iptv.desktop.platform

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import com.techgorb.iptv.nativeapp.provider.JsonStreamReader
import com.techgorb.iptv.nativeapp.provider.JsonStreamToken
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser
import java.io.Reader
import java.util.Base64

/** Gives the shared code in core/ the Windows versions of the readers Android has built in. */
object DesktopCorePlatform : CorePlatform {
    override val userAgent: String = "AUREA IPTV Player (${System.getProperty("os.name").orEmpty().ifBlank { "Windows" }})"
    override fun jsonReader(input: Reader): JsonStreamReader = GsonJsonStreamReader(JsonReader(input))
    /** The parser Android's own one is based on. */
    override fun xmlPullParser(): XmlPullParser =
        KXmlParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
    /** Like Android's, the "MIME" decoder skips characters that aren't Base64. */
    override fun decodeBase64(value: String): ByteArray = Base64.getMimeDecoder().decode(value)
}

private class GsonJsonStreamReader(private val reader: JsonReader) : JsonStreamReader {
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
