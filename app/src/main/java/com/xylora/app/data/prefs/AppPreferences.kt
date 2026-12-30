package com.xylora.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.xyloraDataStore: DataStore<Preferences> by preferencesDataStore(name = "vitreo")

data class AppSettings(
    val autoplayNext: Boolean = true,
    val stopOnSwipe: Boolean = true,
    val mixWithOthers: Boolean = false,
    val subtitleEnabled: Boolean = true,
    val subtitleWordByWord: Boolean = false,
    val downloadFolder: String = "",
    val parallelDownloads: Int = 2,
    val themeAccent: String = "white",
    val reducedMotion: Boolean = false,
    val liquidGlass: Boolean = true,
    val glassPerformance: Boolean = false,
    val reduceDynamicBlur: Boolean = false,
    val autoUpdate: Boolean = true,
    val amoled: Boolean = false,
    val showThumbnails: String = "always",
    val loopVideo: Boolean = false,
    val autoDeleteWatched: Boolean = false,
    val downloadQuality: String = "1080",
    val wifiOnlyDownloads: Boolean = false,
    val hideCategories: String = "",
    val forcePipedOnly: Boolean = false,
    val signedIn: Boolean = false,
    val autoFetchProxies: Boolean = false,
    val profileName: String = "You",
    val partyServer: String = "",
    val profileAvatar: String = "",
    val installPromptShown: Boolean = false,
    val lastUpdateCheck: Long = 0L,
    val pendingUpdateVersion: String = "",
    val pendingUpdateCode: Int = 0,
    val pendingUpdatePath: String = ""
)

class AppPreferences(context: Context) {

    private val store: DataStore<Preferences> = context.applicationContext.xyloraDataStore

    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            autoplayNext = p[K.autoplayNext] ?: true,
            stopOnSwipe = p[K.stopOnSwipe] ?: true,
            mixWithOthers = p[K.mixWithOthers] ?: false,
            subtitleEnabled = p[K.subtitleEnabled] ?: true,
            subtitleWordByWord = p[K.subtitleWordByWord] ?: false,
            downloadFolder = p[K.downloadFolder] ?: "",
            parallelDownloads = (p[K.parallelDownloads] ?: 2).coerceIn(1, 5),
            themeAccent = p[K.themeAccent] ?: "white",
            reducedMotion = p[K.reducedMotion] ?: false,
            liquidGlass = p[K.liquidGlass] ?: true,
            glassPerformance = p[K.glassPerformance] ?: false,
            reduceDynamicBlur = p[K.reduceDynamicBlur] ?: false,
            autoUpdate = p[K.autoUpdate] ?: true,
            amoled = p[K.amoled] ?: false,
            showThumbnails = p[K.showThumbnails] ?: "always",
            loopVideo = p[K.loopVideo] ?: false,
            autoDeleteWatched = p[K.autoDeleteWatched] ?: false,
            downloadQuality = p[K.downloadQuality] ?: "1080",
            wifiOnlyDownloads = p[K.wifiOnlyDownloads] ?: false,
            hideCategories = p[K.hideCategories] ?: "",
            forcePipedOnly = p[K.forcePipedOnly] ?: false,
            signedIn = p[K.signedIn] ?: false,
            autoFetchProxies = p[K.autoFetchProxies] ?: false,
            profileName = p[K.profileName] ?: "You",
            partyServer = p[K.partyServer] ?: "",
            profileAvatar = p[K.profileAvatar] ?: "",
            installPromptShown = p[K.installPromptShown] ?: false,
            lastUpdateCheck = p[K.lastUpdateCheck] ?: 0L,
            pendingUpdateVersion = p[K.pendingUpdateVersion] ?: "",
            pendingUpdateCode = p[K.pendingUpdateCode] ?: 0,
            pendingUpdatePath = p[K.pendingUpdatePath] ?: ""
        )
    }

    suspend fun current(): AppSettings = settings.first()

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.edit { block(it) }
    }

    suspend fun setMixWithOthers(v: Boolean) = edit { it[K.mixWithOthers] = v }
    suspend fun setStopOnSwipe(v: Boolean) = edit { it[K.stopOnSwipe] = v }
    suspend fun setAutoplayNext(v: Boolean) = edit { it[K.autoplayNext] = v }
    suspend fun setSubtitleEnabled(v: Boolean) = edit { it[K.subtitleEnabled] = v }
    suspend fun setSubtitleWordByWord(v: Boolean) = edit { it[K.subtitleWordByWord] = v }
    suspend fun setDownloadFolder(v: String) = edit { it[K.downloadFolder] = v }
    suspend fun setParallelDownloads(v: Int) = edit { it[K.parallelDownloads] = v.coerceIn(1, 5) }
    suspend fun setThemeAccent(v: String) = edit { it[K.themeAccent] = v }
    suspend fun setReducedMotion(v: Boolean) = edit { it[K.reducedMotion] = v }
    suspend fun setLiquidGlass(v: Boolean) = edit { it[K.liquidGlass] = v }
    suspend fun setGlassPerformance(v: Boolean) = edit { it[K.glassPerformance] = v }
    suspend fun setReduceDynamicBlur(v: Boolean) = edit { it[K.reduceDynamicBlur] = v }
    suspend fun setAutoUpdate(v: Boolean) = edit { it[K.autoUpdate] = v }
    suspend fun setAmoled(v: Boolean) = edit { it[K.amoled] = v }
    suspend fun setShowThumbnails(v: String) = edit { it[K.showThumbnails] = v }
    suspend fun setLoopVideo(v: Boolean) = edit { it[K.loopVideo] = v }
    suspend fun setAutoDeleteWatched(v: Boolean) = edit { it[K.autoDeleteWatched] = v }
    suspend fun setDownloadQuality(v: String) = edit { it[K.downloadQuality] = v }
    suspend fun setWifiOnlyDownloads(v: Boolean) = edit { it[K.wifiOnlyDownloads] = v }
    suspend fun setHideCategories(v: String) = edit { it[K.hideCategories] = v }
    suspend fun setForcePipedOnly(v: Boolean) = edit { it[K.forcePipedOnly] = v }
    suspend fun setSignedIn(v: Boolean) = edit { it[K.signedIn] = v }
    suspend fun setAutoFetchProxies(v: Boolean) = edit { it[K.autoFetchProxies] = v }
    suspend fun setPartyServer(v: String) = edit { it[K.partyServer] = v }

    /** A random id for this install, made the first time a party needs one. */
    suspend fun partyUserId(): String {
        var id = ""
        edit { p ->
            id = p[K.partyUserId] ?: java.util.UUID.randomUUID().toString().also { p[K.partyUserId] = it }
        }
        return id
    }

    suspend fun setProfileName(v: String) = edit { it[K.profileName] = v }
    suspend fun setProfileAvatar(v: String) = edit { it[K.profileAvatar] = v }
    suspend fun setInstallPromptShown(v: Boolean) = edit { it[K.installPromptShown] = v }
    suspend fun setLastUpdateCheck(v: Long) = edit { it[K.lastUpdateCheck] = v }
    suspend fun setPendingUpdate(version: String, code: Int, path: String) = edit {
        it[K.pendingUpdateVersion] = version
        it[K.pendingUpdateCode] = code
        it[K.pendingUpdatePath] = path
    }

    suspend fun clearPendingUpdate() = edit {
        it.remove(K.pendingUpdateVersion)
        it.remove(K.pendingUpdateCode)
        it.remove(K.pendingUpdatePath)
    }

    // ---- backup ----
    /** Settings the user chose. Internal "raw_" entries (cookies, tokens, caches) never leave the device. */
    suspend fun exportForBackup(): JSONObject {
        val out = JSONObject()
        store.data.first().asMap().forEach { (key, value) ->
            if (!portable(key.name)) return@forEach
            val (type, stored) = when (value) {
                is Boolean -> "b" to value
                is Int -> "i" to value
                is Long -> "l" to value
                is Float -> "f" to value.toDouble()
                is String -> "s" to value
                else -> return@forEach
            }
            out.put(key.name, JSONObject().put("t", type).put("v", stored))
        }
        return out
    }

    suspend fun importFromBackup(saved: JSONObject) = edit { p ->
        saved.keys().forEach { name ->
            if (!portable(name)) return@forEach
            val entry = saved.getJSONObject(name)
            when (entry.getString("t")) {
                "b" -> p[booleanPreferencesKey(name)] = entry.getBoolean("v")
                "i" -> p[intPreferencesKey(name)] = entry.getInt("v")
                "l" -> p[longPreferencesKey(name)] = entry.getLong("v")
                "f" -> p[floatPreferencesKey(name)] = entry.getDouble("v").toFloat()
                "s" -> p[stringPreferencesKey(name)] = entry.getString("v")
            }
        }
    }

    private fun portable(name: String): Boolean =
        !name.startsWith("raw_") && !name.startsWith("pending_update") && name !in DEVICE_ONLY

    // ---- clients.json cache ----
    suspend fun cachedClientsJson(): String? = store.data.first()[K.clientsJson]
    suspend fun setCachedClientsJson(json: String, fetchedAt: Long) = edit {
        it[K.clientsJson] = json
        it[K.clientsFetchedAt] = fetchedAt
    }
    suspend fun clientsFetchedAt(): Long = store.data.first()[K.clientsFetchedAt] ?: 0L

    // ---- generic raw k/v (used for cookies, flags) ----
    suspend fun getRaw(key: String): String? = store.data.first()[stringPreferencesKey("raw_$key")]
    fun rawFlow(key: String): Flow<String?> = store.data.map { it[stringPreferencesKey("raw_$key")] }
    suspend fun putRaw(key: String, value: String) = edit { it[stringPreferencesKey("raw_$key")] = value }

    suspend fun getBoolean(key: String, default: Boolean): Boolean =
        store.data.first()[booleanPreferencesKey("raw_$key")] ?: default
    suspend fun putBoolean(key: String, value: Boolean) = edit { it[booleanPreferencesKey("raw_$key")] = value }

    private val DEVICE_ONLY = setOf(
        "signed_in", "download_folder", "profile_avatar", "party_user_id",
        "install_prompt_shown", "last_update_check", "clients_json", "clients_fetched_at"
    )

    private object K {
        val autoplayNext = booleanPreferencesKey("autoplay_next")
        val stopOnSwipe = booleanPreferencesKey("stop_on_swipe")
        val mixWithOthers = booleanPreferencesKey("mix_with_others")
        val subtitleEnabled = booleanPreferencesKey("subtitle_enabled")
        val subtitleWordByWord = booleanPreferencesKey("subtitle_word_by_word")
        val downloadFolder = stringPreferencesKey("download_folder")
        val parallelDownloads = intPreferencesKey("parallel_downloads")
        val themeAccent = stringPreferencesKey("theme_accent")
        val reducedMotion = booleanPreferencesKey("reduced_motion")
        val liquidGlass = booleanPreferencesKey("liquid_glass")
        val glassPerformance = booleanPreferencesKey("glass_performance")
        val reduceDynamicBlur = booleanPreferencesKey("reduce_dynamic_blur")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val amoled = booleanPreferencesKey("amoled")
        val showThumbnails = stringPreferencesKey("show_thumbnails")
        val loopVideo = booleanPreferencesKey("loop_video")
        val autoDeleteWatched = booleanPreferencesKey("auto_delete_watched")
        val downloadQuality = stringPreferencesKey("download_quality")
        val wifiOnlyDownloads = booleanPreferencesKey("wifi_only_downloads")
        val hideCategories = stringPreferencesKey("hide_categories")
        val forcePipedOnly = booleanPreferencesKey("force_piped_only")
        val signedIn = booleanPreferencesKey("signed_in")
        val autoFetchProxies = booleanPreferencesKey("auto_fetch_proxies")
        val profileName = stringPreferencesKey("profile_name")
        val partyServer = stringPreferencesKey("party_server")
        val partyUserId = stringPreferencesKey("party_user_id")
        val profileAvatar = stringPreferencesKey("profile_avatar")
        val installPromptShown = booleanPreferencesKey("install_prompt_shown")
        val lastUpdateCheck = longPreferencesKey("last_update_check")
        val pendingUpdateVersion = stringPreferencesKey("pending_update_version")
        val pendingUpdateCode = intPreferencesKey("pending_update_code")
        val pendingUpdatePath = stringPreferencesKey("pending_update_path")
        val clientsJson = stringPreferencesKey("clients_json")
        val clientsFetchedAt = longPreferencesKey("clients_fetched_at")
    }
}
