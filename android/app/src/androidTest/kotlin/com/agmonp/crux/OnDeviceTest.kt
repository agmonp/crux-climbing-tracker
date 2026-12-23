package com.agmonp.crux

import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.agmonp.crux.core.Analysis
import com.agmonp.crux.video.ClipAnalyzer
import com.agmonp.crux.video.PoseModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.hypot

/** Runs the real pose model on this phone and compares it with the desktop version's answers. */
@RunWith(AndroidJUnit4::class)
class OnDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext

    private fun clip(name: String): Uri = File(app.cacheDir, "$name.mp4").also { file ->
        if (!file.exists()) instrumentation.context.assets.open("$name.mp4").use { from -> file.outputStream().use(from::copyTo) }
    }.let(Uri::fromFile)

    /** The build tool unpacks .gz assets and drops the ending. */
    private fun golden(name: String) = JSONObject(instrumentation.context.assets.open("$name.json").reader().readText())

    /** Mean distance between the two pelvis paths, in percent of the frame's diagonal. */
    private fun drift(result: Analysis, golden: JSONObject): Double {
        val com = golden.getJSONArray("com")
        val fps = golden.getDouble("fps")
        val gaps = result.metrics.mapNotNull { m ->
            val at = Math.round(m.timeS * fps).toInt()
            val p = m.pelvis
            if (p == null || at >= com.length() || com.isNull(at)) null
            else com.getJSONArray(at).let { hypot((p.x - it.getDouble(0)) * result.width, (p.y - it.getDouble(1)) * result.height) / hypot(result.width.toDouble(), result.height.toDouble()) }
        }
        return gaps.average() * 100
    }

    @Test fun theAppCannotReachTheNetwork() {
        val requested = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(requested.toList().toString(), requested.none { it.endsWith(".INTERNET") || it.endsWith(".ACCESS_NETWORK_STATE") })
    }

    @Test fun measureEveryWayToRun() {
        Log.i(TAG, "phone ${Build.MANUFACTURER} ${Build.MODEL} android ${Build.VERSION.RELEASE}")
        for ((model, gpu, fps) in listOf(Triple(PoseModel.FULL, false, 60.0), Triple(PoseModel.FULL, true, 60.0), Triple(PoseModel.LITE, false, 60.0), Triple(PoseModel.FULL, false, 30.0)))
            for (name in CLIPS) {
                val label = "$name ${model.name} ${if (gpu) "GPU" else "CPU"} max${fps.toInt()}"
                try {
                    val analyzer = ClipAnalyzer(app, model, gpu, fps)
                    val began = System.nanoTime()
                    val r = analyzer.analyze(clip(name))
                    val took = (System.nanoTime() - began) / 1e9
                    val g = golden(name)
                    Log.i(TAG, "$label: %.1fs for %.1fs clip, %d frames, decode %d ms, pose %d ms, fps %.2f, drift %.2f%%, coverage %.2f, legs %.2f (pc %.2f), tips %s, route %s, contacts %d".format(
                        took, r.kinematics.durationS, r.frames.size, analyzer.decodeMs, analyzer.poseMs, r.fps, drift(r, g), r.kinematics.poseCoverage,
                        r.technique.legShare ?: -1.0, g.getJSONObject("technique").optDouble("leg_signal_share"), r.tips, r.routeColor, r.contacts.size))
                } catch (e: Exception) {
                    Log.w(TAG, "$label FAILED", e)
                }
            }
    }

    @Test fun adviceMatchesTheDesktop() {
        val name = "warp-fixed"
        val g = golden(name)
        val r = ClipAnalyzer(app).analyze(clip(name))
        assertTrue("pelvis drift ${drift(r, g)}%", drift(r, g) < 1.0)
        val expected = g.getJSONArray("coaching").let { a -> List(a.length()) { a.getJSONObject(it).getString("code").uppercase() } }
        assertEquals(expected, r.tips.map { it.name })
    }

    private companion object {
        const val TAG = "CruxBench"
        val CLIPS = listOf("body-trajectory", "warp-dynamic", "warp-fixed")
    }
}
