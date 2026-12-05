package com.moongooseorg.swipekeyboard

import android.graphics.PointF
import kotlin.math.hypot
import kotlin.math.min

class KeyGeometry(val centers: Map<Char, PointF>, val keyWidth: Float, val keyHeight: Float)

class GestureDecoder(private val dictionary: Dictionary) {

    private class Candidate(val word: String, val score: Float)

    fun decode(raw: List<PointF>, geometry: KeyGeometry, limit: Int): List<String> {
        if (!dictionary.ready || raw.size < 2 || geometry.keyWidth <= 0f || geometry.keyHeight <= 0f) return emptyList()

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

        val starts = nearestKeys(ux[0], uy[0], cx, cy)
        val ends = nearestKeys(ux[SAMPLES - 1], uy[SAMPLES - 1], cx, cy)

        val results = ArrayList<Candidate>()
        val ix = FloatArray(SAMPLES)
        val iy = FloatArray(SAMPLES)
        val prev = FloatArray(SAMPLES + 1)
        val cur = FloatArray(SAMPLES + 1)

        for (s in starts) for (e in ends) {
            for (entry in dictionary.candidates('a' + s, 'a' + e)) {
                if (!dictionary.isEligible(entry)) continue
                val keys = entry.keys
                if (keys.length < 2) continue
                if (!passesPrune(keys, dx, dy, cx, cy)) continue

                idealPath(keys, cx, cy, ix, iy)
                val cost = dtw(ux, uy, ix, iy, prev, cur)
                val k0 = keys[0] - 'a'
                val kn = keys[keys.length - 1] - 'a'
                val startDist = hypot(ux[0] - cx[k0], uy[0] - cy[k0])
                val endDist = hypot(ux[SAMPLES - 1] - cx[kn], uy[SAMPLES - 1] - cy[kn])
                val endCost = (startDist * startDist + endDist * endDist) / (2f * END_SIGMA * END_SIGMA)
                val score = -(cost * cost) / (2f * SIGMA * SIGMA) - endCost + BETA * entry.prior
                results.add(Candidate(entry.word, score))
            }
        }

        results.sortByDescending { it.score }
        return results.asSequence().map { it.word }.distinct().take(limit).toList()
    }

    private fun nearestKeys(x: Float, y: Float, cx: FloatArray, cy: FloatArray): List<Int> =
        (0 until 26)
            .map { it to hypot(x - cx[it], y - cy[it]) }
            .filter { it.second <= ENDPOINT_RADIUS }
            .sortedBy { it.second }
            .take(3)
            .map { it.first }

    private fun passesPrune(keys: String, dx: FloatArray, dy: FloatArray, cx: FloatArray, cy: FloatArray): Boolean {
        var idx = 0
        for (c in keys) {
            val k = c - 'a'
            while (idx < dx.size && hypot(dx[idx] - cx[k], dy[idx] - cy[k]) > PRUNE_RADIUS) idx++
            if (idx == dx.size) return false
        }
        return true
    }

    private fun idealPath(keys: String, cx: FloatArray, cy: FloatArray, outX: FloatArray, outY: FloatArray) {
        val px = FloatArray(keys.length) { cx[keys[it] - 'a'] }
        val py = FloatArray(keys.length) { cy[keys[it] - 'a'] }
        val (rx, ry) = resample(px, py, SAMPLES)
        rx.copyInto(outX)
        ry.copyInto(outY)
    }

    private fun dtw(ax: FloatArray, ay: FloatArray, bx: FloatArray, by: FloatArray, prev: FloatArray, cur: FloatArray): Float {
        val n = ax.size
        val m = bx.size
        prev.fill(Float.MAX_VALUE)
        prev[0] = 0f
        var p = prev
        var c = cur
        for (i in 1..n) {
            c[0] = Float.MAX_VALUE
            for (j in 1..m) {
                val d = hypot(ax[i - 1] - bx[j - 1], ay[i - 1] - by[j - 1])
                c[j] = d + min(p[j - 1], min(p[j], c[j - 1]))
            }
            val t = p
            p = c
            c = t
        }
        return p[m] / n
    }

    companion object {
        private const val SAMPLES = 32
        private const val PRUNE_SPACING = 0.15f
        private const val PRUNE_RADIUS = 0.9f
        private const val ENDPOINT_RADIUS = 1.3f
        private const val SIGMA = 0.35f
        private const val END_SIGMA = 0.6f
        private const val BETA = 0.22f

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
