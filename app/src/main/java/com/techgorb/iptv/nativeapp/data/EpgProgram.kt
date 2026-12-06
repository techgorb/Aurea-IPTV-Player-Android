package com.techgorb.iptv.nativeapp.data

/** All programme boundaries are Unix epoch milliseconds. No synthetic guide entries. */
data class EpgProgram(
    val channelId: String,
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val description: String = ""
)
