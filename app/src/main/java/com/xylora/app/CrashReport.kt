package com.xylora.app

/** A saved crash, broken into the parts a person can read. Plain Kotlin, no Android types. */
data class CrashReport(
    val timeMillis: Long,
    val appVersion: String,
    val androidVersion: String,
    val device: String,
    val trace: String
) {
    /** The innermost cause, which is usually the real problem. */
    private val causeLine: String
        get() = trace.lineSequence().lastOrNull { it.startsWith("Caused by: ") }?.removePrefix("Caused by: ")
            ?: trace.lineSequence().firstOrNull().orEmpty()

    val errorType: String
        get() = causeLine.substringBefore(':').trim().substringAfterLast('.').ifBlank { "Unknown error" }

    val errorMessage: String
        get() = causeLine.substringAfter(": ", "").trim()

    /** First line of Vitreo's own code in the innermost cause, e.g. "HomeScreen.kt, line 120". */
    val location: String?
        get() {
            val cause = trace.substring(trace.lastIndexOf("Caused by: ").coerceAtLeast(0))
            val frame = appFrame(cause) ?: appFrame(trace) ?: return null
            val match = FRAME.find(frame) ?: return null
            return "${match.groupValues[1]}, line ${match.groupValues[2]}"
        }

    val explanation: String
        get() = when {
            errorType == "OutOfMemoryError" -> "The app ran out of memory."
            errorType == "NullPointerException" -> "Something the app expected to be there was missing."
            errorType == "SecurityException" -> "Android blocked an action the app didn't have permission for."
            errorType.startsWith("SQLite") -> "The app's local database reported an error."
            errorType == "UnknownHostException" || errorType == "SocketTimeoutException" ->
                "A network request failed and wasn't handled."
            errorType == "IllegalStateException" -> "The app reached a state it couldn't handle."
            else -> "An unexpected error stopped the app."
        }

    fun toText(): String = buildString {
        appendLine("Xylora crash report")
        if (appVersion.isNotBlank()) appendLine("App: $appVersion")
        if (androidVersion.isNotBlank()) appendLine("Android: $androidVersion")
        if (device.isNotBlank()) appendLine("Device: $device")
        appendLine()
        append(trace)
    }

    fun serialize(): String =
        "$HEADER\n$timeMillis\n$appVersion\n$androidVersion\n$device\n$trace"

    private fun appFrame(text: String): String? =
        text.lineSequence().firstOrNull { it.trim().startsWith("at com.xylora.") && FRAME.containsMatchIn(it) }

    companion object {
        private const val HEADER = "vitreo-crash-1"
        private val FRAME = Regex("""\(([^():]+):(\d+)\)""")
        private const val HEAD = 10_000
        private const val TAIL = 6_000

        /** Keeps both ends of a long trace: the root cause is printed last. */
        fun trim(trace: String): String =
            if (trace.length <= HEAD + TAIL) trace
            else trace.take(HEAD) + "\n… middle trimmed …\n" + trace.takeLast(TAIL)

        /** Reads a saved log. Logs written by older versions are a bare stack trace. */
        fun parse(text: String): CrashReport? {
            if (text.isBlank()) return null
            val parts = text.split('\n', limit = 6)
            return if (parts.size == 6 && parts[0] == HEADER) {
                CrashReport(parts[1].toLongOrNull() ?: 0L, parts[2], parts[3], parts[4], parts[5])
            } else {
                CrashReport(0L, "", "", "", text)
            }
        }
    }
}
