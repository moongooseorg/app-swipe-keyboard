package com.moongooseorg.swipekeyboard

import android.content.Context

class Preferences(context: Context) {

    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var allowOffensiveWords: Boolean
        get() = store.getBoolean(KEY_ALLOW_OFFENSIVE, false)
        set(value) = store.edit().putBoolean(KEY_ALLOW_OFFENSIVE, value).apply()

    companion object {
        private const val KEY_ALLOW_OFFENSIVE = "allow_offensive_words"
    }
}
