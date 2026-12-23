package com.agmonp.crux.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.random.Random

/** Hue limits on OpenCV's [0, 180) scale; red wraps around the seam. */
enum class HoldColor(vararg val hues: Pair<Double, Double>) {
    RED(0.0 to 8.0, 173.0 to 180.0), ORANGE(8.0 to 22.0), YELLOW(22.0 to 36.0), GREEN(36.0 to 85.0),
    CYAN(85.0 to 100.0), BLUE(100.0 to 128.0), PURPLE(128.0 to 150.0), PINK(150.0 to 173.0);

    companion object {
        fun of(hue: Double) = entries.first { c -> c.hues.any { hue >= it.first && hue < it.second } }
    }
}

/** Reads one pixel as 0xRRGGBB. The platform's bitmap stays outside this module. */
interface Pixels {
    val width: Int
    val height: Int
    fun rgb(x: Int, y: Int): Int
}

/** Port of climb_app/route.py: a color is read at the fingers or toes of a limb that stays still. */
class Holds(private val size: FrameSize) {
    private class Limb(val anchor: Vec, val since: Double) {
        var tried = Double.NEGATIVE_INFINITY
        var contact: Contact? = null
    }

    private val limbs = mutableMapOf<Int, Limb>()
    private val distinct = mutableListOf<Contact>()
    val events = mutableListOf<Contact>()

    /** [pixels] is asked for only when a limb has rested long enough, so most frames cost nothing. */
    fun update(index: Int, frame: PoseFrame, now: Double, pixels: () -> Pixels) {
        for (limb in EXTREMITIES) {
            val mark = frame.landmarks.getOrNull(limb)
            if (mark == null || !mark.usable) { limbs.remove(limb); continue }
            var state = limbs[limb]
            if (state == null || hypot((mark.x - state.anchor.x) * size.sx, (mark.y - state.anchor.y) * size.sy) > Tuning.CONTACT_RADIUS_PX) {
                state = Limb(Vec(mark.x, mark.y), now)
                limbs[limb] = state
            }
            if (now - state.since <= Tuning.CONTACT_S || state.contact != null || now - state.tried < Tuning.CONTACT_RETRY_S) continue
            state.tried = now
            val at = samplePoint(frame, limb)
            val source = pixels()
            val x = round(at.x * size.sx).toInt() - Tuning.ROI / 2
            val y = round(at.y * size.sy).toInt() - Tuning.ROI / 2
            val (color, confidence) = classify(source, x, y, x + Tuning.ROI, y + Tuning.ROI) ?: continue
            val near = distinct.firstOrNull {
                hypot((at.x - it.position.x) * size.sx, (at.y - it.position.y) * size.sy) / size.diagonal < Tuning.DISTINCT_HOLD_RADIUS
            }
            val event = Contact(index, now, limb, at, color, confidence, near?.holdId ?: distinct.size)
            if (near == null) distinct += event
            events += event
            state.contact = event
        }
    }

    /** The route's color, or null without enough agreeing holds. */
    fun routeColor(): HoldColor? {
        val votes = distinct.groupBy { it.color }.mapValues { (_, all) -> all.sumOf { it.confidence } }
        val best = votes.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { distinct.size >= Tuning.MIN_ROUTE_CONTACTS && best.value / votes.values.sum() >= Tuning.MIN_ROUTE_SHARE }
    }

    private fun samplePoint(frame: PoseFrame, limb: Int): Vec {
        val tips = TIPS.getValue(limb).mapNotNull { frame.landmarks.getOrNull(it)?.takeIf(Landmark::usable) }
        return if (tips.isEmpty()) frame.landmarks[limb].let { Vec(it.x, it.y) }
        else Vec(tips.sumOf { it.x } / tips.size, tips.sumOf { it.y } / tips.size)
    }

    companion object {
        val EXTREMITIES = intArrayOf(15, 16, 27, 28)
        private val TIPS = mapOf(15 to listOf(19, 17), 16 to listOf(20, 18), 27 to listOf(31), 28 to listOf(32))
        private const val MIN_PIXELS = 35
        private const val MIN_SATURATION = 65
        private const val MIN_VALUE = 45

        fun classify(source: Pixels, left: Int, top: Int, right: Int, bottom: Int): Pair<HoldColor, Double>? {
            val x0 = left.coerceAtLeast(0); val y0 = top.coerceAtLeast(0)
            val w = right.coerceAtMost(source.width) - x0; val h = bottom.coerceAtMost(source.height) - y0
            if (w <= 0 || h <= 0) return null
            val hsv = Array(w * h) { hsv(source.rgb(x0 + it % w, y0 + it / w)) }
            // The rim of the patch stands in for the wall, only when it is close to grey.
            val rim = hsv.filterIndexed { i, _ -> i % w < 3 || i % w >= w - 3 || i / w < 3 || i / w >= h - 3 }
            val wall = DoubleArray(3) { c -> rim.map { it[c].toDouble() }.percentile(50.0)!! }
            val kept = hsv.filter { (hue, s, v) ->
                val skin = hue <= 22 && s in 30..165 && v >= 65
                val turn = abs(hue - wall[0])
                val background = wall[1] < MIN_SATURATION && minOf(turn, 180 - turn) < 8 && abs(s - wall[1]) < 35 && abs(v - wall[2]) < 40
                s >= MIN_SATURATION && v >= MIN_VALUE && !skin && !background
            }
            if (kept.size < MIN_PIXELS) return null
            val votes = mutableMapOf<HoldColor, Int>()
            for (group in split(kept)) if (group.isNotEmpty()) {
                val hue = Math.toDegrees(atan2(group.sumOf { sin(it[0] * RAD) }, group.sumOf { cos(it[0] * RAD) })) / 2
                votes.merge(HoldColor.of(((hue % 180) + 180) % 180), group.size, Int::plus)
            }
            val best = votes.maxByOrNull { it.value }!!
            val dominance = best.value.toDouble() / kept.size
            return if (dominance < 0.55) null else best.key to dominance * minOf(1.0, kept.size / (MIN_PIXELS * 3.0))
        }

        private const val RAD = 2 * Math.PI / 180

        /** Two clusters, best of three seeded starts. Hue sits on a circle so both ends of red meet. */
        private fun split(pixels: List<IntArray>): List<List<IntArray>> {
            val f = pixels.map { (h, s, v) -> doubleArrayOf(cos(h * RAD) * s / 255, sin(h * RAD) * s / 255, v / 255.0) }
            fun distance(a: DoubleArray, b: DoubleArray) = (0..2).sumOf { (a[it] - b[it]) * (a[it] - b[it]) }
            val random = Random(42)
            var best = IntArray(f.size)
            var bestCost = Double.MAX_VALUE
            repeat(3) {
                val first = f[random.nextInt(f.size)]
                var pick = random.nextDouble() * f.sumOf { distance(it, first) }
                val second = f.firstOrNull { pick -= distance(it, first); pick <= 0 } ?: f.last()
                val centers = arrayOf(first.copyOf(), second.copyOf())
                val label = IntArray(f.size)
                for (step in 0 until 30) {
                    for (i in f.indices) label[i] = if (distance(f[i], centers[0]) <= distance(f[i], centers[1])) 0 else 1
                    var shift = 0.0
                    for (k in 0..1) {
                        val members = f.indices.filter { label[it] == k }
                        if (members.isEmpty()) continue
                        val next = DoubleArray(3) { c -> members.sumOf { f[it][c] } / members.size }
                        shift = maxOf(shift, distance(next, centers[k]))
                        centers[k] = next
                    }
                    if (shift < 1e-6) break
                }
                val cost = f.indices.sumOf { distance(f[it], centers[label[it]]) }
                if (cost < bestCost) { bestCost = cost; best = label }
            }
            return listOf(0, 1).map { k -> pixels.filterIndexed { i, _ -> best[i] == k } }
        }

        /** OpenCV's 8-bit HSV: hue 0..179, saturation and value 0..255. */
        internal fun hsv(rgb: Int): IntArray {
            val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
            val v = maxOf(r, g, b); val span = v - minOf(r, g, b)
            if (span == 0) return intArrayOf(0, 0, v)
            val hue = when (v) {
                r -> 60.0 * (g - b) / span
                g -> 120 + 60.0 * (b - r) / span
                else -> 240 + 60.0 * (r - g) / span
            }
            return intArrayOf(round((if (hue < 0) hue + 360 else hue) / 2).toInt() % 180, round(255.0 * span / v).toInt(), v)
        }
    }
}
