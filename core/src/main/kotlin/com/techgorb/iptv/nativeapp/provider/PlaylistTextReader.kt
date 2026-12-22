package com.techgorb.iptv.nativeapp.provider

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/** Detects common UTF-8/UTF-16 playlist encodings without buffering the whole file. */
object PlaylistTextReader {
    private const val SAMPLE_BYTES = 4096

    fun bufferedReader(input: InputStream): BufferedReader {
        val pushback = PushbackInputStream(input, SAMPLE_BYTES)
        val sample = ByteArray(SAMPLE_BYTES)
        var count = 0
        while (count < sample.size) {
            val read = pushback.read(sample, count, sample.size - count)
            if (read < 0) break
            if (read == 0) continue
            count += read
        }
        if (count > 0) pushback.unread(sample, 0, count)
        val charset = detect(sample, count)
        val reader = BufferedReader(InputStreamReader(pushback, charset))
        // InputStreamReader preserves a Unicode BOM as U+FEFF. Remove it once so
        // playlists beginning with a BOM still match #EXTM3U / #EXTINF directives.
        reader.mark(1)
        if (reader.read() != 0xFEFF) reader.reset()
        return reader
    }

    fun detect(bytes: ByteArray, length: Int = bytes.size): Charset {
        val size = length.coerceIn(0, bytes.size)
        if (size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return StandardCharsets.UTF_8
        }
        if (size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return StandardCharsets.UTF_16LE
        if (size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return StandardCharsets.UTF_16BE

        var evenNulls = 0
        var oddNulls = 0
        for (index in 0 until size) {
            if (bytes[index] == 0.toByte()) {
                if (index % 2 == 0) evenNulls++ else oddNulls++
            }
        }
        return when {
            size >= 8 && evenNulls > size / 8 && evenNulls > oddNulls * 2 -> StandardCharsets.UTF_16BE
            size >= 8 && oddNulls > size / 8 && oddNulls > evenNulls * 2 -> StandardCharsets.UTF_16LE
            else -> StandardCharsets.UTF_8
        }
    }
}
