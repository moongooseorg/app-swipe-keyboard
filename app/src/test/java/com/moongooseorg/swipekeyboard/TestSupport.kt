package com.moongooseorg.swipekeyboard

import android.content.Context
import android.graphics.PointF
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.fail
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.Duration
import kotlin.math.hypot

val appContext: Context get() = RuntimeEnvironment.getApplication()

val userWordsFile: File get() = File(appContext.filesDir, "user_words.tsv")

fun advanceTime(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

fun waitUntil(description: String, condition: () -> Boolean) {
    repeat(4000) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        Thread.sleep(5)
    }
    fail("Timed out waiting for $description")
}

fun unloadedDictionary(words: String, blocked: String = "", pairs: String = ""): Dictionary =
    Dictionary(appContext) { name ->
        when (name) {
            "words.tsv" -> words
            "word_pairs.tsv" -> pairs
            else -> blocked
        }.byteInputStream()
    }

fun Dictionary.loaded(): Dictionary = apply {
    load()
    waitUntil("dictionary to load") { ready && pairs != null }
}

fun dictionaryOf(vararg words: Pair<String, Long>, blocked: List<String> = emptyList(), pairs: String = ""): Dictionary =
    unloadedDictionary(words.joinToString("\n") { "${it.first}\t${it.second}" }, blocked.joinToString("\n"), pairs).loaded()

fun testGeometry(): KeyGeometry {
    val centers = HashMap<Char, PointF>()
    "qwertyuiop".forEachIndexed { i, c -> centers[c] = PointF(50f + i * 100f, 75f) }
    "asdfghjkl".forEachIndexed { i, c -> centers[c] = PointF(100f + i * 100f, 225f) }
    "zxcvbnm".forEachIndexed { i, c -> centers[c] = PointF(200f + i * 100f, 375f) }
    return KeyGeometry(centers, 100f, 150f)
}

class Gesture(val points: List<PointF>, val times: LongArray)

fun gestureFor(word: String, geometry: KeyGeometry, dwellOn: Char? = null): Gesture {
    val keys = Dictionary.keysOf(word).map { geometry.centers.getValue(it) to it }
    val points = arrayListOf(PointF(keys[0].first.x, keys[0].first.y))
    val times = arrayListOf(0L)
    for (i in 1 until keys.size) {
        val from = keys[i - 1].first
        val to = keys[i].first
        val steps = (hypot(to.x - from.x, to.y - from.y) / 10f).toInt().coerceAtLeast(1)
        for (s in 1..steps) {
            val f = s.toFloat() / steps
            points.add(PointF(from.x + (to.x - from.x) * f, from.y + (to.y - from.y) * f))
            times.add(times.last() + 10)
        }
        if (keys[i].second == dwellOn) {
            repeat(15) {
                points.add(PointF(to.x, to.y))
                times.add(times.last() + 10)
            }
        }
    }
    return Gesture(points, times.toLongArray())
}

fun View.descendants(): List<View> =
    listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).descendants() } else emptyList()
