package com.xylora.app.update

import android.content.Context
import com.xylora.app.AppLog
import com.xylora.app.BuildConfig
import com.xylora.app.di.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Announcement(
    val id: String = "",
    val active: Boolean = false,
    val enforced: Boolean = false,
    val type: String = AnnouncementType.INFO,
    val title: String = "",
    val message: String = "",
    val button: String = ""
)

object AnnouncementType {
    const val INFO = "info"
    const val APP = "app"
    const val CLIENTS = "clients"
    const val SERVERS = "servers"
    const val EXTRACTOR = "extractor"
    const val TOOLS = "tools"
}

data class AnnouncementState(
    val current: Announcement? = null,
    val working: Boolean = false,
    val needsPermission: Boolean = false,
    val error: String? = null
)

object Announcements {

    private const val KEY_CACHE = "announcement_cache"
    private const val KEY_SEEN = "announcement_seen"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(AnnouncementState())
    val state: StateFlow<AnnouncementState> = _state.asStateFlow()

    private var skippedId = ""

    fun refresh(context: Context) {
        val app = context.applicationContext
        scope.launch {
            if (_state.value.working) return@launch
            runCatching { load(app) }
                .onSuccess { found ->
                    if (!_state.value.working) {
                        _state.update {
                            if (it.current == found) it else AnnouncementState(current = found)
                        }
                    }
                }
                .onFailure { AppLog.error("Announcements", "Announcement check failed", it) }
        }
    }

    private suspend fun load(context: Context): Announcement? = withContext(Dispatchers.IO) {
        val graph = AppGraph.from(context)
        val url = "${BuildConfig.UPDATE_BASE_URL.trimEnd('/')}/announcement.json?t=${System.currentTimeMillis()}"
        val response = runCatching {
            graph.http.getOnce(
                url = url,
                headers = mapOf("Accept" to "application/json", "Cache-Control" to "no-cache"),
                timeoutMs = 15_000L
            )
        }.getOrNull()
        val raw = when {
            response?.isSuccessful == true -> response.text.also { graph.prefs.putRaw(KEY_CACHE, it) }
            response?.code == 404 -> "".also { graph.prefs.putRaw(KEY_CACHE, it) }
            else -> graph.prefs.getRaw(KEY_CACHE).orEmpty()
        }
        if (raw.isBlank()) return@withContext null
        val found = runCatching { json.decodeFromString(Announcement.serializer(), raw) }.getOrNull()
            ?: return@withContext null
        if (!found.active || found.id.isBlank()) return@withContext null
        if (!found.enforced && found.id == skippedId) return@withContext null
        if (found.type.equals(AnnouncementType.APP, ignoreCase = true)) {
            val manifest = AppUpdater.check(context)
            if (manifest == null && AppUpdater.state.value.error == null) return@withContext null
        } else if (graph.prefs.getRaw(KEY_SEEN) == found.id) {
            return@withContext null
        }
        found
    }

    fun later() {
        val current = _state.value.current ?: return
        if (current.enforced || _state.value.working) return
        skippedId = current.id
        _state.value = AnnouncementState()
    }

    fun perform(context: Context) {
        val app = context.applicationContext
        val current = _state.value.current ?: return
        if (_state.value.working) return
        _state.update { it.copy(working = true, needsPermission = false, error = null) }
        scope.launch {
            runCatching {
                when (current.type.lowercase()) {
                    AnnouncementType.APP -> updateApp(app)
                    AnnouncementType.CLIENTS -> complete(app, current, AppGraph.from(app).clients.refresh())
                    AnnouncementType.SERVERS -> complete(app, current, AppGraph.from(app).servers.refresh())
                    AnnouncementType.EXTRACTOR -> complete(app, current, AppGraph.from(app).engine.install())
                    AnnouncementType.TOOLS -> complete(app, current, updateTools(app))
                    else -> complete(app, current, true)
                }
            }.onFailure {
                AppLog.error("Announcements", "Announcement action failed", it)
                fail(it.message ?: "Update failed")
            }
        }
    }

    private suspend fun complete(context: Context, announcement: Announcement, succeeded: Boolean) {
        if (!succeeded) {
            fail("Update failed. Check your connection and try again.")
            return
        }
        AppGraph.from(context).prefs.putRaw(KEY_SEEN, announcement.id)
        _state.value = AnnouncementState()
        if (!announcement.type.equals(AnnouncementType.INFO, ignoreCase = true)) {
            AppGraph.from(context).messages.emit("Updated")
            runCatching { ToolsUpdater.check(context) }
        }
    }

    private suspend fun updateTools(context: Context): Boolean {
        if (!ToolsUpdater.check(context)) return false
        ToolsUpdater.apply(context)
        return ToolsUpdater.pending(context).first().isEmpty()
    }

    private suspend fun updateApp(context: Context) {
        val manifest = AppUpdater.state.value.available ?: AppUpdater.check(context)
        if (manifest == null) {
            val error = AppUpdater.state.value.error
            if (error == null) _state.value = AnnouncementState() else fail(error)
            return
        }
        val apk = AppUpdater.download(context, manifest)
        if (apk == null) {
            fail(AppUpdater.state.value.error ?: "Download failed")
            return
        }
        if (!AppUpdater.canInstallPackages(context)) {
            _state.update { it.copy(working = false, needsPermission = true) }
            AppUpdater.openInstallPermissionSettings(context)
            return
        }
        if (withContext(Dispatchers.IO) { AppUpdater.install(context, apk) }) {
            _state.update { it.copy(working = false) }
        } else {
            fail(AppUpdater.state.value.error ?: "Install failed")
        }
    }

    private fun fail(message: String) {
        _state.update { it.copy(working = false, error = message) }
    }
}
