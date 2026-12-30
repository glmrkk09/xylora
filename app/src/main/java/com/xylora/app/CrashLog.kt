package com.xylora.app

import android.content.Context
import android.os.Build
import java.io.File

/** Saves the last crash so the next launch can show it. */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                AppLog.error("Crash", "The app closed unexpectedly", error)
                AppLog.flush()
            }
            runCatching {
                val report = CrashReport(
                    timeMillis = System.currentTimeMillis(),
                    appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                    device = "${Build.MANUFACTURER} ${Build.MODEL}",
                    trace = CrashReport.trim(error.stackTraceToString())
                )
                file(app).writeText(report.serialize())
                export(app, report)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** A copy in Downloads, readable even when the app can never get far enough to show it. */
    private fun export(context: Context, report: CrashReport) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = context.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "xylora_crash_${report.timeMillis}.txt")
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
        }
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { it.write(report.toText().toByteArray()) }
    }

    fun read(context: Context): CrashReport? =
        runCatching { file(context).takeIf { it.exists() }?.readText() }
            .getOrNull()
            ?.let(CrashReport::parse)

    /** Called when the person closes the card, so an unread report is never lost. */
    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
