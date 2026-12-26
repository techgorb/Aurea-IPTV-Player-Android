package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.mediarouter.media.MediaRouteDescriptor
import androidx.mediarouter.media.MediaRouteDiscoveryRequest
import androidx.mediarouter.media.MediaRouteProvider
import androidx.mediarouter.media.MediaRouteProviderDescriptor
import androidx.mediarouter.media.MediaRouter
import org.xmlpull.v1.XmlPullParser
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Casting to smart TVs that don't take Google Cast (Samsung, LG, Sony, Philips, …) through
 * DLNA / UPnP: the TV's own player opens a link the phone gives it. The TVs appear in the
 * same Cast menu as Google Cast devices (a MediaRouter provider). A TV that also takes
 * Google Cast is listed once, as a Cast device, which does more (subtitles, tracks).
 *
 * Light: nothing runs until a Cast button is on screen; then one network search every
 * 30 s (every 4 s while the Cast menu is open), and one status request a second while
 * a TV is playing.
 */
object DlnaCast {
    const val CATEGORY = "com.techgorb.iptv.CATEGORY_DLNA_RENDERER"

    data class Renderer(
        val id: String, val name: String, val maker: String,
        val avTransportUrl: String, val avTransportType: String,
        val renderingUrl: String?, val renderingType: String?,
        val location: String, @Volatile var seenAt: Long
    )

    /** What the Cast controller of the open player hears about the TV. */
    interface Events {
        fun dlnaConnected(restored: Boolean)
        fun dlnaEnded(lastPositionMs: Long)
        fun dlnaError(message: String)
        fun dlnaFinished()
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "aurea-dlna").apply { isDaemon = true } }
    private val control = Executors.newSingleThreadExecutor { r -> Thread(r, "aurea-dlna-control").apply { isDaemon = true } }
    private val renderers = ConcurrentHashMap<String, Renderer>()
    private var provider: Provider? = null
    private var appContext: Context? = null
    private var searchTask: ScheduledFuture<*>? = null
    private var searchEveryMs = 0L

    @Volatile var active: Renderer? = null; private set
    var events: Events? = null

    // Playback state of the TV (read by the controller on the main thread).
    @Volatile var title: String = ""; private set
    @Volatile var mediaLoaded = false; private set
    @Volatile var state: String = ""; private set
    @Volatile private var positionMs = 0L
    @Volatile private var positionAt = 0L
    @Volatile var durationMs = 0L; private set
    @Volatile var volume = 0.3; private set
    @Volatile private var live = false
    private var pollTask: ScheduledFuture<*>? = null
    private var pollFailures = 0
    private var everPlayed = false
    private var loadToken = 0

    val isActive: Boolean get() = active != null

    fun register(context: Context) {
        if (provider != null) return
        val app = context.applicationContext
        appContext = app
        val p = Provider(app)
        provider = p
        runCatching { MediaRouter.getInstance(app).addProvider(p) }
    }

    // ---- discovery ----

    private fun setDiscovery(wanted: Boolean, activeScan: Boolean) {
        val every = if (!wanted) 0L else if (activeScan) 4_000L else 30_000L
        if (every == searchEveryMs) return
        searchEveryMs = every
        searchTask?.cancel(false); searchTask = null
        if (every > 0) searchTask = io.scheduleWithFixedDelay({ runCatching { search() } }, 0, every, TimeUnit.MILLISECONDS)
    }

    private fun search() {
        val ctx = appContext ?: return
        val wifi = ctx.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
        val lock = runCatching { wifi?.createMulticastLock("aurea-dlna")?.apply { setReferenceCounted(false); acquire() } }.getOrNull()
        val locations = LinkedHashSet<String>()
        try {
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.soTimeout = 400
                socket.bind(InetSocketAddress(0))
                val group = InetAddress.getByName("239.255.255.250")
                for (target in listOf("urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:service:AVTransport:1")) {
                    val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\nST: $target\r\nUSER-AGENT: Android UPnP/1.1 AUREA/1\r\n\r\n").toByteArray()
                    repeat(2) { socket.send(DatagramPacket(msg, msg.size, group, 1900)) }
                }
                val buffer = ByteArray(2048)
                val until = System.currentTimeMillis() + 2_600L
                while (System.currentTimeMillis() < until) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    text.lineSequence().firstOrNull { it.startsWith("LOCATION:", true) }
                        ?.substringAfter(':')?.trim()?.takeIf { it.startsWith("http://", true) }?.let { locations += it }
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { lock?.release() }
        }
        val now = System.currentTimeMillis()
        for (location in locations) {
            val known = renderers.values.firstOrNull { it.location == location }
            if (known != null) { known.seenAt = now; continue }
            describe(location)?.let { renderers[it.id] = it.copy(seenAt = now) }
        }
        // Forget TVs not seen for 3 minutes (switched off), except the one in use.
        renderers.values.removeIf { it.id != active?.id && now - it.seenAt > 180_000L }
        main.post { publish() }
    }

    /** Reads a device's description; null if it isn't a media renderer we can drive. */
    private fun describe(location: String): Renderer? = runCatching {
        val xml = http("GET", location, null, null) ?: return null
        val parser = android.util.Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(java.io.StringReader(xml))
        var name = ""; var udn = ""; var maker = ""; var base = ""
        var serviceType = ""; var controlUrl = ""
        var avUrl = ""; var avType = ""; var rcUrl: String? = null; var rcType: String? = null
        var tag = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> { tag = parser.name.substringAfter(':'); if (tag == "service") { serviceType = ""; controlUrl = "" } }
                XmlPullParser.TEXT -> {
                    val t = parser.text.trim()
                    if (t.isNotEmpty()) when (tag) {
                        "friendlyName" -> if (name.isEmpty()) name = t
                        "UDN" -> if (udn.isEmpty()) udn = t
                        "manufacturer" -> if (maker.isEmpty()) maker = t
                        "URLBase" -> base = t
                        "serviceType" -> serviceType = t
                        "controlURL" -> controlUrl = t
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':') == "service") {
                        if (serviceType.contains(":AVTransport:") && avUrl.isEmpty()) { avUrl = controlUrl; avType = serviceType }
                        if (serviceType.contains(":RenderingControl:") && rcUrl == null) { rcUrl = controlUrl; rcType = serviceType }
                    }
                    tag = ""
                }
            }
        }
        if (avUrl.isEmpty() || name.isEmpty()) return null
        val root = URL(base.ifBlank { location })
        Renderer(udn.ifBlank { location }, name, maker, URL(root, avUrl).toString(), avType,
            rcUrl?.let { URL(root, it).toString() }, rcType, location, System.currentTimeMillis())
    }.getOrNull()

    private fun publish() {
        val p = provider ?: return
        val ctx = appContext ?: return
        // A TV that also takes Google Cast is listed once: as the Cast device.
        val castNames = runCatching {
            MediaRouter.getInstance(ctx).routes.filter { r -> r.provider?.providerInstance !== p && !r.isDefault }
                .map { it.name.toString().trim().lowercase() }.toSet()
        }.getOrDefault(emptySet())
        val routes = renderers.values.filter { it.id == active?.id || it.name.trim().lowercase() !in castNames }.map { r ->
            MediaRouteDescriptor.Builder(r.id, r.name)
                .setDescription(r.maker.takeIf { it.isNotBlank() }?.let { "$it smart TV" } ?: "Smart TV")
                .addControlFilter(IntentFilter().apply { addCategory(CATEGORY) })
                .setPlaybackType(MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE)
                .setDeviceType(MediaRouter.RouteInfo.DEVICE_TYPE_TV)
                .setVolumeHandling(if (r.renderingUrl != null) MediaRouter.RouteInfo.PLAYBACK_VOLUME_VARIABLE else MediaRouter.RouteInfo.PLAYBACK_VOLUME_FIXED)
                .setVolumeMax(100)
                .setVolume((volume * 100).toInt())
                .setConnectionState(if (r.id == active?.id) MediaRouter.RouteInfo.CONNECTION_STATE_CONNECTED else MediaRouter.RouteInfo.CONNECTION_STATE_DISCONNECTED)
                .setEnabled(true)
                .build()
        }
        p.descriptor = MediaRouteProviderDescriptor.Builder().addRoutes(routes).build()
    }

    private class Provider(context: Context) : MediaRouteProvider(context) {
        override fun onDiscoveryRequestChanged(request: MediaRouteDiscoveryRequest?) {
            val wanted = request?.selector?.hasControlCategory(CATEGORY) == true
            setDiscovery(wanted, wanted && request?.isActiveScan == true)
        }
        override fun onCreateRouteController(routeId: String): RouteController = object : RouteController() {
            override fun onSelect() { select(routeId) }
            override fun onUnselect(reason: Int) { if (active?.id == routeId) end(stopTv = true, fromRouter = true) }
            override fun onSetVolume(v: Int) { setVolume(v / 100.0) }
            override fun onUpdateVolume(delta: Int) { setVolume(volume + delta / 100.0) }
        }
    }

    // ---- session ----

    private fun select(id: String) {
        val r = renderers[id] ?: return
        if (active?.id == id) return
        active = r
        mediaLoaded = false; state = ""; positionMs = 0L; durationMs = 0L; title = ""; everPlayed = false
        com.techgorb.iptv.nativeapp.data.AppLog.record(appContext ?: return, "CAST", "DLNA_CONNECTED", "maker=\"${r.maker.take(40)}\"")
        publish()
        readVolume()
        events?.dlnaConnected(false)
    }

    /** Ends the TV session (Stop casting, or the TV went away). */
    fun end(stopTv: Boolean, fromRouter: Boolean = false) {
        val r = active ?: return
        val last = positionNow()
        active = null
        loadToken++
        pollTask?.cancel(false); pollTask = null
        mediaLoaded = false; state = ""; title = ""
        if (stopTv) control.execute { runCatching { soap(r.avTransportUrl, r.avTransportType, "Stop", emptyList()) } }
        appContext?.let { ctx ->
            com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.stopCastRelay()
            CastRelayService.stop(ctx)
            // Let the Cast button show "not connected" again.
            if (!fromRouter) runCatching { MediaRouter.getInstance(ctx).let { router -> if (router.selectedRoute.provider?.providerInstance === provider) router.unselect(MediaRouter.UNSELECT_REASON_DISCONNECTED) } }
        }
        publish()
        events?.dlnaEnded(last)
    }

    /**
     * Opens [url] on the TV and waits until it reports PLAYING. [mime] is the stream's type;
     * [startMs] seeks there once it plays (films).
     */
    fun load(name: String, url: String, mime: String, isLive: Boolean, startMs: Long, done: (Boolean, String?) -> Unit) {
        val r = active ?: return done(false, "Choose a TV from the Cast menu first.")
        val token = ++loadToken
        title = name; live = isLive; everPlayed = false
        control.execute {
            val error = runCatching {
                runCatching { soap(r.avTransportUrl, r.avTransportType, "Stop", emptyList()) }
                val flags = if (isLive) "DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
                    else "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
                val didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
                    "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"aurea\" parentID=\"-1\" restricted=\"1\">" +
                    "<dc:title>${esc(name.take(120))}</dc:title><upnp:class>object.item.videoItem</upnp:class>" +
                    "<res protocolInfo=\"http-get:*:$mime:$flags\">${esc(url)}</res></item></DIDL-Lite>"
                soap(r.avTransportUrl, r.avTransportType, "SetAVTransportURI",
                    listOf("CurrentURI" to url, "CurrentURIMetaData" to didl))
                soap(r.avTransportUrl, r.avTransportType, "Play", listOf("Speed" to "1"))
            }.exceptionOrNull()
            if (error != null) {
                main.post { if (token == loadToken) done(false, "The TV refused this video (${error.message?.take(80) ?: "no answer"}). It may not support this format.") }
                return@execute
            }
            // Wait for PLAYING (up to 25 s).
            val until = System.currentTimeMillis() + 25_000L
            var ok = false
            while (System.currentTimeMillis() < until && token == loadToken) {
                Thread.sleep(700)
                val s = runCatching { transportState(r) }.getOrNull()
                if (s == "PLAYING") { ok = true; break }
            }
            if (ok && !isLive && startMs > 5_000L) runCatching {
                soap(r.avTransportUrl, r.avTransportType, "Seek", listOf("Unit" to "REL_TIME", "Target" to clock(startMs)))
            }
            main.post {
                if (token != loadToken) return@post
                if (ok) {
                    mediaLoaded = true; everPlayed = true; state = "PLAYING"
                    positionMs = if (isLive) 0L else startMs; positionAt = android.os.SystemClock.elapsedRealtime()
                    startPolling()
                    done(true, null)
                } else done(false, "The TV didn't start playing. Its player may not support this stream's format.")
            }
        }
    }

    private fun startPolling() {
        pollTask?.cancel(false)
        pollFailures = 0
        pollTask = io.scheduleWithFixedDelay({ poll() }, 1, 1, TimeUnit.SECONDS)
    }

    private fun poll() {
        val r = active ?: return
        try {
            val s = transportState(r)
            val info = soap(r.avTransportUrl, r.avTransportType, "GetPositionInfo", emptyList())
            val rel = parseClock(tagText(info, "RelTime"))
            val dur = parseClock(tagText(info, "TrackDuration"))
            pollFailures = 0
            main.post {
                if (active?.id != r.id) return@post
                val was = state
                state = s
                if (rel != null) { positionMs = rel; positionAt = android.os.SystemClock.elapsedRealtime() }
                if (dur != null && dur > 0) durationMs = dur
                if (s == "PLAYING") everPlayed = true
                // The film reached its end on the TV.
                if (was == "PLAYING" && s == "STOPPED" && everPlayed && !live && durationMs > 0 && positionNow() > durationMs - 15_000L) {
                    mediaLoaded = false
                    events?.dlnaFinished()
                }
            }
        } catch (_: Exception) {
            if (++pollFailures >= 8) main.post {
                if (active?.id != r.id) return@post
                events?.dlnaError("Lost the connection to the TV.")
                end(stopTv = false)
            }
        }
    }

    private fun transportState(r: Renderer): String =
        tagText(soap(r.avTransportUrl, r.avTransportType, "GetTransportInfo", emptyList()), "CurrentTransportState").orEmpty()

    fun positionNow(): Long {
        if (live) return 0L
        val base = positionMs
        return if (state == "PLAYING") base + (android.os.SystemClock.elapsedRealtime() - positionAt) else base
    }

    fun isPlaying(): Boolean = state == "PLAYING" || state == "TRANSITIONING"

    fun togglePlayback() {
        val r = active ?: return
        val playing = isPlaying()
        state = if (playing) "PAUSED_PLAYBACK" else "PLAYING"
        positionMs = positionNow(); positionAt = android.os.SystemClock.elapsedRealtime()
        control.execute { runCatching {
            if (playing) soap(r.avTransportUrl, r.avTransportType, "Pause", emptyList())
            else soap(r.avTransportUrl, r.avTransportType, "Play", listOf("Speed" to "1"))
        } }
    }

    fun seekTo(ms: Long) {
        val r = active ?: return
        positionMs = ms.coerceAtLeast(0L); positionAt = android.os.SystemClock.elapsedRealtime()
        control.execute { runCatching {
            soap(r.avTransportUrl, r.avTransportType, "Seek", listOf("Unit" to "REL_TIME", "Target" to clock(ms)))
        } }
    }

    fun setVolume(v: Double) {
        val r = active ?: return
        val url = r.renderingUrl ?: return
        val type = r.renderingType ?: return
        volume = v.coerceIn(0.0, 1.0)
        val level = (volume * 100).toInt()
        control.execute { runCatching {
            soap(url, type, "SetVolume", listOf("Channel" to "Master", "DesiredVolume" to level.toString()))
        } }
        publish()
    }

    private fun readVolume() {
        val r = active ?: return
        val url = r.renderingUrl ?: return
        val type = r.renderingType ?: return
        control.execute { runCatching {
            tagText(soap(url, type, "GetVolume", listOf("Channel" to "Master")), "CurrentVolume")?.toIntOrNull()?.let { v ->
                volume = (v / 100.0).coerceIn(0.0, 1.0); main.post { publish() }
            }
        } }
    }

    // ---- UPnP plumbing ----

    private fun soap(url: String, service: String, action: String, args: List<Pair<String, String>>): String {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"$service\">" +
            "<InstanceID>0</InstanceID>" + args.joinToString("") { (k, v) -> "<$k>${esc(v)}</$k>" } +
            "</u:$action></s:Body></s:Envelope>"
        return http("POST", url, body, "\"$service#$action\"") ?: error("$action failed")
    }

    private fun http(method: String, url: String, body: String?, soapAction: String?): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 2_500; c.readTimeout = 5_000; c.requestMethod = method
            c.setRequestProperty("Connection", "close")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                soapAction?.let { c.setRequestProperty("SOAPACTION", it) }
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            if (code !in 200..299) {
                val fault = runCatching { c.errorStream?.bufferedReader()?.readText() }.getOrNull()
                error(tagText(fault, "errorDescription") ?: "HTTP $code")
            }
            return c.inputStream.bufferedReader().use { it.readText().take(256 * 1024) }
        } finally { c.disconnect() }
    }

    private fun tagText(xml: String?, tag: String): String? {
        if (xml == null) return null
        val m = Regex("<(?:[A-Za-z0-9]+:)?$tag(?:\\s[^>]*)?>([^<]*)</", RegexOption.IGNORE_CASE).find(xml) ?: return null
        return m.groupValues[1].trim()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun clock(ms: Long): String {
        val t = (ms / 1000).coerceAtLeast(0)
        return String.format(java.util.Locale.US, "%d:%02d:%02d", t / 3600, (t / 60) % 60, t % 60)
    }

    private fun parseClock(text: String?): Long? {
        val parts = text?.substringBefore('.')?.split(':') ?: return null
        if (parts.size != 3) return null
        val (h, m, s) = parts.map { it.toLongOrNull() ?: return null }
        return ((h * 3600) + (m * 60) + s) * 1000
    }

    /** The type a smart TV should be told for a relay or direct link. */
    fun mimeFor(url: String, live: Boolean): String = when (url.substringBefore('?').substringAfterLast('.', "").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "m3u8", "m3u" -> "application/vnd.apple.mpegurl"
        "mp3" -> "audio/mpeg"
        "ts", "m2ts" -> "video/mp2t"
        else -> if (live) "video/mp2t" else "video/mp4"
    }
}
