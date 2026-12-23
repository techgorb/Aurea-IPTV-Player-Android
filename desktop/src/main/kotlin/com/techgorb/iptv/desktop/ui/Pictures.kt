package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

/**
 * Posters and logos. Each is made as small as its place on the screen and kept like that, in memory and
 * in [folder], so scrolling back is instant and a 4K poster never costs more than its thumbnail.
 * Logins are never sent along: only the picture's own link is used.
 */
class Pictures(private val folder: File) {
    private val client = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
    private val downloads = Semaphore(8)
    private val drawing = Semaphore(maxOf(2, Runtime.getRuntime().availableProcessors() / 2))
    private val failed = ConcurrentHashMap<String, Long>()
    private var bytes = 0L
    private val memory = LinkedHashMap<String, ImageBitmap>(256, 0.75f, true)

    /** At once when it was shown before. */
    fun ready(address: String, width: Int): ImageBitmap? = synchronized(memory) { memory["$width|$address"] }

    /** Null when there is no picture behind the link; it isn't asked for again for ten minutes. */
    suspend fun load(address: String, width: Int): ImageBitmap? {
        ready(address, width)?.let { return it }
        if ('\n' in address) {
            // Several places where it can be: the one that has it is remembered for the whole address.
            for (one in address.lines()) load(one, width)?.let { found -> synchronized(memory) { memory["$width|$address"] = found }; return found }
            return null
        }
        val url = address.trim().toHttpUrlOrNull() ?: return null
        if ((failed[address] ?: 0) > System.currentTimeMillis()) return null
        return try {
            val file = File(folder, name("$width|$address"))
            val saved = withContext(Dispatchers.IO) { if (file.isFile) runCatching { file.readBytes() }.getOrNull() else null }
            val picture = saved?.let { draw(it, width) }?.first ?: downloads.withPermit {
                val (bitmap, clear) = draw(download(url.toString()), width)
                withContext(Dispatchers.IO) { runCatching { save(file, bitmap, clear) } }
                bitmap
            }
            val image = picture.asComposeImageBitmap()
            synchronized(memory) {
                if (memory.put("$width|$address", image) == null) bytes += image.width * image.height * 4L
                val oldest = memory.entries.iterator()
                while (bytes > MEMORY && oldest.hasNext()) { val (key, old) = oldest.next(); if ('\n' !in key) bytes -= old.width * old.height * 4L; oldest.remove() }
            }
            image
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) {
            failed[address] = System.currentTimeMillis() + 600_000
            null
        }
    }

    private suspend fun download(url: String): ByteArray {
        val call = client.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").header("Accept", "image/*").build())
        return suspendCancellableCoroutine { waiting ->
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { waiting.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) = try {
                    val data = response.use {
                        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                        it.body!!.byteStream().readNBytes(LARGEST + 1).also { data -> if (data.isEmpty() || data.size > LARGEST) throw IOException("Not a usable picture") }
                    }
                    waiting.resume(data)
                } catch (error: IOException) { waiting.resumeWithException(error) }
            })
        }
    }

    /** The picture at [width], and whether parts of it are see-through (logos). */
    private suspend fun draw(data: ByteArray, width: Int): Pair<Bitmap, Boolean> = drawing.withPermit { runInterruptible(Dispatchers.Default) {
        org.jetbrains.skia.Image.makeFromEncoded(data).use { image ->
            if (image.width.toLong() * image.height > 50_000_000) throw IOException("The picture is too large")
            val scale = minOf(1f, width / image.width.toFloat())
            val (w, h) = maxOf(1, (image.width * scale).roundToInt()) to (image.height * scale).roundToInt().coerceIn(1, width * 4)
            val bitmap = Bitmap().apply { allocN32Pixels(w, h, false); erase(0) }
            Canvas(bitmap).use { it.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true) }
            bitmap.setImmutable()
            bitmap to !image.isOpaque
        }
    } }

    private fun save(file: File, bitmap: Bitmap, clear: Boolean) {
        val data = org.jetbrains.skia.Image.makeFromBitmap(bitmap).use { it.encodeToData(if (clear) EncodedImageFormat.PNG else EncodedImageFormat.JPEG, 88)?.bytes } ?: return
        folder.mkdirs()
        val part = File.createTempFile("new", null, folder)
        part.writeBytes(data)
        if (!part.renameTo(file)) part.delete()
    }

    /** Removes what was saved longest ago when the folder is large. Called once, after the start. */
    fun tidy() {
        val files = folder.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        files.forEach { total += it.length(); if (total > DISK || it.name.startsWith("new")) it.delete() }
    }

    private fun name(key: String) = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    private companion object { const val MEMORY = 160L * 1024 * 1024; const val DISK = 400L * 1024 * 1024; const val LARGEST = 12 * 1024 * 1024 }
}

/** A poster or logo in a box as wide as [width]. Until it is there, or when there is none: the first letter of [name]. */
@Composable
fun Picture(pictures: Pictures, address: String, name: String, width: Dp, shape: Shape, modifier: Modifier = Modifier, whole: Boolean = false) {
    // A few fixed sizes, so a window dragged a bit wider doesn't ask for everything again.
    val pixels = with(LocalDensity.current) { width.toPx() }.let { ((it / 80).toInt() + 1) * 80 }
    var image by remember(address, pixels) { mutableStateOf(pictures.ready(address, pixels)) }
    if (image == null && address.isNotBlank()) LaunchedEffect(address, pixels) {
        delay(80) // passed by while scrolling fast: not worth a download
        image = pictures.load(address, pixels)
    }
    Box(modifier.clip(shape).background(Colors.PanelAlt), contentAlignment = Alignment.Center) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = if (whole) ContentScale.Fit else ContentScale.Crop) }
            ?: Label(name.firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty(), size = (width.value / 3.2f).sp, color = Colors.PanelRaised, weight = FontWeight.Bold)
    }
}
