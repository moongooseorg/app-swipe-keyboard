package com.moongooseorg.swipekeyboard

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val preferences = Preferences(this)

        val title = TextView(this).apply {
            text = getString(R.string.settings_title)
            textSize = 26f
            setTextColor(0xFFE8EAED.toInt())
        }
        val offensiveSwitch = Switch(this).apply {
            text = getString(R.string.settings_offensive_title)
            textSize = 18f
            setTextColor(0xFFE8EAED.toInt())
            setPadding(0, pad, 0, pad / 4)
            isSaveEnabled = false
            isChecked = preferences.allowOffensiveWords
            setOnCheckedChangeListener { _, checked -> preferences.allowOffensiveWords = checked }
        }
        val offensiveSummary = TextView(this).apply {
            text = getString(R.string.settings_offensive_summary)
            textSize = 14f
            setTextColor(0xFF9AA0A6.toInt())
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFF1B1B1D.toInt())
            fitsSystemWindows = true
            addView(title)
            addView(offensiveSwitch)
            addView(offensiveSummary)
        }
        setContentView(root)
    }
}
