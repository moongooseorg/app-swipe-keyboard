package com.moongooseorg.swipekeyboard

import android.provider.Settings
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
class SettingsTest {

    private fun setup() = Robolectric.buildActivity(SetupActivity::class.java).setup().get()

    private fun SetupActivity.texts() = window.decorView.descendants().filterIsInstance<TextView>()

    private fun SetupActivity.button(label: String) = texts().filterIsInstance<Button>().single { it.text.toString() == label }

    private fun enableKeyboard() {
        val info = InputMethodInfo(appContext.packageName, "${appContext.packageName}.SwipeKeyboardService", "Swipe", null)
        shadowOf(appContext.getSystemService(InputMethodManager::class.java)).setEnabledInputMethodInfoList(listOf(info))
    }

    private fun offensiveSwitch() = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        .window.decorView.descendants().filterIsInstance<Switch>().single()

    @Test
    fun offensiveWordsAreDisallowedByDefault() {
        assertFalse(Preferences(appContext).allowOffensiveWords)
        assertFalse(offensiveSwitch().isChecked)
    }

    @Test
    fun switchStoresAndReflectsThePreference() {
        offensiveSwitch().performClick()
        assertTrue(Preferences(appContext).allowOffensiveWords)
        val reopened = offensiveSwitch()
        assertTrue(reopened.isChecked)
        reopened.performClick()
        assertFalse(Preferences(appContext).allowOffensiveWords)
    }

    @Test
    fun keyboardDeclaresTheSettingsPage() {
        val parser = appContext.resources.getXml(R.xml.method)
        while (parser.eventType != XmlPullParser.START_TAG) parser.next()
        val declared = parser.getAttributeValue("http://schemas.android.com/apk/res/android", "settingsActivity")
        assertEquals(SettingsActivity::class.java.name, declared)
    }

    @Test
    fun setupAsksToEnableTheKeyboardFirst() {
        val activity = setup()
        assertTrue(activity.button("1. Enable keyboard").isEnabled)
        assertFalse(activity.button("2. Select keyboard").isEnabled)
        assertTrue(activity.texts().any { it.text.startsWith("Enable Swipe Keyboard") })
    }

    @Test
    fun setupAsksToSelectAnEnabledKeyboard() {
        enableKeyboard()
        val activity = setup()
        assertFalse(activity.button("1. Enable keyboard").isEnabled)
        assertTrue(activity.button("2. Select keyboard").isEnabled)
        assertTrue(activity.texts().any { it.text.startsWith("Enabled.") })
    }

    @Test
    fun setupReportsAnActiveKeyboard() {
        enableKeyboard()
        Settings.Secure.putString(
            appContext.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "${appContext.packageName}/.SwipeKeyboardService"
        )
        val activity = setup()
        assertFalse(activity.button("1. Enable keyboard").isEnabled)
        assertFalse(activity.button("2. Select keyboard").isEnabled)
        assertTrue(activity.texts().any { it.text.startsWith("Swipe Keyboard is active") })
    }

    @Test
    fun setupButtonsOpenTheirPages() {
        val activity = setup()
        activity.button("1. Enable keyboard").performClick()
        assertEquals(Settings.ACTION_INPUT_METHOD_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        activity.button("Settings").performClick()
        assertEquals(SettingsActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
    }
}
