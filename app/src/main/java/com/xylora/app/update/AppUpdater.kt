package com.xylora.app.update

import com.xylora.app.AppLog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.xylora.app.BuildConfig
import com.xylora.app.di.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

@Serializable
data class UpdateManifest(
    val version: String = "",
    val versionCode: Int = 0,
    val apkUrl: String = "",
    val sha256: String = "",
    val changelog: String = ""
)

data class UpdateUiState(
    val checking: Boolean = false,
    val available: UpdateManifest? = null,
    val downloading: Boolean = false,
    val progress: Int = 0,
    val installing: Boolean = false,
    val readyPath: String = "",
    val error: String? = null
)

/**
 * Self-update pipeline: checks update.json on GitHub raw, downloads the APK with SHA-256
 * verification, then installs it through PackageInstaller.Session.
 */
object AppUpdater {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private fun updateDir(context: Context): File = File(context.applicationContext.filesDir, "updates").apply { mkdirs() }

    fun manifestUrl(): String = "${BuildConfig.UPDATE_BASE_URL.trimEnd('/')}/update.json"

    /** Fetches update.json and returns it only when its versionCode is newer than the installed app. */
    suspend fun check(context: Context, useCacheBust: Boolean = true): UpdateManifest? = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        _state.value = _state.value.copy(checking = true, error = null)
        try {
            val url = manifestUrl() + if (useCacheBust) "?t=${System.currentTimeMillis()}" else ""
            val response = graph.http.getOnce(
                url = url,
                headers = mapOf("Accept" to "application/json", "Cache-Control" to "no-cache"),
                timeoutMs = 15_000L
            )
            graph.prefs.setLastUpdateCheck(System.currentTimeMillis())
            if (!response.isSuccessful) {
                AppLog.error("Updates", "Update server returned ${response.code}")
                _state.value = _state.value.copy(checking = false, error = "Update server returned ${response.code}")
                return@withContext null
            }
            val manifest = try {
                json.decodeFromString(UpdateManifest.serializer(), response.text)
            } catch (t: Throwable) {
                AppLog.error("Updates", "Invalid update manifest")
                _state.value = _state.value.copy(checking = false, error = "Invalid update manifest")
                return@withContext null
            }
            if (manifest.versionCode <= BuildConfig.VERSION_CODE || manifest.apkUrl.isBlank() || manifest.sha256.isBlank()) {
                _state.value = _state.value.copy(checking = false, available = null, error = null)
                return@withContext null
            }
            // Resume awareness: if a verified APK for this version already exists, expose it ready.
            val existing = File(updateDir(context), "vitreo-${manifest.versionCode}.apk")
            val ready = existing.exists() && existing.length() > 0 && sha256(existing).equals(manifest.sha256, ignoreCase = true)
            _state.value = _state.value.copy(
                checking = false,
                available = manifest,
                readyPath = if (ready) existing.absolutePath else "",
                progress = if (ready) 100 else 0,
                error = null
            )
            manifest
        } catch (t: Throwable) {
            AppLog.error("Updates", "Update check failed", t)
            _state.value = _state.value.copy(checking = false, error = t.message ?: "Update check failed")
            null
        }
    }

    /** Downloads the APK, verifies SHA-256, records it as pending, and returns the verified file. */
    suspend fun download(context: Context, manifest: UpdateManifest, onProgress: (Int) -> Unit = {}): File? =
        withContext(Dispatchers.IO) {
            val app = context.applicationContext
            val graph = AppGraph.from(app)
            val target = File(updateDir(app), "vitreo-${manifest.versionCode}.apk")
            val tmp = File(updateDir(app), "vitreo-${manifest.versionCode}.apk.part")
            _state.value = _state.value.copy(downloading = true, progress = 0, error = null, available = manifest)
            try {
                if (target.exists() && sha256(target).equals(manifest.sha256, ignoreCase = true)) {
                    graph.prefs.setPendingUpdate(manifest.version, manifest.versionCode, target.absolutePath)
                    _state.value = _state.value.copy(downloading = false, progress = 100, readyPath = target.absolutePath)
                    onProgress(100)
                    return@withContext target
                }
                val builder = okhttp3.Request.Builder().url(manifest.apkUrl)
                    .header("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
                    .header("Cache-Control", "no-cache")
                val call = graph.http.okHttpClient.newCall(builder.build())
                val response = call.execute()
                if (!response.isSuccessful) {
                    response.close()
                    throw java.io.IOException("APK download failed: HTTP ${response.code}")
                }
                val body = response.body ?: throw java.io.IOException("Empty APK response")
                val total = body.contentLength()
                var written = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            if (total > 0) {
                                val pct = ((written * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    _state.value = _state.value.copy(progress = pct)
                                    onProgress(pct)
                                }
                            }
                        }
                        out.fd.sync()
                    }
                }
                response.close()
                val digest = sha256(tmp)
                if (!digest.equals(manifest.sha256, ignoreCase = true)) {
                    tmp.delete()
                    throw java.io.IOException("Checksum mismatch (got $digest)")
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                graph.prefs.setPendingUpdate(manifest.version, manifest.versionCode, target.absolutePath)
                _state.value = _state.value.copy(downloading = false, progress = 100, readyPath = target.absolutePath, error = null)
                onProgress(100)
                target
            } catch (t: Throwable) {
                runCatching { tmp.delete() }
                AppLog.error("Updates", "Update download failed", t)
                _state.value = _state.value.copy(downloading = false, error = t.message ?: "Download failed")
                null
            }
        }

    fun canInstallPackages(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.packageManager.canRequestPackageInstalls() else true

    /** Opens the system "install unknown apps" toggle for Xylora. */
    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }
    }

    /** Installs a verified APK through a PackageInstaller.Session. */
    fun install(context: Context, apkFile: File): Boolean {
        val app = context.applicationContext
        if (!apkFile.exists() || apkFile.length() == 0L) {
            AppLog.error("Updates", "Update file missing")
            _state.value = _state.value.copy(error = "Update file missing")
            return false
        }
        return try {
            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    setInstallReason(android.content.pm.PackageManager.INSTALL_REASON_USER)
                }
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                FileInputStream(apkFile).use { input ->
                    session.openWrite("base.apk", 0, apkFile.length()).use { out ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                        session.fsync(out)
                    }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val intent = Intent(app, InstallReceiver::class.java).setAction(InstallReceiver.ACTION_INSTALL_STATUS)
                val pending = PendingIntent.getBroadcast(app, sessionId, intent, flags)
                session.commit(pending.intentSender)
            }
            _state.value = _state.value.copy(installing = true, error = null)
            true
        } catch (t: Throwable) {
            AppLog.error("Updates", "Update install failed", t)
            _state.value = _state.value.copy(installing = false, error = t.message ?: "Install failed")
            false
        }
    }

    /** Re-installs a previously downloaded+verified pending update (after permission grant or app restart). */
    suspend fun installPending(context: Context): Boolean {
        val prefs = AppGraph.from(context).prefs
        val settings = prefs.current()
        val path = settings.pendingUpdatePath
        if (path.isBlank()) return false
        val file = File(path)
        if (!file.exists()) {
            prefs.clearPendingUpdate()
            return false
        }
        val manifest = _state.value.available
        if (manifest != null && manifest.versionCode == settings.pendingUpdateCode && manifest.sha256.isNotBlank()) {
            if (!sha256(file).equals(manifest.sha256, ignoreCase = true)) {
                file.delete()
                prefs.clearPendingUpdate()
                return false
            }
        }
        return install(context, file)
    }

    fun dismiss() {
        _state.value = _state.value.copy(available = null, error = null)
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Receives PackageInstaller session status callbacks and launches the user-action prompt. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirm) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val prefs = AppGraph.from(context).prefs
                GlobalScope.launch(Dispatchers.IO) {
                    prefs.clearPendingUpdate()
                }
            }
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                // Keep the downloaded file: user can retry from Settings.
                if (msg != null) {
                    // no-op; UI surfaces error through state
                }
            }
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "com.xylora.app.action.INSTALL_STATUS"
    }
}

