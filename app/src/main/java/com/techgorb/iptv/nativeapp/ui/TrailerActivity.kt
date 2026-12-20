package com.techgorb.iptv.nativeapp.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Plays a TMDB trailer (YouTube) inside the app with YouTube's official embedded
 * player, full screen. "Open in YouTube" stays available for videos whose owner
 * blocks embedding.
 */
class TrailerActivity : AppCompatActivity() {
    companion object {
        private const val EXTRA_KEY = "youtube_key"
        private const val EXTRA_TITLE = "title"
        fun open(context: Context, youtubeKey: String, title: String) {
            if (!youtubeKey.matches(Regex("[A-Za-z0-9_-]{6,20}"))) return
            // TV boxes play YouTube in a web page badly (stutters, drops frames): use the
            // YouTube app there, which plays it natively. The in-app player is the fallback.
            if (TvFocus.isTvContextPublic(context)) {
                val watch = Uri.parse("https://www.youtube.com/watch?v=$youtubeKey")
                for (pkg in listOf("com.google.android.youtube.tv", "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv", "com.google.android.youtube")) {
                    if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, watch).setPackage(pkg)) }.isSuccess) return
                }
                if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$youtubeKey"))) }.isSuccess) return
            }
            context.startActivity(Intent(context, TrailerActivity::class.java)
                .putExtra(EXTRA_KEY, youtubeKey).putExtra(EXTRA_TITLE, title))
        }
    }

    private var web: WebView? = null
    private var customView: View? = null
    private lateinit var root: FrameLayout

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra(EXTRA_KEY).orEmpty()
        if (!key.matches(Regex("[A-Za-z0-9_-]{6,20}"))) { finish(); return }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val view = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            webViewClient = object : WebViewClient() {
                // Links inside the player (channel name, "Watch on YouTube") go to YouTube itself.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith("https://www.youtube.com/embed/") || url.startsWith("https://www.youtube-nocookie.com/embed/")) return false
                    openExternally(url); return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    customView = view; root.addView(view, FrameLayout.LayoutParams(-1, -1))
                }
                override fun onHideCustomView() {
                    customView?.let { root.removeView(it) }; customView = null
                }
            }
        }
        web = view
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        root.addView(MobileUi.button(this, "‹") { finish() }.apply {
            setTextColor(Color.WHITE); contentDescription = "Close trailer"
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = MobileUi.dp(this@TrailerActivity, 12).toFloat() }
        }, FrameLayout.LayoutParams(MobileUi.dp(this, 46), MobileUi.dp(this, 44), Gravity.TOP or Gravity.START).apply {
            topMargin = MobileUi.dp(this@TrailerActivity, 14); leftMargin = MobileUi.dp(this@TrailerActivity, 14)
        })
        root.addView(MobileUi.button(this, "Open in YouTube") { openExternally("https://www.youtube.com/watch?v=$key") }.apply {
            setTextColor(Color.WHITE); textSize = 12f
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = MobileUi.dp(this@TrailerActivity, 12).toFloat() }
        }, FrameLayout.LayoutParams(-2, MobileUi.dp(this, 40), Gravity.TOP or Gravity.END).apply {
            topMargin = MobileUi.dp(this@TrailerActivity, 16); rightMargin = MobileUi.dp(this@TrailerActivity, 14)
        })
        setContentView(root)
        val origin = "https://$packageName"
        val html = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>html,body{margin:0;height:100%;background:#000}iframe{position:fixed;inset:0;width:100%;height:100%;border:0}</style></head>
            <body><iframe src="https://www.youtube.com/embed/$key?autoplay=1&playsinline=1&rel=0&modestbranding=1&fs=1&origin=$origin"
            allow="autoplay; encrypted-media; picture-in-picture; fullscreen" allowfullscreen></iframe></body></html>"""
        // YouTube's embedded player needs to know which app embeds it (sent as the page origin).
        view.loadDataWithBaseURL(origin, html, "text/html", "utf-8", null)
    }

    private fun openExternally(url: String) {
        val key = Uri.parse(url).getQueryParameter("v")
        val app = key?.let { Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$it")) }
        runCatching { startActivity(app ?: error("web")) }.recoverCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    @Deprecated("Back press handled for WebView fullscreen")
    override fun onBackPressed() {
        if (customView != null) { web?.webChromeClient?.onHideCustomView(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onPause() { super.onPause(); web?.onPause() }
    override fun onResume() { super.onResume(); web?.onResume() }
    override fun onDestroy() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }
        web = null
        super.onDestroy()
    }
}
