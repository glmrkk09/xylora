package com.xylora.app.data.network

import com.xylora.app.AppLog
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * ReChord's "is this URL real" test: ask for as large a range as playback will, starting past
 * the first MiB where some clients' URLs stop being authorised, and insist bytes arrive.
 */
internal object MediaProbe {
    enum class Result { OK, REFUSED, UNREACHABLE }

    private const val AUTH_BOUNDARY = 1024L * 1024
    private const val READ_BYTES = 16L * 1024

    fun probe(base: OkHttpClient, url: String, headers: Map<String, String>): Result {
        val length = url.toHttpUrlOrNull()?.queryParameter("clen")?.toLongOrNull()
        val start = if (length != null && length > AUTH_BOUNDARY + READ_BYTES) AUTH_BOUNDARY else 0L
        val window = PlayerClient.rangeBytesFor(url)
        val range = when {
            window != Long.MAX_VALUE -> "bytes=$start-${minOf(start + window, length ?: Long.MAX_VALUE) - 1}"
            length != null -> "bytes=$start-${length - 1}"
            else -> "bytes=$start-"
        }
        return try {
            val builder = Request.Builder().url(url).header("Range", range)
            headers.forEach { (name, value) -> runCatching { builder.header(name, value) } }
            val client = base.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
            client.newCall(builder.build()).execute().use { response ->
                val type = response.header("Content-Type")?.lowercase().orEmpty()
                when {
                    response.code == 403 || response.code == 404 || response.code == 410 -> Result.REFUSED
                    response.code !in 200..299 && response.code != 416 -> Result.UNREACHABLE
                    !type.startsWith("audio/") && !type.startsWith("video/") -> Result.REFUSED
                    response.body?.source()?.request(READ_BYTES) != true -> Result.UNREACHABLE
                    else -> Result.OK
                }
            }
        } catch (e: Exception) {
            AppLog.error("YouTube API", "Media probe failed: ${e.message}")
            Result.UNREACHABLE
        }
    }
}
