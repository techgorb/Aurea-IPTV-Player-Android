package com.techgorb.iptv.desktop.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * A downloaded film or episode on this PC, readable from any place in it, so skipping works. [key] is null for a file
 * that isn't encrypted. An encrypted one starts with [HEAD] bytes that tell which key it needs, never the key itself.
 */
class SavedMedia(val file: File, private val key: ByteArray?, val type: String, val parts: Parts? = null) {
    val length get() = (file.length() - if (key == null) 0 else HEAD).coerceAtLeast(0)
    /** False for a file that is gone, or that was encrypted by another copy of Aurea. */
    val isReadable get() = file.isFile && length > 0 && (key == null || runCatching { file.inputStream().use { it.readNBytes(16) } }.getOrNull().contentEquals(MAGIC + mark(key)))

    fun read(from: Long = 0): InputStream {
        // Opened this way, Windows still lets the file be deleted.
        val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
        try {
            if (key == null) return Channels.newInputStream(channel.position(from)).buffered(64 * 1024)
            val head = ByteBuffer.allocate(HEAD)
            while (head.hasRemaining() && channel.read(head) >= 0) Unit
            val cipher = cipher(key, head.array().copyOfRange(16, HEAD), from)
            return javax.crypto.CipherInputStream(Channels.newInputStream(channel.position(from + HEAD)).buffered(64 * 1024), cipher).buffered(64 * 1024)
        } catch (error: Exception) { channel.close(); throw error }
    }

    /** A title that came in many small parts (HLS): they are in the file one after another, and the playlists say how they belong together. */
    class Parts(val playlists: List<String>, val lengths: List<Long>) {
        private val starts = lengths.runningFold(0L, Long::plus)
        fun start(part: Int) = starts[part]
        fun save(to: File) { to.parentFile.mkdirs(); to.writeText(JSONObject().put("playlists", JSONArray(playlists)).put("lengths", JSONArray(lengths)).toString()) }
        companion object {
            fun read(from: File) = JSONObject(from.readText()).let { o -> o.getJSONArray("lengths").let { sizes -> o.getJSONArray("playlists").let { lists -> Parts((0 until lists.length()).map(lists::getString), (0 until sizes.length()).map(sizes::getLong)) } } }
        }
    }

    /** Writes on at the end of a file, or from [at] on: what is behind that place goes away. */
    class Writer(file: File, private val key: ByteArray?, at: Long) : Closeable {
        private val channel = FileChannel.open(file.toPath(), StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)
        private var cipher: Cipher? = null
        private var out = ByteArray(0)
        var position = at; private set

        init { place(at) }

        fun place(at: Long) {
            position = at
            if (key == null) { channel.truncate(at); channel.position(at); return }
            val head = ByteBuffer.allocate(HEAD)
            if (at > 0) { channel.position(0); while (head.hasRemaining() && channel.read(head) >= 0) Unit }
            else {
                head.put(MAGIC).put(mark(key)).put(ByteArray(16).also(random::nextBytes)).flip()
                channel.truncate(0); channel.position(0); while (head.hasRemaining()) channel.write(head)
            }
            channel.truncate(at + HEAD); channel.position(at + HEAD)
            cipher = cipher(key, head.array().copyOfRange(16, HEAD), at)
        }

        fun write(data: ByteArray, from: Int, count: Int) {
            if (count <= 0) return
            val bytes = cipher?.let { if (out.size < count + 32) out = ByteArray(count + 32); ByteBuffer.wrap(out, 0, it.update(data, from, count, out, 0)) } ?: ByteBuffer.wrap(data, from, count)
            while (bytes.hasRemaining()) channel.write(bytes)
            position += count
        }
        override fun close() { runCatching { channel.force(false) }; channel.close() }
    }

    companion object {
        const val HEAD = 32
        private val MAGIC = "AUREADL1".toByteArray()
        private val random = SecureRandom()
        fun newKey() = ByteArray(32).also(random::nextBytes)
        private fun mark(key: ByteArray) = MessageDigest.getInstance("SHA-256").digest(key).copyOf(8)

        /** AES in counter mode: every place in the file can be read without what is before it. */
        private fun cipher(key: ByteArray, nonce: ByteArray, at: Long): Cipher {
            val counter = BigInteger(1, nonce).add(BigInteger.valueOf(at / 16)).mod(BigInteger.ONE.shiftLeft(128)).toByteArray()
            val start = ByteArray(16); val bytes = counter.takeLast(16).toByteArray(); bytes.copyInto(start, 16 - bytes.size)
            return Cipher.getInstance("AES/CTR/NoPadding").apply {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(start))
                (at % 16).toInt().let { if (it > 0) update(ByteArray(it)) }
            }
        }
    }
}
