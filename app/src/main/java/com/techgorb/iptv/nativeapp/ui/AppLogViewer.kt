package com.techgorb.iptv.nativeapp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.techgorb.iptv.nativeapp.data.AppLog

/** Settings > App log: view, share/copy and clear the single app-wide log. */
object AppLogViewer {
    fun show(activity: AppCompatActivity) {
        val text = AppLog.read(activity)
        val body = TextView(activity).apply {
            this.text = text.ifBlank { "Nothing has been logged yet.\n\nSource refreshes, playback and downloads will appear here." }
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setTextColor(MobileUi.TEXT)
            setTextIsSelectable(true)
            val p = MobileUi.dp(activity, 14)
            setPadding(p, p / 2, p, p)
        }
        val horizontal = HorizontalScrollView(activity).apply { addView(body) }
        val scroll = ScrollView(activity).apply { addView(horizontal) }
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        // Titles of what you watch are hidden by default; turn on only when sending a log for help.
        val titlesToggle = TextView(activity).apply {
            fun label() = if (AppLog.includeTitles(activity)) "Titles in log: ON · select to hide what you watch"
                else "Titles in log: OFF · select to include them (helps fix TMDB / playback issues)"
            this.text = label(); textSize = 12f; setTextColor(MobileUi.ACCENT)
            val p = MobileUi.dp(activity, 14); setPadding(p, p / 2, p, p / 2)
            setOnClickListener { AppLog.setIncludeTitles(activity, !AppLog.includeTitles(activity)); this.text = label() }
        }
        // One tap copies the whole log, ready to paste into a chat or email.
        val copyButton = MobileUi.button(activity, "Copy log") { copy(activity, text) }
        val box = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(copyButton, android.widget.LinearLayout.LayoutParams(-1, MobileUi.dp(activity, 44)).apply {
                val m = MobileUi.dp(activity, 14); leftMargin = m; rightMargin = m; topMargin = MobileUi.dp(activity, 6)
            })
            addView(titlesToggle)
            addView(scroll, android.widget.LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(activity)
            .setTitle("App log")
            .setView(box)
            .setPositiveButton("Share") { _, _ -> share(activity, text) }
            .setNeutralButton("Clear") { _, _ -> confirmClear(activity) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun copy(context: Context, text: String) {
        if (text.isBlank()) { Toast.makeText(context, "The log is empty", Toast.LENGTH_SHORT).show(); return }
        val clip = context.getSystemService(ClipboardManager::class.java)
        // The newest part if it's very long (the clipboard can't hold unlimited text).
        val copied = runCatching { clip.setPrimaryClip(ClipData.newPlainText("Aurea app log", text.takeLast(200_000))) }.isSuccess
        Toast.makeText(context, if (copied) "Log copied" else "Couldn't copy the log", Toast.LENGTH_SHORT).show()
    }

    private fun share(context: Context, text: String) {
        if (text.isBlank()) { Toast.makeText(context, "The log is empty", Toast.LENGTH_SHORT).show(); return }
        val clip = context.getSystemService(ClipboardManager::class.java)
        runCatching { clip.setPrimaryClip(ClipData.newPlainText("AUREA app log", text)) }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "AUREA app log")
            .putExtra(Intent.EXTRA_TEXT, text.takeLast(200_000))
        runCatching { context.startActivity(Intent.createChooser(send, "Share app log")) }
            .onFailure { Toast.makeText(context, "Log copied to clipboard", Toast.LENGTH_SHORT).show() }
    }

    private fun confirmClear(activity: AppCompatActivity) {
        AlertDialog.Builder(activity)
            .setTitle("Clear the app log?")
            .setPositiveButton("Clear") { _, _ ->
                AppLog.clear(activity)
                Toast.makeText(activity, "App log cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
