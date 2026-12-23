package com.agmonp.crux

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.agmonp.crux.core.Analysis
import com.agmonp.crux.core.Analyzer
import com.agmonp.crux.core.PoseFrame
import com.agmonp.crux.data.Attempt
import com.agmonp.crux.data.Library
import com.agmonp.crux.video.ClipAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CancellationException

class CruxApp : Application() {
    lateinit var library: Library private set
    lateinit var work: Work private set

    override fun onCreate() {
        super.onCreate()
        Trail.open(this)
        library = Library(this).also { it.sweep() }
        work = Work(this, library)
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(AnalysisService.CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW))
    }
}

val Context.crux get() = applicationContext as CruxApp

/** The one running analysis. It belongs to the app, so leaving the screen or locking the phone does not stop it. */
class Work(private val app: CruxApp, private val library: Library) {
    sealed interface State {
        data object Idle : State
        data class Running(val fraction: Float, val sofar: Analysis?, val picture: android.graphics.Bitmap?) : State
        data class Done(val attempt: Attempt) : State
        data class Failed(val reason: String) : State
    }

    var state by mutableStateOf<State>(State.Idle); private set
    /** Shown in test builds, so speed can be read off the phone itself. */
    @Volatile var lastSeconds = 0.0; private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    fun start(name: String, problem: String? = null, open: () -> java.io.InputStream) {
        if (job?.isActive == true) return
        state = State.Running(0f, null, null)
        Trail.begin()
        // The app is on screen here, so a plain start is allowed, and unlike startForegroundService it cannot end in a crash.
        runCatching { app.startService(Intent(app, AnalysisService::class.java)) }.onFailure { Trail.mark("no service: $it") }
        job = scope.launch {
            val folder = library.begin()
            try {
                val attempt = withContext(Dispatchers.Default) {
                    val began = SystemClock.elapsedRealtime()
                    val video = File(folder, "video")
                    open().use { from -> video.outputStream().use(from::copyTo) }
                    Trail.mark("copied ${video.length() / 1024} KB")
                    val poses = ArrayList<PoseFrame>()
                    var liveMs = 0L
                    var shown = 0L
                    val drawing = java.util.concurrent.atomic.AtomicBoolean()
                    val analysis = ClipAnalyzer(app).analyze(Uri.fromFile(video), isCancelled = { !isActive }) { step ->
                        poses += step.pose
                        val now = SystemClock.elapsedRealtime()
                        // The line so far is worked out here, off the screen's thread, and a new one waits until the last was shown.
                        if (now - shown > 120 + 2 * liveMs && drawing.compareAndSet(false, true)) {
                            shown = now
                            val line = Analyzer.analyze(poses.toList(), 30.0, step.frame.width, step.frame.height, null)
                            val next = State.Running(step.fraction, line, step.frame.copy(step.frame.config!!, false))
                            liveMs = SystemClock.elapsedRealtime() - now
                            scope.launch { if (job?.isActive == true) state = next; drawing.set(false) }
                        }
                    }
                    if (BuildConfig.TEST_BUILD) android.util.Log.i("CruxBench", "app: %.1f s for a %.1f s clip".format((SystemClock.elapsedRealtime() - began) / 1000.0, analysis.kinematics.durationS))
                    library.finish(folder, name, problem, analysis).also { lastSeconds = (SystemClock.elapsedRealtime() - began) / 1000.0 }
                }
                library.attempts += attempt
                Trail.mark("end: done")
                state = State.Done(attempt)
            } catch (e: Throwable) { // also a native library that would not load
                folder.deleteRecursively()
                Trail.mark(if (e is CancellationException) "end: cancelled" else "end: " + generateSequence(e) { it.cause }.take(3).joinToString(" < ") { "${it.javaClass.simpleName}: ${it.message?.take(300)}" })
                state = if (e is CancellationException) State.Idle else State.Failed(e.message.orEmpty()).also { android.util.Log.w("Crux", "analysis failed", e) }
            } finally {
                app.stopService(Intent(app, AnalysisService::class.java))
            }
        }
    }

    fun cancel() { job?.cancel(); state = State.Idle }
    fun seen() { state = State.Idle }
}
