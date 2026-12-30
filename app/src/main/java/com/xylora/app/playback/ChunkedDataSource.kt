package com.xylora.app.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import com.xylora.app.data.network.DefaultClients

/**
 * Reads YouTube media as a series of short byte ranges. Its servers deliver one open-ended
 * request far more slowly than the same bytes asked for in pieces.
 */
@OptIn(UnstableApi::class)
class ChunkedDataSource(
    private val upstream: DataSource,
    private val chunkBytes: Long = 5L * 1024 * 1024
) : DataSource {

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = ChunkedDataSource(upstream.createDataSource())
    }

    companion object {
        private const val BROWSER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

        /** YouTube can refuse a link (HTTP 403) when the User-Agent isn't the app it was made for. */
        fun userAgentFor(uri: Uri): String? {
            if (!uri.isHierarchical || !uri.host.orEmpty().endsWith("googlevideo.com")) return null
            com.xylora.app.data.network.StreamRoutes.of(uri.toString())
                ?.headers?.get("User-Agent")?.let { return it }
            val client = uri.getQueryParameter("c") ?: return null
            if (client == "WEB" || client == "MWEB" || client == "WEB_EMBEDDED_PLAYER") return BROWSER_AGENT
            return DefaultClients.list.clients.firstOrNull { it.name == client }?.effectiveUserAgent
        }
    }

    private val unknown = C.LENGTH_UNSET.toLong()

    private var spec: DataSpec? = null
    private var chunked = false
    private var position = 0L
    private var remaining = unknown
    private var chunkRequested = 0L
    private var chunkRead = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    private fun matchUserAgent(dataSpec: DataSpec): DataSpec {
        val agent = userAgentFor(dataSpec.uri) ?: return dataSpec
        return dataSpec.buildUpon()
            .setHttpRequestHeaders(dataSpec.httpRequestHeaders + ("User-Agent" to agent))
            .build()
    }

    override fun open(original: DataSpec): Long {
        val dataSpec = matchUserAgent(original)
        spec = dataSpec
        chunked = dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET &&
            dataSpec.uri.host.orEmpty().endsWith("googlevideo.com")
        if (!chunked) return upstream.open(dataSpec)
        position = dataSpec.position
        remaining = dataSpec.length
        openChunk()
        return dataSpec.length
    }

    private fun openChunk() {
        val base = checkNotNull(spec)
        chunkRequested = if (remaining == unknown) chunkBytes else minOf(chunkBytes, remaining)
        chunkRead = 0L
        upstream.open(base.buildUpon().setPosition(position).setLength(chunkRequested).build())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!chunked) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        while (remaining != 0L) {
            val count = upstream.read(buffer, offset, length)
            if (count != C.RESULT_END_OF_INPUT) {
                position += count
                chunkRead += count
                if (remaining != unknown) remaining -= count
                return count
            }
            // A short chunk means the file has ended.
            if (chunkRead < chunkRequested || remaining == 0L) break
            upstream.close()
            try {
                openChunk()
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode == 416) break // The file ended exactly on a chunk boundary.
                throw e
            }
        }
        return C.RESULT_END_OF_INPUT
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        spec = null
        upstream.close()
    }
}
