package com.xylora.app.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xylora.app.di.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

@Serializable
data class ToolUpdate(
    val id: String,
    val name: String,
    val current: String,
    val latest: String
)

object ToolsUpdater {

    private const val CLIENTS = "clients"
    private const val SERVERS = "servers"
    private const val EXTRACTOR = "extractor"
    private const val KEY_PENDING = "tools_pending"
    private const val KEY_CHECKED = "tools_checked_at"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val serializer = ListSerializer(ToolUpdate.serializer())
    private val lock = Mutex()

    fun pending(context: Context): Flow<List<ToolUpdate>> =
        AppGraph.from(context).prefs.rawFlow(KEY_PENDING).map { decode(it) }

    suspend fun checkIfStale(context: Context) {
        val last = AppGraph.from(context).prefs.getRaw(KEY_CHECKED)?.toLongOrNull() ?: 0L
        if (System.currentTimeMillis() - last >= DAY_MS) check(context)
    }

    suspend fun check(context: Context): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val graph = AppGraph.from(context)
            val found = decode(graph.prefs.getRaw(KEY_PENDING)).associateBy { it.id }.toMutableMap()
            var reached = false

            val localClients = graph.clients.load()
            graph.clients.fetchRemote()?.let { remote ->
                reached = true
                if (remote != localClients && remote.updated >= localClients.updated) {
                    found[CLIENTS] = ToolUpdate(CLIENTS, "YouTube client profiles", localClients.updated, remote.updated)
                } else {
                    found.remove(CLIENTS)
                }
            }

            val localServers = graph.servers.load()
            graph.servers.fetchRemote()?.let { (_, remote) ->
                reached = true
                if (remote.piped != localServers.piped && remote.updated >= localServers.updated) {
                    found[SERVERS] = ToolUpdate(
                        SERVERS,
                        "Piped server list",
                        "${localServers.piped.size} servers",
                        "${remote.piped.size} servers, ${remote.updated}"
                    )
                } else {
                    found.remove(SERVERS)
                }
            }

            graph.engine.fetchRemote()?.let { remote ->
                reached = true
                val current = graph.engine.version()
                if (graph.engine.isUsable(remote, current)) {
                    found[EXTRACTOR] = ToolUpdate(EXTRACTOR, "NewPipe Extractor", current, remote.version)
                } else {
                    found.remove(EXTRACTOR)
                }
            }

            if (reached) {
                save(graph, found.values.toList())
                graph.prefs.putRaw(KEY_CHECKED, System.currentTimeMillis().toString())
            }
            reached
        }
    }

    suspend fun apply(context: Context): String = withContext(Dispatchers.IO) {
        lock.withLock {
            val graph = AppGraph.from(context)
            val remaining = decode(graph.prefs.getRaw(KEY_PENDING)).toMutableList()
            var failed = false

            for (tool in remaining.toList()) {
                val updated = when (tool.id) {
                    CLIENTS -> graph.clients.refresh()
                    SERVERS -> graph.servers.refresh()
                    EXTRACTOR -> graph.engine.install()
                    else -> true
                }
                if (updated) remaining.remove(tool) else failed = true
            }

            save(graph, remaining)
            if (failed) "Some tools could not be updated. Try again." else "Tools updated"
        }
    }

    private fun decode(raw: String?): List<ToolUpdate> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())

    private suspend fun save(graph: AppGraph, tools: List<ToolUpdate>) {
        graph.prefs.putRaw(KEY_PENDING, json.encodeToString(serializer, tools))
    }
}

class ToolsCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result =
        if (runCatching { ToolsUpdater.check(applicationContext) }.getOrDefault(false)) Result.success() else Result.retry()

    companion object {
        private const val WORK_NAME = "vitreo_tools_check"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ToolsCheckWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
