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
    fun keypadContainsDigitsAndNumericPunctuationOnly() {
        val outputs = keys(Mode.NUMBERS).filter { it.type == KeyType.CHAR }.map { it.output }
        assertEquals("+789-456/123:,0.".map { it.toString() }, outputs)
    }

    @Test
    fun everyLayoutHasTheSameHeight() {
        for (mode in Mode.entries) assertEquals(260f, Layouts.build(mode).sumOf { it.heightDp.toDouble() }.toFloat(), 0f)
    }

    @Test
    fun keypadDigitsAreLargerThanTheNumberRow() {
        val digit = keys(Mode.NUMBERS).first { it.output == "5" }
        assertTrue(digit.weight > keys(Mode.LETTERS).first { it.output == "5" }.weight)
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
            assertEquals("0123456789".toList(), keys(mode).map { it.output }.filter { it.length == 1 && it[0].isDigit() }.map { it[0] }.sorted())
            for (type in listOf(KeyType.BACKSPACE, KeyType.SPACE, KeyType.ENTER)) {
                assertEquals("$mode $type", 1, keys(mode).count { it.type == type })
            }
        }
    }

    @Test
    fun modeKeysLinkTheLayouts() {
        fun has(mode: Mode, type: KeyType) = keys(mode).any { it.type == type }
        assertTrue(has(Mode.LETTERS, KeyType.NUMBERS))
        assertTrue(has(Mode.LETTERS, KeyType.SHIFT))
        assertTrue(has(Mode.NUMBERS, KeyType.LETTERS))
    }

    @Test
    fun everyPunctuationMarkIsReachableOnce() {
        val marks = keys(Mode.LETTERS).filter { it.type == KeyType.CHAR }.flatMap { listOfNotNull(it.output, it.popup) }
            .filter { !it[0].isLetterOrDigit() }
        assertEquals("!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~".map { it.toString() }, marks.sorted())
    }

    @Test
    fun popupsSitNearTheirUsualPlaces() {
        fun host(mark: String) = keys(Mode.LETTERS).first { it.popup == mark }.output
        val expected = mapOf(
            "!" to "1", "~" to "w", "+" to "y", "[" to "u", "}" to "p", ";" to "h", "\"" to "l", "/" to "m", "?" to "."
        )
        for ((mark, key) in expected) assertEquals(mark, key, host(mark))
    }

    @Test
    fun onlySingleLowercaseCharactersAreLetters() {
        assertTrue(Key(KeyType.CHAR, "a").isLetter)
        assertFalse(Key(KeyType.CHAR, "1").isLetter)
        assertFalse(Key(KeyType.CHAR, "ab").isLetter)
        assertFalse(Key(KeyType.SPACE, "a").isLetter)
    }
}
