package com.agmonp.crux.video

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import com.agmonp.crux.core.Analysis
import com.agmonp.crux.core.HoldColor

/** Draws the line, body and holds. The same code serves playback, pictures and exported clips. */
class OverlayPainter(private val analysis: Analysis) {
    data class Layers(val skeleton: Boolean = true, val line: Boolean = true, val holds: Boolean = true)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    fun draw(canvas: Canvas, width: Int, height: Int, timeS: Double, layers: Layers, wholeLine: Boolean = false) {
        if (analysis.metrics.isEmpty()) return
        val unit = minOf(width, height) / 390f
        val now = (timeS * analysis.fps).toInt().coerceIn(0, analysis.metrics.lastIndex)
        if (layers.line) line(canvas, width, height, if (wholeLine) analysis.metrics.lastIndex else now, unit)
        if (layers.skeleton) skeleton(canvas, width, height, now, unit)
        if (layers.holds) holds(canvas, width, height, timeS, unit)
    }

    private fun line(canvas: Canvas, w: Int, h: Int, until: Int, unit: Float) {
        val path = Path()
        var segment = -2
        for (i in 0..until) {
            val m = analysis.metrics[i]
            val p = m.pelvis ?: continue
            if (m.segment != segment) path.moveTo(p.x.toFloat() * w, p.y.toFloat() * h) else path.lineTo(p.x.toFloat() * w, p.y.toFloat() * h)
            segment = m.segment
        }
        stroke(canvas, path, INK, 9 * unit, 165)
        stroke(canvas, path, TRAIL, 5 * unit)
        analysis.metrics[until].pelvis?.let { dot(canvas, it.x.toFloat() * w, it.y.toFloat() * h, 8 * unit, TRAIL) }
    }

    private fun skeleton(canvas: Canvas, w: Int, h: Int, now: Int, unit: Float) {
        val marks = analysis.frames[now].landmarks
        val path = Path()
        for ((a, b) in BONES) {
            val p = marks.getOrNull(a) ?: return
            val q = marks.getOrNull(b) ?: return
            if (!p.usable || !q.usable) continue
            path.moveTo(p.x.toFloat() * w, p.y.toFloat() * h)
            path.lineTo(q.x.toFloat() * w, q.y.toFloat() * h)
        }
        stroke(canvas, path, INK, 6 * unit, 130)
        stroke(canvas, path, Color.WHITE, 3 * unit)
    }

    private fun holds(canvas: Canvas, w: Int, h: Int, timeS: Double, unit: Float) {
        for (c in analysis.contacts.filter { it.timeS <= timeS }.distinctBy { it.holdId }) {
            val x = c.position.x.toFloat() * w
            val y = c.position.y.toFloat() * h
            for ((color, width) in listOf(INK to 8f, HOLDS.getValue(c.color) to 5f)) {
                paint.color = color; paint.strokeWidth = width * unit
                canvas.drawCircle(x, y, 17 * unit, paint)
            }
        }
    }

    private fun stroke(canvas: Canvas, path: Path, color: Int, width: Float, alpha: Int = 255) {
        paint.color = color; paint.alpha = alpha; paint.strokeWidth = width
        canvas.drawPath(path, paint)
    }

    private fun dot(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = INK; canvas.drawCircle(x, y, radius * 1.4f, paint)
        paint.color = color; canvas.drawCircle(x, y, radius, paint)
        paint.style = Paint.Style.STROKE
    }

    companion object {
        const val INK = 0xFF1B2220.toInt()
        const val TRAIL = 0xFFFFC914.toInt()
        private val BONES = listOf(11 to 12, 11 to 23, 12 to 24, 23 to 24, 11 to 13, 13 to 15, 15 to 19, 12 to 14, 14 to 16, 16 to 20,
            23 to 25, 25 to 27, 27 to 31, 24 to 26, 26 to 28, 28 to 32)
        val HOLDS = mapOf(HoldColor.RED to 0xFFFF5A48, HoldColor.ORANGE to 0xFFF5962A, HoldColor.YELLOW to 0xFFF5E128, HoldColor.GREEN to 0xFF5CC95A,
            HoldColor.CYAN to 0xFF2DCDD7, HoldColor.BLUE to 0xFF2F86E8, HoldColor.PURPLE to 0xFF9A6BE0, HoldColor.PINK to 0xFFF36AA9).mapValues { it.value.toInt() }

        /** Highest point of the climb: a clear picture with most of the line behind it. */
        fun bestMoment(a: Analysis): Double = a.metrics.filter { it.pelvis != null }.minByOrNull { it.pelvis!!.y }?.timeS ?: (a.kinematics.durationS / 2)
    }
}
