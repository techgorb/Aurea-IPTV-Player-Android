package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.view.View
import android.graphics.Typeface
import android.widget.TextView

/** One inexpensive visual vocabulary for all TV screens. No bitmaps or shader loops. */
object AureaStyle {
    private const val FOCUS = 0xFFA6C5DA.toInt()
    fun surface(context:Context, elevated:Boolean=false, radius:Int=16):GradientDrawable {
        val mode=TvPreferences.glassMode(context)
        val alpha=when(mode) {0->255;1->246;else->236}
        val base=if(elevated) 23 else 17
        return GradientDrawable().apply {
            setColor(Color.argb(alpha,base,base+4,base+9))
            cornerRadius=TvUi.dp(context,radius).toFloat()
            setStroke(TvUi.dp(context,1),Color.argb(if(elevated)150 else 115,40,49,58))
        }
    }
    fun focusBackground(context:Context, radius:Int=12):StateListDrawable {
        val normal=GradientDrawable().apply {
            setColor(Color.rgb(32,40,48))
            cornerRadius=TvUi.dp(context,radius).toFloat()
        }
        val focused=GradientDrawable().apply {
            setColor(Color.rgb(37,55,71))
            cornerRadius=TvUi.dp(context,radius).toFloat()
            setStroke(TvUi.dp(context,2),FOCUS)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),focused)
            addState(intArrayOf(android.R.attr.state_selected),focused)
            addState(intArrayOf(),normal)
        }
    }
    /** Flat navigation/action rows: only the focused row receives a highlight. */
    fun listAction(context:Context,label:String,size:Float=15f):TextView = TvUi.focusableText(context,label,size).apply {
        gravity=Gravity.CENTER_VERTICAL
        setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_focus_list)
        setPadding(TvUi.dp(context,16),0,TvUi.dp(context,12),0)
    }
    /** Secondary actions remain borderless at rest. Only D-pad focus paints a
     * surface, so settings, source management and detail buttons do not become
     * a wall of outlined boxes. Primary calls still use a filled surface.
     */
    fun action(context:Context,label:String,size:Float=15f):TextView = TvUi.focusableText(context,label,size).apply {
        gravity=Gravity.CENTER_VERTICAL
        setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_focus_list)
        setPadding(TvUi.dp(context,17),0,TvUi.dp(context,12),0)
        setTextColor(TvUi.white)
    }
    /** True zero-border sections: elevated panels and focus surfaces are intentionally distinct. */
    /** Flat native panel; avoid per-card gradient shaders on low-power TV hardware. */
    fun backdrop(context:Context, warm:Boolean=false, radius:Int=20):GradientDrawable =
        GradientDrawable().apply {
            setColor(if (warm) Color.rgb(37,55,71) else TvUi.panel)
            cornerRadius=TvUi.dp(context,radius).toFloat()
            setStroke(TvUi.dp(context,1), TvUi.border)
        }
    fun countTile(context:Context,title:String,value:String):LinearLayout = LinearLayout(context).apply {
        orientation=LinearLayout.VERTICAL
        background=backdrop(context,false,14)
        setPadding(TvUi.dp(context,21),TvUi.dp(context,14),TvUi.dp(context,14),TvUi.dp(context,11))
        addView(TvUi.text(context,title.uppercase(),12f,true).apply {setTextColor(TvUi.grey)},
            LinearLayout.LayoutParams(-1,TvUi.dp(context,26)))
        addView(TvUi.text(context,value,21f,true).apply {maxLines=2;setTextColor(TvUi.white)},
            LinearLayout.LayoutParams(-1,TvUi.dp(context,56)))
    }
    fun primaryAction(context:Context,label:String,size:Float=15f):TextView=action(context,label,size).apply {
        gravity=Gravity.CENTER
        background=focusBackground(context,13)
        setTypeface(null,Typeface.BOLD)
    }
    fun kicker(context:Context,label:String):TextView=TvUi.text(context,label,12f,true).apply {
        setTextColor(TvUi.accent)
        letterSpacing=0.10f
    }
}
