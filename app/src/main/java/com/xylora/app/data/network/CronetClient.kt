package com.xylora.app.data.network

import com.xylora.app.AppLog
import android.content.Context
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.chromium.net.CronetEngine
import org.chromium.net.CronetException
import org.chromium.net.UploadDataProvider
import org.chromium.net.UploadDataSink
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HttpResponse(
    val code: Int,
    val body: ByteArray,
    val headers: Map<String, List<String>>,
    val url: String,
    val message: String = ""
) {
    val text: String get() = body.toString(Charsets.UTF_8)
    val isSuccessful: Boolean get() = code in 200..299

    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
}

/**
 * Primary HTTP stack. Cronet embedded ships Chromium's network stack (TLS/HTTP2/QUIC with
 * Chrome's fingerprint). OkHttp is the fallback when Cronet cannot initialize.
 */
class CronetClient(
    context: Context,
    private val cookieStore: CookieStore
) {
    private val appContext = context.applicationContext

    /** Set by AppGraph so anonymous requests route through the rotating proxy pool. */
    @Volatile
    var rotator: ProxyRotator? = null
    private val executor: Executor = Executors.newCachedThreadPool { r ->
        Thread(r, "xylora-cronet").apply { isDaemon = true }
    }

    /** Supply default headers (User-Agent, Accept-Language) from the active Innertube client. */
    @Volatile
    var headerProvider: () -> Map<String, String> = { mapOf("Accept-Language" to "en-US,en;q=0.9") }

    val cronetEngine: CronetEngine? by lazy { buildCronet() }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun buildCronet(): CronetEngine? = try {
        val builder = CronetEngine.Builder(appContext)
            .enableHttp2(true)
            .enableQuic(true)
            .enableBrotli(true)
            .setUserAgent(headerProvider()["User-Agent"] ?: DEFAULT_ANDROID_UA)
        // The disk cache needs a storage path, so it can only be enabled after one is set.
        try {
            val storage = File(appContext.cacheDir, "cronet").apply { mkdirs() }
            builder.setStoragePath(storage.absolutePath)
            builder.enableHttpCache(CronetEngine.Builder.HTTP_CACHE_DISK, 24L * 1024 * 1024)
        } catch (_: Throwable) {
        }
        builder.build()
    } catch (e: Throwable) {
        AppLog.error("Network", "Cronet could not start", e)
        null
    }

    /** OkHttp client bound to the currently selected proxy, or direct when rotation is off. */
    fun activeClient(): OkHttpClient = rotator?.currentClient() ?: okHttpClient

    fun clearCookies() = cookieStore.clear()

    private fun hostOf(url: String): String = runCatching {
        java.net.URI(url).host?.lowercase().orEmpty()
    }.getOrDefault("")

    private fun isGoogleVideoHost(host: String): Boolean =
        host == "youtube.com" || host == "www.youtube.com" || host == "youtubei.googleapis.com" ||
            host == "youtu.be" || host.endsWith(".youtube.com") || host.endsWith(".googlevideo.com") ||
            host.endsWith(".ggpht.com") || host.endsWith(".google.com")

    private fun mergedHeaders(url: String, headers: Map<String, String>, withCookies: Boolean = true): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        headerProvider().forEach { (k, v) -> out[k] = v }
        headers.forEach { (k, v) -> out[k] = v }
        if (withCookies && isGoogleVideoHost(hostOf(url))) {
            val cookie = cookieStore.header()
            if (cookie.isNotBlank()) out["Cookie"] = cookie
        }
        return out
    }

    private fun banReason(resp: HttpResponse): String? {
        if (!isGoogleVideoHost(hostOf(resp.url))) return null
        if (resp.code == 403 || resp.code == 429) return "HTTP ${resp.code}"
        val head = String(resp.body, 0, minOf(resp.body.size, 16_384), Charsets.UTF_8)
        if (head.contains("LOGIN_REQUIRED", true) ||
            head.contains("Sign in to confirm", true) ||
            head.contains("not a bot", true) ||
            head.contains("SigninConfirmNotBotException", true)
        ) return "LOGIN_REQUIRED bot gate"
        return null
    }

    /** Single logical request; rotates the IP and retries automatically when YouTube bans it. */
    suspend fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        timeoutMs: Long = 30_000L,
        withCookies: Boolean = true,
        handleBan: Boolean = true
    ): HttpResponse = withContext(Dispatchers.IO) {
        val rot = rotator
        // Not activeSpec(): a block on the direct connection must be able to switch the proxy on.
        val maxBanRetries = if (handleBan) rot?.banRetries() ?: 0 else 0
        var attempt = 0
        while (true) {
            val merged = mergedHeaders(url, headers, withCookies)
            val viaProxy = rot?.activeSpec()
            val gen = rot?.currentGeneration() ?: -1
            val client = rot?.currentClient() ?: okHttpClient
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val resp = try {
                if (viaProxy != null) {
                    withTimeout(timeoutMs) { okHttpRequest(url, method, merged, body, client) }
                } else {
                    val engine = cronetEngine
                    if (engine != null) {
                        try {
                            withTimeout(timeoutMs) { cronetRequest(engine, url, method, merged, body) }
                        } catch (e: IOException) {
                            AppLog.error("Network", "Cronet failed, using fallback", e)
                            withTimeout(timeoutMs) { okHttpRequest(url, method, merged, body, client) }
                        }
                    } else {
                        withTimeout(timeoutMs) { okHttpRequest(url, method, merged, body, client) }
                    }
                }
            } catch (e: Throwable) {
                if (viaProxy != null && rot != null && attempt < maxBanRetries && rot.currentGeneration() == gen) {
                    AppLog.error("Proxy", "Transport failed via $viaProxy, rotating", e)
                    rot.onTransportFailure()
                    attempt++
                    continue
                }
                throw e
            }
            val ban = if (handleBan && rot != null && rot.isEnabled()) banReason(resp) else null
            if (ban != null && rot != null && attempt < maxBanRetries) {
                AppLog.error("Proxy", "Ban detected ($ban) on $url — rotating IP")
                rot.onBan(ban)
                attempt++
                continue
            }
            if (viaProxy != null) rot?.onSuccess(android.os.SystemClock.elapsedRealtime() - startedAt)
            return@withContext resp
        }
        error("unreachable")
    }

    /** GET with 3 retries and exponential backoff (1.2s, 2.4s, 3.6s). */
    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 30_000L,
        retries: Int = 3
    ): HttpResponse {
        var lastError: Throwable? = null
        var lastResponse: HttpResponse? = null
        for (attempt in 0..retries) {
            try {
                val response = request(url, "GET", headers, null, timeoutMs)
                if (response.code in 500..599 || response.code == 429 || response.code == 408) {
                    lastResponse = response
                    if (attempt < retries) delay(1200L * (attempt + 1))
                    continue
                }
                return response
            } catch (e: Throwable) {
                lastError = e
                if (attempt < retries) delay(1200L * (attempt + 1))
            }
        }
        lastResponse?.let { return it }
        throw lastError ?: IOException("Request failed: $url")
    }

    suspend fun getOnce(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 30_000L,
        withCookies: Boolean = true,
        handleBan: Boolean = true
    ): HttpResponse = request(url, "GET", headers, null, timeoutMs, withCookies, handleBan)

    /** POST JSON with 3 retries and exponential backoff. */
    suspend fun postJson(
        url: String,
        json: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 30_000L,
        retries: Int = 3,
        withCookies: Boolean = true,
        handleBan: Boolean = true
    ): HttpResponse {
        val all = LinkedHashMap<String, String>()
        all["Content-Type"] = "application/json"
        all.putAll(headers)
        val bytes = json.toByteArray(Charsets.UTF_8)
        var lastError: Throwable? = null
        var lastResponse: HttpResponse? = null
        for (attempt in 0..retries) {
            try {
                val response = request(url, "POST", all, bytes, timeoutMs, withCookies, handleBan)
                if (response.code in 500..599 || response.code == 429) {
                    lastResponse = response
                    if (attempt < retries) delay(1200L * (attempt + 1))
                    continue
                }
                return response
            } catch (e: Throwable) {
                lastError = e
                if (attempt < retries) delay(1200L * (attempt + 1))
            }
        }
        lastResponse?.let { return it }
        throw lastError ?: IOException("POST failed: $url")
    }

    private suspend fun cronetRequest(
        engine: CronetEngine,
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?
    ): HttpResponse = suspendCancellableCoroutine { cont ->
        val callback = Callback(cont, url, cookieStore)
        val builder = engine.newUrlRequestBuilder(url, callback, executor)
        if (body != null) {
            builder.setUploadDataProvider(ByteArrayUpload(body), executor)
        }
        builder.setHttpMethod(method)
        headers.forEach { (k, v) ->
            if (!k.equals("Cookie", ignoreCase = true)) {
                try {
                    builder.addHeader(k, v)
                } catch (_: Throwable) {
                }
            }
        }
        val cookie = headers.entries.firstOrNull { it.key.equals("Cookie", ignoreCase = true) }?.value
        if (!cookie.isNullOrBlank()) {
            try {
                builder.addHeader("Cookie", cookie)
            } catch (_: Throwable) {
            }
        }
        val req = try {
            builder.build()
        } catch (e: Throwable) {
            if (cont.isActive) cont.resumeWithException(IOException(e.message, e))
            return@suspendCancellableCoroutine
        }
        callback.request = req
        cont.invokeOnCancellation {
            try {
                req.cancel()
            } catch (_: Throwable) {
            }
        }
        try {
            req.start()
        } catch (e: Throwable) {
            if (cont.isActive) cont.resumeWithException(IOException(e.message, e))
        }
    }

    private suspend fun okHttpRequest(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray?,
        client: OkHttpClient = okHttpClient
    ): HttpResponse = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) ->
            try {
                builder.header(k, v)
            } catch (_: Throwable) {
            }
        }
        val request = when {
            body != null -> builder.method(method, body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            method == "GET" -> builder.get().build()
            else -> builder.method(method, ByteArray(0).toRequestBody(null)).build()
        }
        client.newCall(request).execute().use { resp ->
            if (isGoogleVideoHost(hostOf(resp.request.url.toString()))) {
                cookieStore.captureFromOkHttp(resp.headers)
            }
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            val hdrs = LinkedHashMap<String, List<String>>()
            for (i in 0 until resp.headers.size) {
                hdrs[resp.headers.name(i)] = resp.headers.values(resp.headers.name(i))
            }
            HttpResponse(resp.code, bytes, hdrs, resp.request.url.toString(), resp.message)
        }
    }

    private class ByteArrayUpload(private val data: ByteArray) : UploadDataProvider() {
        private var offset = 0

        override fun getLength(): Long = data.size.toLong()

        override fun rewind(readObserver: UploadDataSink?) {
            offset = 0
            readObserver?.onRewindSucceeded()
        }

        override fun read(readObserver: UploadDataSink, byteBuffer: ByteBuffer) {
            val count = minOf(byteBuffer.remaining(), data.size - offset)
            byteBuffer.put(data, offset, count)
            offset += count
            // The final-chunk flag is for chunked uploads only; with a known length it must be false.
            readObserver.onReadSucceeded(false)
        }
    }

    private class Callback(
        private val cont: CancellableContinuation<HttpResponse>,
        private val requestedUrl: String,
        private val cookieStore: CookieStore
    ) : UrlRequest.Callback() {
        lateinit var request: UrlRequest
        private val out = ByteArrayOutputStream()
        private var readBuffer: ByteBuffer = ByteBuffer.allocateDirect(64 * 1024)

        override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
            info.allHeaders?.let { cookieStore.captureHeaders(it) }
            request.followRedirect()
        }

        override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
            info.allHeaders?.let { cookieStore.captureHeaders(it) }
            readBuffer.clear()
            request.read(readBuffer)
        }

        override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
            byteBuffer.flip()
            if (byteBuffer.hasRemaining()) {
                val chunk = ByteArray(byteBuffer.remaining())
                byteBuffer.get(chunk)
                out.write(chunk)
            }
            byteBuffer.clear()
            request.read(byteBuffer)
        }

        override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
            if (cont.isActive) {
                cont.resume(
                    HttpResponse(
                        code = info.httpStatusCode,
                        body = out.toByteArray(),
                        headers = info.allHeaders ?: emptyMap(),
                        url = info.url ?: requestedUrl,
                        message = info.httpStatusText ?: ""
                    )
                )
            }
        }

        override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: CronetException) {
            if (cont.isActive) cont.resumeWithException(IOException(error.message ?: "Cronet request failed", error))
        }

        override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
            if (cont.isActive) cont.resumeWithException(IOException("Request cancelled"))
        }
    }

    companion object {
        const val DEFAULT_ANDROID_UA =
            "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12; GB) gzip"
    }
}
