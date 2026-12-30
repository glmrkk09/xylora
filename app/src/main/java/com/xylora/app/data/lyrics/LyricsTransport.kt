package com.xylora.app.data.lyrics

import okhttp3.OkHttpClient

/**
 * The HTTP client the lyric providers share. The providers in this package are
 * ported from ReChord (GPL-3.0); see NOTICE at the project root.
 */
object LyricsTransport {
    @Volatile
    var client: OkHttpClient = OkHttpClient()
}

internal val YOUTUBE_ID = Regex("""[A-Za-z0-9_-]{11}""")
