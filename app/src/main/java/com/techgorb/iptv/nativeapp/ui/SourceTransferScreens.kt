package com.techgorb.iptv.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Send sources to TV" (phone) and "Receive from phone" (TV). */
object SourceTransferScreens {

    /** A black-on-white QR code, rendered off the main thread by the caller. */
    fun qrBitmap(content: String): Bitmap? = runCatching {
        val hints = mapOf(com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
            com.google.zxing.EncodeHintType.CHARACTER_SET to "UTF-8", com.google.zxing.EncodeHintType.MARGIN to 2)
        val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(content, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, hints)
        val w = matrix.width; val h = matrix.height
        val pixels = IntArray(w * h) { i -> if (matrix.get(i % w, i / w)) Color.BLACK else Color.WHITE }
        Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }.getOrNull()

    // ---------------- TV ----------------

    /** Shows the QR code and waits for the phone. [onAdded] runs on the main thread after sources were saved. */
    fun showReceive(activity: AppCompatActivity, onAdded: () -> Unit = {}) {
        activity.lifecycleScope.launch {
            val receiver = withContext(Dispatchers.IO) { runCatching { SourceTransfer.listen() }.getOrNull() }
            if (receiver == null) {
                TvAlertBuilder(activity).setTitle("Not connected to a network")
                    .setMessage("Connect this TV to your Wi-Fi or a network cable, then try again.")
                    .setPositiveButton("OK", null).show()
                return@launch
            }
            val offer = receiver.offer
            // Stop listening the moment this screen goes away, not when the code expires.
            activity.lifecycle.addObserver(object : androidx.lifecycle.LifecycleEventObserver {
                override fun onStateChanged(source: androidx.lifecycle.LifecycleOwner, event: androidx.lifecycle.Lifecycle.Event) {
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_DESTROY) receiver.close()
                }
            })
            val bitmap = withContext(Dispatchers.Default) { qrBitmap(offer.qrText) }
            if (activity.isFinishing || activity.isDestroyed) { receiver.close(); return@launch }
            val size = (minOf(activity.resources.displayMetrics.widthPixels, activity.resources.displayMetrics.heightPixels) * 0.46f).toInt()
            val status = MobileUi.text(activity, "Waiting for your phone…", 13f, true).apply {
                gravity = Gravity.CENTER; setTextColor(MobileUi.ACCENT_STRONG)
            }
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                val p = MobileUi.dp(activity, 16); setPadding(p, 0, p, p)
                addView(MobileUi.text(activity,
                    "On your phone, open Aurea → Settings → Send sources to TV, then scan this code. " +
                        "Both must be on the same Wi-Fi. Logins are encrypted and never leave your home network.", 12.5f).apply {
                    setTextColor(MobileUi.MUTED); gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = MobileUi.dp(activity, 12) })
                if (bitmap != null) addView(ImageView(activity).apply {
                    setImageBitmap(Bitmap.createScaledBitmap(bitmap, size, size, false))
                    setBackgroundColor(Color.WHITE)
                    val p = MobileUi.dp(activity, 6); setPadding(p, p, p, p)
                    contentDescription = "QR code for your phone"
                }, LinearLayout.LayoutParams(size, size))
                addView(MobileUi.text(activity, "No camera? Type these on the phone:", 11.5f).apply {
                    setTextColor(MobileUi.MUTED); gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(activity, 12) })
                addView(MobileUi.text(activity, "TV address  ${offer.address}", 15f, true).apply {
                    gravity = Gravity.CENTER; contentDescription = "TV address ${offer.address}"
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(activity, 4) })
                addView(MobileUi.text(activity, "Code  ${offer.shownCode}", 15f, true).apply {
                    gravity = Gravity.CENTER; contentDescription = "Code ${offer.shownCode}"
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(activity, 2) })
                addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(activity, 12) })
            }
            val dialog = androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("Receive sources from your phone")
                .setView(ScrollView(activity).apply { addView(box) })
                .setNegativeButton("Cancel", null)
                .create()
            dialog.setOnDismissListener { receiver.close() }
            dialog.show()
            val result = withContext(Dispatchers.IO) {
                runCatching { SourceTransfer.receiveAndSave(activity, receiver) }.getOrNull()
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (result == null) {
                if (dialog.isShowing) {
                    status.text = "The code expired or was typed wrong too often. Close and open this again."
                    status.setTextColor(MobileUi.DANGER)
                }
                return@launch
            }
            if (dialog.isShowing) dialog.dismiss()
            val message = when {
                result.added == 0 -> "These sources are already on this TV."
                result.added == 1 -> "1 source added. Its channels and films are loading now."
                else -> "${result.added} sources added. Their channels and films are loading now."
            }
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
            onAdded()
        }
    }

    // ---------------- phone ----------------

    /** Chosen on the phone before the camera opens; kept while the scanner is in front. */
    private var pending: List<Source> = emptyList()

    /** Step 1: pick the sources, then scan or type the TV's code. [scan] opens the camera. */
    fun startSend(activity: AppCompatActivity, scan: () -> Unit) {
        activity.lifecycleScope.launch {
            val all = withContext(Dispatchers.IO) {
                runCatching { CatalogDatabase(activity.applicationContext).use { it.sources() } }.getOrDefault(emptyList())
            }
            val sendable = all.filter(SourceTransfer::canSend)
            if (sendable.isEmpty()) {
                TvAlertBuilder(activity).setTitle("Nothing to send")
                    .setMessage(if (all.isEmpty()) "Add a source on this phone first." else
                        "Playlist files saved on this phone can't be sent. Add them on the TV from a link instead.")
                    .setPositiveButton("OK", null).show()
                return@launch
            }
            val checked = BooleanArray(sendable.size) { true }
            TvAlertBuilder(activity).setTitle("Send which sources?")
                .setMultiChoiceItems(sendable.map { "${it.name} · ${typeName(it)}" }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                .setPositiveButton("Scan TV code") { _, _ ->
                    pending = sendable.filterIndexed { i, _ -> checked[i] }
                    if (pending.isEmpty()) Toast.makeText(activity, "Choose at least one source", Toast.LENGTH_SHORT).show()
                    else scan()
                }
                .setNeutralButton("Type code") { _, _ ->
                    pending = sendable.filterIndexed { i, _ -> checked[i] }
                    if (pending.isEmpty()) Toast.makeText(activity, "Choose at least one source", Toast.LENGTH_SHORT).show()
                    else typeCode(activity)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun typeName(source: Source) = when (source.type.name) {
        "STALKER" -> "Stalker"; "XTREAM" -> "Xtream"; else -> "M3U"
    }

    /** Step 2 (camera): the text read from the QR code, or null when the scan was cancelled. */
    fun onScanned(activity: AppCompatActivity, text: String?) {
        if (text == null) return
        val offer = SourceTransfer.parseQr(text)
        if (offer == null) {
            Toast.makeText(activity, "That isn't an Aurea TV code. Open Settings → Receive from phone on the TV.", Toast.LENGTH_LONG).show()
            return
        }
        send(activity, offer)
    }

    private fun typeCode(activity: AppCompatActivity) {
        val address = EditText(activity).apply {
            hint = "TV address, e.g. 192.168.1.20:41234"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        val code = EditText(activity).apply {
            hint = "Code, e.g. AB2CD-EF3GH"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = MobileUi.dp(activity, 18); setPadding(p, MobileUi.dp(activity, 6), p, 0)
            addView(address); addView(code)
        }
        TvAlertBuilder(activity).setTitle("Type what the TV shows").setView(box)
            .setPositiveButton("Send") { _, _ ->
                val offer = SourceTransfer.parseTyped(address.text.toString(), code.text.toString())
                if (offer == null) Toast.makeText(activity, "Check the address and the 10-letter code", Toast.LENGTH_LONG).show()
                else send(activity, offer)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun send(activity: AppCompatActivity, offer: SourceTransfer.Offer) {
        val chosen = pending
        if (chosen.isEmpty()) return
        Toast.makeText(activity, "Sending to the TV…", Toast.LENGTH_SHORT).show()
        activity.lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching { SourceTransfer.send(offer, chosen) }.exceptionOrNull()
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (error == null) {
                pending = emptyList()
                com.techgorb.iptv.nativeapp.data.AppLog.record(activity, "SOURCE", "SOURCES_SENT_TO_TV", "count=${chosen.size}")
                TvAlertBuilder(activity).setTitle("Sent")
                    .setMessage("${chosen.size} ${if (chosen.size == 1) "source is" else "sources are"} on the TV now. It loads the channels and films by itself.")
                    .setPositiveButton("OK", null).show()
            } else {
                TvAlertBuilder(activity).setTitle("Couldn't send")
                    .setMessage(UserError.text(error, "Something went wrong. Try again."))
                    .setPositiveButton("OK", null).show()
            }
        }
    }
}
