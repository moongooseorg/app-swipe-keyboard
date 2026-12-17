package com.moongooseorg.swipekeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LayoutsTest {

    private fun keys(mode: Mode) = Layouts.build(mode).flatMap { it.keys }

    @Test
    fun lettersLayoutContainsEveryLetterOnce() {
        val letters = keys(Mode.LETTERS).filter { it.isLetter }.map { it.output[0] }
        assertEquals(('a'..'z').toList(), letters.sorted())
    }

    @Test
    fun symbolLayoutsContainNoLetters() {
        assertFalse(keys(Mode.SYMBOLS).any { it.isLetter })
        assertFalse(keys(Mode.SYMBOLS2).any { it.isLetter })
    }

    @Test
    fun everyRowFitsTenUnits() {
        for (mode in Mode.entries) for (row in Layouts.build(mode)) {
            assertTrue("$mode", row.padStart * 2 + row.keys.sumOf { it.weight.toDouble() } == 10.0)
        }
    }

    @Test
    fun everyLayoutHasNumbersAndEditingKeys() {
        for (mode in Mode.entries) {
            assertEquals("1234567890", Layouts.build(mode).first().keys.joinToString("") { it.output })
            for (type in listOf(KeyType.BACKSPACE, KeyType.SPACE, KeyType.ENTER)) {
                assertEquals("$mode $type", 1, keys(mode).count { it.type == type })
            }
        }
    }

    @Test
    fun modeKeysLinkTheLayouts() {
        fun has(mode: Mode, type: KeyType) = keys(mode).any { it.type == type }
        assertTrue(has(Mode.LETTERS, KeyType.SYMBOLS))
        assertTrue(has(Mode.LETTERS, KeyType.SHIFT))
        assertTrue(has(Mode.SYMBOLS, KeyType.SYMBOLS2))
        assertTrue(has(Mode.SYMBOLS, KeyType.LETTERS))
        assertTrue(has(Mode.SYMBOLS2, KeyType.SYMBOLS))
        assertTrue(has(Mode.SYMBOLS2, KeyType.LETTERS))
    }

    @Test
    fun everyLetterHasAPopup() {
        assertTrue(keys(Mode.LETTERS).filter { it.isLetter }.all { it.popup != null })
    }

    @Test
    fun onlySingleLowercaseCharactersAreLetters() {
        assertTrue(Key(KeyType.CHAR, "a").isLetter)
        assertFalse(Key(KeyType.CHAR, "1").isLetter)
        assertFalse(Key(KeyType.CHAR, "ab").isLetter)
        assertFalse(Key(KeyType.SPACE, "a").isLetter)
    }
}
