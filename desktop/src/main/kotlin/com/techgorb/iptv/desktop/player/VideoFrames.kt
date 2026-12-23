package com.techgorb.iptv.desktop.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Pointer
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

/** The picture as the viewer likes it; 1 = as it was made. */
data class Look(val brightness: Float = 1f, val contrast: Float = 1f, val colour: Float = 1f, val gamma: Float = 1f)

/** The size of the picture; [aspect] already counts pixels that aren't square, as many TV channels have. */
data class Picture(val width: Int, val height: Int, val aspect: Float, val tenBit: Boolean = false)

/**
 * The newest picture from VLC. VLC decodes (on the graphics card when it can) and hands over brightness
 * and colour as separate layers; turning them into the colours on screen is done by the graphics card
 * while drawing, together with the scaling.
 */
class VideoFrames(private val onError: (Throwable) -> Unit = {}) {
    // The drawing library is needed here before the first window may have loaded it.
    init { org.jetbrains.skiko.Library.load() }

    /** Goes up with every picture; reading it while drawing redraws the video and nothing else. */
    var count by mutableLongStateOf(0L); private set
    /** Null when there is no video. */
    var picture by mutableStateOf<Picture?>(null); private set

    private class Layers(val images: List<Image>, val format: Format)
    private class Format(val width: Int, val height: Int, val tenBit: Boolean, val fullRange: Boolean) {
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        // Rows start at a multiple of 64 bytes, which VLC copies fastest.
        val pitch = (width * bytes + 63) / 64 * 64
        val chromaPitch = (chromaWidth * bytes + 63) / 64 * 64
        val bytes get() = if (tenBit) 2 else 1
        val ySize = pitch.toLong() * (height + 32)
        val chromaSize = chromaPitch.toLong() * (chromaHeight + 16)
    }

    private val lock = Any()
    private var layers: Layers? = null
    private val compare by lazy { com.sun.jna.Function.getFunction(if (com.sun.jna.Platform.isWindows()) "msvcrt" else "c", "memcmp") }

    /** Receives the pictures of one title; a title that was closed can't draw over the next one. */
    internal inner class Receiver(private val realSize: () -> Pair<Int, Int>?) {
        private var format: Format? = null
        /** The picture VLC is writing now. */
        private var writing: Data? = null
        /** The picture on screen, to notice when VLC sends the same one again: it does so all the time while paused. */
        private var shown: Data? = null
        @Volatile var active = true
        private var failed = false

        // Kept here: VLC only holds the addresses of these functions.
        val setup = LibVlc.FormatCallback { _, chroma, width, height, pitches, lines ->
            val kind = String(chroma.getByteArray(0, 4), Charsets.ISO_8859_1)
            val tenBit = kind in TEN_BIT
            val target = if (tenBit) "I0AL" else if (kind == "J420") "J420" else "I420"
            chroma.write(0, target.toByteArray(Charsets.ISO_8859_1), 0, 4)
            // VLC suggests a slightly bigger picture than there is (1090 lines instead of 1080), which would blur it.
            realSize()?.let { (w, h) -> if (width.getInt(0) - w in 1..64 || height.getInt(0) - h in 1..64) { width.setInt(0, w); height.setInt(0, h) } }
            val f = Format(width.getInt(0), height.getInt(0), tenBit, kind == "J420")
            format = f
            shown?.close(); shown = null
            intArrayOf(f.pitch, f.chromaPitch, f.chromaPitch).forEachIndexed { i, value -> pitches.setInt(i * 4L, value) }
            intArrayOf(f.height, f.chromaHeight, f.chromaHeight).forEachIndexed { i, value -> lines.setInt(i * 4L, value) }
            1
        }
        val lock = LibVlc.LockCallback { _, planes ->
            val f = format!!
            // VLC writes each picture into memory of its own. The images share it, and it goes away with the last one that uses it:
            // the window can still be drawing a picture when VLC is already closing.
            val room = Data.makeUninitialized((f.ySize + 2 * f.chromaSize + 64).toInt())
            writing?.close(); writing = room
            val start = Pointer(room.writableData() + offset(room))
            planes.setPointer(0, start)
            planes.setPointer(POINTER, start.share(f.ySize))
            planes.setPointer(2 * POINTER, start.share(f.ySize + f.chromaSize))
            null
        }
        val unlock = LibVlc.UnlockCallback { _, _, _ -> if (active) try { take() } catch (error: Throwable) { if (!failed) onError(error); failed = true } }

        /** VLC copies fastest to addresses that are a multiple of 64. */
        private fun offset(room: Data) = (64 - room.writableData() % 64) % 64

        /** Every eighth row is enough to see a change, also of a subtitle; a moving picture differs at the first ones. */
        private fun same(a: Data, b: Data, f: Format): Boolean {
            val (first, second) = listOf(a, b).map { Pointer(it.writableData() + offset(it)) }
            fun rows(from: Long, height: Int, pitch: Int, width: Int) = (4 until height step 8).all { row ->
                compare.invokeInt(arrayOf(first.share(from + row.toLong() * pitch), second.share(from + row.toLong() * pitch), width.toLong())) == 0
            }
            return rows(0, f.height, f.pitch, f.width * f.bytes) && (0..1).all { rows(f.ySize + it * f.chromaSize, f.chromaHeight, f.chromaPitch, f.chromaWidth * f.bytes) }
        }

        /** Shows the picture that VLC has just finished. */
        private fun take() {
            val f = format ?: return
            val room = writing ?: return
            writing = null
            // Skiko 0.9 numbers its formats one too low from here on: this name is really "A16_UNORM", one 16-bit value.
            val type = if (f.tenBit) ColorType.R16G16_UNORM else ColorType.ALPHA_8
            if (shown?.let { same(it, room, f) } == true) return room.close()
            var at = offset(room)
            fun layer(width: Int, height: Int, pitch: Int, size: Long) = room.makeSubset(at.toInt(), pitch * height).use {
                at += size
                Image.makeRaster(ImageInfo(width, height, type, ColorAlphaType.PREMUL), it, pitch)
            }
            val next = run {
                Layers(listOf(
                    layer(f.width, f.height, f.pitch, f.ySize),
                    layer(f.chromaWidth, f.chromaHeight, f.chromaPitch, f.chromaSize),
                    layer(f.chromaWidth, f.chromaHeight, f.chromaPitch, f.chromaSize),
                ), f)
            }
            synchronized(this@VideoFrames.lock) {
                if (!active) { room.close(); return next.images.forEach { it.close() } }
                shown?.close(); shown = room
                layers?.images?.forEach { it.close() }
                layers = next
            }
            if (picture?.let { it.width == f.width && it.height == f.height && it.tenBit == f.tenBit } != true)
                picture = Picture(f.width, f.height, f.width.toFloat() / f.height, f.tenBit)
            count++
        }
    }

    internal fun setAspect(aspect: Float) { picture?.let { if (kotlin.math.abs(it.aspect - aspect) > 0.005f) picture = it.copy(aspect = aspect) } }

    /** The last picture stays until the next title's first one, unless the video is over. */
    fun clear() {
        synchronized(lock) { layers?.images?.forEach { it.close() }; layers = null }
        picture = null
        count++
    }

    /** Draws the part [from] of the picture (0..1) into [to]. */
    fun draw(canvas: org.jetbrains.skia.Canvas, to: Rect, from: Rect = Rect(0f, 0f, 1f, 1f), hdr: Boolean = false, look: Look = Look()) = synchronized(lock) {
        val current = layers ?: return
        val f = current.format
        fun child(image: Image): org.jetbrains.skia.Shader {
            val scaleX = to.width / ((from.right - from.left) * image.width)
            val scaleY = to.height / ((from.bottom - from.top) * image.height)
            return image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR,
                Matrix33(scaleX, 0f, to.left - from.left * image.width * scaleX, 0f, scaleY, to.top - from.top * image.height * scaleY, 0f, 0f, 1f))
        }
        val shaders = current.images.map(::child)
        RuntimeShaderBuilder(effect).use { builder ->
            listOf("y", "u", "v").zip(shaders).forEach { (name, shader) -> builder.child(name, shader) }
            // 10-bit brightness sits in the low bits of 16.
            builder.uniform("scale", if (f.tenBit) 65535f / 1023f else 1f)
            val wide = f.tenBit && (hdr || f.width > 2048)
            val (kr, kb) = if (wide) 0.2627f to 0.0593f else if (f.height > 576 || f.width > 1024) 0.2126f to 0.0722f else 0.299f to 0.114f
            builder.uniform("range", if (f.fullRange) 0f else 16f / 255f, if (f.fullRange) 1f else 255f / 219f, if (f.fullRange) 1f else 255f / 224f)
            builder.uniform("matrix", 2 * (1 - kr), 2 * kb * (1 - kb) / (1 - kr - kb), 2 * kr * (1 - kr) / (1 - kr - kb), 2 * (1 - kb))
            builder.uniform("hdr", if (hdr) 1f else 0f)
            builder.uniform("look", look.brightness, look.contrast, look.colour, look.gamma)
            builder.makeShader().use { shader -> Paint().use { paint -> paint.shader = shader; canvas.drawRect(to, paint) } }
        }
        shaders.forEach { it.close() }
    }

    /** The picture on screen in its real size, for a screenshot. */
    fun screenshot(hdr: Boolean): Image? {
        val now = picture ?: return null
        val width = (now.height * now.aspect).toInt().coerceAtLeast(1)
        return Surface.makeRasterN32Premul(width, now.height).use { surface ->
            draw(surface.canvas, Rect.makeWH(width.toFloat(), now.height.toFloat()), hdr = hdr)
            surface.makeImageSnapshot()
        }
    }

    private companion object {
        val POINTER = com.sun.jna.Native.POINTER_SIZE.toLong()
        /** Formats with more than 8 bits, from the graphics card (DX10, DXA0) or the processor. */
        val TEN_BIT = setOf("DX10", "DXA0", "P010", "I0AL", "I0AB", "I2AL", "I2AB", "I4AL", "I4AB", "I09L", "I29L", "I49L", "I0CL", "I2CL", "I4CL")

        val effect: RuntimeEffect by lazy {
            RuntimeEffect.makeForShader("""
                uniform shader y; uniform shader u; uniform shader v;
                uniform float scale; uniform float3 range; uniform float4 matrix; uniform float hdr; uniform float4 look;
                float3 toLight(float3 c) { // the HDR10 curve; 1 = 10,000 nits
                    float3 p = pow(max(c, 0.0), float3(1.0 / 78.84375));
                    return pow(max(p - 0.8359375, 0.0) / (18.8515625 - 18.6875 * p), float3(1.0 / 0.1593017578125));
                }
                half4 main(float2 at) {
                    float l = (y.eval(at).a * scale - range.x) * range.y;
                    float cb = (u.eval(at).a * scale - 0.50196) * range.z;
                    float cr = (v.eval(at).a * scale - 0.50196) * range.z;
                    float3 c = float3(l + matrix.x * cr, l - matrix.y * cb - matrix.z * cr, l + matrix.w * cb);
                    if (hdr > 0.5) {
                        float3 light = toLight(clamp(c, 0.0, 1.0)) * (10000.0 / 203.0);
                        light = float3(1.6605 * light.r - 0.5876 * light.g - 0.0728 * light.b,
                                       -0.1246 * light.r + 1.1329 * light.g - 0.0083 * light.b,
                                       -0.0182 * light.r - 0.1006 * light.g + 1.1187 * light.b);
                        light = max(light, 0.0);
                        float peak = max(max(light.r, light.g), max(light.b, 0.0001));
                        light *= (1.0 + peak / 25.0) / (1.0 + peak); // bright parts are eased down to what a screen can show
                        c = pow(light * 1.35, float3(1.0 / 2.2));
                    }
                    c = clamp(c, 0.0, 1.0);
                    if (look != float4(1.0)) {
                        c = (c - 0.5) * look.y + 0.5 + (look.x - 1.0) * 0.5;
                        c = mix(float3(dot(c, float3(0.2126, 0.7152, 0.0722))), c, look.z);
                        c = pow(clamp(c, 0.0, 1.0), float3(1.0 / look.w));
                    }
                    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
                }
            """.trimIndent())
        }
    }
}
