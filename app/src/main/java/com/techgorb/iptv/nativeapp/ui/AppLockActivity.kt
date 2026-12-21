package com.techgorb.iptv.nativeapp.ui

import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.techgorb.iptv.nativeapp.security.LockGateApplication
import com.techgorb.iptv.nativeapp.security.SecurityPrefs

class AppLockActivity : AppCompatActivity() {
    private lateinit var pin: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Consume Back through the dispatcher so the lock screen cannot be dismissed
        // before PIN or biometric authentication succeeds. This also supports the
        // modern Android predictive-back path without overriding deprecated Activity API.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Intentionally remain on the lock screen until unlock() is called.
            }
        })
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(MobileUi.dp(this@AppLockActivity, 28), MobileUi.dp(this@AppLockActivity, 24), MobileUi.dp(this@AppLockActivity, 28), MobileUi.dp(this@AppLockActivity, 24))
            setBackgroundColor(MobileUi.BG)
        }
        root.addView(MobileUi.text(this, "IPTV Player", 25f, true))
        root.addView(MobileUi.text(this, "Enter your PIN to continue", 15f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@AppLockActivity, 10) })
        pin = MobileUi.input(this, "PIN").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            textSize = 22f
            gravity = Gravity.CENTER
            filters = arrayOf(android.text.InputFilter.LengthFilter(8))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        root.addView(pin, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 54)).apply { topMargin = MobileUi.dp(this@AppLockActivity, 22) })
        root.addView(MobileUi.primaryButton(this, "Unlock") { verify() }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 48)).apply { topMargin = MobileUi.dp(this@AppLockActivity, 14) })
        status = MobileUi.text(this, "", 13f).apply { setTextColor(MobileUi.MUTED) }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@AppLockActivity, 12) })
        if (SecurityPrefs.biometricEnabled(this) && !TvFocus.isTvContextPublic(this)) {
            root.addView(MobileUi.button(this, "Use fingerprint / face") { authenticateBiometric() }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 48)).apply { topMargin = MobileUi.dp(this@AppLockActivity, 10) })
        }
        setContentView(root)
        if (SecurityPrefs.biometricEnabled(this) && !TvFocus.isTvContextPublic(this)) pin.postDelayed({ authenticateBiometric() }, 350)
    }

    private fun verify() {
        val remaining = SecurityPrefs.lockoutRemainingMillis(this)
        if (remaining > 0L) {
            pin.isEnabled = false
            status.text = "Too many attempts. Try again in ${(remaining + 999L) / 1000L} seconds."
            pin.postDelayed({ pin.isEnabled = true; status.text = "You can try again." }, remaining)
            return
        }
        val ok = SecurityPrefs.verifyPin(this, pin.text.toString().toCharArray())
        pin.text?.clear()
        if (ok) { SecurityPrefs.clearFailures(this); unlock() }
        else {
            val left = SecurityPrefs.recordFailedAttempt(this)
            if (left == 0) {
                pin.isEnabled = false; status.text = "Too many attempts. Wait 30 seconds."
                pin.postDelayed({ pin.isEnabled = true; status.text = "You can try again." }, 30_000L)
            } else status.text = "Incorrect PIN. $left attempts remaining."
        }
    }

    private fun authenticateBiometric() {
        val manager = BiometricManager.from(this)
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
            status.text = "Biometric authentication is unavailable. Enter your PIN."; return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { unlock() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { status.text = errString }
            override fun onAuthenticationFailed() { status.text = "Biometric not recognized. Try again or use your PIN." }
        })
        prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock IPTV Player")
            .setSubtitle("Verify your identity").setNegativeButtonText("Use PIN")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build())
    }

    private fun unlock() {
        (application as? LockGateApplication)?.lockCompleted()
        finish()
        overridePendingTransition(0, 0)
    }

}
