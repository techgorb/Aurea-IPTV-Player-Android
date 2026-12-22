package com.techgorb.iptv.nativeapp.ui

import androidx.activity.ComponentActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** Phone app: reads a QR code with the camera (asks for camera permission the first time). */
object QrScanner {
    /** Call in onCreate. The returned function opens the camera; [onText] gets null if cancelled. */
    fun register(activity: ComponentActivity, onText: (String?) -> Unit): () -> Unit {
        val launcher = activity.registerForActivityResult(ScanContract()) { result -> onText(result.contents) }
        return {
            launcher.launch(ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("Point at the QR code on the TV")
                .setBeepEnabled(false)
                .setOrientationLocked(false))
        }
    }
}
