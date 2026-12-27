package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Locale

/** Times shown in the app follow the device's 12 / 24-hour setting, like the corner clock. */
object UiTime {
    fun is24(context: Context): Boolean = runCatching { android.text.format.DateFormat.is24HourFormat(context) }.getOrDefault(true)

    /** "21:30" or "9:30 PM"; [datePart] (e.g. "EEE d MMM ") goes before it. */
    fun format(context: Context, datePart: String = ""): SimpleDateFormat =
        SimpleDateFormat(datePart + if (is24(context)) "HH:mm" else "h:mm a", Locale.getDefault())
}
