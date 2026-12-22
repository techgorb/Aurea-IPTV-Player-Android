package com.techgorb.iptv.nativeapp.provider

/** RFC 3986 encoder for one Xtream URL path segment (not form/query encoding). */
object XtreamPathSegmentEncoder {
    fun encode(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size)
        for (byte in bytes) {
            val c = byte.toInt() and 0xff
            val unreserved = (c in 0x41..0x5a) || (c in 0x61..0x7a) ||
                (c in 0x30..0x39) || c == 0x2d || c == 0x2e || c == 0x5f || c == 0x7e
            if (unreserved) out.append(c.toChar()) else {
                out.append('%')
                out.append("0123456789ABCDEF"[c ushr 4])
                out.append("0123456789ABCDEF"[c and 0x0f])
            }
        }
        return out.toString()
    }
}
