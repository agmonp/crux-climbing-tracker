package com.agmonp.crux.core

import kotlin.math.abs

data class Analysis(
    val fps: Double, val width: Int, val height: Int, val frames: List<PoseFrame>, val metrics: List<Metric>,
    val contacts: List<Contact>, val routeColor: HoldColor?,
    val kinematics: KinematicsSummary, val technique: TechniqueSummary, val tips: List<Tip>,
)

object Analyzer {
    fun analyze(frames: List<PoseFrame>, fps: Double, width: Int, height: Int, holds: Holds?): Analysis {
        val size = FrameSize(width, height)
        val (metrics, kinematics) = Kinematics(fps, size).analyze(frames)
        val (technique, tips) = Technique(fps, size).analyze(frames, metrics, kinematics.pathDirectness)
        return Analysis(fps, width, height, frames, metrics, holds?.events.orEmpty(), holds?.routeColor(), kinematics, technique, tips)
    }

    /**
     * Phones record at an uneven rate, and the derivatives need even steps. Frames are placed on an
     * even clock; a new sample is blended only between two neighbours that both saw a person.
     */
    fun evenClock(frames: List<PoseFrame>): Pair<List<PoseFrame>, Double> {
        if (frames.size < 3) return frames to 30.0
        val start = frames.first().timeS
        val step = (frames.last().timeS - start) / (frames.size - 1)
        if (frames.indices.all { abs(frames[it].timeS - start - it * step) < step * 0.1 }) return frames to 1 / step
        var next = 1
        return List(frames.size) { i ->
            val t = start + i * step
            while (next < frames.size - 1 && frames[next].timeS < t) next++
            val a = frames[next - 1]
            val b = frames[next]
            val u = ((t - a.timeS) / (b.timeS - a.timeS)).coerceIn(0.0, 1.0)
            val gap = b.timeS - a.timeS > step * 3
            PoseFrame(t, when {
                gap && u > 0.02 && u < 0.98 -> emptyList()
                a.landmarks.isEmpty() || b.landmarks.isEmpty() -> (if (u < 0.5) a else b).landmarks
                else -> a.landmarks.zip(b.landmarks) { p, q ->
                    Landmark(p.x + (q.x - p.x) * u, p.y + (q.y - p.y) * u, minOf(p.visibility, q.visibility), minOf(p.presence, q.presence))
                }
            })
        } to 1 / step
    }
}
