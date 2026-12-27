package com.moongooseorg.swipekeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordPairsTest {

    private val data = "for\tour 900 or 10 we 50\none\tor 900 our 10 we 50\nam\there 500\nyou\tor 40 here 5\nbroken\nbad\tx y"
    private val pairs = WordPairs.read(data.byteInputStream())

    private fun bonus(previous: String, word: String) = pairs.after(previous).bonus(word)

    @Test
    fun commonPairsAreFavouredOverUncommonOnes() {
        assertTrue(bonus("for", "our") > 0f)
        assertTrue(bonus("for", "or") < 0f)
        assertTrue(bonus("One", "or") > bonus("One", "our"))
    }

    @Test
    fun absentPairsCountAgainstOnlyExpectedOnes() {
        assertTrue(bonus("am", "our") < 0f)
        assertEquals(0f, bonus("for", "unknown"), 0f)
        assertEquals(0f, bonus("unknown", "our"), 0f)
        assertEquals(0f, WordPairs.EMPTY.after("for").bonus("our"), 0f)
    }

    @Test
    fun contractionsUseTheirParts() {
        assertEquals(bonus("am", "here"), bonus("I'm", "here"), 0f)
        assertEquals(bonus("for", "we"), bonus("for", "we're"), 0f)
    }

    @Test
    fun lastWordStopsAtPunctuationAndLineBreaks() {
        fun last(text: String) = WordPairs.lastWordOf(text, 20)
        assertEquals("there", last("hello there"))
        assertEquals("there", last("hello there  "))
        assertEquals("don't", last("I don’t "))
        for (text in listOf("", " ", "done.", "done. ", "well, ", "line\n", "42 ")) assertNull(text, last(text))
        assertNull(last("abcdefghijklmnopqrst"))
    }
}
