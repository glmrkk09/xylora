package com.xylora.app.data.repo

import com.xylora.app.domain.VideoItem
import kotlin.math.pow

data class Play(val videoId: String, val artist: String, val startedAt: Long, val listenedMs: Long)

class Taste(plays: List<Play>, likedArtists: List<String>, private val now: Long) {
    private val scores = HashMap<String, Double>()
    private val names = HashMap<String, String>()
    private val recent = plays.filter { now - it.startedAt < RECENT_MS }.map { it.videoId }.toSet()
    private val skipped = plays.groupBy { it.videoId }
        .filterValues { events -> events.count { it.listenedMs < SKIP_MS } * 2 > events.size }
        .keys
    private val latest = plays.sortedByDescending { it.startedAt }.take(STREAK).map { artists(it.artist) }
    private val strongest: Double

    init {
        plays.forEach { play ->
            val age = (now - play.startedAt).coerceAtLeast(0L).toDouble()
            val decay = 0.5.pow(age / HALF_LIFE_MS)
            val weight = if (play.listenedMs < SKIP_MS) -0.5 else (play.listenedMs / FULL_PLAY_MS).coerceAtMost(1.2)
            add(play.artist, weight * decay)
        }
        likedArtists.forEach { add(it, LIKE_WEIGHT) }
        strongest = scores.values.maxOfOrNull { it }?.coerceAtLeast(1.0) ?: 1.0
    }

    private fun add(artist: String, weight: Double) {
        credits(artist).forEach { name ->
            val key = name.lowercase()
            names.putIfAbsent(key, name)
            scores[key] = (scores[key] ?: 0.0) + weight
        }
    }

    fun affinity(artist: String): Double =
        artists(artist).maxOfOrNull { (scores[it] ?: 0.0) / strongest }?.coerceIn(-1.0, 1.0) ?: 0.0

    fun topArtists(count: Int): List<String> =
        scores.entries.filter { it.value > 0.3 }.sortedByDescending { it.value }.take(count).mapNotNull { names[it.key] }

    fun rank(current: VideoItem, radio: List<VideoItem>, sameArtist: List<VideoItem>): List<VideoItem> {
        val playing = artists(current.channelName)
        val tired = latest.size == STREAK && latest.all { credits -> credits.any { it in playing } }
        val relevance = HashMap<String, Double>()
        radio.forEachIndexed { index, item -> relevance.putIfAbsent(item.id, 1.0 - index.toDouble() / radio.size) }
        sameArtist.filter { sharesArtist(it.channelName, current.channelName) }.take(EXTRA_LIMIT).forEachIndexed { index, item ->
            relevance.putIfAbsent(item.id, 0.6 - index * 0.05)
        }
        val ordered = (radio + sameArtist)
            .filter { it.id != current.id && it.id in relevance && !it.isShort }
            .filterNot { title(it.title) == title(current.title) && sharesArtist(it.channelName, current.channelName) }
            .distinctBy { it.id }
            .distinctBy { title(it.title) to artists(it.channelName) }
            .sortedByDescending { item ->
                var score = relevance.getValue(item.id) + affinity(item.channelName) * 0.8
                if (artists(item.channelName).any { it in playing }) score += if (tired) -0.5 else 0.5
                if (item.id in recent) score -= 2.0
                if (item.id in skipped) score -= 1.5
                score
            }
        return spread(ordered)
    }

    private fun spread(items: List<VideoItem>): List<VideoItem> {
        val waiting = items.toMutableList()
        val result = ArrayList<VideoItem>(items.size)
        while (waiting.isNotEmpty()) {
            val last = result.takeLast(2).map { artists(it.channelName) }
            val next = waiting.indexOfFirst { item ->
                last.size < 2 || !last.all { credits -> artists(item.channelName).any { it in credits } }
            }
            result.add(waiting.removeAt(next.coerceAtLeast(0)))
        }
        return result
    }

    companion object {
        private const val RECENT_MS = 3 * 60 * 60 * 1000L
        private const val HALF_LIFE_MS = 14 * 24 * 60 * 60 * 1000.0
        private const val SKIP_MS = 30_000L
        private const val FULL_PLAY_MS = 180_000.0
        private const val LIKE_WEIGHT = 1.5
        private const val STREAK = 3
        private const val EXTRA_LIMIT = 8

        private val separators = Regex("""\s*(?:,|&|\bfeat\.?\s|\bft\.?\s|\s[x×]\s)\s*""", RegexOption.IGNORE_CASE)
        private val extras = Regex("""\([^)]*\)|\[[^]]*]""")

        fun credits(artist: String): List<String> =
            artist.removeSuffix(" - Topic").split(separators).map { it.trim() }.filter { it.isNotEmpty() }

        fun artists(artist: String): Set<String> = credits(artist).map { it.lowercase() }.toSet()

        fun sharesArtist(first: String, second: String): Boolean = artists(first).any { it in artists(second) }

        private fun title(value: String) = value.replace(extras, "").trim().lowercase()
    }
}
