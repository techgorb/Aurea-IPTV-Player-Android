package com.techgorb.iptv.nativeapp.ui

import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import com.techgorb.iptv.nativeapp.security.SecurityPrefs

class MobileSecurityActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = MobileUi.vertical(this, 16)
        val scroll = android.widget.ScrollView(this).apply { setBackgroundColor(MobileUi.BG); isFillViewport = true; addView(root) }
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
        if (!::root.isInitialized) { renderRows(); return }
        TvFocus.rebuildKeepingPlace(root, null) { renderRows() }
    }

    private fun renderRows() {
        root.removeAllViews()
        root.addView(MobileUi.button(this, "‹  Back") { finish() }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 42)))
        root.addView(MobileUi.text(this, "Security & privacy", 25f, true), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileSecurityActivity, 16)
        })
        root.addView(MobileUi.text(this, "App lock and what appears outside the app", 13f).apply { setTextColor(MobileUi.MUTED) })
        val enabled = SecurityPrefs.isPinEnabled(this)
        root.addView(MobileUi.button(this, if (enabled) "Change app PIN" else "Set up app PIN") { setupPin() }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 48)))
        if (enabled) {
            val timeoutButton = MobileUi.button(this, "Idle relocking · ${timeoutLabel(SecurityPrefs.timeoutMillis(this))}") { }
            timeoutButton.setOnClickListener { chooseTimeout(timeoutButton) }
            root.addView(timeoutButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 48)))
            val canBio = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
            root.addView(MobileUi.switchRow(this, "Biometric unlock", if (canBio) "Fingerprint or face" else "Not set up on this device",
                SecurityPrefs.biometricEnabled(this)) { on ->
                if (on && !canBio) { show("Biometrics not set up on this device."); render() }
                else SecurityPrefs.setBiometricEnabled(this, on)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSecurityActivity, 7) })
            root.addView(MobileUi.button(this, "Turn off app lock") { confirmDisable() }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 48)))
        }
        root.addView(MobileUi.text(this, "Privacy protections", 18f, true))
        root.addView(MobileUi.switchRow(this, "Hide in recent apps", "Blank preview in the app switcher",
            SecurityPrefs.hideRecentPreviews(this)) { next ->
            SecurityPrefs.setHideRecentPreviews(this, next)
            if (next) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSecurityActivity, 7) })
        root.addView(MobileUi.text(this, "PINs are hashed on this device and never backed up.", 12.5f).apply { setTextColor(MobileUi.MUTED) })
    }

    private fun setupPin() {
        val first = MobileUi.input(this, "New PIN (4–8 digits)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(8))
        }
        val second = MobileUi.input(this, "Confirm PIN").apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(8))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(this@MobileSecurityActivity, 24), MobileUi.dp(this@MobileSecurityActivity, 8), MobileUi.dp(this@MobileSecurityActivity, 24), 0)
            addView(first, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileSecurityActivity, 50)))
            addView(second, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileSecurityActivity, 50)).apply { topMargin = MobileUi.dp(this@MobileSecurityActivity, 10) })
        }
        val dialog = TvAlertBuilder(this).setTitle("Set app PIN").setMessage("Choose a 4–8 digit PIN.").setView(box).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val a = first.text.toString(); val b = second.text.toString()
            if (a.length !in 4..8 || !a.all(Char::isDigit)) { first.error = "Use 4–8 digits"; return@setOnClickListener }
            if (a != b) { second.error = "PINs do not match"; return@setOnClickListener }
            SecurityPrefs.setPin(this, a.toCharArray()); dialog.dismiss(); render(); show("App PIN enabled. The app will lock after the selected idle period.")
        } }
        dialog.show()
    }

    private fun chooseTimeout(anchor: android.view.View) {
        val values = listOf("Immediately", "30 seconds", "1 minute", "5 minutes", "15 minutes", "30 minutes")
        val millis = listOf(0L, 30_000L, 60_000L, 300_000L, 900_000L, 1_800_000L)
        val selected = millis.indexOf(SecurityPrefs.timeoutMillis(this)).coerceAtLeast(0)
        MobileDropdown.show(this, anchor, "Relock after app is backgrounded", values.mapIndexed { index, label ->
            MobileDropdown.Option(label, selected = index == selected)
        }, maxWidthDp = 320, maxHeightDp = 360) { which ->
            SecurityPrefs.setTimeoutMillis(this, millis[which])
            render()
        }
    }

    private fun confirmDisable() {
        TvAlertBuilder(this).setTitle("Turn off app lock?").setMessage("Anyone with access to this device will be able to open the IPTV app.")
            .setNegativeButton("Cancel", null).setPositiveButton("Turn off") { _, _ -> SecurityPrefs.clearPin(this); render() }.show()
    }
    private fun timeoutLabel(ms: Long) = when (ms) { 0L -> "Immediately"; 30_000L -> "30 seconds"; 60_000L -> "1 minute"; 300_000L -> "5 minutes"; 900_000L -> "15 minutes"; 1_800_000L -> "30 minutes"; else -> "5 minutes" }
    private fun show(message: String) = TvAlertBuilder(this)
        .setMessage(message).setPositiveButton("OK", null).show()
}
