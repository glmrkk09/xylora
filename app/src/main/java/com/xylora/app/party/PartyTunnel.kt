package com.xylora.app.party

import android.content.Context
import android.net.ConnectivityManager
import com.xylora.app.AppLog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow

/** Gives the party server on this phone a public address through a Cloudflare quick tunnel. */
object PartyTunnel {
    /** Null when off, blank while starting, otherwise the public address. */
    val address = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
    private var process: Process? = null
    private val link = Regex("""https://(?!api\.)[a-z0-9-]+\.trycloudflare\.com""")

    private fun binary(context: Context) = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")
    fun available(context: Context) = binary(context).exists()
    private val dropped = listOf("Unregistered tunnel connection", "Connection terminated", "Retrying connection in up to")

    /**
     * Whether the address is published yet; null when the lookup itself failed. Asks over HTTPS, so an
     * early "no such name" is not cached by this phone's own DNS.
     */
    private fun resolves(url: String): Boolean? = runCatching {
        val host = url.removePrefix("https://")
        val request = URL("https://dns.google/resolve?name=$host&type=A").openConnection() as HttpURLConnection
        request.connectTimeout = 3_000
        request.readTimeout = 3_000
        try {
            "\"Answer\"" in request.inputStream.bufferedReader().readText()
        } finally {
            request.disconnect()
        }
    }.getOrNull()

    /**
     * Android has no /etc/resolv.conf, so the bundled cloudflared was binary-patched to read this file
     * instead of Termux's (same byte length). Re-apply that patch if the binary is ever replaced.
     */
    private fun writeResolvConf(context: Context) {
        val system = runCatching {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            manager.getLinkProperties(manager.activeNetwork)?.dnsServers.orEmpty()
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
                .mapNotNull { it.hostAddress }
        }.getOrDefault(emptyList())
        // Go only reads the first three name servers.
        val servers = (system.take(2) + listOf("1.1.1.1", "8.8.8.8")).distinct().take(3)
        File(context.filesDir, "etc").apply { mkdirs() }
            .resolve("resolv.conf")
            .writeText(servers.joinToString("") { "nameserver $it\n" })
    }

    @Synchronized
    fun start(context: Context, port: Int) {
        stop()
        error.value = null
        val started = runCatching {
            writeResolvConf(context)
            ProcessBuilder(binary(context).path, "tunnel", "--no-autoupdate", "--url", "http://127.0.0.1:$port")
                .redirectErrorStream(true)
                .apply { environment()["HOME"] = context.filesDir.path }
                .start()
        }.getOrElse {
            AppLog.error("Tunnel", "Could not start", it)
            error.value = "Couldn't start the tunnel. Check the error log."
            return
        }
        process = started
        address.value = ""
        thread(isDaemon = true, name = "party-tunnel") {
            var last = ""
            var assigned: String? = null
            // Bumped on every connect and drop, so an outdated check cannot publish the link.
            var generation = 0
            var connected = false
            runCatching {
                started.inputStream.bufferedReader().forEachLine { line ->
                    last = line
                    if (" ERR " in line) AppLog.error("Tunnel", line.take(300))
                    synchronized(this) {
                        if (process !== started) return@synchronized
                        link.find(line)?.value?.let { assigned = it }
                        // Cloudflare has deleted this address; it will not come back.
                        if ("Tunnel not found" in line) started.destroy()
                        if (dropped.any { it in line } && connected) {
                            connected = false
                            generation++
                            address.value = ""
                        }
                        if ("Registered tunnel connection" in line) {
                            connected = true
                            val current = ++generation
                            val url = assigned ?: return@synchronized
                            thread(isDaemon = true, name = "party-tunnel-check") {
                                fun stale() = synchronized(this) { process !== started || generation != current }
                                // Cloudflare can take many minutes to publish a new address, and asking
                                // too soon gets the "no such name" answer cached. Wait, then ask slowly.
                                var failures = 0
                                var pause = 60_000L
                                while (!stale()) {
                                    Thread.sleep(pause)
                                    pause = 30_000L
                                    val found = resolves(url)
                                    if (found == true) break
                                    // This network cannot reach the lookup service: show the link unchecked.
                                    failures = if (found == null) failures + 1 else 0
                                    if (failures >= 3) break
                                }
                                synchronized(this) { if (!stale()) address.value = url }
                            }
                        }
                    }
                }
            }
            synchronized(this) {
                if (process === started) {
                    process = null
                    address.value = null
                    error.value = "The tunnel stopped. Check the error log."
                    AppLog.error("Tunnel", last.take(300))
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        process?.destroy()
        process = null
        address.value = null
    }
}
