package com.xylora.app.data.lyrics

import java.util.concurrent.ConcurrentHashMap

/** A track's lyrics, ready for the player. */
data class Lyrics(val lines: List<LyricLine>, val source: LyricsSource) {
    val synced: Boolean get() = lines.any { it.timeMs > 0L || it.isWordSynced }
}

/** Current line for a playback position; -1 before the first line. */
fun List<LyricLine>.indexAt(positionMs: Long): Int = indexOfLast { it.timeMs <= positionMs }

/** Remembers answers from [LyricsRepository] so reopening a song costs nothing. */
object LyricsService {
    private val found = ConcurrentHashMap<String, Lyrics>()

    suspend fun forTrack(videoId: String, title: String, artist: String, durationSec: Int): Lyrics? {
        found[videoId]?.let { return it }
        val result = LyricsRepository.lyrics(
            videoId = videoId,
            title = title,
            artist = artist.removeSuffix(" - Topic"),
            durationMs = durationSec * 1000L,
        ) ?: return null
        return Lyrics(result.lines, result.source).also { found[videoId] = it }
    }
}
