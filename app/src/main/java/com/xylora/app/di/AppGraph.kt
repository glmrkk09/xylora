package com.xylora.app.di

import android.content.Context
import com.xylora.app.BuildConfig
import com.xylora.app.data.local.AppDatabase
import com.xylora.app.data.network.ClientsJsonStore
import com.xylora.app.data.network.CookieStore
import com.xylora.app.data.network.CronetClient
import com.xylora.app.data.network.MessageBus
import com.xylora.app.data.network.PipedSource
import com.xylora.app.data.network.PoTokenGenerator
import com.xylora.app.data.network.ProxyRotator
import com.xylora.app.data.network.RemoteClientsSource
import com.xylora.app.data.network.ServerListStore
import com.xylora.app.data.network.StreamResolver
import com.xylora.app.data.network.YouTubeSession
import com.xylora.app.data.prefs.AppPreferences
import com.xylora.app.data.repo.VideoRepository
import com.xylora.app.engine.EngineSource
import com.xylora.app.update.ClientsRefreshWorker

/** Hand-rolled dependency graph (no DI framework). One instance per process. */
class AppGraph private constructor(context: Context) {

    val appContext: Context = context.applicationContext

    val prefs: AppPreferences = AppPreferences(appContext)
    val db: AppDatabase = AppDatabase.build(appContext)
    val cookies: CookieStore = CookieStore(prefs)
    val http: CronetClient = CronetClient(appContext, cookies)
    val messages: MessageBus = MessageBus()
    val catalog: com.xylora.app.data.network.MusicCatalog =
        com.xylora.app.data.network.MusicCatalog(http.okHttpClient)

    val clients: ClientsJsonStore = ClientsJsonStore(
        http = http,
        prefs = prefs,
        baseUrl = BuildConfig.UPDATE_BASE_URL,
        assetLoader = {
            runCatching {
                appContext.assets.open("clients.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }.getOrNull()
        }
    )

    val session: YouTubeSession = YouTubeSession(http, cookies, clients)
    val poTokens: PoTokenGenerator = PoTokenGenerator(appContext, http)

    val rotator: ProxyRotator = ProxyRotator(appContext, prefs, http.okHttpClient) {
        session.clearCookies()
        clients.clearVisitorData()
        clients.bumpSessionEpoch()
        poTokens.reset()
    }

    val engine: EngineSource = EngineSource(appContext, http, clients, prefs, BuildConfig.UPDATE_BASE_URL, rotator)
    private val gateGovernor = com.xylora.app.data.network.GateGovernor()
    val remoteSource: RemoteClientsSource = RemoteClientsSource(http, clients, session, poTokens, rotator, gateGovernor)
    private val innertube = com.xylora.app.data.network.InnerTubeXSource(
        appContext, http, clients, session, poTokens, rotator, gateGovernor
    )
    val servers: ServerListStore = ServerListStore(http, prefs, BuildConfig.UPDATE_BASE_URL)
    val pipedSource: PipedSource = PipedSource(http, clients) { servers.current.piped }

    val resolver: StreamResolver = StreamResolver(
        local = engine,
        remote = remoteSource,
        piped = pipedSource,
        prefs = prefs,
        messages = messages,
        onRepeatedFailure = { ClientsRefreshWorker.refreshAfterFailures(appContext) },
        innertube = innertube,
        rotator = rotator,
        epoch = { clients.sessionEpoch() }
    )

    val repo: VideoRepository = VideoRepository(resolver, catalog, db, prefs, messages).also { r ->
        r.accountPicks = { com.xylora.app.data.network.AccountApi(session, http.okHttpClient).songs("FEmusic_home") }
        r.attachClientsRefresh { runCatching { clients.refresh() }.getOrDefault(false) }
    }

    init {
        http.rotator = rotator
        com.xylora.app.data.lyrics.LyricsTransport.client = http.okHttpClient
        com.xylora.app.data.lyrics.LyricsRepository.youTubeMusic = catalog::lyrics
        com.xylora.app.party.PartyClient.init(http.okHttpClient, appContext)
        http.headerProvider = {
            mapOf(
                "User-Agent" to clients.activeUserAgent,
                "Accept-Language" to "en-US,en;q=0.9"
            )
        }
        innertube.warm()
    }

    /** Switches signed-in mode; IP rotation is hard-disabled while a Google session is active. */
    suspend fun setSignedIn(value: Boolean) {
        prefs.setSignedIn(value)
        rotator.signedIn = value
        session.reset()
        runCatching { poTokens.close() }
        clients.clearVisitorData()
        clients.bumpSessionEpoch()
        if (!value) session.clearCookies()
        // New identity: load the player config and PoToken page before the next song needs them.
        innertube.warm()
    }

    /**
     * Applies a session captured from the live music.youtube.com page: installs the cookie jar, pins the selected channel scope, adopts the
     * page's visitorData and hard-disables IP rotation while signed in.
     */
    suspend fun applyCapturedSession(captured: com.xylora.app.data.network.CapturedSession): Boolean {
        if (!com.xylora.app.data.network.AuthStore.hasApiSid(captured.cookie)) return false
        cookies.setCookieHeader(captured.cookie)
        session.installCaptured(captured)
        captured.visitorData?.takeIf { it.isNotBlank() }?.let { clients.adoptSessionVisitorData(it) }
        prefs.setSignedIn(true)
        rotator.signedIn = true
        runCatching { poTokens.close() }
        clients.bumpSessionEpoch()
        innertube.warm()
        return true
    }

    /** Signing out forgets app cookies and only the in-app browser's Google cookies. */
    suspend fun signOutGoogle() {
        setSignedIn(false)
        com.xylora.app.data.network.BrowserSession.clearGoogleCookies()
    }

    companion object {
        @Volatile
        private var instance: AppGraph? = null

        fun init(context: Context): AppGraph {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                val created = AppGraph(context)
                instance = created
                return created
            }
        }

        fun from(context: Context): AppGraph = instance ?: init(context)
    }
}
