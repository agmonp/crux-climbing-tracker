package com.agmonp.crux.ui

import android.content.Context
import com.agmonp.crux.R
import com.agmonp.crux.core.Analysis
import com.agmonp.crux.core.Drive
import com.agmonp.crux.core.Motion
import com.agmonp.crux.core.Tip
import kotlin.math.roundToInt

/** A tip in words, with the moment in the clip that shows it best. */
class Insight(val title: String, val body: String, val momentS: Double)

fun insights(context: Context, a: Analysis): List<Insight> = a.tips.map { tip ->
    val t = a.technique
    fun s(id: Int, vararg values: Any) = context.getString(id, *values)
    val led = t.phases.filter { it.drive == Drive.LEGS }.maxByOrNull { it.legDegrees } ?: t.phases.maxByOrNull { it.armDegrees }
    val still = a.metrics.firstOrNull { it.motion == Motion.STATIC }?.timeS ?: 0.0
    val straight = ((t.straightArmShare ?: 0.0) * 100).roundToInt()
    val end = a.metrics.lastOrNull { it.pelvis != null }?.timeS ?: 0.0
    when (tip) {
        Tip.RECORDING -> Insight(s(R.string.tip_recording_t), s(R.string.tip_recording), 0.0)
        Tip.LEG_DRIVE_FOCUS -> Insight(s(R.string.tip_leg_focus_t), s(R.string.tip_leg_focus, t.legLedPhases, t.resolvedPhases), t.phases.filter { it.drive == Drive.ARMS }.maxByOrNull { it.armDegrees }?.startS ?: 0.0)
        Tip.LEG_DRIVE_POSITIVE ->
            // The share can favour the legs while most rises do not; then the count would argue with the title.
            if (t.legLedPhases * 2 > t.resolvedPhases) Insight(s(R.string.tip_leg_good_t), s(R.string.tip_leg_good, t.legLedPhases, t.resolvedPhases), led?.let { (it.startS + it.endS) / 2 } ?: 0.0)
            else null
        Tip.STRAIGHT_ARM_FOCUS -> Insight(s(R.string.tip_arm_focus_t), s(R.string.tip_arm_focus, straight), still)
        Tip.STRAIGHT_ARM_POSITIVE -> Insight(s(R.string.tip_arm_good_t), s(R.string.tip_arm_good, straight), still)
        Tip.PAUSES_FOCUS -> Insight(s(R.string.tip_pauses_t), s(R.string.tip_pauses, t.pauses.size, t.longestPauseS), t.pauses.maxByOrNull { it.endS - it.startS }?.startS ?: still)
        Tip.RHYTHM_FOCUS -> Insight(s(R.string.tip_rhythm_t), s(R.string.tip_rhythm), a.metrics.maxByOrNull { it.speed ?: 0.0 }?.timeS ?: 0.0)
        Tip.PATH_FOCUS -> Insight(s(R.string.tip_path_t), s(R.string.tip_path, 1 / (t.pathDirectness ?: 1.0).coerceAtLeast(0.01)), end)
        Tip.LIMITED_EVIDENCE -> Insight(s(R.string.tip_limited_t), s(R.string.tip_limited), 0.0)
    }
}.filterNotNull().ifEmpty { listOf(Insight(context.getString(R.string.tip_limited_t), context.getString(R.string.tip_limited), 0.0)) }
