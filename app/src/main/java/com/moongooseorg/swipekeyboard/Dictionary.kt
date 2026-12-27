package com.moongooseorg.swipekeyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors
import kotlin.math.ln
import kotlin.math.max

class Dictionary(
    private val context: Context,
    private val openAsset: (String) -> InputStream = { context.assets.open(it) }
) {

    class Entry(val word: String, val letters: String, val keys: String, val baseFreq: Long) {
        var userCount = 0
        var prior = 0f
    }

    @Volatile
    var ready = false
        private set

    @Volatile
    var pairs: WordPairs? = null
        private set

    @Volatile
    var allowOffensive = false

    @Volatile
    private var blocked: Set<String> = emptySet()

    private var entries = HashMap<String, Entry>()
    private var byPair = HashMap<Int, ArrayList<Entry>>()
    private var byFirst = Array(26) { ArrayList<Entry>() }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val saveRunnable = Runnable { saveNow() }
    private val userFile get() = File(context.filesDir, USER_FILE)

    fun load() {
        io.execute {
            blocked = openAsset(BLOCKED_FILE).bufferedReader().useLines { lines ->
                lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toHashSet()
            }
            val newEntries = HashMap<String, Entry>(60_000)
            openAsset(ASSET_FILE).bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val tab = line.indexOf('\t')
                    if (tab <= 0) return@forEach
                    val raw = line.substring(0, tab)
                    val freq = line.substring(tab + 1).toLongOrNull() ?: return@forEach
                    val display = if (raw == "i" || raw.startsWith("i'")) "I" + raw.substring(1) else raw
                    newEntries[raw] = Entry(display, lettersOf(raw), keysOf(raw), freq)
                }
            }
            val file = userFile
            if (file.exists()) {
                file.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val tab = line.lastIndexOf('\t')
                        if (tab <= 0) return@forEach
                        val word = line.substring(0, tab)
                        val count = line.substring(tab + 1).toIntOrNull() ?: return@forEach
                        val key = word.lowercase()
                        val entry = newEntries.getOrPut(key) { Entry(word, lettersOf(word), keysOf(word), 0) }
                        entry.userCount = count
                    }
                }
            }
            val newPair = HashMap<Int, ArrayList<Entry>>()
            val newFirst = Array(26) { ArrayList<Entry>() }
            newEntries.values.forEach { e ->
                computePrior(e)
                index(e, newPair, newFirst)
            }
            mainHandler.post {
                entries = newEntries
                byPair = newPair
                byFirst = newFirst
                ready = true
            }
            pairs = WordPairs.read(openAsset(PAIRS_FILE))
        }
    }

    fun candidates(first: Char, last: Char): List<Entry> = byPair[pairKey(first, last)] ?: emptyList()

    fun isEligible(e: Entry) = (e.baseFreq > 0 || e.userCount >= 2) && !isBlocked(e.word)

    private fun isBlocked(word: String) = !allowOffensive && word.lowercase() in blocked

    fun contains(word: String): Boolean = entries[word.lowercase()]?.let { isEligible(it) } ?: false

    fun isLearned(word: String): Boolean = (entries[word.lowercase()]?.userCount ?: 0) > 0

    fun suggest(typed: String, limit: Int): List<String> {
        if (!ready) return emptyList()
        val prefix = lettersOf(typed)
        if (prefix.isEmpty() || prefix[0] !in 'a'..'z') return emptyList()
        val exactKey = typed.lowercase()
        val scored = ArrayList<Pair<Entry, Float>>()
        for (e in byFirst[prefix[0] - 'a']) {
            if (!isEligible(e)) continue
            val score = when {
                e.word.lowercase() == exactKey -> e.prior + 4f
                e.letters.startsWith(prefix) -> e.prior - 0.35f * (e.letters.length - prefix.length)
                prefix.length >= 2 && kotlin.math.abs(e.letters.length - prefix.length) <= 1 &&
                    editDistanceAtMostOne(e.letters, prefix) -> e.prior - 3f
                else -> continue
            }
            scored.add(e to score)
        }
        scored.sortByDescending { it.second }
        return scored.asSequence().map { it.first.word }.distinct().take(limit).toList()
    }

    /** Words that differ from this one by at most one letter, most common first. */
    fun similar(word: String, limit: Int): List<String> {
        val letters = lettersOf(word)
        if (!ready || letters.isEmpty()) return emptyList()
        val key = word.lowercase()
        return entries.values.asSequence()
            .filter { kotlin.math.abs(it.letters.length - letters.length) <= 1 && editDistanceAtMostOne(it.letters, letters) }
            .filter { it.word.lowercase() != key && isEligible(it) }
            .sortedByDescending { it.prior }
            .map { it.word }
            .take(limit)
            .toList()
    }

    fun learn(word: String, explicit: Boolean) {
        if (!ready) return
        val clean = word.trim()
        if (clean.isEmpty() || !clean.all { it.isLetter() || it == '\'' } || !clean.any { it.isLetter() }) return
        val key = clean.lowercase()
        if (clean.length < 2 && key != "a" && key != "i") return
        if (isBlocked(key)) return
        var e = entries[key]
        if (e == null) {
            e = Entry(clean, lettersOf(clean), keysOf(clean), 0)
            entries[key] = e
            index(e, byPair, byFirst)
        }
        e.userCount = if (explicit) max(e.userCount + 1, 2) else e.userCount + 1
        computePrior(e)
        scheduleSave()
    }

    fun forget(word: String): Boolean {
        val key = word.lowercase()
        val e = entries[key] ?: return false
        if (e.userCount == 0) return false
        if (e.baseFreq == 0L) {
            entries.remove(key)
            unindex(e)
        } else {
            e.userCount = 0
            computePrior(e)
        }
        scheduleSave()
        return true
    }

    fun flush() {
        if (!ready) return
        mainHandler.removeCallbacks(saveRunnable)
        saveNow()
    }

    private fun scheduleSave() {
        mainHandler.removeCallbacks(saveRunnable)
        mainHandler.postDelayed(saveRunnable, 3000)
    }

    private fun saveNow() {
        val snapshot = entries.values.filter { it.userCount > 0 }.map { it.word to it.userCount }
        io.execute {
            val file = userFile
            val tmp = File(file.parentFile, "$USER_FILE.tmp")
            tmp.bufferedWriter().use { w ->
                snapshot.forEach { (word, count) -> w.write("$word\t$count\n") }
            }
            tmp.renameTo(file)
        }
    }

    private fun computePrior(e: Entry) {
        val base = if (e.baseFreq > 0) ln(e.baseFreq.toDouble()) else 7.0
        e.prior = (base + 1.2 * ln(1.0 + e.userCount)).toFloat()
    }

    private fun index(e: Entry, pair: HashMap<Int, ArrayList<Entry>>, first: Array<ArrayList<Entry>>) {
        if (e.letters.isEmpty()) return
        first[e.letters[0] - 'a'].add(e)
        pair.getOrPut(pairKey(e.keys.first(), e.keys.last())) { ArrayList() }.add(e)
    }

    private fun unindex(e: Entry) {
        if (e.letters.isEmpty()) return
        byFirst[e.letters[0] - 'a'].remove(e)
        byPair[pairKey(e.keys.first(), e.keys.last())]?.remove(e)
    }

    companion object {
        private const val ASSET_FILE = "words.tsv"
        private const val PAIRS_FILE = "word_pairs.tsv"
        private const val BLOCKED_FILE = "blocked_words.txt"
        private const val USER_FILE = "user_words.tsv"

        fun lettersOf(word: String): String = word.lowercase().filter { it in 'a'..'z' }

        fun keysOf(word: String): String {
            val letters = lettersOf(word)
            val sb = StringBuilder(letters.length)
            for (c in letters) if (sb.isEmpty() || sb.last() != c) sb.append(c)
            return sb.toString()
        }

        private fun pairKey(first: Char, last: Char) = (first - 'a') * 26 + (last - 'a')

        private fun editDistanceAtMostOne(a: String, b: String): Boolean {
            if (a == b) return true
            if (a.length == b.length) {
                var i = 0
                while (i < a.length && a[i] == b[i]) i++
                if (i == a.length) return true
                if (a.substring(i + 1) == b.substring(i + 1)) return true
                return i + 1 < a.length && a[i] == b[i + 1] && a[i + 1] == b[i] && a.substring(i + 2) == b.substring(i + 2)
            }
            val (s, l) = if (a.length < b.length) a to b else b to a
            if (l.length - s.length != 1) return false
            var i = 0
            while (i < s.length && s[i] == l[i]) i++
            return s.substring(i) == l.substring(i + 1)
        }
    }
}
