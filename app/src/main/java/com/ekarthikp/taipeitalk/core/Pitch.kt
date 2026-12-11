package com.ekarthikp.taipeitalk.core

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** YIN pitch estimator (de Cheveigné & Kawahara, 2002). */
object Yin {
    /**
     * F0 in Hz of x[start until start + window], or 0 if no clear pitch.
     * x must hold at least start + window + sampleRate / minHz samples; diff at least maxLag + 2.
     */
    fun pitch(x: FloatArray, start: Int, window: Int, sampleRate: Int, minHz: Float, maxHz: Float, threshold: Float, diff: FloatArray): Float {
        val maxLag = (sampleRate / minHz).toInt()
        val minLag = max(2, (sampleRate / maxHz).toInt())
        if (start + window + maxLag > x.size || diff.size < maxLag + 2) return 0f
        for (tau in 1..maxLag) {
            var s = 0f
            var j = start
            val end = start + window
            while (j < end) {
                val d = x[j] - x[j + tau]
                s += d * d
                j++
            }
            diff[tau] = s
        }
        diff[0] = 1f
        var running = 0f
        for (tau in 1..maxLag) {
            running += diff[tau]
            diff[tau] = if (running > 0f) diff[tau] * tau / running else 1f
        }
        var tau = minLag
        var found = -1
        while (tau <= maxLag) {
            if (diff[tau] < threshold) {
                while (tau + 1 <= maxLag && diff[tau + 1] < diff[tau]) tau++
                found = tau
                break
            }
            tau++
        }
        if (found < 0) return 0f
        val t = found
        val refined = if (t in 2 until maxLag) {
            val s0 = diff[t - 1]
            val s1 = diff[t]
            val s2 = diff[t + 1]
            val denom = 2f * (2f * s1 - s2 - s0)
            if (abs(denom) > 1e-9f) t + (s2 - s0) / denom else t.toFloat()
        } else t.toFloat()
        return if (refined > 0f) sampleRate / refined else 0f
    }
}

/** Streams 16-bit samples in and produces one pitch frame per 10 ms. */
class PitchAnalyzer(
    val sampleRate: Int = 16000,
    private val minHz: Float = 70f,
    private val maxHz: Float = 500f,
) {
    val hop = sampleRate / 100
    private val window = sampleRate / 40
    private val maxLag = (sampleRate / minHz).toInt()
    private val buf = FloatArray(window + maxLag)
    private val diff = FloatArray(maxLag + 2)
    private var filled = 0
    private val pending = FloatArray(hop)
    private var pendingCount = 0
    private val noise = ArrayList<Float>()

    val f0 = ArrayList<Float>()
    val rms = ArrayList<Float>()
    var gate = 0.012f
        private set

    /** Feed samples; returns the number of new frames. */
    fun push(samples: ShortArray, count: Int): Int {
        var frames = 0
        for (k in 0 until count) {
            pending[pendingCount++] = samples[k] / 32768f
            if (pendingCount == hop) {
                System.arraycopy(buf, hop, buf, 0, buf.size - hop)
                System.arraycopy(pending, 0, buf, buf.size - hop, hop)
                pendingCount = 0
                filled = min(buf.size, filled + hop)
                if (filled >= buf.size) {
                    frame()
                    frames++
                }
            }
        }
        return frames
    }

    private fun frame() {
        var s = 0f
        for (j in 0 until window) s += buf[j] * buf[j]
        val r = sqrt(s / window)
        rms += r
        if (noise.size < 15) {
            noise += r
            if (noise.size == 15) gate = max(0.012f, noise.sorted()[7] * 2.5f)
        }
        val hz = if (r >= gate) Yin.pitch(buf, 0, window, sampleRate, minHz, maxHz, 0.15f, diff) else 0f
        f0 += if (hz in minHz..maxHz) hz else 0f
    }

    fun voicedFrames(): Int = f0.count { it > 0f }
}

/** Speaker range for mapping Hz onto the 5-level tone scale (Chao numbers). */
data class Calibration(val lowHz: Float, val highHz: Float) {
    val rangeSt: Float get() = max(6f, st(highHz) - st(lowHz))

    fun level(hz: Float): Float = (1f + 4f * (st(hz) - st(lowHz)) / rangeSt).coerceIn(0f, 6f)

    companion object {
        fun st(hz: Float): Float = (12.0 * ln(hz.toDouble()) / ln(2.0)).toFloat()

        /** Guess a range around a median when the user hasn't calibrated. */
        fun around(medianHz: Float): Calibration =
            Calibration(medianHz / 2.0.pow(4.0 / 12).toFloat(), medianHz * 2.0.pow(4.0 / 12).toFloat())
    }
}

data class SyllableTone(
    val index: Int,
    val expected: Int,
    val guessed: Int,
    val ok: Boolean,
    val startFrame: Int,
    val endFrame: Int,
    val levels: FloatArray?,
)

data class ToneAnalysis(
    val syllables: List<SyllableTone>,
    val frameLevels: FloatArray,
    val voicedStart: Int,
    val voicedEnd: Int,
    val medianHz: Float,
) {
    val graded: List<SyllableTone> get() = syllables.filter { it.expected in 1..4 }
    val score: Float get() = graded.let { g -> if (g.isEmpty()) 0f else g.count { it.ok } / g.size.toFloat() }
    val heardAnything: Boolean get() = voicedEnd > voicedStart
}

object ToneAnalyzer {
    /** Chao-number shapes. Tone 3 has a low (Taiwan, 21) and a full dipping (214) form. */
    private val TEMPLATES: List<Pair<Int, FloatArray>> = listOf(
        1 to floatArrayOf(4.6f, 4.6f, 4.6f, 4.6f, 4.6f),
        2 to floatArrayOf(2.8f, 2.8f, 3.3f, 4.0f, 4.8f),
        3 to floatArrayOf(2.2f, 1.6f, 1.2f, 1.0f, 1.0f),
        3 to floatArrayOf(2.0f, 1.3f, 1.0f, 1.7f, 3.2f),
        4 to floatArrayOf(4.8f, 4.2f, 3.3f, 2.3f, 1.4f),
    )

    /** Target contour (5 points) for drawing a tone. Neutral tone is a short mid-low line. */
    fun target(tone: Int): FloatArray = when (tone) {
        1 -> floatArrayOf(5f, 5f, 5f, 5f, 5f)
        2 -> floatArrayOf(3f, 3.2f, 3.7f, 4.3f, 5f)
        3 -> floatArrayOf(2.2f, 1.6f, 1.2f, 1.0f, 1.0f)
        4 -> floatArrayOf(5f, 4.2f, 3.2f, 2.2f, 1.2f)
        else -> floatArrayOf(2.6f, 2.5f, 2.4f, 2.3f, 2.2f)
    }

    fun clean(raw: List<Float>): FloatArray {
        val n = raw.size
        val out = FloatArray(n)
        for (i in 0 until n) {
            if (raw[i] <= 0f) continue
            val win = ArrayList<Float>(5)
            for (k in i - 2..i + 2) if (k in 0 until n && raw[k] > 0f) win += raw[k]
            win.sort()
            out[i] = win[win.size / 2]
        }
        val voiced = out.filter { it > 0f }.sorted()
        if (voiced.isNotEmpty()) {
            val med = voiced[voiced.size / 2]
            for (i in 0 until n) {
                val v = out[i]
                if (v <= 0f) continue
                if (v > med * 1.7f) out[i] = v / 2f else if (v < med * 0.6f) out[i] = v * 2f
            }
        }
        var i = 0
        while (i < n) {
            if (out[i] > 0f) {
                var j = i
                while (j < n && out[j] > 0f) j++
                if (j - i < 4) for (k in i until j) out[k] = 0f
                i = j
            } else i++
        }
        return out
    }

    fun segments(f0: FloatArray, count: Int): List<IntRange> {
        if (count <= 0) return emptyList()
        val runs = ArrayList<IntRange>()
        var i = 0
        while (i < f0.size) {
            if (f0[i] > 0f) {
                var j = i
                while (j < f0.size && f0[j] > 0f) j++
                runs += i until j
                i = j
            } else i++
        }
        val merged = ArrayList<IntRange>()
        for (r in runs) {
            val last = merged.lastOrNull()
            if (last != null && r.first - last.last <= 4) merged[merged.size - 1] = last.first..r.last else merged += r
        }
        val kept = merged.filter { it.last - it.first + 1 >= 5 }.toMutableList()
        if (kept.isEmpty()) return emptyList()
        while (kept.size > count) {
            var bestGap = Int.MAX_VALUE
            var at = 0
            for (k in 0 until kept.size - 1) {
                val gap = kept[k + 1].first - kept[k].last
                if (gap < bestGap) { bestGap = gap; at = k }
            }
            kept[at] = kept[at].first..kept[at + 1].last
            kept.removeAt(at + 1)
        }
        if (kept.size == count) return kept
        val start = kept.first().first
        val end = kept.last().last
        val len = (end - start + 1).toFloat()
        return (0 until count).map { k ->
            val a = start + (len * k / count).toInt()
            val b = start + (len * (k + 1) / count).toInt() - 1
            a..max(a, b)
        }
    }

    private fun resample(values: List<Float>, points: Int): FloatArray {
        val out = FloatArray(points)
        if (values.size == 1) { out.fill(values[0]); return out }
        for (p in 0 until points) {
            val pos = p * (values.size - 1).toFloat() / (points - 1)
            val a = pos.toInt().coerceIn(0, values.size - 1)
            val b = min(a + 1, values.size - 1)
            val f = pos - a
            out[p] = values[a] * (1 - f) + values[b] * f
        }
        return out
    }

    fun classify(levels5: FloatArray): Pair<Int, Float> {
        val mean = levels5.average().toFloat()
        val bestPerTone = FloatArray(5) { Float.MAX_VALUE }
        for ((tone, t) in TEMPLATES) {
            val tm = t.average().toFloat()
            var se = 0f
            for (k in t.indices) {
                val d = (levels5[k] - mean) - (t[k] - tm)
                se += d * d
            }
            val shape = sqrt(se / t.size)
            val level = max(0f, abs(tm - mean) - 0.8f) * 0.35f
            bestPerTone[tone] = min(bestPerTone[tone], shape + level)
        }
        var best = 1
        for (t in 2..4) if (bestPerTone[t] < bestPerTone[best]) best = t
        var second = Float.MAX_VALUE
        for (t in 1..4) if (t != best) second = min(second, bestPerTone[t])
        val conf = ((second - bestPerTone[best]) / (second + 0.05f)).coerceIn(0f, 1f)
        return best to conf
    }

    /**
     * Compare a recording with the expected tones. [expectedTones] are the written tones;
     * 3-3 tone sandhi is applied here.
     */
    fun analyze(rawF0: List<Float>, expectedTones: List<Int>, calibration: Calibration?): ToneAnalysis {
        val f0 = clean(rawF0)
        val voiced = f0.filter { it > 0f }.sorted()
        val median = if (voiced.isEmpty()) 0f else voiced[voiced.size / 2]
        val cal = calibration ?: if (median > 0f) Calibration.around(median) else Calibration(100f, 160f)
        val frameLevels = FloatArray(f0.size) { if (f0[it] > 0f) cal.level(f0[it]) else Float.NaN }
        val surface = Pinyin.surfaceTones(expectedTones)
        val segs = segments(f0, expectedTones.size)
        val first = f0.indexOfFirst { it > 0f }
        val last = f0.indexOfLast { it > 0f }
        val syllables = expectedTones.indices.map { idx ->
            val exp = surface[idx]
            val seg = segs.getOrNull(idx)
            if (seg == null) {
                SyllableTone(idx, exp, 0, exp == 5, -1, -1, null)
            } else {
                val vals = (seg.first..seg.last).mapNotNull { k -> f0.getOrNull(k)?.takeIf { it > 0f }?.let { cal.level(it) } }
                val trim = vals.size / 10
                val core = if (vals.size - 2 * trim >= 4) vals.subList(trim, vals.size - trim) else vals
                if (core.size < 4) {
                    SyllableTone(idx, exp, 0, exp == 5, seg.first, seg.last, null)
                } else {
                    val (guess, _) = classify(resample(core, 5))
                    val ok = exp == 5 || guess == exp
                    SyllableTone(idx, exp, guess, ok, seg.first, seg.last, resample(core, 20))
                }
            }
        }
        return ToneAnalysis(syllables, frameLevels, max(first, 0), max(last, 0), median)
    }

    /** 10th / 90th percentile of voiced pitch, for refining the speaker range over time. */
    fun percentiles(rawF0: List<Float>): Pair<Float, Float>? {
        val v = clean(rawF0).filter { it > 0f }.sorted()
        if (v.size < 20) return null
        return v[v.size / 10] to v[v.size * 9 / 10]
    }
}
