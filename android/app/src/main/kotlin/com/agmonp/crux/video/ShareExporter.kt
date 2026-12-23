package com.agmonp.crux.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.agmonp.crux.R
import com.agmonp.crux.core.Analysis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class ShareKind { LINE, ANALYSIS, PICTURE }

/**
 * Makes the file a climber sends. Sound is always dropped: gyms are full of other people's talk.
 * The name of the app sits small in a corner, and a clip ends on a one-second card.
 */
@OptIn(UnstableApi::class)
class ShareExporter(private val context: Context) {
    private val display = ResourcesCompat.getFont(context, R.font.karantina_bold)!!
    private val body = ResourcesCompat.getFont(context, R.font.heebo_700)!!
    private val folder = File(context.cacheDir, "share").apply { mkdirs() }

    fun picture(frame: Bitmap, analysis: Analysis, timeS: Double, signed: Boolean): File {
        val canvas = Canvas(frame)
        OverlayPainter(analysis).draw(canvas, frame.width, frame.height, timeS, OverlayPainter.Layers(skeleton = false, holds = false), wholeLine = true)
        if (signed) sign(canvas, frame.width, frame.height)
        return File(folder, "crux.jpg").apply { outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 92, it) } }
    }

    suspend fun clip(video: File, analysis: Analysis, kind: ShareKind, headline: String?, signed: Boolean, onProgress: (Float) -> Unit): File = withContext(Dispatchers.Main) {
        val long = 1920.0 / maxOf(analysis.width, analysis.height)
        val short = 1080.0 / minOf(analysis.width, analysis.height)
        val fit = minOf(long, short)
        val width = (analysis.width * fit).toInt() / 2 * 2
        val height = (analysis.height * fit).toInt() / 2 * 2
        val painter = OverlayPainter(analysis)
        val layers = if (kind == ShareKind.LINE) OverlayPainter.Layers(skeleton = false, holds = false) else OverlayPainter.Layers()
        val overlay = object : CanvasOverlay(true) {
            override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
                canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                painter.draw(canvas, canvas.width, canvas.height, presentationTimeUs / 1e6, layers)
                if (kind == ShareKind.ANALYSIS && headline != null && presentationTimeUs < HEADLINE_US) headline(canvas, headline)
                if (signed) sign(canvas, canvas.width, canvas.height)
            }
        }
        val size = Presentation.createForWidthAndHeight(width, height, Presentation.LAYOUT_SCALE_TO_FIT)
        val climb = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(video))).setRemoveAudio(true).setEffects(Effects(emptyList(), listOf(size, OverlayEffect(listOf(overlay))))).build()
        val items = mutableListOf(climb)
        if (signed) {
            val card = File(folder, "end.png").apply { outputStream().use { endCard(width, height, headline.takeIf { kind == ShareKind.ANALYSIS }).compress(Bitmap.CompressFormat.PNG, 100, it) } }
            items += EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(card)).setImageDurationMs(END_CARD_US / 1000).build())
                .setDurationUs(END_CARD_US).setFrameRate(30).setEffects(Effects(emptyList(), listOf(size))).build()
        }
        val target = File(folder, "crux.mp4").apply { delete() }
        run(Composition.Builder(EditedMediaItemSequence.Builder(items).build()).build(), target, onProgress)
        target
    }

    private suspend fun run(composition: Composition, target: File, onProgress: (Float) -> Unit) = suspendCancellableCoroutine { job ->
        val clock = Handler(Looper.getMainLooper())
        val transformer = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264).addListener(object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) { clock.removeCallbacksAndMessages(null); job.resume(Unit) }
            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) { clock.removeCallbacksAndMessages(null); job.resumeWithException(exportException) }
        }).build()
        transformer.start(composition, target.path)
        val holder = ProgressHolder()
        clock.post(object : Runnable {
            override fun run() {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                clock.postDelayed(this, 200)
            }
        })
        job.invokeOnCancellation { clock.post { clock.removeCallbacksAndMessages(null); transformer.cancel() } }
    }

    private fun text(face: Typeface, size: Float, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = size; this.color = color; textAlign = Paint.Align.CENTER }

    /** Kept clear of the edges that Instagram and TikTok cover with their own buttons. */
    private fun sign(canvas: Canvas, w: Int, h: Int) {
        val unit = minOf(w, h) / 390f
        val face = text(body, 13 * unit, 0xFFFFFFFF.toInt())
        val label = context.getString(R.string.made_with)
        val half = face.measureText(label) / 2 + 10 * unit
        val x = 14 * unit + half
        val y = h * 0.09f
        canvas.drawRoundRect(RectF(x - half, y - 17 * unit, x + half, y + 9 * unit), 9 * unit, 11 * unit, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xD91B2220.toInt() })
        canvas.drawText(label, x, y, face)
    }

    private fun headline(canvas: Canvas, words: String) {
        val w = canvas.width; val h = canvas.height
        val unit = minOf(w, h) / 390f
        val face = text(display, 44 * unit, OverlayPainter.INK)
        while (face.measureText(words) > w * 0.8f) face.textSize *= 0.94f
        val half = face.measureText(words) / 2 + 16 * unit
        val y = h * 0.9f
        canvas.drawRoundRect(RectF(w / 2f - half, y - face.textSize * 0.82f, w / 2f + half, y + 14 * unit), 14 * unit, 18 * unit, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = OverlayPainter.TRAIL })
        canvas.drawText(words, w / 2f, y, face)
    }

    /** An analysis ends on its finding; a line ends on a question to whoever is watching. */
    private fun endCard(w: Int, h: Int, finding: String?): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { card ->
        val canvas = Canvas(card)
        val unit = minOf(w, h) / 390f
        canvas.drawColor(OverlayPainter.TRAIL)
        val words = finding ?: context.getString(R.string.end_card_title)
        val face = text(display, 78 * unit, OverlayPainter.INK)
        while (face.measureText(words) > w * 0.86f) face.textSize *= 0.94f
        canvas.drawText(words, w / 2f, h * 0.48f, face)
        canvas.drawText("crux.agmonp.com", w / 2f, h * 0.48f + 44 * unit, text(body, 22 * unit, OverlayPainter.INK))
    }

    private companion object {
        /** Long enough to read, short enough not to sit on the climber. */
        const val HEADLINE_US = 2_400_000L
        const val END_CARD_US = 1_600_000L
    }
}
