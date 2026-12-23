package com.agmonp.crux.core

import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sqrt

data class KinematicsSummary(
    val durationS: Double, val poseCoverage: Double, val metricCoverage: Double,
    val staticS: Double, val movingS: Double, val staticFraction: Double?,
    val medianJerk: Double?, val pathLength: Double, val pathDirectness: Double?, val segments: Int,
)

/** Port of climb_app/kinematics.py. Gaps and implausible jumps split segments; nothing is bridged. */
class Kinematics(private val fps: Double, private val size: FrameSize) {
    fun analyze(frames: List<PoseFrame>): Pair<List<Metric>, KinematicsSummary> {
        val n = frames.size
        val raw = frames.map { it.pelvis }
        val px = DoubleArray(n) { raw[it]?.let { p -> p.x * size.sx / size.diagonal } ?: Double.NaN }
        val py = DoubleArray(n) { raw[it]?.let { p -> p.y * size.sy / size.diagonal } ?: Double.NaN }
        val smoothX = px.copyOf()
        val smoothY = py.copyOf()
        val speed = DoubleArray(n) { Double.NaN }
        val jerk = DoubleArray(n) { Double.NaN }
        val segment = IntArray(n) { -1 }
        val runs = mutableListOf<IntArray>()
        var start = -1
        for (i in 0..n) {
            val valid = i < n && raw[i] != null
            val broken = valid && start >= 0 && i > start && hypot(px[i] - px[i - 1], py[i] - py[i - 1]) > Tuning.MAX_STEP
            if (start >= 0 && (!valid || broken)) { runs += intArrayOf(start, i); start = -1 }
            if (valid && start < 0) start = i
        }
        val window = oddWindow(Tuning.SMOOTHING_S * fps, Tuning.POLYNOMIAL_ORDER + 2)
        val half = window / 2
        val filter = SavitzkyGolay(window, Tuning.POLYNOMIAL_ORDER)
        var path = 0.0
        var net = 0.0
        runs.forEachIndexed { id, (from, to) ->
            for (i in from until to) segment[i] = id
            if (to - from < window) return@forEachIndexed
            val x = px.copyOfRange(from, to)
            val y = py.copyOfRange(from, to)
            val fx = filter.apply(x); val fy = filter.apply(y)
            val vx = filter.apply(x, 1, 1 / fps); val vy = filter.apply(y, 1, 1 / fps)
            val jx = filter.apply(x, 3, 1 / fps); val jy = filter.apply(y, 3, 1 / fps)
            fx.copyInto(smoothX, from); fy.copyInto(smoothY, from)
            val last = to - from - half - 1
            for (i in half..last) {
                speed[from + i] = hypot(vx[i], vy[i])
                jerk[from + i] = hypot(jx[i], jy[i])
                if (i > half) path += hypot(fx[i] - fx[i - 1], fy[i] - fy[i - 1])
            }
            if (last > half) net += hypot(fx[last] - fx[half], fy[last] - fy[half])
        }
        val metrics = List(n) { i ->
            val pelvis = raw[i]?.let { Vec(smoothX[i] * size.diagonal / size.sx, smoothY[i] * size.diagonal / size.sy) }
            val motion = when {
                !speed[i].isFinite() -> Motion.UNKNOWN
                speed[i] < Tuning.STATIC_SPEED -> Motion.STATIC
                else -> Motion.MOVING
            }
            Metric(i / fps, pelvis, speed[i].takeIf { it.isFinite() }, jerk[i].takeIf { it.isFinite() }, motion, segment[i])
        }
        val static = metrics.count { it.motion == Motion.STATIC } / fps
        val moving = metrics.count { it.motion == Motion.MOVING } / fps
        val measured = static + moving
        return metrics to KinematicsSummary(
            durationS = n / fps,
            poseCoverage = if (n == 0) 0.0 else raw.count { it != null }.toDouble() / n,
            metricCoverage = if (n == 0) 0.0 else measured * fps / n,
            staticS = static, movingS = moving,
            staticFraction = if (measured > 0) static / measured else null,
            medianJerk = metrics.mapNotNull { it.jerk }.percentile(50.0),
            pathLength = path, pathDirectness = if (path > 0) net / path else null, segments = runs.size,
        )
    }
}

internal fun oddWindow(samples: Double, minimum: Int): Int =
    maxOf(minimum, round(samples).toInt()).let { if (it % 2 == 1) it else it + 1 }

/** Linear interpolation between order statistics, as numpy.percentile. */
internal fun List<Double>.percentile(p: Double): Double? {
    if (isEmpty()) return null
    val sorted = sorted()
    val at = p / 100 * (size - 1)
    val low = at.toInt()
    val high = minOf(low + 1, size - 1)
    return sorted[low] + (sorted[high] - sorted[low]) * (at - low)
}

internal fun List<Double>.rms(): Double = sqrt(sumOf { it * it } / size)
