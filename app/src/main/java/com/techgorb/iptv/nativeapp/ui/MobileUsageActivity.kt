package com.techgorb.iptv.nativeapp.ui

import android.os.Bundle
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.usage.SharedPreferencesUsageStore
import com.techgorb.iptv.nativeapp.usage.UsageActivity
import com.techgorb.iptv.nativeapp.usage.UsageLedger
import com.techgorb.iptv.nativeapp.usage.UsagePeriod
import java.util.Locale

/**
 * Data usage: pick a source and activity, see today / week / month at a glance,
 * tap a period to set its limit. Limits pause catalogue refreshes, never playback.
 */
class MobileUsageActivity : AppCompatActivity() {
    private lateinit var db: CatalogDatabase
    private lateinit var ledger: UsageLedger
    private lateinit var sources: List<com.techgorb.iptv.nativeapp.data.Source>
    private lateinit var page: LinearLayout
    private var scroll: ScrollView? = null
    private var sourceIndex = 0
    private var activityIndex = 0

    private val activities = UsageActivity.values().toList()
    private val periods = UsagePeriod.values().toList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        ledger = UsageLedger(SharedPreferencesUsageStore(this))
        sources = db.sources()
        val scroll = ScrollView(this).apply { isFillViewport = true }
        this.scroll = scroll
        page = MobileUi.vertical(this, 18)
        scroll.addView(page)
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Settings")
        shell.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        TvSidePanel.wrap(this, dim = false)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)
        render()
    }

    /** Rebuilt after every change; on TV the selection stays on the row you were on. */
    private fun render() {
        if (!::page.isInitialized) { renderRows(); return }
        TvFocus.rebuildKeepingPlace(page, scroll) { renderRows() }   // same scroll: the page never jumps to the top
    }

    private fun renderRows() {
        page.removeAllViews()
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        header.addView(MobileUi.iconButton(this, R.drawable.ic_ui_back, "Back") { finish() },
            LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)).apply { marginEnd = MobileUi.dp(this@MobileUsageActivity, 6) })
        header.addView(MobileUi.text(this, "Data usage", 26f, true), LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)

        if (sources.isEmpty()) {
            page.addView(MobileUi.text(this, "Add a source first.", 14f).apply { setTextColor(MobileUi.MUTED) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileUsageActivity, 22) })
            return
        }
        val source = sources[sourceIndex.coerceIn(0, sources.lastIndex)]
        val activity = activities[activityIndex.coerceIn(0, activities.lastIndex)]

        section("SHOWING")
        val pickers = group()
        pickers.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_storage, "Source", source.name) {
            MobileChoiceDialog.show(this, "Source", "", sources.map { it.name }, sourceIndex) { sourceIndex = it; render() }
        })
        pickers.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_play, "Activity", activity.label) {
            MobileChoiceDialog.show(this, "Activity", "", activities.map { it.label }, activityIndex) { activityIndex = it; render() }
        })

        section("USAGE · TAP TO SET A LIMIT")
        val usage = group()
        periods.forEach { period -> usage.addView(periodRow(source.id, activity, period)) }

        section("ALERTS")
        val alerts = group()
        val thresholds = ledger.thresholds(source.id, activity)
        alerts.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_info, "Warn me at",
            if (thresholds.isEmpty()) "Off" else thresholds.joinToString(", ") { "$it%" }) { editThresholds(source.id, activity) })

        page.addView(MobileUi.text(this, "Limits pause library refreshes, never what you’re watching.", 11.5f).apply { setTextColor(MobileUi.MUTED) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileUsageActivity, 14) })
    }

    private fun periodRow(sourceId: Long, activity: UsageActivity, period: UsagePeriod): LinearLayout {
        val used = ledger.usedBytes(sourceId, activity, period)
        val max = ledger.limitBytes(sourceId, activity, period)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(this@MobileUsageActivity, 4), MobileUi.dp(this@MobileUsageActivity, 11), MobileUi.dp(this@MobileUsageActivity, 4), MobileUi.dp(this@MobileUsageActivity, 11))
            isClickable = true; isFocusable = true
            setOnClickListener { editLimit(sourceId, activity, period) }
        }
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        line.addView(MobileUi.text(this, period.label, 15f), LinearLayout.LayoutParams(0, -2, 1f))
        line.addView(MobileUi.text(this, if (max > 0L) "${formatBytes(used)} / ${formatBytes(max)}" else "${formatBytes(used)} · no limit", 12.5f).apply {
            setTextColor(if (max > 0L && used >= max) MobileUi.DANGER else MobileUi.MUTED)
        })
        row.addView(line)
        if (max > 0L) {
            row.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                this.max = 1000
                progress = ((used * 1000L) / max).toInt().coerceIn(0, 1000)
                progressTintList = android.content.res.ColorStateList.valueOf(if (used >= max) MobileUi.DANGER else MobileUi.ACCENT)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(MobileUi.STROKE)
            }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 5)).apply { topMargin = MobileUi.dp(this@MobileUsageActivity, 8) })
        }
        return row
    }

    private fun editLimit(sourceId: Long, activity: UsageActivity, period: UsagePeriod) {
        val current = ledger.limitBytes(sourceId, activity, period)
        val input = MobileUi.input(this, "GB (empty = no limit)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            if (current > 0L) setText(String.format(Locale.US, "%.2f", current / 1_073_741_824.0).trimEnd('0').trimEnd('.'))
        }
        TvAlertBuilder(this)
            .setTitle("${period.label} limit")
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                val raw = input.text.toString().trim()
                val gb = if (raw.isBlank()) 0.0 else raw.toDoubleOrNull()
                if (gb == null || !gb.isFinite() || gb < 0.0 || gb > 1_000_000.0) {
                    Toast.makeText(this, "Enter a number of GB", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching { ledger.setLimit(sourceId, activity, period, (gb * 1_073_741_824.0).toLong()) }
                        .onFailure { Toast.makeText(this, "Couldn’t save", Toast.LENGTH_SHORT).show() }
                    render()
                }
            }
            .setNeutralButton("No limit") { _, _ -> runCatching { ledger.setLimit(sourceId, activity, period, 0L) }; render() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editThresholds(sourceId: Long, activity: UsageActivity) {
        val input = MobileUi.input(this, "e.g. 80, 100").apply {
            setText(ledger.thresholds(sourceId, activity).joinToString(", "))
        }
        TvAlertBuilder(this)
            .setTitle("Warn me at (%)")
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                val parts = input.text.toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val values = parts.mapNotNull { it.toIntOrNull() }
                if (values.size != parts.size || values.any { it !in 1..100 }) {
                    Toast.makeText(this, "Use numbers from 1 to 100", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching { ledger.setThresholds(sourceId, activity, values.distinct().sorted()) }
                    render()
                }
            }
            .setNeutralButton("Off") { _, _ -> runCatching { ledger.setThresholds(sourceId, activity, emptyList()) }; render() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun padded(view: android.view.View) = LinearLayout(this).apply {
        val p = MobileUi.dp(this@MobileUsageActivity, 20)
        setPadding(p, MobileUi.dp(this@MobileUsageActivity, 8), p, 0)
        addView(view, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileUsageActivity, 48)))
    }

    private fun section(title: String) {
        page.addView(MobileUi.label(this, title), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileUsageActivity, 22); bottomMargin = MobileUi.dp(this@MobileUsageActivity, 4)
        })
    }

    private fun group(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = MobileUi.card(this@MobileUsageActivity, 16)
        setPadding(MobileUi.dp(this@MobileUsageActivity, 12), MobileUi.dp(this@MobileUsageActivity, 2), MobileUi.dp(this@MobileUsageActivity, 12), MobileUi.dp(this@MobileUsageActivity, 2))
        page.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun formatBytes(value: Long): String = when {
        value >= 1_073_741_824L -> String.format(Locale.US, "%.2f GB", value / 1_073_741_824.0)
        value >= 1_048_576L -> String.format(Locale.US, "%.0f MB", value / 1_048_576.0)
        value >= 1024L -> String.format(Locale.US, "%.0f KB", value / 1024.0)
        else -> "$value B"
    }
}
