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

private val Context.vitreoDataStore: DataStore<Preferences> by preferencesDataStore(name = "vitreo")

data class AppSettings(
    val preferredQuality: String = "auto",
    val defaultPlaybackSpeed: Float = 1f,
    val autoplayNext: Boolean = true,
    val stopOnSwipe: Boolean = true,
    val autoplay: Boolean = true,
    val subtitleEnabled: Boolean = true,
    val subtitleSize: Int = 2,
    val subtitleHeight: Float = 0.19f,
    val subtitleBackground: Boolean = true,
    val subtitleWordByWord: Boolean = false,
    val subtitleLanguage: String = "en",
    val downloadFolder: String = "",
    val parallelDownloads: Int = 2,
    val themeAccent: String = "white",
    val reducedMotion: Boolean = false,
    val liquidGlass: Boolean = true,
    val glassPerformance: Boolean = false,
    val reduceDynamicBlur: Boolean = false,
    val autoUpdate: Boolean = true,
    val amoled: Boolean = false,
    val fontSize: Int = 1,
    val showThumbnails: String = "always",
    val loopVideo: Boolean = false,
    val skipIntroSec: Int = 0,
    val dataSaver: Boolean = false,
    val autoDeleteWatched: Boolean = false,
    val downloadQuality: String = "1080",
    val wifiOnlyDownloads: Boolean = false,
    val autoDownloadSubs: Boolean = false,
    val autoplayInFeed: Boolean = false,
    val hideWatched: Boolean = false,
    val hideShorts: Boolean = false,
    val hideCategories: String = "",
    val categoryOrder: String = "",
    val forcePipedOnly: Boolean = false,
    val signedIn: Boolean = false,
    val autoFetchProxies: Boolean = true,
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

    private val store: DataStore<Preferences> = context.applicationContext.vitreoDataStore

    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            preferredQuality = p[K.prefQuality] ?: "auto",
            defaultPlaybackSpeed = p[K.playbackSpeed] ?: 1f,
            autoplayNext = p[K.autoplayNext] ?: true,
            stopOnSwipe = p[K.stopOnSwipe] ?: true,
            autoplay = p[K.autoplayHome] ?: true,
            subtitleEnabled = p[K.subtitleEnabled] ?: true,
            subtitleSize = p[K.subtitleSize] ?: 2,
            subtitleHeight = p[K.subtitleHeight] ?: 0.19f,
            subtitleBackground = p[K.subtitleBackground] ?: true,
            subtitleWordByWord = p[K.subtitleWordByWord] ?: false,
            subtitleLanguage = p[K.subtitleLanguage] ?: "en",
            downloadFolder = p[K.downloadFolder] ?: "",
            parallelDownloads = (p[K.parallelDownloads] ?: 2).coerceIn(1, 5),
            themeAccent = p[K.themeAccent] ?: "white",
            reducedMotion = p[K.reducedMotion] ?: false,
            liquidGlass = p[K.liquidGlass] ?: true,
            glassPerformance = p[K.glassPerformance] ?: false,
            reduceDynamicBlur = p[K.reduceDynamicBlur] ?: false,
            autoUpdate = p[K.autoUpdate] ?: true,
            amoled = p[K.amoled] ?: false,
            fontSize = p[K.fontSize] ?: 1,
            showThumbnails = p[K.showThumbnails] ?: "always",
            loopVideo = p[K.loopVideo] ?: false,
            skipIntroSec = p[K.skipIntroSec] ?: 0,
            dataSaver = p[K.dataSaver] ?: false,
            autoDeleteWatched = p[K.autoDeleteWatched] ?: false,
            downloadQuality = p[K.downloadQuality] ?: "1080",
            wifiOnlyDownloads = p[K.wifiOnlyDownloads] ?: false,
            autoDownloadSubs = p[K.autoDownloadSubs] ?: false,
            autoplayInFeed = p[K.autoplayInFeed] ?: false,
            hideWatched = p[K.hideWatched] ?: false,
            hideShorts = p[K.hideShorts] ?: false,
            hideCategories = p[K.hideCategories] ?: "",
            categoryOrder = p[K.categoryOrder] ?: "",
            forcePipedOnly = p[K.forcePipedOnly] ?: false,
            signedIn = p[K.signedIn] ?: false,
            autoFetchProxies = p[K.autoFetchProxies] ?: true,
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

    suspend fun setPreferredQuality(v: String) = edit { it[K.prefQuality] = v }
    suspend fun setPlaybackSpeed(v: Float) = edit { it[K.playbackSpeed] = v }
    suspend fun setStopOnSwipe(v: Boolean) = edit { it[K.stopOnSwipe] = v }
    suspend fun setAutoplayNext(v: Boolean) = edit { it[K.autoplayNext] = v }
    suspend fun setAutoplayHome(v: Boolean) = edit { it[K.autoplayHome] = v }
    suspend fun setSubtitleEnabled(v: Boolean) = edit { it[K.subtitleEnabled] = v }
    suspend fun setSubtitleSize(v: Int) = edit { it[K.subtitleSize] = v }
    suspend fun setSubtitleHeight(v: Float) = edit { it[K.subtitleHeight] = v }
    suspend fun setSubtitleBackground(v: Boolean) = edit { it[K.subtitleBackground] = v }
    suspend fun setSubtitleWordByWord(v: Boolean) = edit { it[K.subtitleWordByWord] = v }
    suspend fun setSubtitleLanguage(v: String) = edit { it[K.subtitleLanguage] = v }
    suspend fun setDownloadFolder(v: String) = edit { it[K.downloadFolder] = v }
    suspend fun setParallelDownloads(v: Int) = edit { it[K.parallelDownloads] = v.coerceIn(1, 5) }
    suspend fun setThemeAccent(v: String) = edit { it[K.themeAccent] = v }
    suspend fun setReducedMotion(v: Boolean) = edit { it[K.reducedMotion] = v }
    suspend fun setLiquidGlass(v: Boolean) = edit { it[K.liquidGlass] = v }
    suspend fun setGlassPerformance(v: Boolean) = edit { it[K.glassPerformance] = v }
    suspend fun setReduceDynamicBlur(v: Boolean) = edit { it[K.reduceDynamicBlur] = v }
    suspend fun setAutoUpdate(v: Boolean) = edit { it[K.autoUpdate] = v }
    suspend fun setAmoled(v: Boolean) = edit { it[K.amoled] = v }
    suspend fun setFontSize(v: Int) = edit { it[K.fontSize] = v }
    suspend fun setShowThumbnails(v: String) = edit { it[K.showThumbnails] = v }
    suspend fun setLoopVideo(v: Boolean) = edit { it[K.loopVideo] = v }
    suspend fun setSkipIntro(v: Int) = edit { it[K.skipIntroSec] = v }
    suspend fun setDataSaver(v: Boolean) = edit { it[K.dataSaver] = v }
    suspend fun setAutoDeleteWatched(v: Boolean) = edit { it[K.autoDeleteWatched] = v }
    suspend fun setDownloadQuality(v: String) = edit { it[K.downloadQuality] = v }
    suspend fun setWifiOnlyDownloads(v: Boolean) = edit { it[K.wifiOnlyDownloads] = v }
    suspend fun setAutoDownloadSubs(v: Boolean) = edit { it[K.autoDownloadSubs] = v }
    suspend fun setAutoplayInFeed(v: Boolean) = edit { it[K.autoplayInFeed] = v }
    suspend fun setHideWatched(v: Boolean) = edit { it[K.hideWatched] = v }
    suspend fun setHideShorts(v: Boolean) = edit { it[K.hideShorts] = v }
    suspend fun setHideCategories(v: String) = edit { it[K.hideCategories] = v }
    suspend fun setCategoryOrder(v: String) = edit { it[K.categoryOrder] = v }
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

    private object K {
        val prefQuality = stringPreferencesKey("pref_quality")
        val playbackSpeed = floatPreferencesKey("playback_speed")
        val autoplayNext = booleanPreferencesKey("autoplay_next")
        val stopOnSwipe = booleanPreferencesKey("stop_on_swipe")
        val autoplayHome = booleanPreferencesKey("autoplay_home")
        val subtitleEnabled = booleanPreferencesKey("subtitle_enabled")
        val subtitleSize = intPreferencesKey("subtitle_size")
        val subtitleHeight = floatPreferencesKey("subtitle_height")
        val subtitleBackground = booleanPreferencesKey("subtitle_background")
        val subtitleWordByWord = booleanPreferencesKey("subtitle_word_by_word")
        val subtitleLanguage = stringPreferencesKey("subtitle_language")
        val downloadFolder = stringPreferencesKey("download_folder")
        val parallelDownloads = intPreferencesKey("parallel_downloads")
        val themeAccent = stringPreferencesKey("theme_accent")
        val reducedMotion = booleanPreferencesKey("reduced_motion")
        val liquidGlass = booleanPreferencesKey("liquid_glass")
        val glassPerformance = booleanPreferencesKey("glass_performance")
        val reduceDynamicBlur = booleanPreferencesKey("reduce_dynamic_blur")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val amoled = booleanPreferencesKey("amoled")
        val fontSize = intPreferencesKey("font_size")
        val showThumbnails = stringPreferencesKey("show_thumbnails")
        val loopVideo = booleanPreferencesKey("loop_video")
        val skipIntroSec = intPreferencesKey("skip_intro_sec")
        val dataSaver = booleanPreferencesKey("data_saver")
        val autoDeleteWatched = booleanPreferencesKey("auto_delete_watched")
        val downloadQuality = stringPreferencesKey("download_quality")
        val wifiOnlyDownloads = booleanPreferencesKey("wifi_only_downloads")
        val autoDownloadSubs = booleanPreferencesKey("auto_download_subs")
        val autoplayInFeed = booleanPreferencesKey("autoplay_in_feed")
        val hideWatched = booleanPreferencesKey("hide_watched")
        val hideShorts = booleanPreferencesKey("hide_shorts")
        val hideCategories = stringPreferencesKey("hide_categories")
        val categoryOrder = stringPreferencesKey("category_order")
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
