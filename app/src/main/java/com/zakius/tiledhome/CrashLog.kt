package com.zakius.tiledhome

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.util.Date

object CrashLog {
    private const val MAX_CHARS = 32_768

    private fun file(context: Context) = File(context.noBackupFilesDir, "last-crash.txt")

    fun install(app: App) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val now = System.currentTimeMillis()
                val header = "${Date(now)} · Tiled Home ${BuildConfig.VERSION_NAME} · ${thread.name}"
                save(file(app), now, capJava("$header\n${error.stackTraceToString()}"))
            } catch (_: Throwable) {
                // Even an out-of-memory error must reach Android's handler.
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    private fun capJava(report: String): String {
        if (report.length <= MAX_CHARS) return report
        val cause = report.lastIndexOf("\nCaused by: ")
        if (cause < 0) return report.take(MAX_CHARS)
        val tail = report.substring(cause).take(MAX_CHARS / 2)
        val head = MAX_CHARS - 2 - tail.length
        if (cause <= head) return report.take(MAX_CHARS)
        return report.substring(0, head) + "\n…" + tail
    }

    // The modification time is the time of the crash, so collect() won't replace a newer exception with an older exit.
    @Synchronized
    private fun save(file: File, time: Long, report: String, onlyIfNewer: Boolean = false) {
        if (onlyIfNewer && time <= file.lastModified()) return
        val temp = File(file.parentFile, "last-crash.tmp")
        temp.writeText(report.take(MAX_CHARS))
        temp.setLastModified(time)
        temp.renameTo(file)
    }

    private val collectLock = Any()
    private var checked = false

    /** Both Home and Settings can start the process. Call on a worker after the first frame. */
    fun collect(context: Context) = synchronized(collectLock) {
        if (checked || Build.VERSION.SDK_INT < 30) return
        try {
            val manager = context.getSystemService(ActivityManager::class.java)
            val file = file(context)
            val seen = file.lastModified()
            for (exit in manager.getHistoricalProcessExitReasons(context.packageName, 0, 0)) {
                if (exit.timestamp <= seen) break
                val reason = when (exit.reason) {
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash (signal ${exit.status})"
                    ApplicationExitInfo.REASON_ANR -> "App not responding (ANR)"
                    else -> continue
                }
                val header = "${Date(exit.timestamp)} · $reason in ${exit.processName}"
                val report = StringBuilder("$header\n${exit.description.orEmpty()}")
                if (exit.reason == ApplicationExitInfo.REASON_ANR) {
                    // Android may already have discarded the trace. Keep the start, including the main thread.
                    try {
                        exit.traceInputStream?.bufferedReader()?.use { reader ->
                            while (report.length < MAX_CHARS) {
                                val line = reader.readLine() ?: break
                                report.append('\n').append(line)
                            }
                        }
                    } catch (_: Exception) {
                        // The description is still useful.
                    }
                }
                save(file, exit.timestamp, report.toString(), onlyIfNewer = true)
                break
            }
            checked = true
        } catch (_: Exception) {
            // Exit history is best effort.
        }
    }

    fun read(context: Context): String? {
        collect(context)
        return try {
            file(context).readBytes().decodeToString()
        } catch (_: Exception) {
            null
        }
    }
}
