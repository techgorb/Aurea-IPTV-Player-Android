package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import kotlin.math.roundToInt

/** Small native subtitle appearance store shared by Media3, LibVLC and file subtitles. */
data class SubtitleAppearance(
    val fontSizeSp: Float = 18f,
    val textColor: Int = Color.WHITE,
    val backgroundColor: Int = Color.BLACK,
    val backgroundOpacityPercent: Int = 0
) {
    val backgroundArgb: Int
        get() = Color.argb(
            (backgroundOpacityPercent.coerceIn(0, 100) * 255f / 100f).roundToInt(),
            Color.red(backgroundColor), Color.green(backgroundColor), Color.blue(backgroundColor)
        )
}

object SubtitleAppearanceSettings {
    private const val PREFS = "subtitle_appearance"
    private const val KEY_FONT_SIZE = "font_size_sp"
    private const val KEY_TEXT_COLOR = "text_color"
    private const val KEY_BACKGROUND_COLOR = "background_color"
    private const val KEY_BACKGROUND_OPACITY = "background_opacity_percent"

    val fontSizesSp = listOf(16f, 18f, 22f, 26f)
    val backgroundColors = listOf(
        "Black" to Color.BLACK,
        "Charcoal" to Color.rgb(38, 43, 50),
        "Navy" to Color.rgb(20, 38, 58),
        "Warm dark" to Color.rgb(58, 43, 34)
    )
    val textColors = listOf(
        "White" to Color.WHITE,
        "Warm white" to Color.rgb(255, 244, 220),
        "Yellow" to Color.rgb(255, 220, 90),
        "Cyan" to Color.rgb(105, 225, 238),
        "Green" to Color.rgb(155, 235, 170)
    )

    fun load(context: Context): SubtitleAppearance {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fontSize = prefs.getFloat(KEY_FONT_SIZE, 18f).let { saved ->
            fontSizesSp.minByOrNull { kotlin.math.abs(it - saved) } ?: 18f
        }
        val color = prefs.getInt(KEY_BACKGROUND_COLOR, Color.BLACK)
            .takeIf { candidate -> backgroundColors.any { it.second == candidate } } ?: Color.BLACK
        val textColor = prefs.getInt(KEY_TEXT_COLOR, Color.WHITE)
            .takeIf { candidate -> textColors.any { it.second == candidate } } ?: Color.WHITE
        val opacity = prefs.getInt(KEY_BACKGROUND_OPACITY, 0).coerceIn(0, 100)
        return SubtitleAppearance(fontSize, textColor, color, opacity)
    }

    fun save(context: Context, appearance: SubtitleAppearance): Boolean {
        val allowedFontSize = fontSizesSp.minByOrNull { kotlin.math.abs(it - appearance.fontSizeSp) } ?: 18f
        val allowedColor = appearance.backgroundColor.takeIf { candidate ->
            backgroundColors.any { it.second == candidate }
        } ?: Color.BLACK
        val allowedTextColor = appearance.textColor.takeIf { candidate ->
            textColors.any { it.second == candidate }
        } ?: Color.WHITE
        return runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putFloat(KEY_FONT_SIZE, allowedFontSize)
                .putInt(KEY_TEXT_COLOR, allowedTextColor)
                .putInt(KEY_BACKGROUND_COLOR, allowedColor)
                .putInt(KEY_BACKGROUND_OPACITY, appearance.backgroundOpacityPercent.coerceIn(0, 100))
                .commit()
        }.getOrDefault(false)
    }

    /** Apply the same default caption styles and user overrides to Media3 captions. */
    @OptIn(UnstableApi::class)
    fun applyTo(subtitleView: SubtitleView?, appearance: SubtitleAppearance) {
        if (subtitleView == null) return
        subtitleView.setApplyEmbeddedStyles(false)
        subtitleView.setApplyEmbeddedFontSizes(false)
        subtitleView.setStyle(
            CaptionStyleCompat(
                appearance.textColor,
                appearance.backgroundArgb,
                Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                Color.BLACK,
                Typeface.create("sans-serif-medium", Typeface.NORMAL)
            )
        )
        subtitleView.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, appearance.fontSizeSp)
        subtitleView.setBottomPaddingFraction(0.075f)
    }
}
