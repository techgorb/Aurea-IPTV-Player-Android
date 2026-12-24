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
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings > App log: view, send to GitHub, share/copy and clear the single app-wide log. */
object AppLogViewer {
    fun show(activity: AppCompatActivity) {
        val text = AppLog.read(activity)
        val body = TextView(activity).apply {
            this.text = text.ifBlank { "Nothing has been logged yet.\n\nSource refreshes, playback and downloads will appear here." }
            typeface = Typeface.MONOSPACE
            textSize = 10.5f
            setTextColor(MobileUi.TEXT)
            // TV: selectable text would take Up / Down as a text cursor and trap the remote;
            // there the whole log scrolls instead (Down at its end goes on to the buttons).
            val tv = TvFocus.isTvContextPublic(activity)
            setTextIsSelectable(!tv)
            val p = MobileUi.dp(activity, 14)
            setPadding(p, p / 2, p, p)
        }
        val horizontal = HorizontalScrollView(activity).apply { addView(body); isFocusable = false; setTag(com.techgorb.iptv.nativeapp.R.id.tv_keep_clip, true) }
        val scroll = ScrollView(activity).apply {
            addView(horizontal)
            if (TvFocus.isTvContextPublic(activity)) isFocusable = true
            // The log is its own dark box, clearly apart from the buttons above it.
            if (TvFocus.isTvContextPublic(activity)) background = MobileUi.card(activity, 12)
            clipToOutline = true
        }
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        // Titles of what you watch are hidden by default; turn on only when sending a log for help.
        val titlesToggle = TextView(activity).apply {
            fun label() = if (AppLog.includeTitles(activity)) "Titles in log: ON · select to hide"
                else "Titles in log: OFF · select to include (helps fix TMDB / playback)"
            this.text = label(); textSize = 11.5f; setTextColor(MobileUi.ACCENT); maxLines = 1
            val p = MobileUi.dp(activity, 14); setPadding(p, p / 3, p, p / 3)
            setOnClickListener { AppLog.setIncludeTitles(activity, !AppLog.includeTitles(activity)); this.text = label() }
            isFocusable = true   // TV: reachable with the remote
            background = MobileUi.card(activity, 10).takeIf { TvFocus.isTvContextPublic(activity) }
        }
        // One tap copies the whole log, ready to paste into a chat or email.
        val copyButton = MobileUi.button(activity, "Copy log") { copy(activity, text) }
        // TV: a QR code to scan with a phone, then send on by WhatsApp, email, …
        val qrButton = MobileUi.button(activity, "QR code for phone") { showQr(activity) }
        // Straight to the developer's private GitHub repository (no phone needed on a TV).
        val sendButton = MobileUi.primaryButton(activity, "Send to developer") { sendFlow(activity) }
        val box = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            // One compact row of actions, so the log itself gets the room.
            val actions = android.widget.LinearLayout(activity).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                val m = MobileUi.dp(activity, 14); setPadding(m, MobileUi.dp(activity, 4), m, 0)
            }
            listOf(sendButton to 1.3f, copyButton to 1f, qrButton to 1f).forEachIndexed { i, (button, weight) ->
                button.textSize = 12.5f; button.maxLines = 1
                actions.addView(button, android.widget.LinearLayout.LayoutParams(0, MobileUi.dp(activity, 40), weight).apply {
                    if (i > 0) marginStart = MobileUi.dp(activity, 8)
                })
            }
            addView(actions, android.widget.LinearLayout.LayoutParams(-1, -2))
            addView(titlesToggle, android.widget.LinearLayout.LayoutParams(-1, -2).apply { val m = MobileUi.dp(activity, 14); leftMargin = m; rightMargin = m; topMargin = MobileUi.dp(activity, 8) })
            // The last crash, in full and wrapped, so it can be read (or photographed) on a TV.
            text.lineSequence().lastOrNull { it.contains("APP_CRASHED") }?.let { crash ->
                addView(TextView(activity).apply {
                    this.text = "Last crash:\n" + crash.trim()
                    textSize = 11f; setTextColor(0xFFFF8A80.toInt()); setTextIsSelectable(false)
                    val p = MobileUi.dp(activity, 14); setPadding(p, p / 2, p, p / 2)
                })
            }
            // TV: the log is a box of its own height; Down / Page keys scroll it, and Up goes
            // straight back to the buttons instead of scrolling line by line to the top.
            if (TvFocus.isTvContextPublic(activity)) {
                addView(scroll, android.widget.LinearLayout.LayoutParams(-1, (activity.resources.displayMetrics.heightPixels * 0.52f).toInt()).apply {
                    val m = MobileUi.dp(activity, 14); leftMargin = m; rightMargin = m; topMargin = MobileUi.dp(activity, 4)
                })
                scroll.setOnKeyListener { _, code, event ->
                    if (code == android.view.KeyEvent.KEYCODE_DPAD_UP && event.action == android.view.KeyEvent.ACTION_DOWN) {
                        titlesToggle.requestFocus(); true
                    } else false
                }
                // Opens on "Send to developer", not on the log.
                sendButton.post { sendButton.requestFocus() }
            } else addView(scroll, android.widget.LinearLayout.LayoutParams(-1, -2))
        }
        TvAlertBuilder(activity)
            .setTitle("App log")
            .setView(box)
            .setPositiveButton("Share") { _, _ -> share(activity, text) }
            .setNeutralButton("Clear") { _, _ -> confirmClear(activity) }
            .setNegativeButton("Close", null)
            .show()
    }

    /** The cleaned report as a QR code: the phone's camera opens it as text, ready to send. */
    private fun showQr(activity: AppCompatActivity) {
        activity.lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.Default) {
                runCatching {
                    val content = com.techgorb.iptv.nativeapp.data.LogUpload.qrText(activity)
                    val hints = mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.L,
                        com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8", com.google.zxing.EncodeHintType.MARGIN to 2)
                    val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(content, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, hints)
                    val w = matrix.width; val h = matrix.height
                    val pixels = IntArray(w * h) { i -> if (matrix.get(i % w, i / w)) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
                    android.graphics.Bitmap.createBitmap(pixels, w, h, android.graphics.Bitmap.Config.ARGB_8888)
                }.getOrNull()
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (bitmap == null) { Toast.makeText(activity, "Couldn't make the QR code", Toast.LENGTH_SHORT).show(); return@launch }
            val size = (minOf(activity.resources.displayMetrics.widthPixels, activity.resources.displayMetrics.heightPixels) * 0.72f).toInt()
            val image = android.widget.ImageView(activity).apply {
                setImageBitmap(android.graphics.Bitmap.createScaledBitmap(bitmap, size, size, false))
                setBackgroundColor(android.graphics.Color.WHITE)
                val p = MobileUi.dp(activity, 8); setPadding(p, p, p, p)
            }
            val box = android.widget.LinearLayout(activity).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                val p = MobileUi.dp(activity, 16); setPadding(p, 0, p, p)
                addView(MobileUi.text(activity, "Point your phone's camera at this code, open the text it finds, then send it on (WhatsApp, email…). Passwords, tokens, MAC and server addresses are removed.", 12f).apply {
                    setTextColor(MobileUi.MUTED)
                }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = MobileUi.dp(activity, 10) })
                addView(image, android.widget.LinearLayout.LayoutParams(size, size))
            }
            // A plain centred dialog (not the side panel): the code needs the room.
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("App log as a QR code")
                .setView(android.widget.ScrollView(activity).apply { addView(box) })
                .setPositiveButton("Close", null)
                .show()
        }
    }

    /** Ask what happened, then send; the first time, set up the repository and token. */
    private fun sendFlow(activity: AppCompatActivity) {
        if (!com.techgorb.iptv.nativeapp.data.LogUpload.configured(activity)) { setup(activity) { sendFlow(activity) }; return }
        val note = MobileUi.input(activity, "What happened? (optional)").apply { setSingleLine(false); maxLines = 4 }
        TvAlertBuilder(activity)
            .setTitle("Send the app log")
            .setMessage("Goes to ${com.techgorb.iptv.nativeapp.data.LogUpload.repo(activity)} on GitHub. Passwords, tokens, MAC addresses and server addresses are removed first; providers appear by their source name.")
            .setView(android.widget.FrameLayout(activity).apply {
                val p = MobileUi.dp(activity, 20); setPadding(p, 0, p, 0); addView(note)
            })
            .setPositiveButton("Send") { _, _ -> send(activity, note.text?.toString().orEmpty()) }
            .setNeutralButton("GitHub settings") { _, _ -> setup(activity) { sendFlow(activity) } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun send(activity: AppCompatActivity, note: String) {
        Toast.makeText(activity, "Sending the log…", Toast.LENGTH_SHORT).show()
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { com.techgorb.iptv.nativeapp.data.LogUpload.send(activity, note) } }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            result.onSuccess { url ->
                TvAlertBuilder(activity).setTitle("Log sent")
                    .setMessage("Saved in your GitHub repository" + (if (url.isNotBlank()) ":\n$url" else ".") + "\n\nYou can now just say “log sent”.")
                    .setPositiveButton("OK", null).show()
            }.onFailure { error ->
                TvAlertBuilder(activity).setTitle("Couldn't send the log")
                    .setMessage(error.message ?: "Check the internet connection and try again.")
                    .setPositiveButton("GitHub settings") { _, _ -> setup(activity) { sendFlow(activity) } }
                    .setNegativeButton("Close", null).show()
            }
        }
    }

    /** One-time setup: repository ("owner/name") and a token limited to that repository's issues. */
    private fun setup(activity: AppCompatActivity, then: () -> Unit) {
        val upload = com.techgorb.iptv.nativeapp.data.LogUpload
        val repo = MobileUi.input(activity, "owner/aurea-logs").apply { setText(upload.repo(activity)); setSingleLine(true) }
        val token = MobileUi.input(activity, if (upload.configured(activity)) "Token saved · type to replace" else "github_pat_…").apply {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val show = MobileUi.button(activity, "Show token") { }
        var tokenHidden = true
        show.setOnClickListener {
            val hidden = tokenHidden
            tokenHidden = !tokenHidden
            token.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                (if (hidden) android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
            token.setSelection(token.text?.length ?: 0)
            show.text = if (hidden) "Hide token" else "Show token"
        }
        val box = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val p = MobileUi.dp(activity, 20); setPadding(p, 0, p, 0)
            addView(MobileUi.text(activity, "Private repository", 12f, true))
            addView(repo)
            addView(MobileUi.text(activity, "Fine-grained token: only this repository, Issues: Read and write. On a TV, the Google TV app on your phone can paste it.", 11.5f).apply {
                setTextColor(MobileUi.MUTED)
            }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(activity, 12) })
            addView(token)
            addView(show, android.widget.LinearLayout.LayoutParams(-2, MobileUi.dp(activity, 40)).apply { topMargin = MobileUi.dp(activity, 6) })
        }
        TvAlertBuilder(activity)
            .setTitle("Send logs to GitHub")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val r = repo.text?.toString().orEmpty()
                if (!upload.validRepo(r)) { Toast.makeText(activity, "Enter the repository as owner/name", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                val t = token.text?.toString().orEmpty()
                if (t.isBlank() && !upload.configured(activity)) { Toast.makeText(activity, "Enter the token", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                upload.save(activity, r, t)
                then()
            }
            .setNeutralButton("Forget") { _, _ -> upload.forget(activity); Toast.makeText(activity, "GitHub settings removed", Toast.LENGTH_SHORT).show() }
            .setNegativeButton("Cancel", null)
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
        TvAlertBuilder(activity)
            .setTitle("Clear the app log?")
            .setPositiveButton("Clear") { _, _ ->
                AppLog.clear(activity)
                Toast.makeText(activity, "App log cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
