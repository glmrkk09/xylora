package com.xylora.app

import java.io.File
import java.util.concurrent.Executors
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class LogEntry(
    val timeMillis: Long,
    val area: String,
    val message: String,
    val detail: String = "",
    val count: Int = 1
)

/** Every error the app catches, kept on the device so it can be read and shared. */
object AppLog {
    private const val MAX_ENTRIES = 300
    private const val MAX_DETAIL = 4_000
    private const val REPEAT_WINDOW = 60_000L

    /** Stream URLs carry tokens and the device's IP address in their query string. */
    private val URL_QUERY = Regex("""(https?://[^\s?"']+)\?[^\s"']+""")

    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "xylora-log").apply { isDaemon = true } }
    private var file: File? = null

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    /** Newest first. */
    val entries: StateFlow<List<LogEntry>> = _entries

    fun init(directory: File) {
        synchronized(lock) {
            val target = File(directory, "error_log.txt")
            file = target
            _entries.value = runCatching { target.readLines().mapNotNull(::decode) }.getOrDefault(emptyList())
        }
    }

    /** Non-fatal informational note, visible in the in-app log. */
    fun log(area: String, message: String) {
        error(area, message)
    }

    fun error(area: String, message: String, cause: Throwable? = null) {
        // Leaving a screen cancels its work; that is normal and not an error. Timeouts are.
        if (cause is CancellationException && cause !is TimeoutCancellationException) return
        val reason = cause?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
        val text = scrub(listOfNotNull(message, reason).joinToString(" — ")).take(500)
        val detail = scrub(cause?.stackTraceToString().orEmpty()).take(MAX_DETAIL)
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val current = _entries.value
            val same = current.firstOrNull { it.area == area && it.message == text && now - it.timeMillis < REPEAT_WINDOW }
            val entry = LogEntry(now, area, text, detail, (same?.count ?: 0) + 1)
            _entries.value = (listOf(entry) + current.filterNot { it === same }).take(MAX_ENTRIES)
        }
        writer.execute { flush() }
    }

    fun clear() {
        synchronized(lock) { _entries.value = emptyList() }
        writer.execute { flush() }
    }

    /** Writes immediately. Used when the process is about to die. */
    fun flush() {
        synchronized(lock) {
            runCatching { file?.writeText(_entries.value.joinToString("\n", transform = ::encode)) }
        }
    }

    fun export(list: List<LogEntry>, formatTime: (Long) -> String): String = list.joinToString("\n\n") { e ->
        val repeat = if (e.count > 1) " (x${e.count})" else ""
        "[${formatTime(e.timeMillis)}] ${e.area}$repeat\n${e.message}" + if (e.detail.isBlank()) "" else "\n${e.detail}"
    }

    private fun scrub(text: String): String = text.replace(URL_QUERY, "$1?…")

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "").replace("\t", "\\t")

    private fun unescape(s: String): String = Regex("""\\(.)""").replace(s) {
        when (it.groupValues[1]) {
            "n" -> "\n"
            "t" -> "\t"
            else -> it.groupValues[1]
        }
    }

    private fun encode(e: LogEntry) =
        listOf(e.timeMillis.toString(), e.count.toString(), escape(e.area), escape(e.message), escape(e.detail)).joinToString("\t")

    private fun decode(line: String): LogEntry? {
        val p = line.split('\t')
        if (p.size != 5) return null
        return LogEntry(p[0].toLongOrNull() ?: return null, unescape(p[2]), unescape(p[3]), unescape(p[4]), p[1].toIntOrNull() ?: 1)
    }
}
