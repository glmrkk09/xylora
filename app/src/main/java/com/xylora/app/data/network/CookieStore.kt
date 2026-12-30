package com.xylora.app.data.network

import com.xylora.app.data.prefs.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Tiny cookie jar persisted in DataStore. Captures Set-Cookie headers from every
 * Cronet/OkHttp response and replays them as a Cookie request header.
 */
class CookieStore(private val prefs: AppPreferences) {

    @Volatile
    private var cache: MutableMap<String, String>? = null

    private val lock = Any()
    private val scope = CoroutineScope(Dispatchers.IO)

    private fun load(): MutableMap<String, String> {
        cache?.let { return it }
        synchronized(lock) {
            cache?.let { return it }
            val raw = runBlocking { prefs.getRaw("cookies") } ?: ""
            val map = LinkedHashMap<String, String>()
            raw.split(";").forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) map[part.substring(0, idx).trim()] = part.substring(idx + 1).trim()
            }
            cache = map
            return map
        }
    }

    fun header(): String = synchronized(lock) {
        load().entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun captureHeaderLines(lines: List<String>) {
        if (lines.isEmpty()) return
        var changed = false
        synchronized(lock) {
            val map = load()
            lines.forEach { line ->
                val pair = line.substringBefore(';').trim()
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isNotEmpty() && map[name] != value) {
                        map[name] = value
                        changed = true
                    }
                }
            }
        }
        if (changed) persistAsync()
    }

    fun captureHeaders(headers: Map<String, List<String>>) {
        val lines = headers.entries
            .filter { it.key.equals("set-cookie", ignoreCase = true) || it.key.equals("Set-Cookie", ignoreCase = true) }
            .flatMap { it.value }
        captureHeaderLines(lines)
    }

    fun captureFromOkHttp(headers: okhttp3.Headers) {
        captureHeaderLines(headers.values("Set-Cookie"))
    }

    /** Replaces the whole jar from a pasted or WebView-exported Cookie header. */
    fun setCookieHeader(raw: String) {
        synchronized(lock) { cache = LinkedHashMap() }
        captureHeaderLines(raw.split(';').map { it.trim() }.filter { it.contains('=') })
    }

    /** True when a Google account session cookie is present. */
    fun hasAuth(): Boolean = synchronized(lock) {
        val m = load()
        listOf("SID", "HSID", "SSID", "SAPISID", "__Secure-3PSID").any { m.containsKey(it) }
    }

    private fun persistAsync() {
        val snapshot = synchronized(lock) {
            load().entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
        scope.launch { prefs.putRaw("cookies", snapshot) }
    }

    fun clear() {
        synchronized(lock) { cache = LinkedHashMap() }
        scope.launch { prefs.putRaw("cookies", "") }
    }
}
