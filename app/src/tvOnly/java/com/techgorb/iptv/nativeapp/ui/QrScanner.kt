package com.techgorb.iptv.nativeapp.ui

import androidx.activity.ComponentActivity

/** TV app: TVs receive sources, they don't scan codes. */
object QrScanner {
    @Suppress("UNUSED_PARAMETER")
    fun register(activity: ComponentActivity, onText: (String?) -> Unit): () -> Unit = { onText(null) }
}
