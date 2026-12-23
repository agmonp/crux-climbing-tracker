package com.agmonp.crux.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.round

enum class Drive { LEGS, ARMS, MIXED, UNRESOLVED }

data class Phase(val startS: Double, val endS: Double, val drive: Drive, val legDegrees: Double, val armDegrees: Double)

data class Pause(val startS: Double, val endS: Double)

enum class Tip(val positive: Boolean = false) {
    RECORDING, LEG_DRIVE_FOCUS, LEG_DRIVE_POSITIVE(true), STRAIGHT_ARM_FOCUS, STRAIGHT_ARM_POSITIVE(true),
    PAUSES_FOCUS, RHYTHM_FOCUS, PATH_FOCUS, LIMITED_EVIDENCE,
}

data class TechniqueSummary(
    val phases: List<Phase>, val legShare: Double?, val straightArmShare: Double?,
    val pauses: List<Pause>, val moveBouts: Int, val speedVariability: Double?,
    val horizontalShare: Double?, val pathDirectness: Double?, val available: Boolean,
) {
    val resolvedPhases get() = phases.count { it.drive != Drive.UNRESOLVED }
    val legLedPhases get() = phases.count { it.drive == Drive.LEGS }
    val longestPauseS get() = pauses.maxOfOrNull { it.endS - it.startS } ?: 0.0
}

/**
 * Port of climb_app/technique.py. The leg/arm result says which joints moved while the pelvis rose.
 * One camera cannot measure force or load, so never describe it as a split of effort.
 */
class Technique(private val fps: Double, private val size: FrameSize) {
    fun analyze(frames: List<PoseFrame>, metrics: List<Metric>, directness: Double?): Pair<TechniqueSummary, List<Tip>> {
        val angles = JOINTS.map { angleSeries(frames, it) }
        val (leftElbow, rightElbow, leftKnee, rightKnee) = angles.map(::differentiate)
        val leg = rowMean(leftKnee, rightKnee) { max(it, 0.0) }
        val arm = rowMean(leftElbow, rightElbow) { max(-it, 0.0) }
        val up = upwardVelocity(metrics)
        var legTotal = 0.0
        var armTotal = 0.0
        val phases = runs(metrics, Tuning.UPWARD_PHASE_S) { up[it] > Tuning.UPWARD_SPEED }.map { (from, to) ->
            val l = (from until to).sumOf { leg[it].orZero() } / fps
            val a = (from until to).sumOf { arm[it].orZero() } / fps
            val drive = when {
                l + a < Tuning.MIN_DRIVE_DEGREES -> Drive.UNRESOLVED
                l > a * Tuning.DRIVE_RATIO -> Drive.LEGS
                a > l * Tuning.DRIVE_RATIO -> Drive.ARMS
                else -> Drive.MIXED
            }
            if (drive != Drive.UNRESOLVED) { legTotal += l; armTotal += a }
            Phase(from / fps, (to - 1) / fps, drive, l, a)
        }
        val elbows = metrics.indices.filter { metrics[it].motion == Motion.STATIC }
            .flatMap { listOf(angles[0][it], angles[1][it]) }.filter { it.isFinite() }
        val speeds = metrics.mapNotNull { it.speed }
        val median = speeds.percentile(50.0)
        val (horizontal, vertical) = axisTravel(metrics)
        val summary = TechniqueSummary(
            phases = phases,
            legShare = (legTotal + armTotal).takeIf { it > 0 }?.let { legTotal / it },
            straightArmShare = elbows.takeIf { it.isNotEmpty() }
                ?.let { all -> all.count { it >= Tuning.STRAIGHT_ARM_DEGREES }.toDouble() / all.size },
            pauses = runs(metrics, Tuning.PAUSE_S) { metrics[it].motion == Motion.STATIC }.map { Pause(it.first / fps, it.second / fps) },
            moveBouts = runs(metrics, Tuning.MOVE_BOUT_S) { metrics[it].motion == Motion.MOVING }.size,
            speedVariability = if (speeds.size >= 4 && median != null && median > 1e-12)
                (speeds.percentile(75.0)!! - speeds.percentile(25.0)!!) / median else null,
            horizontalShare = (horizontal + vertical).takeIf { it > 0 }?.let { horizontal / it },
            pathDirectness = directness,
            available = angles.any { series -> series.any { it.isFinite() } },
        )
        return summary to coaching(summary, metrics)
    }

    private fun angleSeries(frames: List<PoseFrame>, joint: IntArray): DoubleArray {
        val values = DoubleArray(frames.size) { i ->
            val marks = frames[i].landmarks
            if (marks.size <= joint.max() || joint.any { !marks[it].usable }) return@DoubleArray Double.NaN
            val (a, b, c) = joint.map { marks[it] }
            val ux = (a.x - b.x) * size.sx; val uy = (a.y - b.y) * size.sy
            val vx = (c.x - b.x) * size.sx; val vy = (c.y - b.y) * size.sy
            val norm = hypot(ux, uy) * hypot(vx, vy)
            if (norm <= 1e-15) Double.NaN else Math.toDegrees(acos(((ux * vx + uy * vy) / norm).coerceIn(-1.0, 1.0)))
        }
        val window = oddWindow(Tuning.TECHNIQUE_SMOOTHING_S * fps, 3)
        val result = values.copyOf()
        for ((from, to) in spans(values.size) { values[it].isFinite() }) {
            val length = to - from
            val local = minOf(window, if (length % 2 == 1) length else length - 1)
            if (local >= 3) SavitzkyGolay(local, 2).apply(values.copyOfRange(from, to)).copyInto(result, from)
        }
        return result
    }

    private fun differentiate(values: DoubleArray): DoubleArray {
        val out = DoubleArray(values.size) { Double.NaN }
        for ((from, to) in spans(values.size) { values[it].isFinite() }) gradient(values, from, to, out)
        return out
    }

    /** numpy.gradient: central differences, one-sided at the ends. */
    private fun gradient(v: DoubleArray, from: Int, to: Int, out: DoubleArray) {
        if (to - from < 2) return
        for (i in from until to) out[i] = when (i) {
            from -> (v[i + 1] - v[i]) * fps
            to - 1 -> (v[i] - v[i - 1]) * fps
            else -> (v[i + 1] - v[i - 1]) * fps / 2
        }
    }

    private fun upwardVelocity(metrics: List<Metric>): DoubleArray {
        val y = DoubleArray(metrics.size) { metrics[it].pelvis?.let { p -> -p.y * size.sy / size.diagonal } ?: Double.NaN }
        val out = DoubleArray(metrics.size) { Double.NaN }
        for ((from, to) in runs(metrics, 0.0) { metrics[it].pelvis != null }) gradient(y, from, to, out)
        return out
    }

    private fun axisTravel(metrics: List<Metric>): Pair<Double, Double> {
        var h = 0.0
        var v = 0.0
        for ((from, to) in runs(metrics, 0.0) { metrics[it].pelvis != null }) for (i in from + 1 until to) {
            val a = metrics[i - 1].pelvis!!
            val b = metrics[i].pelvis!!
            h += abs(b.x - a.x) * size.sx / size.diagonal
            v += abs(b.y - a.y) * size.sy / size.diagonal
        }
        return h to v
    }

    private inline fun rowMean(a: DoubleArray, b: DoubleArray, part: (Double) -> Double) = DoubleArray(a.size) { i ->
        val x = a[i]; val y = b[i]
        when {
            x.isFinite() && y.isFinite() -> (part(x) + part(y)) / 2
            x.isFinite() -> part(x)
            y.isFinite() -> part(y)
            else -> Double.NaN
        }
    }

    /** Spans where [test] holds, cut wherever tracking was lost. */
    private inline fun runs(metrics: List<Metric>, minimumS: Double, test: (Int) -> Boolean): List<Pair<Int, Int>> {
        val minimum = max(1, round(minimumS * fps).toInt())
        return spans(metrics.size, { i -> metrics[i].segment != metrics[i - 1].segment }, test).filter { it.second - it.first >= minimum }
    }

    private fun coaching(t: TechniqueSummary, metrics: List<Metric>): List<Tip> {
        val measured = metrics.count { it.motion != Motion.UNKNOWN }
        if (!t.available || metrics.isEmpty() || measured < 0.5 * metrics.size) return listOf(Tip.RECORDING)
        val tips = mutableListOf<Tip>()
        if (t.resolvedPhases >= Tuning.MIN_UPWARD_PHASES && t.legShare != null)
            tips += if (t.legShare < Tuning.LOW_LEG_SHARE) Tip.LEG_DRIVE_FOCUS else Tip.LEG_DRIVE_POSITIVE
        if (t.straightArmShare != null)
            tips += if (t.straightArmShare < Tuning.LOW_STRAIGHT_ARM_SHARE) Tip.STRAIGHT_ARM_FOCUS else Tip.STRAIGHT_ARM_POSITIVE
        val static = metrics.count { it.motion == Motion.STATIC }.toDouble() / max(1, measured)
        if (static > Tuning.HIGH_STATIC_FRACTION || t.pauses.size >= 3) tips += Tip.PAUSES_FOCUS
        if (t.speedVariability != null && t.speedVariability > Tuning.HIGH_SPEED_VARIABILITY) tips += Tip.RHYTHM_FOCUS
        if (t.pathDirectness != null && t.pathDirectness < Tuning.LOW_DIRECTNESS) tips += Tip.PATH_FOCUS
        return tips.ifEmpty { listOf(Tip.LIMITED_EVIDENCE) }
    }

    private companion object {
        /** Left elbow, right elbow, left knee, right knee. */
        val JOINTS = listOf(intArrayOf(11, 13, 15), intArrayOf(12, 14, 16), intArrayOf(23, 25, 27), intArrayOf(24, 26, 28))
        fun Double.orZero() = if (isFinite()) this else 0.0
    }
}

internal inline fun spans(size: Int, cut: (Int) -> Boolean = { false }, test: (Int) -> Boolean): List<Pair<Int, Int>> {
    val out = mutableListOf<Pair<Int, Int>>()
    var start = -1
    for (i in 0..size) {
        val on = i < size && test(i)
        if (start >= 0 && (!on || cut(i))) { out += start to i; start = -1 }
        if (on && start < 0) start = i
    }
    return out
}
