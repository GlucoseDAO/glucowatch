package glucowatch.core.anymodel

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A raw optical pulse recording (PPG) made ready for a streaming pulse model, by the recipe its makers publish beside
 * the graph (kron-ppg-wrist-age and kron-ppg-age, `anymodel.draft.json`): over the whole recording, the sign turned if
 * the sensor's value falls as blood volume rises, the median of the valid samples taken off, a zero-phase band-pass
 * (scipy's `butter(..., output="sos")` and `sosfiltfilt`), then 30 s windows, each robust-scaled (median, IQR/1.349).
 * Written to match scipy to float precision; the published fixtures are the check (issue 49).
 */
object PpgPrep {
    /** One second-order section: b0, b1, b2, a0 (always 1), a1, a2, as scipy orders them. */
    class Section(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)

    /**
     * A Butterworth band-pass of [order] from [lowHz] to [highHz] at [rateHz], as `scipy.signal.butter(order,
     * [lowHz, highHz], btype="band", fs=rateHz, output="sos")`: the same filter, its sections possibly paired
     * differently, which changes nothing beyond rounding.
     */
    fun bandPass(order: Int, lowHz: Double, highHz: Double, rateHz: Double): List<Section> {
        require(order >= 1 && lowHz > 0 && highHz > lowHz && highHz < rateHz / 2) { "The band must lie between 0 and half the rate" }
        // The analogue prototype's poles, as scipy's buttap: -exp(i*pi*m/(2N)) for m = -N+1, -N+3, ..., N-1.
        val prototype = (0 until order).map { k ->
            val m = -order + 1 + 2 * k
            Complex(-cos(PI * m / (2 * order)), -sin(PI * m / (2 * order)))
        }
        // Pre-warped band edges (scipy's fs form: 2 * fs * tan(pi * f / fs)).
        val fs2 = 2.0 * rateHz
        val low = fs2 * tan(PI * lowHz / rateHz)
        val high = fs2 * tan(PI * highHz / rateHz)
        val width = high - low
        val centre = sqrt(low * high)
        // Low-pass to band-pass: each pole p becomes the two roots of s^2 - p*bw*s + w0^2; N zeros at s = 0.
        val poles = prototype.flatMap { p ->
            val half = p * (width / 2)
            val root = (half * half - Complex(centre * centre, 0.0)).sqrt()
            listOf(half + root, half - root)
        }
        var gain = Math.pow(width, order.toDouble())
        // Bilinear transform: s = 0 maps to z = 1, the N zeros at infinity to z = -1.
        val zPoles = poles.map { (Complex(fs2, 0.0) + it) / (Complex(fs2, 0.0) - it) }
        var num = Complex(1.0, 0.0)
        repeat(order) { num *= Complex(fs2, 0.0) } // prod(fs2 - z) over the N zeros at s = 0
        var den = Complex(1.0, 0.0)
        poles.forEach { den *= Complex(fs2, 0.0) - it }
        gain *= (num / den).re
        // Pair each pole with its conjugate; each section takes one zero at +1 and one at -1 (b = 1, 0, -1).
        val upper = zPoles.filter { it.im > 1e-12 }.sortedBy { it.abs() }
        require(upper.size == order) { "Unexpected real poles in the band-pass" }
        return upper.mapIndexed { i, p ->
            val g = if (i == 0) gain else 1.0
            Section(g, 0.0, -g, -2 * p.re, p.abs() * p.abs())
        }
    }

    /** scipy's `sosfilt_zi`: the state that leaves each section at rest under a constant input of 1. */
    private fun restingState(sections: List<Section>): Array<DoubleArray> {
        var scale = 1.0
        return Array(sections.size) { i ->
            val s = sections[i]
            // Steady state of the transposed direct form II for a step of height 1: solve (I - A^T) zi = B - a*b0.
            val b1 = s.b1 - s.a1 * s.b0
            val b2 = s.b2 - s.a2 * s.b0
            // A = [[-a1, 1], [-a2, 0]]; zi = inv(I - A) (b1, b2) with I - A = [[1 + a1, -1], [a2, 1]].
            val det = (1 + s.a1) * 1 + s.a2
            val z0 = (b1 * 1 + b2) / det
            val z1 = ((1 + s.a1) * b2 - s.a2 * b1) / det
            val state = doubleArrayOf(z0 * scale, z1 * scale)
            scale *= (s.b0 + s.b1 + s.b2) / (1 + s.a1 + s.a2)
            state
        }
    }

    private fun filter(sections: List<Section>, x: DoubleArray, state: Array<DoubleArray>): DoubleArray {
        var y = x
        sections.forEachIndexed { i, s ->
            val z = state[i].copyOf()
            val out = DoubleArray(y.size)
            for (n in y.indices) {
                val v = y[n]
                val o = s.b0 * v + z[0]
                z[0] = s.b1 * v - s.a1 * o + z[1]
                z[1] = s.b2 * v - s.a2 * o
                out[n] = o
            }
            y = out
        }
        return y
    }

    /** scipy's `sosfiltfilt(sections, x, padlen=pad)` with its default odd padding. */
    fun filtFilt(sections: List<Section>, x: DoubleArray, pad: Int): DoubleArray {
        require(x.size > pad) { "The recording is too short to filter" }
        val ext = DoubleArray(x.size + 2 * pad)
        for (i in 0 until pad) {
            ext[i] = 2 * x[0] - x[pad - i]
            ext[x.size + pad + i] = 2 * x[x.size - 1] - x[x.size - 2 - i]
        }
        x.copyInto(ext, pad)
        val rest = restingState(sections)
        val forward = filter(sections, ext, Array(rest.size) { i -> rest[i].map { it * ext[0] }.toDoubleArray() })
        forward.reverse()
        val backward = filter(sections, forward, Array(rest.size) { i -> rest[i].map { it * forward[0] }.toDoubleArray() })
        backward.reverse()
        return backward.copyOfRange(pad, pad + x.size)
    }

    /** numpy's default (linear) percentile of [sorted], q from 0 to 100. */
    fun percentile(sorted: DoubleArray, q: Double): Double {
        val at = (sorted.size - 1) * q / 100.0
        val lo = at.toInt()
        val hi = minOf(lo + 1, sorted.size - 1)
        return sorted[lo] + (at - lo) * (sorted[hi] - sorted[lo])
    }

    fun median(values: DoubleArray): Double = percentile(values.sortedArray(), 50.0)

    /** (x - median) / (IQR / 1.349): a window on a scale that a few spikes do not set. */
    fun robustScale(window: DoubleArray): DoubleArray {
        val sorted = window.sortedArray()
        val middle = percentile(sorted, 50.0)
        val spread = (percentile(sorted, 75.0) - percentile(sorted, 25.0)) / 1.349
        return DoubleArray(window.size) { if (spread > 0) (window[it] - middle) / spread else 0.0 }
    }

    /**
     * The whole recording through the recipe, cut into scaled windows of [windowSamples]. [raw] is already on the
     * model's clock with no gaps; [invert] turns its sign first.
     */
    fun windows(raw: DoubleArray, rateHz: Double, invert: Boolean, windowSamples: Int,
                lowHz: Double = 0.5, highHz: Double = 8.0, order: Int = 2, pad: Int = 60): List<DoubleArray> {
        val signed = if (invert) DoubleArray(raw.size) { -raw[it] } else raw.copyOf()
        val middle = median(signed)
        val centred = DoubleArray(signed.size) { signed[it] - middle }
        val filtered = filtFilt(bandPass(order, lowHz, highHz, rateHz), centred, pad)
        return (0 until filtered.size / windowSamples).map { w ->
            robustScale(filtered.copyOfRange(w * windowSamples, (w + 1) * windowSamples))
        }
    }

    /** The gate's answer on one scaled window: [reason] is "ok" when it is accepted. */
    data class Verdict(val accepted: Boolean, val reason: String, val periodicity: Double?)

    /**
     * The window gate of the pulse models' makers (kron-fm `kron_ppg/signal.py` `quality()`, eba8173, its trainer's
     * answer of 16 December), on a robust-scaled window, the first failure deciding: a non-finite sample, any |x| over
     * [maxAbs], a flat window (5th to 95th percentile under 1e-6), more than 5 % of samples at the maximum or the
     * minimum (clipped), then a periodicity under [minPeriodicity]. Periodicity is the largest autocorrelation, the
     * mean taken off and divided by lag 0, over lags of 30 to 200 beats a minute (7 to 49 at 25 Hz).
     */
    fun gate(window: DoubleArray, rateHz: Double, minPeriodicity: Double, maxAbs: Double): Verdict {
        if (window.any { !it.isFinite() }) return Verdict(false, "non-finite", null)
        if (window.any { abs(it) > maxAbs }) return Verdict(false, "outlier", null)
        val sorted = window.sortedArray()
        if (percentile(sorted, 95.0) - percentile(sorted, 5.0) < 1e-6) return Verdict(false, "flat", null)
        val top = sorted.last()
        val bottom = sorted.first()
        val limit = 0.05 * window.size
        if (window.count { abs(it - top) <= 1e-9 } > limit || window.count { abs(it - bottom) <= 1e-9 } > limit) {
            return Verdict(false, "clipped", null)
        }
        val value = periodicity(window, rateHz)
        return if (value < minPeriodicity) Verdict(false, "aperiodic", value) else Verdict(true, "ok", value)
    }

    /** The largest autocorrelation over lags of 30 to 200 beats a minute, as a share of lag 0. */
    fun periodicity(window: DoubleArray, rateHz: Double): Double {
        val n = window.size
        val mean = window.average()
        val x = DoubleArray(n) { window[it] - mean }
        fun lag(k: Int): Double { var sum = 0.0; for (t in 0 until n - k) sum += x[t] * x[t + k]; return sum }
        val zero = lag(0)
        if (zero <= 0) return 0.0
        val lo = (rateHz * 60 / 200).toInt()
        val hi = minOf((rateHz * 60 / 30).toInt(), n / 2)
        return (lo until hi).maxOf { lag(it) } / zero
    }

    private data class Complex(val re: Double, val im: Double) {
        operator fun plus(o: Complex) = Complex(re + o.re, im + o.im)
        operator fun minus(o: Complex) = Complex(re - o.re, im - o.im)
        operator fun times(o: Complex) = Complex(re * o.re - im * o.im, re * o.im + im * o.re)
        operator fun times(k: Double) = Complex(re * k, im * k)
        operator fun div(o: Complex): Complex {
            val d = o.re * o.re + o.im * o.im
            return Complex((re * o.re + im * o.im) / d, (im * o.re - re * o.im) / d)
        }
        fun abs() = sqrt(re * re + im * im)
        /** The principal square root. */
        fun sqrt(): Complex {
            val r = abs()
            val a = sqrt((r + re) / 2)
            val b = sqrt((r - re) / 2)
            return Complex(a, if (im < 0) -b else b)
        }
        @Suppress("unused") fun exp() = Complex(exp(re) * cos(im), exp(re) * sin(im))
    }
}
