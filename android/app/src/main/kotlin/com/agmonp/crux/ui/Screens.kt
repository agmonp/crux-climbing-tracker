package com.agmonp.crux.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.agmonp.crux.BuildConfig
import com.agmonp.crux.R
import com.agmonp.crux.Work
import com.agmonp.crux.core.Analysis
import com.agmonp.crux.crux
import com.agmonp.crux.data.Attempt
import com.agmonp.crux.data.Ending
import com.agmonp.crux.video.OverlayPainter
import com.agmonp.crux.video.ShareKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(problems: List<List<Attempt>>, onOpen: (Attempt) -> Unit, onFilm: () -> Unit, onGallery: () -> Unit, onReport: (() -> Unit)?) = WallBackground {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Title(stringResource(R.string.my_climbs), 60.sp, Look.Ink, Modifier.padding(top = 16.dp, bottom = 12.dp).background(Look.Wall))
        if (problems.isEmpty()) Column(Modifier.weight(1f), Arrangement.Center) {
            Title(stringResource(R.string.empty_title), 76.sp, Look.Ink, Modifier.background(Look.Wall))
            Words(stringResource(R.string.empty_body), 18.sp, Look.Ink2, Modifier.padding(vertical = 16.dp).background(Look.Wall))
        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(problems, key = { it.first().problem }) { attempts -> ProblemCard(attempts, onOpen) }
        }
        if (onReport != null) BigButton(stringResource(R.string.report_last), Modifier.fillMaxWidth(), Look.Wall, Look.Ink, Look.Ink, onReport)
        Row(Modifier.padding(vertical = 16.dp), Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.film), Modifier.weight(1.7f).height(68.dp), onClick = onFilm)
            BigButton(stringResource(R.string.gallery), Modifier.weight(1f).height(68.dp), Look.Wall, Look.Ink, Look.Ink, onGallery)
        }
    }
}

@Composable
private fun ProblemCard(attempts: List<Attempt>, onOpen: (Attempt) -> Unit) = Column {
    val last = attempts.last()
    Picture(last, Modifier.fillMaxWidth().height(210.dp).clip(Look.Photo).clickable { onOpen(last) }.semantics { contentDescription = last.name })
    Words(last.name, 20.sp, Look.Ink, Modifier.padding(top = 8.dp).background(Look.Wall), FontWeight.Bold)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Words(pluralStringResource(R.plurals.attempts, attempts.size, attempts.size), 14.sp, Look.Ink2, Modifier.background(Look.Wall).padding(end = 4.dp))
        if (attempts.size > 1) attempts.forEachIndexed { i, attempt ->
            Chip("${i + 1}", attempt.ending == Ending.TOP, fill = Look.Ink, onInk = Color.White, off = Look.Pale, offInk = Look.Ink) { onOpen(attempt) }
        }
    }
}

@Composable
private fun Picture(attempt: Attempt, modifier: Modifier) {
    val picture by produceState<Bitmap?>(null, attempt) { value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(attempt.picture.path) } }
    Box(modifier.background(Look.Mat)) { picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}

@Composable
fun AnalyzingScreen(state: Work.State.Running, onReport: () -> Unit, onCancel: () -> Unit) = Column(Modifier.fillMaxSize().background(Look.Ink).safeDrawingPadding()) {
    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
        state.picture?.let { picture ->
            Box(Modifier.aspectRatio(picture.width.toFloat() / picture.height)) {
                Image(picture.asImageBitmap(), null, Modifier.fillMaxSize())
                val painter = remember(state) { state.sofar?.let(::OverlayPainter) }
                Canvas(Modifier.fillMaxSize()) { drawIntoCanvas { painter?.draw(it.nativeCanvas, size.width.toInt(), size.height.toInt(), 1e6, OverlayPainter.Layers(holds = false)) } }
            }
        }
    }
    Column(Modifier.padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Title(stringResource(R.string.analyzing_title), 60.sp, Color.White, Modifier.weight(1f).padding(end = 12.dp))
            Words("${(state.fraction * 100).toInt().coerceIn(0, 100)}%", 36.sp, Color.White, weight = FontWeight.Black, maxLines = 1)
        }
        Box(Modifier.padding(vertical = 16.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Look.Mat)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(state.fraction.coerceIn(0f, 1f)).background(Look.Trail))
        }
        Words(stringResource(R.string.analyzing_note), 18.sp, Look.Pale, Modifier.padding(bottom = 20.dp))
        // Nothing new for a while: say so, and let the person send what happened.
        val stuck by produceState(false, state) { value = false; kotlinx.coroutines.delay(8_000); value = true }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.cancel), Modifier.weight(1f), Look.Ink, Color.White, Color(0xFF8D9892), onCancel)
            if (stuck) BigButton(stringResource(R.string.report), Modifier.weight(1f), onClick = onReport)
        }
    }
}

@Composable
fun FailedScreen(onReport: () -> Unit, onBack: () -> Unit) = Column(Modifier.fillMaxSize().background(Look.Ink).safeDrawingPadding().padding(24.dp), Arrangement.Center) {
    Title(stringResource(R.string.failed_title), 64.sp, Color.White)
    Words(stringResource(R.string.failed_body), 18.sp, Look.Pale, Modifier.padding(vertical = 20.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BigButton(stringResource(R.string.back), onClick = onBack)
        BigButton(stringResource(R.string.report), Modifier, Look.Ink, Color.White, Color(0xFF8D9892), onReport)
    }
}

@Composable
fun ResultScreen(attempt: Attempt, startS: Double, onBack: () -> Unit, onShare: () -> Unit, onMore: () -> Unit) {
    val context = LocalContext.current
    val analysis = attempt.analysis
    val painter = remember(attempt) { OverlayPainter(analysis) }
    val tips = remember(attempt) { insights(context, analysis) }
    val player = remember(attempt) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.fromFile(attempt.video)))
            setSeekParameters(SeekParameters.EXACT)
            volume = 0f
            seekTo((startS * 1000).toLong())
            prepare()
            playWhenReady = true
        }
    }
    var layers by remember { mutableStateOf(OverlayPainter.Layers()) }
    var time by remember { mutableDoubleStateOf(startS) }
    var playing by remember { mutableStateOf(true) }
    DisposableEffect(player) {
        val listener = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying } }
        player.addListener(listener)
        onDispose { player.release() }
    }
    LaunchedEffect(player) { while (true) withFrameNanos { time = player.currentPosition / 1000.0 } }

    Column(Modifier.fillMaxSize().background(Look.Ink).statusBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            Box(Modifier.aspectRatio(analysis.width.toFloat() / analysis.height)) {
                AndroidView({ TextureView(it).also(player::setVideoTextureView) }, Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) { drawIntoCanvas { painter.draw(it.nativeCanvas, size.width.toInt(), size.height.toInt(), time, layers) } }
            }
            IconButton(Icon.BACK, stringResource(R.string.back), Modifier.align(Alignment.TopStart).padding(14.dp), onClick = onBack)
            IconButton(Icon.SHARE, stringResource(R.string.share), Modifier.align(Alignment.TopEnd).padding(14.dp), onClick = onShare)
        }
        SpeedStrip(analysis, time, Modifier.padding(horizontal = 18.dp, vertical = 10.dp).fillMaxWidth().height(56.dp)) { player.pause(); player.seekTo((it * 1000).toLong()) }
        Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconButton(if (playing) Icon.PAUSE else Icon.PLAY, stringResource(if (playing) R.string.pause else R.string.play), fill = Color.White, ink = Look.Ink) {
                if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); player.play() }
            }
            Chip(stringResource(R.string.skeleton), layers.skeleton) { layers = layers.copy(skeleton = !layers.skeleton) }
            Chip(stringResource(R.string.line), layers.line) { layers = layers.copy(line = !layers.line) }
            Chip(stringResource(R.string.holds), layers.holds) { layers = layers.copy(holds = !layers.holds) }
            Spacer(Modifier.weight(1f))
            Words("%d:%02d".format(time.toInt() / 60, time.toInt() % 60), 17.sp, Color.White, weight = FontWeight.Bold)
        }
        Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp, 34.dp)).background(Look.Wall).clickable(onClick = onMore).navigationBarsPadding().padding(horizontal = 22.dp, vertical = 18.dp)) {
            Title(tips.first().title, 46.sp, Look.Ink)
            Words(tips.first().body, 17.sp, Look.Ink, Modifier.padding(top = 6.dp, bottom = 10.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Words(stringResource(R.string.more), 17.sp, Look.Red, weight = FontWeight.Bold)
                if (BuildConfig.TEST_BUILD && context.crux.work.lastSeconds > 0) Words("⏱ %.1f s / %.1f s".format(context.crux.work.lastSeconds, analysis.kinematics.durationS), 14.sp, Look.Ink2)
            }
        }
    }
}

/** Taller means faster. Time always runs left to right, like the video. */
@Composable
private fun SpeedStrip(analysis: Analysis, time: Double, modifier: Modifier, onSeek: (Double) -> Unit) {
    val duration = analysis.kinematics.durationS
    val bars = remember(analysis) {
        val n = analysis.metrics.size
        List(56) { i -> analysis.metrics.subList(i * n / 56, maxOf(i * n / 56 + 1, (i + 1) * n / 56).coerceAtMost(n)).maxOfOrNull { it.speed ?: 0.0 } ?: 0.0 }
            .let { all -> val top = all.max().coerceAtLeast(1e-6); all.map { (it / top).toFloat() } }
    }
    Canvas(modifier.pointerInput(analysis) {
        awaitEachGesture {
            var change = awaitFirstDown()
            while (change.pressed) {
                onSeek((change.position.x / size.width).coerceIn(0f, 1f) * duration)
                change.consume()
                change = awaitPointerEvent().changes.first()
            }
        }
    }) {
        val step = size.width / bars.size
        val at = (time / duration).toFloat().coerceIn(0f, 1f) * size.width
        bars.forEachIndexed { i, bar ->
            val h = 5.dp.toPx() + bar * (size.height - 5.dp.toPx())
            drawRoundRect(if (i * step <= at) Look.Trail else Color(0xFF66726D), Offset(i * step + step * 0.15f, size.height - h), Size(step * 0.7f, h), CornerRadius(step * 0.3f))
        }
        drawRoundRect(Color.White, Offset(at - 2.dp.toPx(), -4.dp.toPx()), Size(4.dp.toPx(), size.height + 8.dp.toPx()), CornerRadius(2.dp.toPx()))
    }
}

@Composable
fun InsightsScreen(attempt: Attempt, onBack: () -> Unit, onMoment: (Double) -> Unit, onAnother: () -> Unit, onDelete: () -> Unit) = WallBackground {
    val context = LocalContext.current
    val tips = remember(attempt) { insights(context, attempt.analysis) }
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconButton(Icon.BACK, stringResource(R.string.back), onClick = onBack)
            Title(stringResource(R.string.what_we_saw), 58.sp, Look.Ink, Modifier.background(Look.Wall).weight(1f))
            IconButton(Icon.DELETE, stringResource(R.string.delete), fill = Look.Pale, ink = Look.Ink) { asking = true }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 18.dp), Arrangement.spacedBy(18.dp)) {
            for (tip in tips) Row(Modifier.fillMaxWidth().clickable { onMoment(tip.momentS) }, Arrangement.spacedBy(14.dp)) {
                Moment(attempt, tip.momentS)
                Column(Modifier.weight(1f).background(Look.Wall)) {
                    Words(tip.title, 20.sp, Look.Ink, weight = FontWeight.Black)
                    Words(tip.body, 16.sp, Look.Ink)
                }
            }
        }
        if (asking) Column(Modifier.clip(Look.Photo).background(Look.Ink).padding(18.dp), Arrangement.spacedBy(12.dp)) {
            Words(stringResource(R.string.delete_question), 17.sp, Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(stringResource(R.string.delete), Modifier.weight(1f), onClick = onDelete)
                BigButton(stringResource(R.string.cancel), Modifier.weight(1f), Look.Mat) { asking = false }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Words(stringResource(R.string.how_it_ended), 18.sp, Look.Ink, Modifier.weight(1f).background(Look.Wall), FontWeight.Bold)
                for ((ending, label) in listOf(Ending.TOP to R.string.top, Ending.FALL to R.string.fall))
                    Chip(stringResource(label), attempt.ending == ending, Modifier.widthIn(min = 84.dp), Look.Ink, Look.Pale, Look.Ink, Color.White) { attempt.ending = if (attempt.ending == ending) null else ending; attempt.save() }
            }
            Words(stringResource(R.string.disclaimer), 14.sp, Look.Ink2, Modifier.padding(vertical = 12.dp).background(Look.Wall))
            BigButton(stringResource(R.string.another), Modifier.fillMaxWidth(), onClick = onAnother)
        }
    }
}

/** The climber at the moment a tip talks about. */
@Composable
private fun Moment(attempt: Attempt, timeS: Double) {
    val library = LocalContext.current.crux.library
    val picture by produceState<Bitmap?>(null, attempt, timeS) {
        value = withContext(Dispatchers.IO) {
            val frame = library.frameAt(Uri.fromFile(attempt.video), timeS, 700) ?: return@withContext null
            val a = attempt.analysis
            val at = a.metrics[(timeS * a.fps).toInt().coerceIn(0, a.metrics.lastIndex)].pelvis
            val side = (minOf(frame.width, frame.height) * 0.62).toInt()
            val x = ((at?.x ?: 0.5) * frame.width - side / 2).toInt().coerceIn(0, frame.width - side)
            val y = ((at?.y ?: 0.5) * frame.height - side * 0.66).toInt().coerceIn(0, frame.height - side)
            Bitmap.createBitmap(frame, x, y, side, side)
        }
    }
    Box(Modifier.size(108.dp).clip(Look.Photo).background(Look.Pale)) {
        picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Words("%d:%02d".format(timeS.toInt() / 60, timeS.toInt() % 60), 14.sp, Color.White, Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(8.dp)).background(Look.Ink).padding(horizontal = 7.dp), FontWeight.Bold)
    }
}

@Composable
fun ShareScreen(attempt: Attempt, making: Float?, failed: Boolean, onBack: () -> Unit, onShare: (ShareKind, Boolean) -> Unit) {
    var kind by remember { mutableStateOf(ShareKind.LINE) }
    var signed by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val headline = remember(attempt) { insights(context, attempt.analysis).first().title }
    val frame by produceState<Bitmap?>(null, attempt) { value = withContext(Dispatchers.IO) { context.crux.library.frameAt(Uri.fromFile(attempt.video), OverlayPainter.bestMoment(attempt.analysis), 1200) } }
    Column(Modifier.fillMaxSize().background(Look.Ink).safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconButton(Icon.BACK, stringResource(R.string.back), fill = Look.Mat, onClick = onBack)
            Title(stringResource(R.string.share_title), 52.sp, Color.White)
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 14.dp), Alignment.Center) {
            frame?.let { picture ->
                Box(Modifier.aspectRatio(picture.width.toFloat() / picture.height).clip(Look.Photo)) {
                    Image(picture.asImageBitmap(), null, Modifier.fillMaxSize())
                    val painter = remember(attempt) { OverlayPainter(attempt.analysis) }
                    Canvas(Modifier.fillMaxSize()) {
                        drawIntoCanvas {
                            painter.draw(it.nativeCanvas, size.width.toInt(), size.height.toInt(), OverlayPainter.bestMoment(attempt.analysis),
                                if (kind == ShareKind.ANALYSIS) OverlayPainter.Layers() else OverlayPainter.Layers(skeleton = false, holds = false), kind == ShareKind.PICTURE)
                        }
                    }
                    if (signed) Words(stringResource(R.string.made_with), 12.sp, Color.White, Modifier.align(Alignment.TopStart).padding(12.dp).clip(Look.Chip).background(Color(0xD91B2220)).padding(horizontal = 9.dp, vertical = 3.dp), FontWeight.Bold)
                    if (kind == ShareKind.ANALYSIS) Title(headline, 34.sp, Look.Ink, Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp).clip(Look.Hold).background(Look.Trail).padding(horizontal = 14.dp, vertical = 6.dp))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((option, label) in listOf(ShareKind.LINE to R.string.share_line, ShareKind.ANALYSIS to R.string.share_analysis, ShareKind.PICTURE to R.string.share_picture))
                Chip(stringResource(label), kind == option, Modifier.weight(1f)) { kind = option }
        }
        Words(stringResource(when (kind) { ShareKind.LINE -> R.string.share_line_hint; ShareKind.ANALYSIS -> R.string.share_analysis_hint; ShareKind.PICTURE -> R.string.share_picture_hint }), 16.sp, Color.White, Modifier.padding(top = 12.dp))
        Row(Modifier.fillMaxWidth().clickable { signed = !signed }.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(if (signed) Look.Trail else Look.Mat), Alignment.Center) { if (signed) Words("✓", 16.sp, Look.Ink, weight = FontWeight.Black) }
            Words(stringResource(R.string.share_signed), 17.sp, Color.White)
        }
        Words(if (failed) stringResource(R.string.share_failed) else stringResource(R.string.share_privacy), 14.sp, if (failed) Look.Pink else Look.Pale, Modifier.padding(bottom = 14.dp))
        BigButton(if (making != null) stringResource(R.string.share_making, (making * 100).toInt()) else stringResource(R.string.share), Modifier.fillMaxWidth(), if (making != null) Look.Mat else Look.Red) { if (making == null) onShare(kind, signed) }
    }
}
