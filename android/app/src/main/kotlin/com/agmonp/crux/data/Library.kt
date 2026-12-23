package com.agmonp.crux.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.agmonp.crux.core.Analysis
import com.agmonp.crux.core.Analyzer
import com.agmonp.crux.core.Contact
import com.agmonp.crux.core.HoldColor
import com.agmonp.crux.core.Landmark
import com.agmonp.crux.core.PoseFrame
import com.agmonp.crux.core.Vec
import com.agmonp.crux.video.OverlayPainter
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

enum class Ending { TOP, FALL }

/** One attempt: its own folder with the clip, the tracked body and a picture. */
class Attempt(val folder: File, name: String, val problem: String, val createdAt: Long, ending: Ending?) {
    var name by mutableStateOf(name)
    var ending by mutableStateOf(ending)
    val video get() = File(folder, "video")
    val picture get() = File(folder, "picture.jpg")
    val analysis: Analysis by lazy { TrackFile.read(File(folder, "track")) }

    fun save() = File(folder, "about.json").writeText(
        JSONObject().put("name", name).put("problem", problem).put("createdAt", createdAt).put("ending", ending?.name).toString())
}

class Library(private val context: Context) {
    private val root = File(context.filesDir, "climbs")
    val attempts = mutableStateListOf<Attempt>()

    /** Attempts of one problem together, newest problem first and first attempt first. */
    val problems get() = attempts.groupBy { it.problem }.values.map { all -> all.sortedBy { it.createdAt } }.sortedByDescending { it.last().createdAt }

    init {
        attempts += root.listFiles().orEmpty().mapNotNull { folder ->
            runCatching {
                val about = JSONObject(File(folder, "about.json").readText())
                Attempt(folder, about.getString("name"), about.getString("problem"), about.getLong("createdAt"),
                    about.optString("ending").takeIf { it.isNotEmpty() }?.let(Ending::valueOf))
            }.getOrNull()
        }
    }

    /** A folder without about.json is unfinished; it is swept away on the next start. */
    fun begin(): File = File(root, System.currentTimeMillis().toString()).apply { mkdirs() }

    fun sweep() = root.listFiles().orEmpty().filter { !File(it, "about.json").exists() }.forEach { it.deleteRecursively() }

    fun finish(folder: File, name: String, problem: String?, analysis: Analysis): Attempt {
        TrackFile.write(File(folder, "track"), analysis)
        val attempt = Attempt(folder, name, problem ?: folder.name, folder.name.toLong(), null)
        drawPicture(attempt, analysis)
        attempt.save()
        return attempt
    }

    fun delete(attempt: Attempt) {
        attempts -= attempt
        attempt.folder.deleteRecursively()
    }

    private fun drawPicture(attempt: Attempt, analysis: Analysis) {
        val at = OverlayPainter.bestMoment(analysis)
        val frame = frameAt(Uri.fromFile(attempt.video), at, 900) ?: return
        OverlayPainter(analysis).draw(Canvas(frame), frame.width, frame.height, at, OverlayPainter.Layers(skeleton = false, holds = false))
        attempt.picture.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 86, it) }
    }

    fun frameAt(video: Uri, timeS: Double, size: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, video)
            val full = retriever.getFrameAtTime((timeS * 1e6).toLong(), MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
            val scale = minOf(1f, size.toFloat() / maxOf(full.width, full.height))
            Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true).copy(Bitmap.Config.ARGB_8888, true)
        } finally {
            retriever.release()
        }
    }
}

/** What the camera saw, small enough to keep: measurements are recomputed on opening, so fixes reach old climbs. */
private object TrackFile {
    private const val VERSION = 1

    fun write(file: File, a: Analysis) = DataOutputStream(GZIPOutputStream(file.outputStream()).buffered()).use { out ->
        out.writeInt(VERSION); out.writeDouble(a.fps); out.writeInt(a.width); out.writeInt(a.height)
        out.writeInt(a.frames.size)
        for (f in a.frames) {
            out.writeInt(f.landmarks.size)
            for (l in f.landmarks) { out.writeFloat(l.x.toFloat()); out.writeFloat(l.y.toFloat()); out.writeFloat(l.visibility.toFloat()); out.writeFloat(l.presence.toFloat()) }
        }
        out.writeUTF(a.routeColor?.name.orEmpty())
        out.writeInt(a.contacts.size)
        for (c in a.contacts) {
            out.writeInt(c.frame); out.writeDouble(c.timeS); out.writeInt(c.limb); out.writeDouble(c.position.x); out.writeDouble(c.position.y)
            out.writeUTF(c.color.name); out.writeDouble(c.confidence); out.writeInt(c.holdId)
        }
    }

    fun read(file: File): Analysis = DataInputStream(GZIPInputStream(file.inputStream()).buffered()).use { input ->
        check(input.readInt() == VERSION)
        val fps = input.readDouble(); val width = input.readInt(); val height = input.readInt()
        val frames = List(input.readInt()) { i ->
            PoseFrame(i / fps, List(input.readInt()) { Landmark(input.readFloat().toDouble(), input.readFloat().toDouble(), input.readFloat().toDouble(), input.readFloat().toDouble()) })
        }
        val route = input.readUTF().takeIf { it.isNotEmpty() }?.let(HoldColor::valueOf)
        val contacts = List(input.readInt()) {
            Contact(input.readInt(), input.readDouble(), input.readInt(), Vec(input.readDouble(), input.readDouble()), HoldColor.valueOf(input.readUTF()), input.readDouble(), input.readInt())
        }
        Analyzer.analyze(frames, fps, width, height, null).copy(contacts = contacts, routeColor = route)
    }
}
