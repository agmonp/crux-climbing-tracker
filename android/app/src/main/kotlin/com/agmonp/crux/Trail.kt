package com.agmonp.crux

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.File

/**
 * What the last analysis got through, step by step. It is written to disk at once, so it is
 * still there after a freeze or a crash. It stays on the phone unless the person shares it.
 */
object Trail {
    private var file: File? = null
    private var began = 0L
    @Volatile var last = ""; private set

    fun open(context: Context) {
        file = File(context.filesDir, "last-run.txt")
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            mark("crash: " + e.stackTraceToString().lines().take(14).joinToString("\n") { it.take(200) })
            system?.uncaughtException(thread, e)
        }
    }

    fun begin() { began = SystemClock.elapsedRealtime(); runCatching { file?.writeText("") }; mark("start") }

    fun mark(step: String) {
        last = step
        val line = "%.1fs %s".format(java.util.Locale.US, (SystemClock.elapsedRealtime() - began) / 1000.0, step)
        android.util.Log.i("CruxTrail", line)
        runCatching { file?.appendText(line + "\n") }
    }

    /** True when the previous run neither finished nor failed in an orderly way. */
    fun wasCutOff(): Boolean = runCatching { file!!.readLines().lastOrNull { it.isNotBlank() } }.getOrNull()?.let { !it.contains(" end:") } ?: false

    fun report(context: Context): String = buildString {
        appendLine("CRUX ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE}")
        appendLine("chip: " + runCatching { File("/proc/cpuinfo").readLines().first { it.startsWith("Features") }.split(" ").filter { it.startsWith("sm") || it == "sve" || it == "sve2" || it == "i8mm" }.joinToString(" ") }.getOrDefault("?"))
        append(runCatching { file!!.readText() }.getOrDefault("no trail\n"))
        if (Build.VERSION.SDK_INT >= 30) context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 3).forEach {
            appendLine("exit: reason ${it.reason}, status ${it.status}, ${it.description}, ${java.text.DateFormat.getTimeInstance().format(it.timestamp)}")
            if (it.reason == android.app.ApplicationExitInfo.REASON_ANR) runCatching {
                it.traceInputStream?.bufferedReader()?.useLines { lines -> lines.dropWhile { l -> !l.startsWith("\"main\"") }.take(25).forEach { l -> appendLine(l.take(140)) } }
            }
            // A crash in native code: the readable parts of the system's own record (signal, library, function).
            if (Build.VERSION.SDK_INT >= 31 && it.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE) runCatching {
                val raw = it.traceInputStream!!.use { s -> s.readBytes() }.toString(Charsets.ISO_8859_1)
                Regex("SIG[A-Z]{3,5}|(ILL|SEGV|BUS)_[A-Z]+|[\\w./~=-]*lib\\w+\\.so").findAll(raw).map { m -> m.value.substringAfterLast('/') }.distinct().take(20).joinToString(" ").let(::appendLine)
            }
        }
    }
}
