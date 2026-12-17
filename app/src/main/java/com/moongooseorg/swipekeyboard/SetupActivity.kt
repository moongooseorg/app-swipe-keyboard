package com.moongooseorg.swipekeyboard

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class SetupActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var enableButton: Button
    private lateinit var selectButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 26f
            setTextColor(0xFFE8EAED.toInt())
        }
        status = TextView(this).apply {
            textSize = 16f
            setTextColor(0xFF9AA0A6.toInt())
            setPadding(0, pad / 2, 0, pad)
        }
        enableButton = Button(this).apply {
            text = "1. Enable keyboard"
            setOnClickListener { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        }
        selectButton = Button(this).apply {
            text = "2. Select keyboard"
            setOnClickListener { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
        }
        val settingsButton = Button(this).apply {
            text = getString(R.string.settings_title)
            setOnClickListener { startActivity(Intent(this@SetupActivity, SettingsActivity::class.java)) }
        }
        val testField = EditText(this).apply {
            hint = "Try it here"
            setTextColor(0xFFE8EAED.toInt())
            setHintTextColor(0xFF9AA0A6.toInt())
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFF1B1B1D.toInt())
            fitsSystemWindows = true
            addView(title)
            addView(status)
            addView(enableButton)
            addView(selectButton)
            addView(settingsButton)
            addView(testField)
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refresh()
    }

    private fun refresh() {
        val imm = getSystemService(InputMethodManager::class.java)
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val selected = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("$packageName/") == true
        status.text = when {
            selected -> "Swipe Keyboard is active. Long-press the space bar to switch keyboards."
            enabled -> "Enabled. Now select it as your current keyboard."
            else -> "Enable Swipe Keyboard in system settings, then select it."
        }
        enableButton.isEnabled = !enabled
        selectButton.isEnabled = enabled && !selected
    }
}
