package com.agmonp.crux.video

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.agmonp.crux.Trail
import com.agmonp.crux.core.Analysis
import com.agmonp.crux.core.Analyzer
import com.agmonp.crux.core.FrameSize
import com.agmonp.crux.core.Holds
import com.agmonp.crux.core.Landmark
import com.agmonp.crux.core.Pixels
import com.agmonp.crux.core.PoseFrame
import com.agmonp.crux.core.Tuning
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import java.util.concurrent.CancellationException

enum class PoseModel(val file: String) { FULL("pose_landmarker_full.task"), LITE("pose_landmarker_lite.task") }

/** Progress of a running analysis; [pose] is the newest frame, for drawing the line as it grows. */
class Step(val fraction: Float, val pose: PoseFrame, val frame: Bitmap)

class ClipAnalyzer(private val context: Context, private val model: PoseModel = PoseModel.FULL, private val gpu: Boolean = false, private val maxFps: Double = 60.0) {
    var decodeMs = 0L; private set
    var poseMs = 0L; private set

    /** Blocking: call it from a worker thread. */
    fun analyze(uri: Uri, isCancelled: () -> Boolean = { false }, onStep: (Step) -> Unit = {}): Analysis {
        val video = VideoFrames(context, uri, Tuning.MAX_DIMENSION)
        val frames = ArrayList<PoseFrame>()
        val holds = Holds(FrameSize(video.width, video.height))
        Trail.mark("video ${video.width}x${video.height}, ${video.durationUs / 1000} ms, ${video.kind}")
        val landmarker = PoseLandmarker.createFromOptions(context, PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(model.file).setDelegate(if (gpu) Delegate.GPU else Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO).setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f).setMinPosePresenceConfidence(0.5f).setMinTrackingConfidence(0.5f)
            .build())
        Trail.mark("model ready")
        var firstUs = -1L
        var mark = System.nanoTime()
        landmarker.use {
            video.forEach((900_000 / maxFps).toLong()) { timeUs, bitmap ->
                if (isCancelled()) throw CancellationException()
                decodeMs += (System.nanoTime() - mark) / 1_000_000
                if (firstUs < 0) firstUs = timeUs
                if (frames.isEmpty()) Trail.mark("first frame decoded")
                val began = System.nanoTime()
                val found = landmarker.detectForVideo(BitmapImageBuilder(bitmap).build(), (timeUs - firstUs) / 1000).landmarks().firstOrNull().orEmpty()
                poseMs += (System.nanoTime() - began) / 1_000_000
                if (frames.size == 0 || frames.size % 100 == 99) Trail.mark("pose ${frames.size + 1}: decode $decodeMs ms, pose $poseMs ms")
                val time = (timeUs - firstUs) / 1e6
                val pose = PoseFrame(time, found.map { Landmark(it.x().toDouble(), it.y().toDouble(), it.visibility().orElse(0f).toDouble(), it.presence().orElse(0f).toDouble()) })
                holds.update(frames.size, pose, time) { BitmapPixels(bitmap) }
                frames += pose
                onStep(Step(if (video.durationUs > 0) (timeUs - firstUs).toFloat() / video.durationUs else 0f, pose, bitmap))
                mark = System.nanoTime()
                true
            }
        }
        if (frames.isEmpty()) throw UnreadableVideo("No frames could be decoded")
        Trail.mark("${frames.size} frames read")
        val (even, fps) = Analyzer.evenClock(frames)
        return Analyzer.analyze(even, fps, video.width, video.height, holds)
    }

    private class BitmapPixels(private val bitmap: Bitmap) : Pixels {
        override val width = bitmap.width
        override val height = bitmap.height
        override fun rgb(x: Int, y: Int) = bitmap.getPixel(x, y) and 0xFFFFFF
    }
}
