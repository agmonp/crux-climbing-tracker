package com.agmonp.crux

import android.Manifest
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.agmonp.crux.data.Attempt
import com.agmonp.crux.ui.AnalyzingScreen
import com.agmonp.crux.ui.FailedScreen
import com.agmonp.crux.ui.HomeScreen
import com.agmonp.crux.ui.InsightsScreen
import com.agmonp.crux.ui.ResultScreen
import com.agmonp.crux.ui.ShareScreen
import com.agmonp.crux.ui.SystemBars
import com.agmonp.crux.ui.insights
import com.agmonp.crux.video.OverlayPainter
import com.agmonp.crux.video.ShareExporter
import com.agmonp.crux.video.ShareKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

private sealed interface Screen {
    data object Home : Screen
    data class Result(val attempt: Attempt, val atS: Double = 0.0) : Screen
    data class Insights(val attempt: Attempt) : Screen
    data class Share(val attempt: Attempt) : Screen
}

class MainActivity : ComponentActivity() {
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var making by mutableStateOf<Float?>(null)
    private var shareFailed by mutableStateOf(false)
    private var export: Job? = null
    /** The app died in the middle of the last analysis. */
    private var cutOff by mutableStateOf(false)
    /** The problem the next clip belongs to; null starts a new one. */
    private var problem: Attempt? = null

    private val pick = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::analyze) }
    private val film = registerForActivityResult(ActivityResultContracts.CaptureVideo()) { saved -> if (saved) analyze(filmUri()) }
    private val notify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        cutOff = crux.work.state is Work.State.Idle && Trail.wasCutOff()
        if (savedInstanceState == null) receive(intent)
        setContent { Content() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    /** A clip shared into CRUX from the gallery or a chat. */
    private fun receive(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { problem = null; analyze(it) }
    }

    private fun filmUri(): Uri = FileProvider.getUriForFile(this, "$packageName.files", File(File(cacheDir, "camera").apply { mkdirs() }, "climb.mp4"))

    private fun film(of: Attempt?) { problem = of; film.launch(filmUri()) }

    private fun analyze(uri: Uri) = start(problem?.name ?: getString(R.string.climb_name, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date()))) {
        contentResolver.openInputStream(uri) ?: throw java.io.IOException("Cannot open $uri")
    }

    private fun start(name: String, open: () -> java.io.InputStream) {
        if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
        crux.work.start(name, problem?.problem, open)
    }

    @Composable
    private fun Content() {
        val work = crux.work
        val state = work.state
        LaunchedEffect(state) { if (state is Work.State.Done) { screen = Screen.Result(state.attempt); work.seen() } }
        SystemBars(dark = state is Work.State.Running || state is Work.State.Failed || screen is Screen.Result || screen is Screen.Share)
        when {
            state is Work.State.Running -> { BackHandler { moveTaskToBack(true) }; AnalyzingScreen(state, ::report) { work.cancel() } }
            state is Work.State.Failed -> { BackHandler { work.seen() }; FailedScreen(::report) { work.seen() } }
            else -> Browse()
        }
    }

    @Composable
    private fun Browse() {
        val library = crux.library
        when (val now = screen) {
            is Screen.Home -> HomeScreen(library.problems, { screen = Screen.Result(it) }, { film(null) },
                { problem = null; pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                if (cutOff) ({ cutOff = false; report() }) else null)
            is Screen.Result -> { val back = { screen = Screen.Home }; BackHandler(onBack = back); ResultScreen(now.attempt, now.atS, back, { shareFailed = false; screen = Screen.Share(now.attempt) }, { screen = Screen.Insights(now.attempt) }) }
            is Screen.Insights -> { val back = { screen = Screen.Result(now.attempt) }; BackHandler(onBack = back); InsightsScreen(now.attempt, back, { screen = Screen.Result(now.attempt, it) }, { film(now.attempt) }, { library.delete(now.attempt); screen = Screen.Home }) }
            is Screen.Share -> { val back = { export?.cancel(); making = null; screen = Screen.Result(now.attempt) }; BackHandler(onBack = back); ShareScreen(now.attempt, making, shareFailed, back) { kind, signed -> share(now.attempt, kind, signed) } }
        }
    }

    private fun share(attempt: Attempt, kind: ShareKind, signed: Boolean) {
        making = 0f
        shareFailed = false
        export = lifecycleScope.launch {
            try {
                val exporter = ShareExporter(this@MainActivity)
                val file = if (kind == ShareKind.PICTURE) withContext(Dispatchers.Default) {
                    val at = OverlayPainter.bestMoment(attempt.analysis)
                    exporter.picture(crux.library.frameAt(Uri.fromFile(attempt.video), at, 1920) ?: error("No frame"), attempt.analysis, at, signed)
                } else exporter.clip(attempt.video, attempt.analysis, kind, insights(this@MainActivity, attempt.analysis).first().title, signed) { making = it }
                send(file, if (kind == ShareKind.PICTURE) "image/jpeg" else "video/mp4", signed)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.w("Crux", "export failed", e)
                shareFailed = true
            } finally {
                making = null
            }
        }
    }

    /** Opens the phone's share menu with a short text; nothing is sent unless the person picks where. */
    private fun report() = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Trail.report(this)), null))

    private fun send(file: File, type: String, signed: Boolean) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val intent = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, uri)
        if (signed) intent.putExtra(Intent.EXTRA_TEXT, getString(R.string.share_text))
        startActivity(Intent.createChooser(intent, null)
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, MainActivity::class.java))))
    }
}
