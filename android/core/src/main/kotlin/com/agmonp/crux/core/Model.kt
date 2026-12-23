package com.agmonp.crux.core

import kotlin.math.hypot

/** One MediaPipe landmark, normalized to the upright video frame. */
data class Landmark(val x: Double, val y: Double, val visibility: Double, val presence: Double) {
    /** Uncertain or off-image landmarks are rejected, never clamped. */
    val usable: Boolean
        get() = x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0 &&
            visibility >= Tuning.VISIBILITY && presence >= Tuning.PRESENCE
}

data class Vec(val x: Double, val y: Double)

/** Landmarks is empty when no person was found. */
data class PoseFrame(val timeS: Double, val landmarks: List<Landmark>) {
    val pelvis: Vec?
        get() {
            if (landmarks.size <= RIGHT_HIP) return null
            val a = landmarks[LEFT_HIP]
            val b = landmarks[RIGHT_HIP]
            return if (a.usable && b.usable) Vec((a.x + b.x) / 2, (a.y + b.y) / 2) else null
        }

    companion object {
        const val LEFT_HIP = 23
        const val RIGHT_HIP = 24
    }
}

enum class Motion { STATIC, MOVING, UNKNOWN }

data class Metric(val timeS: Double, val pelvis: Vec?, val speed: Double?, val jerk: Double?, val motion: Motion, val segment: Int)

data class Contact(val frame: Int, val timeS: Double, val limb: Int, val position: Vec, val color: HoldColor, val confidence: Double, val holdId: Int)

/** Everything is measured in units of the frame's diagonal, so both axes share one scale. */
class FrameSize(val width: Int, val height: Int) {
    val sx = (width - 1).toDouble()
    val sy = (height - 1).toDouble()
    val diagonal = hypot(sx, sy)
}

/** The desktop version's defaults (climb_app/config.py). Keep the two in step. */
object Tuning {
    const val VISIBILITY = 0.5
    const val PRESENCE = 0.5
    const val MAX_DIMENSION = 960
    const val SMOOTHING_S = 0.55
    const val POLYNOMIAL_ORDER = 3
    const val STATIC_SPEED = 0.012
    const val MAX_STEP = 0.12
    const val CONTACT_S = 0.5
    const val CONTACT_RADIUS_PX = 8.0
    const val CONTACT_RETRY_S = 0.4
    const val ROI = 40
    const val DISTINCT_HOLD_RADIUS = 0.025
    const val MIN_ROUTE_CONTACTS = 3
    const val MIN_ROUTE_SHARE = 0.65
    const val TECHNIQUE_SMOOTHING_S = 0.35
    const val UPWARD_SPEED = 0.006
    const val UPWARD_PHASE_S = 0.20
    const val DRIVE_RATIO = 1.25
    const val MIN_DRIVE_DEGREES = 8.0
    const val STRAIGHT_ARM_DEGREES = 155.0
    const val PAUSE_S = 0.50
    const val MOVE_BOUT_S = 0.15
    const val MIN_UPWARD_PHASES = 2
    const val LOW_LEG_SHARE = 0.40
    const val LOW_STRAIGHT_ARM_SHARE = 0.45
    const val HIGH_STATIC_FRACTION = 0.35
    const val LOW_DIRECTNESS = 0.45
    const val HIGH_SPEED_VARIABILITY = 0.90
}
