package com.techgorb.iptv.nativeapp.ui

import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.techgorb.iptv.nativeapp.data.CatalogDatabase

/** Lets the user review and restore source-specific hidden titles and categories. */
class HiddenContentActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private lateinit var db: CatalogDatabase

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        content = MobileUi.vertical(this, 12)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(MobileNavigation.create(this, "Settings"), LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        TvSidePanel.wrap(this, dim = false)
        render()
    }

    /** Rebuilt after every change; on TV the selection stays on the row you were on. */
    private fun render() {
        if (!::content.isInitialized) { renderRows(); return }
        TvFocus.rebuildKeepingPlace(content, null) { renderRows() }
    }

    private fun renderRows() {
        content.removeAllViews()
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(MobileUi.text(this, "Hidden content", 25f, true), LinearLayout.LayoutParams(0, -2, 1f))
        // TV: the remote's Back does it.
        if (!TvFocus.isTvContextPublic(this)) header.addView(MobileUi.button(this, "‹ Back") { finish() })
        content.addView(header)
        content.addView(MobileUi.text(this, "Hidden titles and categories are only hidden from this app. Your provider library and downloaded files are not deleted.", 13f).apply { setTextColor(MobileUi.MUTED) })
        val rows = HiddenContentStore.entries(this).sortedByDescending { it.hiddenAt }
        if (rows.isEmpty()) {
            content.addView(MobileUi.text(this, "Nothing is hidden right now.", 14f).apply { setTextColor(MobileUi.MUTED) })
            return
        }
        content.addView(MobileUi.button(this, "Unhide everything") {
            HiddenContentStore.clear(this)
            Toast.makeText(this, "All hidden content restored", Toast.LENGTH_SHORT).show()
            render()
        })
        rows.forEach { row ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = MobileUi.card(this@HiddenContentActivity, 12)
                setPadding(MobileUi.dp(this@HiddenContentActivity, 12), MobileUi.dp(this@HiddenContentActivity, 9), MobileUi.dp(this@HiddenContentActivity, 8), MobileUi.dp(this@HiddenContentActivity, 9))
            }
            val sourceName = db.source(row.sourceId)?.name ?: "Removed or unavailable source"
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            details.addView(MobileUi.text(this, row.title, 14f, true))
            details.addView(MobileUi.text(this, "${if (row.isCategory) "Category" else row.kind.lowercase()} · $sourceName", 11f).apply { setTextColor(MobileUi.MUTED) })
            card.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(MobileUi.button(this, "Unhide") {
                HiddenContentStore.unhide(this, row)
                render()
            })
            content.addView(card)
        }
    }
}
