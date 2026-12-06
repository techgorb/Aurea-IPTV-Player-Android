package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.view.View
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Keyboard handling for screens with the bottom tab bar: the window resizes so
 * focused fields stay visible, and the tab bar is removed while the keyboard is
 * open so it never floats above it.
 */
object MobileIme {
    fun pinBottomNavigation(activity: Activity, content: View, bottomBar: View) {
        val showForInsets: (WindowInsetsCompat) -> Unit = { insets ->
            // GONE (not INVISIBLE) so the resized window gives its space to the
            // form being typed into; the bar never rides on top of the keyboard.
            val target = if (insets.isVisible(WindowInsetsCompat.Type.ime())) View.GONE else View.VISIBLE
            if (bottomBar.visibility != target) bottomBar.visibility = target
        }

        bottomBar.visibility = View.VISIBLE
        // Resize so text fields near the bottom (e.g. password when adding a
        // source) scroll above the keyboard instead of being covered by it.
        activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
            showForInsets(insets)
            insets
        }
        ViewCompat.setWindowInsetsAnimationCallback(content,
            object : WindowInsetsAnimationCompat.Callback(
                WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE
            ) {
                override fun onProgress(
                    insets: WindowInsetsCompat,
                    runningAnimations: List<WindowInsetsAnimationCompat>
                ): WindowInsetsCompat {
                    showForInsets(insets)
                    return insets
                }
            }
        )

        if (ViewCompat.isAttachedToWindow(content)) {
            ViewCompat.requestApplyInsets(content)
        } else {
            content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    ViewCompat.requestApplyInsets(content)
                    content.removeOnAttachStateChangeListener(this)
                }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
    }
}
