package glucowatch.core

import kotlin.math.abs

/**
 * Structured EDMD (Koopman) forecaster on glucose history alone.
 *
 * The state is the lifted vector psi = [1, z_0 .. z_11, q_1 .. q_6]: z_i is the reading 5 * i minutes
 * before the latest one, normalised as (mg/dL - 120) / 50, and q are the quadratic monomials of
 * (level, velocity, acceleration). Each forecast step multiplies psi by the fixed operator K, fitted offline
 * on simulated patients ([KoopmanCoefficients]); over hours a forecast drifts towards that population's level.
 * Needs one distinct reading per 5-minute slot of the last hour (each less than 2.5 minutes off its slot);
 * forecasts at most two hours. Its band comes from simulated patients' errors, not real data.
 */
class KoopmanPredictor(
    private val k: DoubleArray = KoopmanCoefficients.K,
    private val halfWidth: DoubleArray = KoopmanCoefficients.HALF_WIDTH,
) : GlucosePredictor {
    override val id = ID
    override val displayName = "Koopman (EDMD)"

    override fun predict(history: List<GlucoseReading>, horizonMinutes: Int): Prediction? {
        val last = history.lastOrNull() ?: return null
        val steps = minOf(horizonMinutes / STEP_MINUTES, MAX_STEPS)
        if (steps < 1) return null

        val recent = history.filter { last.timeMillis - it.timeMillis <= SPAN_MS + TOLERANCE_MS }
        val z = DoubleArray(LAGS)
        var before = Long.MAX_VALUE
        for (i in 0 until LAGS) {
            val wanted = last.timeMillis - i * STEP_MS
            val near = recent.filter { it.timeMillis < before }.minByOrNull { abs(it.timeMillis - wanted) } ?: return null
            if (abs(near.timeMillis - wanted) >= TOLERANCE_MS) return null
            z[i] = (near.mgdl - MEAN) / SCALE
            before = near.timeMillis
        }

        var psi = lift(z)
        val points = (1..steps).map { m ->
            psi = multiply(psi)
            val y = (MEAN + SCALE * psi[1]).coerceIn(40.0, 400.0)
            val spread = halfWidth[m - 1]
            PredictedPoint(last.timeMillis + m * STEP_MS, y, (y - spread).coerceAtLeast(40.0), (y + spread).coerceAtMost(400.0))
        }
        return Prediction(id, points)
    }

    private fun lift(z: DoubleArray): DoubleArray {
        val level = z[0]
        val velocity = (z[0] - z[1]) * VELOCITY_SCALE
        val acceleration = (z[0] - 2 * z[1] + z[2]) * ACCELERATION_SCALE
        val psi = DoubleArray(DIM)
        psi[0] = 1.0
        for (i in 0 until LAGS) psi[1 + i] = z[i]
        psi[13] = level * level
        psi[14] = level * velocity
        psi[15] = level * acceleration
        psi[16] = velocity * velocity
        psi[17] = velocity * acceleration
        psi[18] = acceleration * acceleration
        return psi
    }

    private fun multiply(psi: DoubleArray): DoubleArray {
        val next = DoubleArray(DIM)
        for (row in 0 until DIM) {
            var sum = 0.0
            for (col in 0 until DIM) sum += k[row * DIM + col] * psi[col]
            next[row] = sum
        }
        return next
    }

    companion object {
        const val ID = "koopman"
        private const val LAGS = 12
        private const val DIM = 19
        private const val MAX_STEPS = 24
        private const val STEP_MINUTES = 5
        private const val STEP_MS = STEP_MINUTES * 60_000L
        private const val SPAN_MS = (LAGS - 1) * STEP_MS
        private const val TOLERANCE_MS = 150_000L
        private const val MEAN = 120.0
        private const val SCALE = 50.0
        private const val VELOCITY_SCALE = 10.0
        private const val ACCELERATION_SCALE = 20.0
    }
}
