package com.moongooseorg.swipekeyboard

import android.graphics.PointF
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
class GestureDecoderTest {

    private val geometry = testGeometry()

    private fun decode(d: Dictionary, g: Gesture, limit: Int = 4) =
        GestureDecoder(d).decode(g.points, g.times, geometry, limit)

    @Test
    fun decodesWordsFromTheirPaths() {
        val words = listOf("hello", "world", "jump", "quick", "zebra", "happy", "keyboard")
        val d = dictionaryOf(*words.map { it to 100L }.toTypedArray())
        for (word in words) assertEquals(word, decode(d, gestureFor(word, geometry)).first())
    }

    @Test
    fun toleratesAnUnsteadyPath() {
        val d = dictionaryOf("hello" to 100, "jello" to 100, "hero" to 100, "halo" to 100)
        val clean = gestureFor("hello", geometry)
        val noisy = clean.points.mapIndexed { i, p -> PointF(p.x + 12f * sin(i / 4f), p.y + 12f * sin(i / 5f)) }
        assertEquals("hello", decode(d, Gesture(noisy, clean.times)).first())
    }

    @Test
    fun shapeOutweighsFrequency() {
        val d = dictionaryOf("hello" to 10, "halo" to 1_000_000)
        assertEquals("hello", decode(d, gestureFor("hello", geometry)).first())
    }

    @Test
    fun frequencyOrdersWordsWithIdenticalPaths() {
        val g = gestureFor("to", geometry)
        assertEquals(listOf("to", "too"), decode(dictionaryOf("to" to 1000, "too" to 10), g))
        assertEquals(listOf("too", "to"), decode(dictionaryOf("to" to 10, "too" to 1000), g))
    }

    @Test
    fun pausingOnAKeySelectsTheWordContainingIt() {
        val d = dictionaryOf("pit" to 100, "pot" to 100, "put" to 100)
        assertEquals("pot", decode(d, gestureFor("pot", geometry, dwellOn = 'o')).first())
        assertEquals("pit", decode(d, gestureFor("pit", geometry, dwellOn = 'i')).first())
        assertEquals("put", decode(d, gestureFor("put", geometry, dwellOn = 'u')).first())
    }

    @Test
    fun missingTimestampsAreTolerated() {
        val g = gestureFor("hello", geometry)
        assertEquals(listOf("hello"), decode(dictionaryOf("hello" to 10), Gesture(g.points, LongArray(0))))
    }

    @Test
    fun limitCapsTheResults() {
        val d = dictionaryOf("to" to 10, "too" to 10, "tho" to 10)
        assertEquals(1, decode(d, gestureFor("to", geometry), limit = 1).size)
    }

    @Test
    fun invalidInputYieldsNothing() {
        val d = dictionaryOf("hello" to 10)
        val g = gestureFor("hello", geometry)
        val decoder = GestureDecoder(d)
        assertTrue(decoder.decode(emptyList(), LongArray(0), geometry, 4).isEmpty())
        assertTrue(decoder.decode(g.points.take(1), LongArray(1), geometry, 4).isEmpty())
        assertTrue(decoder.decode(g.points, g.times, KeyGeometry(geometry.centers, 0f, 150f), 4).isEmpty())
        assertTrue(decoder.decode(g.points, g.times, KeyGeometry(geometry.centers, 100f, 0f), 4).isEmpty())
        assertTrue(decoder.decode(g.points, g.times, KeyGeometry(geometry.centers - 'm', 100f, 150f), 4).isEmpty())
        assertTrue(decode(unloadedDictionary("hello\t10"), g).isEmpty())
    }

    @Test
    fun gesturesAwayFromTheKeysYieldNothing() {
        val far = Gesture(listOf(PointF(5000f, 5000f), PointF(6000f, 5000f)), longArrayOf(0, 100))
        assertTrue(decode(dictionaryOf("hello" to 10), far).isEmpty())
    }

    @Test
    fun singleKeyWordsAreNotSwipeable() {
        val g = Gesture(listOf(PointF(100f, 225f), PointF(110f, 225f)), longArrayOf(0, 50))
        assertTrue(decode(dictionaryOf("a" to 1000, "aa" to 1000), g).isEmpty())
    }

    @Test
    fun wordsLearnedOnlyOnceAreNotProduced() {
        val d = dictionaryOf("world" to 10)
        d.learn("hello", false)
        assertTrue(decode(d, gestureFor("hello", geometry)).isEmpty())
        d.learn("hello", false)
        assertEquals(listOf("hello"), decode(d, gestureFor("hello", geometry)))
    }

    @Test
    fun blockedWordsFallBackToTheBestPermittedWord() {
        val d = dictionaryOf("shit" to 1000, "sit" to 100, blocked = listOf("shit"))
        val g = gestureFor("shit", geometry)
        assertEquals(listOf("sit"), decode(d, g))
        d.allowOffensive = true
        assertEquals("shit", decode(d, g).first())
    }

    @Test
    fun aMissedLetterDoesNotRuleOutTheWord() {
        val g = gestureFor("hello", geometry)
        val low = g.points.map { PointF(it.x, it.y.coerceAtLeast(220f)) }
        assertEquals("hello", decode(dictionaryOf("hello" to 100, "hall" to 100), Gesture(low, g.times)).first())
    }

    @Test
    fun impreciseEndpointsAreTolerated() {
        val g = gestureFor("hello", geometry)
        val late = g.points.mapIndexed { i, p -> if (i == 0) PointF(p.x + 150f, p.y) else p }
        assertEquals("hello", decode(dictionaryOf("hello" to 100), Gesture(late, g.times)).first())
    }

    @Test
    fun thePreviousWordSeparatesSimilarPaths() {
        val d = dictionaryOf("to" to 100, "too" to 100, pairs = "want\tto 900 too 1\nway\ttoo 900 to 1")
        val g = gestureFor("to", geometry)
        fun after(word: String) = GestureDecoder(d).decode(g.points, g.times, geometry, 4, word).first()
        assertEquals("to", after("want"))
        assertEquals("too", after("way"))
    }

    @Test
    fun resampleSpacesPointsEvenly() {
        val (x, y) = GestureDecoder.resample(floatArrayOf(0f, 1f, 10f), floatArrayOf(0f, 0f, 0f), 11)
        assertArrayEquals(FloatArray(11) { it.toFloat() }, x, 1e-3f)
        assertArrayEquals(FloatArray(11), y, 1e-3f)
    }

    @Test
    fun resampleHandlesAStationaryPath() {
        val (x, y) = GestureDecoder.resample(floatArrayOf(3f, 3f), floatArrayOf(4f, 4f), 5)
        assertArrayEquals(FloatArray(5) { 3f }, x, 0f)
        assertArrayEquals(FloatArray(5) { 4f }, y, 0f)
    }

    @Test
    fun resampleBySpacingBoundsThePointCount() {
        fun count(length: Float) =
            GestureDecoder.resampleBySpacing(floatArrayOf(0f, length), floatArrayOf(0f, 0f), 1f).first.size
        assertEquals(2, count(0.5f))
        assertEquals(50, count(50f))
        assertEquals(400, count(10_000f))
    }
}
