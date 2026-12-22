package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Sends sources (logins included) from the phone to a TV on the same Wi-Fi.
 *
 * The TV shows a QR code with its local address and a one-time 10-character code.
 * The code never travels over the network: both sides derive an AES-GCM key from it,
 * so a device listening on the Wi-Fi sees only ciphertext. The TV accepts one transfer,
 * gives up after a few wrong attempts or 10 minutes, and only listens while its screen
 * is open. The phone only sends to private (home network) addresses.
 */
object SourceTransfer {
    private const val ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val SALT = "aurea-source-transfer-v1"
    private const val AAD = "aurea-v1"
    private const val PATH = "/aurea/sources"
    private const val MAX_BODY = 256 * 1024
    private const val MAX_FAILED = 5
    const val LIFETIME_MS = 10 * 60_000L

    data class Offer(val host: String, val port: Int, val code: String) {
        val qrText: String get() = "aurea://send-sources?h=$host&p=$port&c=$code"
        val address: String get() = "$host:$port"
        val shownCode: String get() = code.chunked(5).joinToString("-")
    }

    data class Received(val added: Int, val existing: Int, val newIds: List<Long>)

    // ---------- shared ----------

    private fun normalCode(code: String) = code.uppercase().filter { it in ALPHABET }

    private fun key(code: String): SecretKeySpec {
        val spec = PBEKeySpec(normalCode(code).toCharArray(), SALT.toByteArray(), 60_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    private fun seal(code: String, plain: ByteArray): String {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(code), GCMParameterSpec(128, nonce))
        cipher.updateAAD(AAD.toByteArray())
        return Base64.encodeToString(nonce + cipher.doFinal(plain), Base64.NO_WRAP)
    }

    private fun open(key: SecretKeySpec, sealed: String): ByteArray {
        val raw = Base64.decode(sealed.trim(), Base64.DEFAULT)
        require(raw.size > 28) { "Message too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw, 0, 12))
        cipher.updateAAD(AAD.toByteArray())
        return cipher.doFinal(raw, 12, raw.size - 12)
    }

    /** A local IPv4 address other devices on the network can reach (Wi-Fi or Ethernet). */
    fun localAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .sortedBy { n -> if (n.name.startsWith("wlan") || n.name.startsWith("eth")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()

    /** Home-network addresses only: a code from a QR never sends logins to the internet. */
    fun isPrivateHost(host: String): Boolean {
        val parts = host.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        return parts[0] == 10 || (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 192 && parts[1] == 168) || (parts[0] == 169 && parts[1] == 254)
    }

    // ---------- TV: receive ----------

    class Receiver internal constructor(private val server: ServerSocket, val offer: Offer) {
        @Volatile private var closed = false
        fun close() { closed = true; runCatching { server.close() } }
        val isClosed: Boolean get() = closed

        /**
         * Blocks (call off the main thread) until one valid transfer arrives, the
         * receiver is closed, it expires or too many wrong attempts were made.
         * Returns the sources JSON array, or null.
         */
        internal fun await(): JSONArray? {
            val key = key(offer.code)
            val deadline = System.currentTimeMillis() + LIFETIME_MS
            var failed = 0
            try {
                while (!closed && System.currentTimeMillis() < deadline && failed < MAX_FAILED) {
                    server.soTimeout = 2_000
                    val socket = try { server.accept() } catch (_: java.net.SocketTimeoutException) { continue }
                    socket.use { s ->
                        s.soTimeout = 8_000
                        val body = runCatching { readRequest(s) }.getOrNull()
                        if (body == null) { respond(s, 400, """{"ok":false}"""); failed++; return@use }
                        val sources = runCatching {
                            JSONObject(String(open(key, body), Charsets.UTF_8)).getJSONArray("sources")
                        }.getOrNull()
                        if (sources == null) { respond(s, 403, """{"ok":false,"error":"code"}"""); failed++; return@use }
                        respond(s, 200, """{"ok":true,"count":${sources.length()}}""")
                        return sources
                    }
                }
            } catch (_: IOException) {
                // Closed from the screen: nothing more to do.
            } finally { close() }
            return null
        }

        private fun readRequest(socket: Socket): String {
            val input = BufferedInputStream(socket.getInputStream())
            fun line(): String {
                val out = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b < 0 || b == '\n'.code) break
                    if (b != '\r'.code) out.append(b.toChar())
                    require(out.length < 2048) { "Header too long" }
                }
                return out.toString()
            }
            val request = line()
            require(request.startsWith("POST $PATH ")) { "Wrong request" }
            var length = -1
            while (true) {
                val header = line()
                if (header.isEmpty()) break
                if (header.startsWith("content-length:", true)) length = header.substringAfter(':').trim().toIntOrNull() ?: -1
            }
            require(length in 1..MAX_BODY) { "Bad length" }
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                require(n > 0) { "Body cut short" }
                read += n
            }
            return String(body, Charsets.US_ASCII)
        }

        private fun respond(socket: Socket, status: Int, json: String) = runCatching {
            val reason = when (status) { 200 -> "OK"; 403 -> "Forbidden"; else -> "Bad Request" }
            val bytes = json.toByteArray()
            socket.getOutputStream().apply {
                write("HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(bytes); flush()
            }
        }
    }

    /** Opens the TV side. Returns null when the TV has no local network address. */
    fun listen(): Receiver? {
        val host = localAddress() ?: return null
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), 0), 4)
        val random = SecureRandom()
        val code = String(CharArray(10) { ALPHABET[random.nextInt(ALPHABET.length)] })
        return Receiver(server, Offer(host, server.localPort, code))
    }

    /** Waits for the phone, then saves what it sent. Duplicates are not added twice. */
    fun receiveAndSave(context: Context, receiver: Receiver): Received? {
        val sources = receiver.await() ?: return null
        val app = context.applicationContext
        CatalogDatabase(app).use { db ->
            val known = db.sources().toMutableList()
            var added = 0; var existing = 0
            val newIds = ArrayList<Long>()
            for (i in 0 until minOf(sources.length(), 50)) {
                val o = sources.optJSONObject(i) ?: continue
                val type = runCatching { SourceType.valueOf(o.getString("type")) }.getOrNull() ?: continue
                val server = o.optString("server").trim()
                if (server.isBlank() || server.length > 4096) continue
                val username = o.optString("username"); val mac = o.optString("mac")
                if (known.any { it.type == type && it.server == server && it.username == username && it.mac == mac }) { existing++; continue }
                val source = Source(
                    name = o.optString("name").ifBlank { "From phone" }.take(80), type = type, server = server,
                    username = username, password = o.optString("password"), mac = mac,
                    m3uMode = o.optString("m3uMode", "auto").takeIf { it in listOf("auto", "live", "vod") } ?: "auto",
                    followRedirects = o.optBoolean("followRedirects", true),
                    allowInsecureHttp = o.optBoolean("allowInsecureHttp", true)
                )
                val id = db.saveSource(source)
                known += source.copy(id = id); newIds += id; added++
            }
            if (newIds.isNotEmpty()) {
                val all = db.sources()
                newIds.forEach { id -> com.techgorb.iptv.nativeapp.ui.SourceSelection.setEnabled(app, all, id, true) }
                app.getSharedPreferences("native_tv_sources", Context.MODE_PRIVATE).edit()
                    .putLong("active_source_id", newIds.first()).apply()
                AppLog.refreshSecrets()
                newIds.forEach { id -> SourceRefreshWorker.refreshOnce(app, id) }
            }
            AppLog.record(app, "SOURCE", "SOURCES_RECEIVED_FROM_PHONE", "added=$added existing=$existing")
            return Received(added, existing, newIds)
        }
    }

    // ---------- phone: send ----------

    /** Reads "aurea://send-sources?h=..&p=..&c=.." from the TV's QR code. */
    fun parseQr(text: String): Offer? = runCatching {
        val uri = URI(text.trim())
        if (uri.scheme != "aurea" || uri.host != "send-sources") return null
        val query = uri.rawQuery.split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        offer(query["h"].orEmpty(), query["p"]?.toIntOrNull() ?: 0, query["c"].orEmpty())
    }.getOrNull()

    /** From typed values: "192.168.1.5:41234" and the code shown under the QR. */
    fun parseTyped(address: String, code: String): Offer? {
        val host = address.trim().substringBefore(':')
        val port = address.trim().substringAfter(':', "").toIntOrNull() ?: return null
        return offer(host, port, code)
    }

    private fun offer(host: String, port: Int, code: String): Offer? {
        val clean = normalCode(code)
        if (!isPrivateHost(host) || port !in 1024..65535 || clean.length != 10) return null
        return Offer(host, port, clean)
    }

    /** Only sources another device can open: a playlist file saved on this phone can't be sent. */
    fun canSend(source: Source): Boolean = source.type != SourceType.M3U ||
        source.server.startsWith("http://", true) || source.server.startsWith("https://", true)

    /** Blocking: call off the main thread. Throws with a readable message on failure. */
    fun send(offer: Offer, sources: List<Source>) {
        val array = JSONArray()
        sources.filter(::canSend).forEach { s ->
            array.put(JSONObject().put("name", s.name).put("type", s.type.name).put("server", s.server)
                .put("username", s.username).put("password", s.password).put("mac", s.mac)
                .put("m3uMode", s.m3uMode).put("followRedirects", s.followRedirects)
                .put("allowInsecureHttp", s.allowInsecureHttp))
        }
        require(array.length() > 0) { "Nothing to send" }
        val body = seal(offer.code, JSONObject().put("v", 1).put("sources", array).toString().toByteArray()).toByteArray()
        val connection = java.net.URL("http://${offer.host}:${offer.port}$PATH").openConnection() as java.net.HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000; connection.readTimeout = 15_000
            connection.doOutput = true
            connection.instanceFollowRedirects = false
            connection.setFixedLengthStreamingMode(body.size)
            connection.setRequestProperty("Content-Type", "text/plain")
            connection.outputStream.use { it.write(body) }
            when (connection.responseCode) {
                200 -> Unit
                403 -> throw IOException("The TV didn't accept the code. Check it and try again.")
                else -> throw IOException("The TV refused the transfer (${connection.responseCode}).")
            }
        } catch (e: java.net.ConnectException) {
            throw IOException("Couldn't reach the TV. Check both are on the same Wi-Fi and the TV still shows the code.")
        } catch (e: java.net.SocketTimeoutException) {
            throw IOException("The TV didn't answer. Check both are on the same Wi-Fi.")
        } finally { connection.disconnect() }
    }
}
