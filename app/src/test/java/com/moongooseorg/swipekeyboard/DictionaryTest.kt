package com.moongooseorg.swipekeyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DictionaryTest {

    private fun learnedWords() = userWordsFile.readLines().toSet()

    private fun flushed(dictionary: Dictionary, vararg expected: String) {
        dictionary.flush()
        waitUntil("learned words to be saved") { userWordsFile.exists() && learnedWords() == expected.toSet() }
    }

    @Test
    fun lettersOfKeepsOnlyLowercasedAsciiLetters() {
        assertEquals("dont", Dictionary.lettersOf("Don't"))
        assertEquals("", Dictionary.lettersOf("123"))
    }

    @Test
    fun keysOfCollapsesRepeatedLetters() {
        assertEquals("helo", Dictionary.keysOf("Hello"))
        assertEquals("banana", Dictionary.keysOf("banana"))
        assertEquals("", Dictionary.keysOf(""))
    }

    @Test
    fun unloadedDictionaryIsInert() {
        val d = unloadedDictionary("hello\t10")
        assertFalse(d.ready)
        d.learn("hello", true)
        assertEquals(emptyList<String>(), d.suggest("hel", 3))
        assertFalse(d.isLearned("hello"))
    }

    @Test
    fun loadSkipsMalformedLines() {
        val d = unloadedDictionary("notab\n\t5\nbad\tx\n\nhello\t10").loaded()
        assertTrue(d.contains("hello"))
        assertFalse(d.contains("notab"))
        assertFalse(d.contains("bad"))
    }

    @Test
    fun containsIgnoresCase() {
        val d = dictionaryOf("hello" to 10)
        assertTrue(d.contains("HeLLo"))
        assertFalse(d.contains("help"))
    }

    @Test
    fun firstPersonPronounIsCapitalised() {
        val d = dictionaryOf("i" to 1000, "i'm" to 900, "in" to 800)
        assertEquals(setOf("I", "I'm", "in"), d.suggest("i", 3).toSet())
    }

    @Test
    fun candidatesMatchFirstAndLastLetters() {
        val d = dictionaryOf("hello" to 10, "halo" to 10, "help" to 10)
        assertEquals(setOf("hello", "halo"), d.candidates('h', 'o').map { it.word }.toSet())
        assertTrue(d.candidates('x', 'z').isEmpty())
    }

    @Test
    fun suggestRanksCompletionsByFrequency() {
        val d = dictionaryOf("help" to 1000, "hero" to 5000, "herd" to 100, "world" to 9000)
        assertEquals(listOf("hero", "help", "herd"), d.suggest("he", 5))
    }

    @Test
    fun suggestPrefersShorterCompletionsOfEqualFrequency() {
        val d = dictionaryOf("helpfulness" to 100, "help" to 100)
        assertEquals(listOf("help", "helpfulness"), d.suggest("hel", 3))
    }

    @Test
    fun suggestFavoursTheExactWord() {
        val d = dictionaryOf("the" to 100, "them" to 1000)
        assertEquals("the", d.suggest("the", 3).first())
    }

    @Test
    fun suggestHonoursTheLimit() {
        val d = dictionaryOf("ha" to 1, "hb" to 2, "hc" to 3, "hd" to 4)
        assertEquals(2, d.suggest("h", 2).size)
    }

    @Test
    fun suggestCorrectsASingleTypo() {
        val d = dictionaryOf("hello" to 1000)
        for (typo in listOf("hrllo", "hlelo", "helo", "heello", "hellp")) {
            assertEquals(typo, listOf("hello"), d.suggest(typo, 3))
        }
    }

    @Test
    fun suggestRejectsTwoTyposAndWrongFirstLetter() {
        val d = dictionaryOf("hello" to 1000)
        assertTrue(d.suggest("hrklo", 3).isEmpty())
        assertTrue(d.suggest("jello", 3).isEmpty())
    }

    @Test
    fun suggestDoesNotCorrectASingleLetter() {
        assertEquals(listOf("hi"), dictionaryOf("hi" to 10, "a" to 10).suggest("h", 3))
        assertTrue(dictionaryOf("ab" to 10).suggest("b", 3).isEmpty())
    }

    @Test
    fun suggestRestoresMissingApostrophes() {
        assertEquals(listOf("don't"), dictionaryOf("don't" to 10).suggest("dont", 3))
    }

    @Test
    fun suggestIgnoresInputWithoutLetters() {
        val d = dictionaryOf("hello" to 10)
        for (input in listOf("", "12", "'")) assertTrue(d.suggest(input, 3).isEmpty())
    }

    @Test
    fun similarFindsWordsOneLetterAway() {
        val d = dictionaryOf("form" to 50, "from" to 500, "farm" to 20, "dorm" to 10, "forum" to 5, "former" to 900)
        assertEquals(listOf("from", "farm", "dorm", "forum"), d.similar("Form", 10))
        assertEquals(listOf("from"), d.similar("form", 1))
        assertTrue(d.similar("", 3).isEmpty())
    }

    @Test
    fun newWordsNeedTwoImplicitUses() {
        val d = dictionaryOf("hello" to 10)
        d.learn("Moongoose", false)
        assertTrue(d.isLearned("moongoose"))
        assertFalse(d.contains("moongoose"))
        assertTrue(d.suggest("moon", 3).isEmpty())
        d.learn("Moongoose", false)
        assertEquals(listOf("Moongoose"), d.suggest("moon", 3))
    }

    @Test
    fun explicitLearningIsImmediate() {
        val d = dictionaryOf("hello" to 10)
        d.learn("moongoose", true)
        assertTrue(d.contains("moongoose"))
        assertEquals(listOf("moongoose"), d.candidates('m', 'e').map { it.word })
    }

    @Test
    fun learningRaisesRanking() {
        val d = dictionaryOf("help" to 1000, "hello" to 900)
        assertEquals("help", d.suggest("hel", 3).first())
        repeat(3) { d.learn("hello", false) }
        assertEquals("hello", d.suggest("hel", 3).first())
    }

    @Test
    fun invalidWordsAreNotLearned() {
        val d = dictionaryOf("hello" to 10)
        for (word in listOf("", "  ", "''", "abc1", "two words", "b")) {
            d.learn(word, true)
            assertFalse("'$word'", d.isLearned(word))
        }
        d.learn("a", true)
        d.learn("I", true)
        assertTrue(d.isLearned("a"))
        assertTrue(d.isLearned("i"))
    }

    @Test
    fun learnedWordsSurviveAReload() {
        val d = dictionaryOf("hello" to 10)
        d.learn("Moongoose", true)
        d.learn("hello", false)
        flushed(d, "Moongoose\t2", "hello\t1")
        val reloaded = dictionaryOf("hello" to 10)
        assertEquals(listOf("Moongoose"), reloaded.suggest("moon", 3))
        assertTrue(reloaded.isLearned("hello"))
    }

    @Test
    fun learningSavesAutomaticallyAfterADelay() {
        val d = dictionaryOf("hello" to 10)
        d.learn("hello", false)
        advanceTime(2900)
        Thread.sleep(50)
        assertFalse(userWordsFile.exists())
        advanceTime(200)
        waitUntil("automatic save") { userWordsFile.exists() && learnedWords() == setOf("hello\t1") }
    }

    @Test
    fun malformedUserLinesAreSkipped() {
        userWordsFile.parentFile?.mkdirs()
        userWordsFile.writeText("broken\n\t4\nbad\tx\nmoongoose\t2\n")
        val d = dictionaryOf("hello" to 10)
        assertTrue(d.contains("moongoose"))
        assertFalse(d.isLearned("broken"))
        assertFalse(d.isLearned("bad"))
    }

    @Test
    fun forgetRemovesLearnedWords() {
        val d = dictionaryOf("hello" to 10)
        d.learn("moongoose", true)
        assertTrue(d.forget("Moongoose"))
        assertFalse(d.isLearned("moongoose"))
        assertTrue(d.suggest("moon", 3).isEmpty())
        assertTrue(d.candidates('m', 'e').isEmpty())
        flushed(d)
    }

    @Test
    fun forgetKeepsBuiltInWords() {
        val d = dictionaryOf("hello" to 10)
        d.learn("hello", false)
        assertTrue(d.forget("hello"))
        assertFalse(d.isLearned("hello"))
        assertTrue(d.contains("hello"))
    }

    @Test
    fun forgetReportsWhenNothingWasLearned() {
        val d = dictionaryOf("hello" to 10)
        assertFalse(d.forget("hello"))
        assertFalse(d.forget("unknown"))
    }

    @Test
    fun blockedWordsAreHiddenByDefault() {
        val d = dictionaryOf("ass" to 500, "assess" to 100, "class" to 100, blocked = listOf(" ASS ", ""))
        assertFalse(d.contains("Ass"))
        assertEquals(listOf("assess"), d.suggest("ass", 3))
        assertFalse(d.candidates('a', 's').filter { d.isEligible(it) }.any { it.word == "ass" })
        assertTrue(d.contains("class"))
    }

    @Test
    fun blockedWordsAppearOnceAllowed() {
        val d = dictionaryOf("ass" to 500, blocked = listOf("ass"))
        d.allowOffensive = true
        assertEquals(listOf("ass"), d.suggest("as", 3))
        d.allowOffensive = false
        assertTrue(d.suggest("as", 3).isEmpty())
    }

    @Test
    fun blockedWordsAreNotLearned() {
        val d = dictionaryOf("hello" to 10, blocked = listOf("naughty"))
        d.learn("Naughty", true)
        assertFalse(d.isLearned("naughty"))
        d.allowOffensive = true
        d.learn("Naughty", true)
        assertTrue(d.contains("naughty"))
    }

    @Test
    fun previouslyLearnedBlockedWordsAreHiddenButKept() {
        val d = dictionaryOf("hello" to 10, blocked = listOf("naughty"))
        d.allowOffensive = true
        d.learn("naughty", true)
        d.allowOffensive = false
        assertTrue(d.suggest("naug", 3).isEmpty())
        flushed(d, "naughty\t2")
        d.allowOffensive = true
        assertEquals(listOf("naughty"), d.suggest("naug", 3))
    }
}
