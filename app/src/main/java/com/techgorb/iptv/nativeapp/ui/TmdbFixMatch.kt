package com.techgorb.iptv.nativeapp.ui

import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TitleCleaner
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.TmdbSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "Wrong or missing? Fix match": search TMDB yourself, pick the right title once. */
object TmdbFixMatch {
    fun link(activity: AppCompatActivity, item: MediaEntry, onFixed: () -> Unit): TextView =
        MobileUi.text(activity, "Wrong or missing? Fix match", 12f, true).apply {
            setTextColor(MobileUi.ACCENT)
            // Room inside the selection outline on TV (text never touches or hides under it).
            val side = if (TvFocus.isTvContextPublic(activity)) MobileUi.dp(activity, 12) else 0
            setPadding(side, MobileUi.dp(activity, 8), side, MobileUi.dp(activity, 8))
            // TV: a note only (the remote passed over it between Play and the seasons, so it
            // could never be selected); the menu's Settings is one press away.
            val tv = TvFocus.isTvContextPublic(activity)
            isClickable = !tv; isFocusable = !tv
            setOnClickListener {
                runCatching { show(activity, item, onFixed) }.onFailure {
                    com.techgorb.iptv.nativeapp.data.AppLog.record(activity, "TMDB", "FIX_MATCH_FAILED", it.javaClass.simpleName)
                    Toast.makeText(activity, "Couldn't open TMDB search", Toast.LENGTH_SHORT).show()
                }
            }
        }

    /** Shown instead of nothing when TMDB has no key or is switched off. */
    fun offHint(activity: AppCompatActivity): TextView {
        val noKey = TmdbSettings.apiKey(activity).isBlank()
        return MobileUi.text(activity,
            if (noKey) "TMDB is off · add your free TMDB key in Settings → Movie info (TMDB) for plot, cast and ratings"
            else "TMDB lookups are switched off · turn them on in Settings → Movie info (TMDB)", 12f).apply {
            setTextColor(MobileUi.MUTED)
            // Room inside the selection outline on TV (text never touches or hides under it).
            val side = if (TvFocus.isTvContextPublic(activity)) MobileUi.dp(activity, 12) else 0
            setPadding(side, MobileUi.dp(activity, 8), side, MobileUi.dp(activity, 8))
            isClickable = true; isFocusable = true
            setOnClickListener { activity.startActivity(android.content.Intent(activity, MobileSettingsActivity::class.java).putExtra("category", "library")) }
        }
    }

    fun show(activity: AppCompatActivity, item: MediaEntry, onFixed: () -> Unit) {
        if (!TmdbSettings.enabled(activity) || TmdbSettings.apiKey(activity).isBlank()) {
            Toast.makeText(activity, "Add a TMDB key in Settings → Movie info (TMDB) first", Toast.LENGTH_LONG).show()
            return
        }
        val input = MobileUi.input(activity, "Title").apply { setText(TitleCleaner.parse(item.name).title) }
        val box = LinearLayout(activity).apply {
            val p = MobileUi.dp(activity, 20)
            setPadding(p, MobileUi.dp(activity, 8), p, 0)
            addView(input, LinearLayout.LayoutParams(-1, MobileUi.dp(activity, 48)))
        }
        TvAlertBuilder(activity)
            .setTitle("Find on TMDB")
            .setView(box)
            .setPositiveButton("Search") { _, _ -> search(activity, item, input.text.toString().trim(), onFixed) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun search(activity: AppCompatActivity, item: MediaEntry, query: String, onFixed: () -> Unit) {
        if (query.length < 2) return
        activity.lifecycleScope.launch {
            val results = withContext(Dispatchers.IO) { runCatching { TmdbClient.searchForPicker(activity, query, item.kind) }.getOrDefault(emptyList()) }
            if (activity.isFinishing) return@launch
            if (results.isEmpty()) {
                Toast.makeText(activity, TmdbClient.lastError ?: "Nothing found for “$query”", Toast.LENGTH_LONG).show()
                return@launch
            }
            TvAlertBuilder(activity)
                .setTitle("Pick the right one")
                .setItems(results.map { it.second }.toTypedArray()) { _, which ->
                    activity.lifecycleScope.launch {
                        val saved = withContext(Dispatchers.IO) { runCatching { TmdbClient.assignManual(activity, item, results[which].first) }.getOrNull() }
                        if (saved != null) { Toast.makeText(activity, "Saved: ${saved.title}", Toast.LENGTH_SHORT).show(); onFixed() }
                        else Toast.makeText(activity, "Couldn’t load that title", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }
}
