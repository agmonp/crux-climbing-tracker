package com.agmonp.crux.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.zip.GZIPInputStream

/** The desktop version is the reference; tools/export_golden.py wrote these files. */
class GoldenTest {
    private class Golden(name: String) {
        val json = JSONObject(GZIPInputStream(javaClass.getResourceAsStream("/$name.json.gz")!!).reader().readText())
        val fps = json.getDouble("fps")
        val size = FrameSize(json.getInt("width"), json.getInt("height"))
        val frames = json.getJSONArray("frames").let { all ->
            List(all.length()) { i ->
                val v = all.getJSONArray(i)
                PoseFrame(i / fps, List(v.length() / 4) { Landmark(v.getDouble(4 * it), v.getDouble(4 * it + 1), v.getDouble(4 * it + 2), v.getDouble(4 * it + 3)) })
            }
        }
        val result = Analyzer.analyze(frames, fps, size.width, size.height, null)
    }

    private fun JSONArray.at(i: Int) = if (isNull(i)) null else getDouble(i)
    private fun JSONObject.real(key: String) = if (isNull(key)) null else getDouble(key)
    private fun same(what: String, expected: Double?, actual: Double?, tolerance: Double = 1e-4) {
        if (expected == null) assertNull(what, actual) else assertEquals(what, expected, actual ?: Double.NaN, tolerance)
    }

    private fun each(test: (Golden) -> Unit) = listOf("body-trajectory", "warp-dynamic", "warp-fixed").forEach { test(Golden(it)) }

    @Test fun `every frame moves as on the desktop`() = each { g ->
        g.result.metrics.forEachIndexed { i, m ->
            same("speed $i", g.json.getJSONArray("speed").at(i), m.speed)
            same("jerk $i", g.json.getJSONArray("jerk").at(i), m.jerk, 1e-2)
            assertEquals("state $i", g.json.getString("state")[i], m.motion.name[0])
        }
    }

    @Test fun `summary matches the desktop`() = each { g ->
        val s = g.json.getJSONObject("summary")
        val t = g.json.getJSONObject("technique")
        val k = g.result.kinematics
        val q = g.result.technique
        same("coverage", s.real("metric_coverage"), k.metricCoverage)
        same("static", s.real("static_fraction"), k.staticFraction)
        same("path", s.real("path_length"), k.pathLength)
        same("directness", s.real("path_directness"), k.pathDirectness)
        assertEquals(s.getInt("segments"), k.segments)
        same("legs", t.real("leg_signal_share"), q.legShare)
        same("straight arms", t.real("straight_arm_static_fraction"), q.straightArmShare)
        same("variability", t.real("speed_variability_iqr_over_median"), q.speedVariability, 1e-3)
        same("horizontal", t.real("horizontal_travel_share"), q.horizontalShare)
        same("longest pause", t.real("longest_pause_s"), q.longestPauseS)
        assertEquals(t.getInt("upward_phases"), q.phases.size)
        assertEquals(t.getJSONObject("drive_phase_counts").getInt("leg_led"), q.legLedPhases)
        assertEquals(t.getInt("pause_count"), q.pauses.size)
        assertEquals(t.getInt("move_bout_count"), q.moveBouts)
    }

    @Test fun `the advice is the same advice`() = each { g ->
        val expected = g.json.getJSONArray("coaching").let { a -> List(a.length()) { a.getJSONObject(it).getString("code").uppercase() } }
        assertEquals(expected, g.result.tips.map { it.name })
    }

    @Test fun `hold colors are read the same`() {
        var checked = 0
        each { g ->
            val rois = g.json.getJSONArray("rois")
            for (i in 0 until rois.length()) {
                val r = rois.getJSONObject(i)
                val bgr = Base64.getDecoder().decode(r.getString("bgr"))
                val patch = object : Pixels {
                    override val width = r.getInt("w")
                    override val height = r.getInt("h")
                    override fun rgb(x: Int, y: Int) = (3 * (y * width + x)).let { at ->
                        (bgr[at + 2].toInt() and 255 shl 16) or (bgr[at + 1].toInt() and 255 shl 8) or (bgr[at].toInt() and 255)
                    }
                }
                val found = Holds.classify(patch, 0, 0, patch.width, patch.height)
                assertEquals("${g.json.getString("name")} patch $i", if (r.isNull("color")) null else r.getString("color").uppercase(), found?.first?.name)
                checked++
            }
        }
        assertTrue("no patches were checked", checked > 10)
    }

    @Test fun `an uneven clock does not change the advice`() {
        val g = Golden("warp-fixed")
        val shaken = g.frames.mapIndexed { i, f -> f.copy(timeS = f.timeS + if (i % 7 == 3) 0.012 else 0.0) }
        val (even, fps) = Analyzer.evenClock(shaken)
        assertEquals(g.fps, fps, 0.05)
        assertEquals(g.result.tips, Analyzer.analyze(even, fps, g.size.width, g.size.height, null).tips)
    }

    @Test fun `a lost climber is unknown, not resting`() {
        val gap = Golden("warp-fixed").frames.mapIndexed { i, f -> if (i in 100..160) f.copy(landmarks = emptyList()) else f }
        val r = Analyzer.analyze(gap, 25.0, 720, 960, null)
        assertTrue(r.metrics.subList(100, 161).all { it.motion == Motion.UNKNOWN && it.pelvis == null })
        assertEquals(2, r.kinematics.segments)
    }
}
