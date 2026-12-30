package com.xylora.app.engine

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.xylora.app.AppLog
import com.xylora.app.BuildConfig
import com.xylora.app.data.network.ClientsJsonStore
import com.xylora.app.data.network.CronetClient
import com.xylora.app.data.network.LocalExtractorSource
import com.xylora.app.data.network.SourcePage
import com.xylora.app.data.network.StreamSource
import com.xylora.app.data.prefs.AppPreferences
import com.xylora.app.domain.SearchFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class EngineManifest(
    val version: String = "",
    val api: Int = 0,
    val url: String = "",
    val sha256: String = ""
)

class EngineSource(
    context: Context,
    private val http: CronetClient,
    private val clients: ClientsJsonStore,
    private val prefs: AppPreferences,
    private val baseUrl: String,
    private val rotator: com.xylora.app.data.network.ProxyRotator? = null
) : StreamSource {

    private val app = context.applicationContext
    private val directory = File(app.filesDir, "engine")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    // Eager: NewPipe.init also installs the JS player runtime RemoteClients uses.
    private val bundled = LocalExtractorSource(http, clients, rotator)

    @Volatile
    private var loaded: StreamSource? = null

    @Volatile
    private var restored = false

    override val priority: Int = 2
    override val name: String = "LocalExtractor"

    private suspend fun active(): StreamSource {
        if (!restored) lock.withLock { restore() }
        return loaded ?: bundled
    }

    suspend fun version(): String {
        active()
        return if (loaded != null) prefs.getRaw(KEY_VERSION).orEmpty() else BuildConfig.EXTRACTOR_VERSION
    }

    suspend fun fetchRemote(): EngineManifest? = try {
        val response = http.getOnce("$baseUrl/engine.json?t=${System.currentTimeMillis()}", timeoutMs = 15_000L)
        if (response.isSuccessful) json.decodeFromString(EngineManifest.serializer(), response.text) else null
    } catch (e: Exception) {
        AppLog.error("Engine", "Could not check engine.json", e)
        null
    }

    fun isUsable(manifest: EngineManifest, current: String): Boolean =
        manifest.api == BuildConfig.ENGINE_API &&
            manifest.url.startsWith("https://") &&
            VERSION.matches(manifest.version) &&
            isNewer(manifest.version, current)

    suspend fun install(): Boolean = withContext(Dispatchers.IO) {
        val manifest = fetchRemote() ?: return@withContext false
        if (!isUsable(manifest, version())) return@withContext false
        lock.withLock {
            directory.mkdirs()
            val target = File(directory, "engine-${manifest.version}.apk")
            try {
                download(manifest, target)
                val source = load(target)
                loaded = source
                prefs.putRaw(KEY_VERSION, manifest.version)
                directory.listFiles()?.filter { it != target }?.forEach { it.delete() }
                true
            } catch (e: Throwable) {
                AppLog.error("Engine", "Could not install extractor ${manifest.version}", e)
                target.delete()
                false
            }
        }
    }

    suspend fun reset() = lock.withLock {
        loaded = null
        prefs.putRaw(KEY_VERSION, "")
        directory.listFiles()?.forEach { it.delete() }
        Unit
    }

    private suspend fun restore() {
        if (restored) return
        val version = prefs.getRaw(KEY_VERSION).orEmpty()
        val file = File(directory, "engine-$version.apk")
        val current = version.isNotBlank() &&
            prefs.getRaw(KEY_API) == BuildConfig.ENGINE_API.toString() &&
            isNewer(version, BuildConfig.EXTRACTOR_VERSION) &&
            file.exists()
        if (current) {
            loaded = runCatching { load(file) }
                .onFailure { AppLog.error("Engine", "Installed extractor $version failed to load", it) }
                .getOrNull()
        }
        restored = true
    }

    private suspend fun download(manifest: EngineManifest, target: File) {
        target.delete()
        val request = okhttp3.Request.Builder().url(manifest.url).build()
        http.okHttpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val body = checkNotNull(response.body) { "Empty engine response" }
            target.outputStream().use { body.byteStream().copyTo(it, 128 * 1024) }
        }
        check(sha256(target).equals(manifest.sha256, ignoreCase = true)) { "Checksum mismatch" }
        prefs.putRaw(KEY_API, manifest.api.toString())
    }

    private fun load(file: File): StreamSource {
        verifySignature(file)
        file.setReadOnly()
        val loader = EngineClassLoader(file.absolutePath, app.classLoader)
        val type = loader.loadClass(LocalExtractorSource::class.java.name)
        check(type.classLoader === loader) { "Engine has no extractor" }
        val threeArg = runCatching {
            type.getConstructor(CronetClient::class.java, ClientsJsonStore::class.java, com.xylora.app.data.network.ProxyRotator::class.java)
        }.getOrNull()
        if (threeArg != null) {
            return threeArg.newInstance(http, clients, rotator) as StreamSource
        }
        return type.getConstructor(CronetClient::class.java, ClientsJsonStore::class.java)
            .newInstance(http, clients) as StreamSource
    }

    private fun verifySignature(file: File) {
        val manager = app.packageManager
        val archive = manager.getPackageArchiveInfo(file.absolutePath, signatureFlags())
        val installed = manager.getPackageInfo(app.packageName, signatureFlags())
        check(archive != null && archive.packageName == app.packageName) { "Not a Xylora engine" }
        val expected = signers(installed)
        check(expected.isNotEmpty() && signers(archive) == expected) { "Engine signature does not match" }
    }

    @Suppress("DEPRECATION")
    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val modern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else null
        return (modern ?: info.signatures).orEmpty().map { it.toCharsString() }.toSet()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isNewer(latest: String, current: String): Boolean {
        fun parts(version: String) = version.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
        val a = parts(latest)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (difference != 0) return difference > 0
        }
        return false
    }

    override suspend fun resolve(videoId: String) = active().resolve(videoId)

    override suspend fun search(query: String) = active().search(query)

    override suspend fun searchPage(query: String, filter: SearchFilter, next: Any?): SourcePage? =
        active().searchPage(query, filter, next)

    override suspend fun suggestions(query: String) = active().suggestions(query)

    override suspend fun channel(channelId: String) = active().channel(channelId)

    override suspend fun channelVideos(channelId: String, tab: String, next: Any?) =
        active().channelVideos(channelId, tab, next)

    override suspend fun playlist(playlistId: String, next: Any?) = active().playlist(playlistId, next)

    override suspend fun trending() = active().trending()

    private companion object {
        const val KEY_VERSION = "engine_version"
        const val KEY_API = "engine_api"
        val VERSION = Regex("v[0-9]+(\\.[0-9]+)*")
    }
}
