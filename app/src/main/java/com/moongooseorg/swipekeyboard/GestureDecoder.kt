package com.moongooseorg.swipekeyboard

import android.graphics.PointF
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

class KeyGeometry(val centers: Map<Char, PointF>, val keyWidth: Float, val keyHeight: Float)

class GestureDecoder(private val dictionary: Dictionary) {

    private class Candidate(val word: String, val score: Float)

    private class Features(
        val turnX: FloatArray,
        val turnY: FloatArray,
        val softX: FloatArray,
        val softY: FloatArray,
        val dwellX: FloatArray,
        val dwellY: FloatArray
    )

    fun decode(
        raw: List<PointF>,
        times: LongArray,
        geometry: KeyGeometry,
        limit: Int,
        previous: String? = null,
        rejected: Set<String> = emptySet()
    ): List<String> {
        if (!dictionary.ready || limit < 1 || raw.size < 2 || geometry.keyWidth <= 0f || geometry.keyHeight <= 0f) return emptyList()

        val cx = FloatArray(26)
        val cy = FloatArray(26)
        for (c in 'a'..'z') {
            val p = geometry.centers[c] ?: return emptyList()
            cx[c - 'a'] = p.x / geometry.keyWidth
            cy[c - 'a'] = p.y / geometry.keyHeight
        }

        val xs = FloatArray(raw.size) { raw[it].x / geometry.keyWidth }
        val ys = FloatArray(raw.size) { raw[it].y / geometry.keyHeight }

        val (ux, uy) = resample(xs, ys, SAMPLES)
        val (dx, dy) = resampleBySpacing(xs, ys, PRUNE_SPACING)

        val features = extractFeatures(xs, ys, times, dx, dy)

        val starts = nearestKeys(ux[0], uy[0], cx, cy)
        val ends = nearestKeys(ux[SAMPLES - 1], uy[SAMPLES - 1], cx, cy)

        val misses = missCosts(dx, dy, cx, cy)
        val missRow = FloatArray(dx.size)
        val context = previous?.let { dictionary.pairs?.after(it) }

        val results = ArrayList<Candidate>(limit + 1)
        val ix = FloatArray(SAMPLES)
        val iy = FloatArray(SAMPLES)
        val prev = FloatArray(SAMPLES + 1)
        val cur = FloatArray(SAMPLES + 1)

        for (s in starts) for (e in ends) {
            for (entry in dictionary.candidates('a' + s, 'a' + e)) {
                if (!dictionary.isEligible(entry)) continue
                val keys = entry.keys
                if (keys.length < 2) continue
                val k0 = keys[0] - 'a'
                val kn = keys[keys.length - 1] - 'a'
                val startDist = hypot(ux[0] - cx[k0], uy[0] - cy[k0])
                val endDist = hypot(ux[SAMPLES - 1] - cx[kn], uy[SAMPLES - 1] - cy[kn])
                val endCost = (startDist * startDist + endDist * endDist) / (2f * END_SIGMA * END_SIGMA)

                // The remaining costs only lower the score, so stop as soon as the word cannot make the list.
                val toBeat = if (results.size < limit) Float.NEGATIVE_INFINITY else results.last().score
                var score = BETA * entry.prior + CONTEXT_WEIGHT * (context?.bonus(entry.word) ?: 0f) - endCost
                if (rejected.isNotEmpty() && entry.word.lowercase() in rejected) score -= REJECTED_PENALTY
                if (score <= toBeat) continue
                score -= missCost(keys, misses, missRow)
                if (score <= toBeat) continue
                score -= featureCost(keys, features, cx, cy)
                if (score <= toBeat) continue
                idealPath(keys, cx, cy, ix, iy)
                val cost = dtw(ux, uy, ix, iy, prev, cur, SIGMA * sqrt(2f * (score - toBeat)))
                score -= (cost * cost) / (2f * SIGMA * SIGMA)
                if (score <= toBeat) continue

                val at = results.indexOfFirst { it.score < score }
                results.add(if (at < 0) results.size else at, Candidate(entry.word, score))
                if (results.size > limit) results.removeAt(limit)
            }
        }

        return results.map { it.word }
    }

    private fun featureCost(keys: String, f: Features, cx: FloatArray, cy: FloatArray): Float {
        var total = 0f

        for (t in f.turnX.indices) {
            val d = min(nearestKeyDistance(f.turnX[t], f.turnY[t], keys, cx, cy), MAX_FEATURE_DIST)
            total += d * d / (2f * TURN_SIGMA * TURN_SIGMA)
        }

        for (j in 1 until keys.length - 1) {
            val a = keys[j - 1] - 'a'
            val b = keys[j] - 'a'
            val c = keys[j + 1] - 'a'
            val angle = angleBetween(cx[b] - cx[a], cy[b] - cy[a], cx[c] - cx[b], cy[c] - cy[b])
            if (angle < WORD_BEND_DEG) continue
            var d = MAX_FEATURE_DIST
            for (s in f.softX.indices) d = min(d, hypot(f.softX[s] - cx[b], f.softY[s] - cy[b]))
            total += d * d / (2f * BEND_SIGMA * BEND_SIGMA)
        }

        for (w in f.dwellX.indices) {
            val d = min(nearestKeyDistance(f.dwellX[w], f.dwellY[w], keys, cx, cy), MAX_FEATURE_DIST)
            total += DWELL_WEIGHT * d * d / (2f * DWELL_SIGMA * DWELL_SIGMA)
        }
        return total
    }

    private fun nearestKeyDistance(x: Float, y: Float, keys: String, cx: FloatArray, cy: FloatArray): Float {
        var best = Float.MAX_VALUE
        for (ch in keys) {
            val k = ch - 'a'
            best = min(best, hypot(x - cx[k], y - cy[k]))
        }
        return best
    }

    private fun extractFeatures(xs: FloatArray, ys: FloatArray, times: LongArray, dx: FloatArray, dy: FloatArray): Features {
        val n = dx.size
        val spacing = if (n > 1) pathLength(dx, dy) / (n - 1) else 0f
        val total = spacing * (n - 1)
        val w = if (spacing > 0f) max(2, (TURN_WINDOW / spacing).roundToInt()) else 2
        val angles = FloatArray(n)
        for (i in w until n - w) {
            angles[i] = angleBetween(dx[i] - dx[i - w], dy[i] - dy[i - w], dx[i + w] - dx[i], dy[i + w] - dy[i])
        }
        fun interior(i: Int) = i * spacing >= END_EXCLUSION && total - i * spacing >= END_EXCLUSION

        val turnX = ArrayList<Float>()
        val turnY = ArrayList<Float>()
        val softX = ArrayList<Float>()
        val softY = ArrayList<Float>()
        var i = 0
        while (i < n) {
            if (angles[i] < SOFT_TURN_DEG || !interior(i)) {
                i++
                continue
            }
            var peak = i
            while (i < n && angles[i] >= SOFT_TURN_DEG) {
                if (angles[i] > angles[peak]) peak = i
                i++
            }
            softX.add(dx[peak])
            softY.add(dy[peak])
            if (angles[peak] >= TURN_DEG) {
                turnX.add(dx[peak])
                turnY.add(dy[peak])
            }
        }

        val dwellX = ArrayList<Float>()
        val dwellY = ArrayList<Float>()
        if (times.size == xs.size && xs.size >= 5) {
            val m = xs.size
            val dist = FloatArray(m)
            for (k in 1 until m) dist[k] = dist[k - 1] + hypot(xs[k] - xs[k - 1], ys[k] - ys[k - 1])
            val pathTotal = dist[m - 1]
            val speed = FloatArray(m) { -1f }
            var lo = 0
            var hi = 0
            for (k in 0 until m) {
                while (times[k] - times[lo] > SPEED_WINDOW_MS) lo++
                if (hi < k) hi = k
                while (hi + 1 < m && times[hi + 1] - times[k] <= SPEED_WINDOW_MS) hi++
                val dt = times[hi] - times[lo]
                if (dt > 0) speed[k] = (dist[hi] - dist[lo]) / dt
            }
            val interiorSpeeds = (0 until m)
                .filter { speed[it] >= 0f && dist[it] >= END_EXCLUSION && pathTotal - dist[it] >= END_EXCLUSION }
                .map { speed[it] }
                .sorted()
            if (interiorSpeeds.size >= 5) {
                val threshold = interiorSpeeds[interiorSpeeds.size / 2] * DWELL_SPEED_RATIO
                var k = 0
                while (k < m) {
                    val isSlow = speed[k] in 0f..threshold && dist[k] >= END_EXCLUSION && pathTotal - dist[k] >= END_EXCLUSION
                    if (!isSlow) {
                        k++
                        continue
                    }
                    var slowest = k
                    while (k < m && speed[k] in 0f..threshold) {
                        if (speed[k] < speed[slowest]) slowest = k
                        k++
                    }
                    val px = xs[slowest]
                    val py = ys[slowest]
                    var nearTurn = false
                    for (t in turnX.indices) {
                        if (hypot(turnX[t] - px, turnY[t] - py) < DWELL_TURN_EXCLUSION) nearTurn = true
                    }
                    if (!nearTurn) {
                        dwellX.add(px)
                        dwellY.add(py)
                    }
                }
            }
        }

        return Features(
            turnX.toFloatArray(), turnY.toFloatArray(),
            softX.toFloatArray(), softY.toFloatArray(),
            dwellX.toFloatArray(), dwellY.toFloatArray()
        )
    }

    private fun nearestKeys(x: Float, y: Float, cx: FloatArray, cy: FloatArray): List<Int> =
        (0 until 26)
            .map { it to hypot(x - cx[it], y - cy[it]) }
            .filter { it.second <= ENDPOINT_RADIUS }
            .sortedBy { it.second }
            .map { it.first }

    private fun missCosts(dx: FloatArray, dy: FloatArray, cx: FloatArray, cy: FloatArray) = Array(26) { k ->
        FloatArray(dx.size) { i ->
            val beyond = max(0f, hypot(dx[i] - cx[k], dy[i] - cy[k]) - FREE_MISS)
            beyond * beyond / (2f * MISS_SIGMA * MISS_SIGMA)
        }
    }

    /** The least total cost of visiting every key in order along the path. */
    private fun missCost(keys: String, misses: Array<FloatArray>, row: FloatArray): Float {
        row.fill(0f)
        for (c in keys) {
            val miss = misses[c - 'a']
            var best = Float.MAX_VALUE
            for (i in row.indices) {
                best = min(best, row[i] + miss[i])
                row[i] = best
            }
        }
        return row[row.size - 1]
    }

    private fun idealPath(keys: String, cx: FloatArray, cy: FloatArray, outX: FloatArray, outY: FloatArray) {
        val px = FloatArray(keys.length) { cx[keys[it] - 'a'] }
        val py = FloatArray(keys.length) { cy[keys[it] - 'a'] }
        val (rx, ry) = resample(px, py, SAMPLES)
        rx.copyInto(outX)
        ry.copyInto(outY)
    }

    private fun dtw(ax: FloatArray, ay: FloatArray, bx: FloatArray, by: FloatArray, prev: FloatArray, cur: FloatArray, limit: Float): Float {
        val n = ax.size
        val m = bx.size
        prev.fill(Float.MAX_VALUE)
        prev[0] = 0f
        var p = prev
        var c = cur
        for (i in 1..n) {
            c[0] = Float.MAX_VALUE
            var best = Float.MAX_VALUE
            for (j in 1..m) {
                val ex = ax[i - 1] - bx[j - 1]
                val ey = ay[i - 1] - by[j - 1]
                c[j] = sqrt(ex * ex + ey * ey) + min(p[j - 1], min(p[j], c[j - 1]))
                best = min(best, c[j])
            }
            if (best / n > limit) return Float.POSITIVE_INFINITY
            val t = p
            p = c
            c = t
        }
        return p[m] / n
    }

    companion object {
        private const val SAMPLES = 64
        private const val PRUNE_SPACING = 0.15f
        private const val FREE_MISS = 0.9f
        private const val MISS_SIGMA = 0.5f
        private const val ENDPOINT_RADIUS = 2f
        private const val SIGMA = 0.35f
        private const val END_SIGMA = 0.6f
        private const val BETA = 0.45f
        private const val CONTEXT_WEIGHT = 0.25f
        private const val REJECTED_PENALTY = 3f

        private const val TURN_WINDOW = 0.5f
        private const val TURN_DEG = 50f
        private const val SOFT_TURN_DEG = 25f
        private const val WORD_BEND_DEG = 70f
        private const val END_EXCLUSION = 0.4f
        private const val TURN_SIGMA = 0.45f
        private const val BEND_SIGMA = 0.6f
        private const val MAX_FEATURE_DIST = 2f

        private const val SPEED_WINDOW_MS = 30L
        private const val DWELL_SPEED_RATIO = 0.45f
        private const val DWELL_TURN_EXCLUSION = 0.6f
        private const val DWELL_SIGMA = 0.6f
        private const val DWELL_WEIGHT = 0.5f

        private fun angleBetween(ax: Float, ay: Float, bx: Float, by: Float): Float {
            val la = hypot(ax, ay)
            val lb = hypot(bx, by)
            if (la < 1e-6f || lb < 1e-6f) return 0f
            val cos = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1f, 1f)
            return Math.toDegrees(acos(cos).toDouble()).toFloat()
        }

        private fun pathLength(xs: FloatArray, ys: FloatArray): Float {
            var len = 0f
            for (i in 1 until xs.size) len += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            return len
        }

        fun resample(xs: FloatArray, ys: FloatArray, n: Int): Pair<FloatArray, FloatArray> {
            val outX = FloatArray(n)
            val outY = FloatArray(n)
            val total = pathLength(xs, ys)
            if (total <= 1e-6f || xs.size < 2) {
                outX.fill(xs[0])
                outY.fill(ys[0])
                return outX to outY
            }
            val step = total / (n - 1)
            outX[0] = xs[0]
            outY[0] = ys[0]
            var count = 1
            var acc = 0f
            var x0 = xs[0]
            var y0 = ys[0]
            var i = 1
            while (i < xs.size && count < n) {
                val x1 = xs[i]
                val y1 = ys[i]
                val seg = hypot(x1 - x0, y1 - y0)
                if (seg > 0f && acc + seg >= step) {
                    val t = (step - acc) / seg
                    val nx = x0 + t * (x1 - x0)
                    val ny = y0 + t * (y1 - y0)
                    outX[count] = nx
                    outY[count] = ny
                    count++
                    x0 = nx
                    y0 = ny
                    acc = 0f
                } else {
                    acc += seg
                    x0 = x1
                    y0 = y1
                    i++
                }
            }
            while (count < n) {
                outX[count] = xs[xs.size - 1]
                outY[count] = ys[ys.size - 1]
                count++
            }
            return outX to outY
        }

        fun resampleBySpacing(xs: FloatArray, ys: FloatArray, spacing: Float): Pair<FloatArray, FloatArray> {
            val n = (pathLength(xs, ys) / spacing).toInt().coerceIn(2, 400)
            return resample(xs, ys, n)
        }
    }
}
