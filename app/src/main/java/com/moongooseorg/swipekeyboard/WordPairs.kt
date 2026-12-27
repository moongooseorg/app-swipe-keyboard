package com.moongooseorg.swipekeyboard

import java.io.InputStream
import kotlin.math.ln
import kotlin.math.min

/** How much more or less likely a word becomes, in log units, given the word before it. */
class WordPairs private constructor(
    private val ids: Map<String, Int>,
    private val rows: Map<String, Row>,
    private val followerTotals: LongArray,
    private val total: Double,
    private val smallestCount: Int
) {

    private class Row(val followers: IntArray, val counts: IntArray, val total: Long)

    inner class Context internal constructor(private val previous: String) {
        private val row = rows[previous] ?: rows[previousPart(previous)]

        fun bonus(word: String): Float {
            val row = row ?: return 0f
            val id = ids[followingPart(word.lowercase())] ?: return 0f
            val expected = row.total * followerTotals[id].toDouble() / total
            if (expected <= 0.0) return 0f
            val at = row.followers.binarySearch(id)
            // Rare pairs are missing from the data, so absence only counts against a pair that should have been common.
            val value = if (at >= 0) ln(row.counts[at] / expected) else min(0.0, ln(smallestCount / expected))
            return value.toFloat().coerceIn(MIN_BONUS, MAX_BONUS)
        }
    }

    fun after(previous: String) = Context(previous.lowercase())

    companion object {
        private const val MIN_BONUS = -4f
        private const val MAX_BONUS = 6f

        val EMPTY = WordPairs(emptyMap(), emptyMap(), LongArray(0), 1.0, 1)

        /** Each line is a word, a tab, then space-separated "follower count" pairs. */
        fun read(input: InputStream): WordPairs {
            val ids = HashMap<String, Int>()
            val rows = HashMap<String, Row>()
            var totals = LongArray(1024)
            var total = 0L
            var smallest = Int.MAX_VALUE
            input.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val tab = line.indexOf('\t')
                    if (tab <= 0) return@forEach
                    val parts = line.substring(tab + 1).split(' ')
                    val pairs = ArrayList<Pair<Int, Int>>(parts.size / 2)
                    for (i in 0 until parts.size - 1 step 2) {
                        val count = parts[i + 1].toIntOrNull() ?: continue
                        if (count <= 0) continue
                        val id = ids.getOrPut(parts[i]) { ids.size }
                        if (id >= totals.size) totals = totals.copyOf(totals.size * 2)
                        totals[id] += count.toLong()
                        smallest = min(smallest, count)
                        pairs.add(id to count)
                    }
                    if (pairs.isEmpty()) return@forEach
                    pairs.sortBy { it.first }
                    val rowTotal = pairs.sumOf { it.second.toLong() }
                    total += rowTotal
                    rows[line.substring(0, tab)] =
                        Row(IntArray(pairs.size) { pairs[it].first }, IntArray(pairs.size) { pairs[it].second }, rowTotal)
                }
            }
            return if (rows.isEmpty()) EMPTY else WordPairs(ids, rows, totals, total.toDouble(), smallest)
        }

        /** The data has no contractions: what follows "I'm" is judged as following "am". */
        private fun previousPart(word: String): String = when (word.substringAfterLast('\'', "")) {
            "t" -> "not"
            "m" -> "am"
            "re" -> "are"
            "ll" -> "will"
            "ve" -> "have"
            "d" -> "would"
            "s" -> "is"
            else -> word
        }

        /** Likewise, "we're" is judged as "we" when it is the word that follows. */
        private fun followingPart(word: String): String = when {
            '\'' !in word -> word
            word == "can't" -> "can"
            word == "won't" -> "will"
            word.endsWith("n't") -> word.dropLast(3)
            else -> word.substringBefore('\'')
        }

        private val SPACES = charArrayOf(' ', '\u00A0')

        /** The word that text ends with, or null if punctuation, a line break or a cut-off window intervenes. */
        fun lastWordOf(text: CharSequence, windowSize: Int): String? {
            val trimmed = text.toString().trimEnd(*SPACES).replace('’', '\'')
            val word = trimmed.takeLastWhile { it.isLetter() || it == '\'' }
            if (word.length == trimmed.length && text.length >= windowSize) return null
            return word.trim('\'').ifEmpty { null }
        }
    }
}
