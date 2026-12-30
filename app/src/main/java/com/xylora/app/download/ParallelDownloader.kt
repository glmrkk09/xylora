package com.xylora.app.download

import com.xylora.app.data.network.CronetClient
import com.xylora.app.playback.ChunkedDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

/** The server won't send byte ranges, so the file has to be fetched in one piece. */
class NoRangeException : IOException("Server does not support ranges")

/** The link stopped working (HTTP 403 or 410) and a new one is needed. */
class ExpiredLinkException(code: Int) : IOException("HTTP $code while downloading")

/**
 * Downloads files as 2 MB pieces over several connections at once. YouTube slows down one
 * long request, so this is much faster. Finished pieces are noted in a ".chunks" file, so
 * pause and resume keep them.
 */
class ParallelDownloader(private val http: CronetClient) {

    class Part(val url: String, val file: File) {
        val marker = File(file.path + ".chunks")
        var total = 0L
    }

    private class Chunk(val part: Part, val index: Int, val start: Long, val end: Long)

    // HTTP/1.1 gives each piece its own connection; HTTP/2 would share a single one.
    private val clients = java.util.concurrent.ConcurrentHashMap<okhttp3.OkHttpClient, okhttp3.OkHttpClient>()

    private fun clientFor(url: String): okhttp3.OkHttpClient {
        val base = http.rotator?.clientFor(url) ?: http.okHttpClient
        return clients.getOrPut(base) { base.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build() }
    }

    suspend fun download(
        parts: List<Part>,
        headers: Map<String, String>,
        control: DownloadControl,
        onProgress: (DownloadProgress) -> Unit
    ) = withContext(Dispatchers.IO) {
        val done = AtomicLong(0L)
        val queue = ConcurrentLinkedQueue<Chunk>()
        parts.forEach { part ->
            part.total = sizeOf(part.url, headers)
            val saved = if (part.marker.exists()) part.marker.readLines() else emptyList()
            // Pieces from before are only reusable if the file is still the same size.
            val reusable = part.file.length() == part.total && saved.firstOrNull() == part.total.toString()
            val finished = if (reusable) saved.drop(1).mapNotNull { it.toIntOrNull() }.toSet() else emptySet()
            if (!reusable) {
                part.file.parentFile?.mkdirs()
                part.file.delete()
                RandomAccessFile(part.file, "rw").use { it.setLength(part.total) }
                part.marker.writeText("${part.total}\n")
            }
            var start = 0L
            var index = 0
            while (start < part.total) {
                val end = minOf(start + CHUNK_BYTES, part.total) - 1
                if (index in finished) done.addAndGet(end - start + 1)
                else queue.add(Chunk(part, index, start, end))
                start = end + 1
                index++
            }
        }
        val total = parts.sumOf { it.total }

        // No speed cap: start with a few connections and add more while that makes it faster.
        coroutineScope {
            val session = this
            var monitor: Job? = null
            coroutineScope {
                val workers = this
                var count = 0
                fun addWorker() {
                    count++
                    workers.launch {
                        while (true) {
                            val chunk = queue.poll() ?: break
                            fetch(chunk, headers, control, done)
                        }
                    }
                }
                repeat(START_CONNECTIONS) { addWorker() }
                monitor = session.launch {
                    var lastBytes = done.get()
                    var lastTime = System.currentTimeMillis()
                    var best = 0L
                    var ticks = 0
                    while (isActive) {
                        delay(700L)
                        val now = System.currentTimeMillis()
                        val bytes = done.get()
                        val speed = ((bytes - lastBytes) * 1000L / (now - lastTime).coerceAtLeast(1L)).coerceAtLeast(0L)
                        onProgress(DownloadProgress(bytes, total, speed))
                        lastBytes = bytes
                        lastTime = now
                        // About every 3 seconds: still climbing means there is room for more.
                        if (++ticks % 4 == 0 && speed > best + best / 8) {
                            best = speed
                            repeat(2) { if (count < MAX_CONNECTIONS && queue.isNotEmpty()) addWorker() }
                        }
                    }
                }
            }
            monitor?.cancel()
        }
        onProgress(DownloadProgress(total, total, 0L))
    }

    private fun request(url: String, headers: Map<String, String>, range: String): Request {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> runCatching { builder.header(k, v) } }
        ChunkedDataSource.userAgentFor(android.net.Uri.parse(url))?.let { builder.header("User-Agent", it) }
        return builder.header("Range", range).build()
    }

    private fun sizeOf(url: String, headers: Map<String, String>): Long =
        clientFor(url).newCall(request(url, headers, "bytes=0-0")).execute().use { response ->
            if (response.code == 403 || response.code == 410) throw ExpiredLinkException(response.code)
            if (response.code != 206) throw NoRangeException()
            response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: throw NoRangeException()
        }

    private suspend fun fetch(chunk: Chunk, headers: Map<String, String>, control: DownloadControl, done: AtomicLong) =
        coroutineScope {
            val buffer = ByteArray(64 * 1024)
            var attempts = 0
            var position = chunk.start
            while (position <= chunk.end) {
                checkControl(control)
                try {
                    val call = clientFor(chunk.part.url).newCall(request(chunk.part.url, headers, "bytes=$position-${chunk.end}"))
                    call.execute().use { response ->
                        if (response.code == 403 || response.code == 410) throw ExpiredLinkException(response.code)
                        if (response.code != 206) throw IOException("HTTP ${response.code} while downloading")
                        val input = response.body?.byteStream() ?: throw IOException("Empty body")
                        RandomAccessFile(chunk.part.file, "rw").use { out ->
                            out.seek(position)
                            while (position <= chunk.end) {
                                ensureActive()
                                checkControl(control)
                                val read = input.read(buffer)
                                if (read < 0) throw IOException("Connection closed early")
                                val count = minOf(read.toLong(), chunk.end - position + 1).toInt()
                                out.write(buffer, 0, count)
                                position += count
                                attempts = 0
                                done.addAndGet(count.toLong())
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: DownloadPausedException) {
                    throw e
                } catch (e: DownloadCancelledException) {
                    throw e
                } catch (e: ExpiredLinkException) {
                    throw e
                } catch (e: IOException) {
                    // Carry on from the last byte written.
                    if (++attempts > 5) throw e
                    delay(1000L * attempts)
                }
            }
            synchronized(chunk.part) { chunk.part.marker.appendText("${chunk.index}\n") }
        }

    private fun checkControl(control: DownloadControl) {
        if (control.cancelled.get()) throw DownloadCancelledException()
        if (control.paused.get()) throw DownloadPausedException()
    }

    private companion object {
        const val START_CONNECTIONS = 4
        const val MAX_CONNECTIONS = 12
        // Small pieces, so a pause on slow internet loses very little.
        const val CHUNK_BYTES = 2L * 1024 * 1024
    }
}
