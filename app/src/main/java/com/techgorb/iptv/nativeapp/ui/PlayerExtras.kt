package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** YouTube-style pinch: spread fingers = fill screen, pinch in = fit. */
class PinchZoom(context: Context, private val onZoomIn: () -> Unit, private val onZoomOut: () -> Unit) {
    private var total = 1f
    private var active = false
    private val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { total = 1f; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean { total *= d.scaleFactor; return true }
        override fun onScaleEnd(d: ScaleGestureDetector) {
            if (total > 1.15f) onZoomIn() else if (total < 0.87f) onZoomOut()
        }
    })

    /** Returns true while a two-finger gesture owns the touch stream. */
    fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) active = false
        detector.onTouchEvent(event)
        if (event.pointerCount > 1 || detector.isInProgress) active = true
        val consumed = active
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) active = false
        return consumed
    }
}

/** Netflix/VLC-style sleep timer shared by both players. */
object SleepTimer {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var endsAt = 0L
    private var task: Runnable? = null
    val options = listOf(0, 15, 30, 45, 60, 90)

    fun label(): String {
        val left = endsAt - System.currentTimeMillis()
        return if (task == null || left <= 0) "Off" else "${(left / 60_000L) + 1} min left"
    }

    fun set(minutes: Int, onFire: () -> Unit) {
        task?.let(mainHandler::removeCallbacks); task = null; endsAt = 0L
        if (minutes <= 0) return
        endsAt = System.currentTimeMillis() + minutes * 60_000L
        val r = Runnable { task = null; endsAt = 0L; onFire() }
        task = r
        mainHandler.postDelayed(r, minutes * 60_000L)
    }

    fun cancel() = set(0) {}
}

/** VLC-style touch lock: the screen ignores touches until the lock icon is tapped. */
class TouchLock(private val host: FrameLayout, private val onUnlocked: () -> Unit) {
    private val ctx = host.context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val icon = TextView(ctx).apply {
        text = "Tap to unlock"
        setCompoundDrawablesRelativeWithIntrinsicBounds(
            MobileUi.icon(ctx, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_lock, Color.WHITE).apply { setBounds(0, 0, dp(18), dp(18)) }, null, null, null)
        compoundDrawablePadding = dp(8)
        setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
        val p = dp(14); setPadding(p, p / 2, p, p / 2)
        background = GradientDrawable().apply { setColor(0xCC000000.toInt()); cornerRadius = dp(22).toFloat() }
        setOnClickListener { unlock() }
    }
    private val hideIcon = Runnable { icon.visibility = View.INVISIBLE }
    private val shield = FrameLayout(ctx).apply {
        isClickable = true
        setOnClickListener { icon.visibility = View.VISIBLE; mainHandler.removeCallbacks(hideIcon); mainHandler.postDelayed(hideIcon, 2_500L) }
        addView(icon, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(36) })
    }
    var locked = false; private set

    fun lock() {
        if (shield.parent == null) host.addView(shield, FrameLayout.LayoutParams(-1, -1))
        shield.visibility = View.VISIBLE; shield.bringToFront(); locked = true
        icon.visibility = View.VISIBLE; mainHandler.postDelayed(hideIcon, 2_500L)
    }

    fun unlock() { shield.visibility = View.GONE; locked = false; onUnlocked() }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()
}

/** Volume boost for quiet streams. Media3: LoudnessEnhancer on the audio session; VLC: volume up to 200 %. */
object VolumeBoost {
    val levels = listOf(0, 50, 100)
    var level = 0
        private set
    private var enhancer: android.media.audiofx.LoudnessEnhancer? = null
    private var session = 0

    fun label(): String = if (level == 0) "Off" else "+$level %"

    fun applyToSession(audioSessionId: Int, newLevel: Int = level) {
        level = newLevel
        runCatching {
            if (audioSessionId <= 0) return
            if (enhancer == null || session != audioSessionId) {
                runCatching { enhancer?.release() }
                enhancer = android.media.audiofx.LoudnessEnhancer(audioSessionId); session = audioSessionId
            }
            // +50 % ≈ +6 dB, +100 % ≈ +10 dB (millibels).
            val gain = when (level) { 50 -> 600; 100 -> 1000; else -> 0 }
            enhancer?.setTargetGain(gain)
            enhancer?.enabled = gain > 0
        }
    }

    fun vlcVolume(newLevel: Int = level): Int { level = newLevel; return 100 + level }

    fun release() { runCatching { enhancer?.release() }; enhancer = null; session = 0 }
}

/** Saves the current video frame to Pictures/AUREA (not possible for DRM-protected streams). */
object FrameGrab {
    fun capture(activity: android.app.Activity, surface: android.view.View?, onDone: (Boolean) -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 24 || surface == null || surface.width <= 0 || surface.height <= 0) { onDone(false); return }
        val bitmap = android.graphics.Bitmap.createBitmap(surface.width, surface.height, android.graphics.Bitmap.Config.ARGB_8888)
        val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val finish: (Int) -> Unit = { result ->
            if (result != android.view.PixelCopy.SUCCESS) onDone(false) else Thread {
                val ok = runCatching { save(activity, bitmap) }.getOrDefault(false)
                mainHandler.post { onDone(ok) }
            }.start()
        }
        runCatching {
            when (surface) {
                is android.view.SurfaceView -> android.view.PixelCopy.request(surface, bitmap, { finish(it) }, mainHandler)
                is android.view.TextureView -> { val b = surface.getBitmap(bitmap); finish(if (b != null) android.view.PixelCopy.SUCCESS else -1) }
                else -> onDone(false)
            }
        }.onFailure { onDone(false) }
    }

    private fun save(context: android.content.Context, bitmap: android.graphics.Bitmap): Boolean {
        val name = "AUREA_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".jpg"
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AUREA")
            }
            val uri = context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) } ?: return false
            return true
        }
        val dir = java.io.File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "AUREA").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, name)).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
        return true
    }

    /** Finds the first SurfaceView/TextureView inside a player layout. */
    fun findSurface(root: android.view.View?): android.view.View? {
        if (root == null) return null
        if (root is android.view.SurfaceView || root is android.view.TextureView) return root
        if (root is android.view.ViewGroup) for (i in 0 until root.childCount) findSurface(root.getChildAt(i))?.let { return it }
        return null
    }
}
