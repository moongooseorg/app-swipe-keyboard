package com.moongooseorg.swipekeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BundledDictionaryTest {

    private fun lines(name: String) = appContext.assets.open(name).bufferedReader().readLines()

    @Test
    fun wordListIsWellFormedAndSortedByFrequency() {
        val rows = lines("words.tsv").map { it.split('\t') }
        assertTrue(rows.size > 10_000)
        assertTrue(rows.all { it.size == 2 && Regex("[a-z]+('[a-z]+)?").matches(it[0]) })
        val frequencies = rows.map { it[1].toLong() }
        assertEquals(frequencies.sortedDescending(), frequencies)
        assertEquals(rows.size, rows.map { it[0] }.toSet().size)
    }

    @Test
    fun contractionsReplaceTheirFragments() {
        val words = lines("words.tsv").map { it.substringBefore('\t') }.toSet()
        assertTrue(words.containsAll(listOf("don't", "can't", "won't", "i'm", "it's", "they've")))
        for (fragment in listOf("dont", "didn", "ll", "im", "b")) assertFalse(fragment, fragment in words)
    }

    @Test
    fun blockedListIsCleanAndUnique() {
        val words = lines("blocked_words.txt").filter { it.isNotEmpty() }
        assertTrue(words.all { Regex("[a-z]+").matches(it) })
        assertEquals(words.size, words.toSet().size)
    }

    @Test
    fun noBlockedWordIsSuggestedUnlessAllowed() {
        val d = Dictionary(appContext).loaded()
        val blocked = lines("blocked_words.txt").filter { it.isNotEmpty() }.toSet()
        for (word in blocked) {
            assertFalse(word, d.contains(word))
            assertTrue(word, d.suggest(word, 10).none { it.lowercase() in blocked })
        }
        d.allowOffensive = true
        assertTrue(blocked.any { d.contains(it) })
    }

    @Test
    fun mildAndOrdinaryWordsRemainAvailable() {
        val d = Dictionary(appContext).loaded()
        for (word in listOf("hell", "damn", "crap", "class", "assess", "cocktail", "hello")) assertTrue(word, d.contains(word))
    }

    @Test
    fun abbreviationsAndTyposAreExcluded() {
        val words = lines("words.tsv").map { it.substringBefore('\t') }.toSet()
        for (junk in listOf("ams", "ob", "tio", "tto", "orr", "wel", "ofthe", "iike", "couid", "ohhh", "lt")) {
            assertFalse(junk, junk in words)
        }
        val kept = "a i ok mom hi favorite color neighbor math okay gonna john sarah tv app internet online website text email".split(' ')
        for (word in kept) assertTrue(word, word in words)
    }

    @Test
    fun wordPairsAreWellFormed() {
        val words = lines("words.tsv").map { it.substringBefore('\t') }.toSet()
        val rows = lines("word_pairs.tsv").map { it.split('\t') }
        assertTrue(rows.size > 5_000)
        assertTrue(rows.all { it.size == 2 && it[0] in words && it[1].split(' ').size % 2 == 0 })
        val pairs = Dictionary(appContext).loaded().pairs!!
        assertTrue(pairs.after("for").bonus("our") > pairs.after("for").bonus("or"))
    }

    @Test
    fun commonWordsDecodeFromCleanSwipes() {
        val decoder = GestureDecoder(Dictionary(appContext).loaded())
        val geometry = testGeometry()
        val words = listOf(
            "hello", "world", "the", "this", "that", "keyboard", "people", "because", "through",
            "think", "where", "morning", "please", "tomorrow", "great", "water", "house", "friend"
        )
        for (word in words) {
            val g = gestureFor(word, geometry)
            val results = decoder.decode(g.points, g.times, geometry, 4)
            assertTrue("$word decoded as $results", word in results.take(3))
        }
    }
}
