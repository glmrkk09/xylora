package com.xylora.app.data.repo

import com.xylora.app.domain.VideoItem
import kotlin.math.pow

data class Play(val videoId: String, val artist: String, val startedAt: Long, val listenedMs: Long, val durationMs: Long = 0L)

class Taste(
    plays: List<Play>,
    likedArtists: List<String>,
    private val now: Long,
    likedIds: List<String> = emptyList(),
    savedArtists: List<String> = emptyList(),
) {
    private val songs = HashMap<String, Double>()
    private val scores = HashMap<String, Double>()
    private val names = HashMap<String, String>()
    private val recent = plays.filter { now - it.startedAt < RECENT_MS }.map { it.videoId }.toSet()
    private val skipped = plays.groupBy { it.videoId }
        .filterValues { events -> events.count(::isSkip) * 2 > events.size }
        .keys
    private val latest = plays.sortedByDescending { it.startedAt }.take(STREAK).map { artists(it.artist) }
    private val strongest: Double

    init {
        plays.forEach { play ->
            val age = (now - play.startedAt).coerceAtLeast(0L).toDouble()
            val decay = 0.5.pow(age / HALF_LIFE_MS)
            // Judged against the song's own length when it is known.
            val length = if (play.durationMs > 0) play.durationMs.toDouble() else FULL_PLAY_MS
            val weight = if (isSkip(play)) -0.5 else (play.listenedMs / length).coerceAtMost(1.2)
            songs[play.videoId] = (songs[play.videoId] ?: 0.0) + weight * decay
            add(play.artist, weight * decay)
        }
        likedArtists.forEach { add(it, LIKE_WEIGHT) }
        savedArtists.forEach { add(it, SAVE_WEIGHT) }
        likedIds.forEach { songs[it] = (songs[it] ?: 0.0) + LIKE_WEIGHT }
        strongest = scores.values.maxOfOrNull { it }?.coerceAtLeast(1.0) ?: 1.0
    }

    private fun isSkip(play: Play) =
        play.listenedMs < SKIP_MS && (play.durationMs <= 0 || play.listenedMs < play.durationMs / 2)

    /** Songs to build radios from. Drawn from a wider top list so the mix changes. */
    fun favouriteSongs(count: Int): List<String> =
        songs.entries.filter { it.value > 0.5 && it.key !in skipped && !it.key.startsWith("device:") }
            .sortedByDescending { it.value }.take(count * 4).map { it.key }.shuffled().take(count)

    fun fresh(id: String): Boolean = id !in recent && id !in skipped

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

    /**
     * What plays after [current]. Only songs close to it, or to [seed] (the song the
     * listener chose), are candidates. Taste reorders them and never adds outside songs.
     */
    fun rank(
        current: VideoItem,
        radio: List<VideoItem>,
        sameArtist: List<VideoItem>,
        seed: VideoItem = current,
        seedRadio: List<VideoItem> = emptyList(),
    ): List<VideoItem> {
        val playing = artists(current.channelName)
        val chosen = artists(seed.channelName)
        val tired = latest.size == STREAK && latest.all { credits -> credits.any { it in playing } }
        val relevance = HashMap<String, Double>()
        radio.forEachIndexed { index, item -> relevance.putIfAbsent(item.id, 1.0 - index.toDouble() / radio.size) }
        sameArtist.filter { sharesArtist(it.channelName, current.channelName) }.take(EXTRA_LIMIT).forEachIndexed { index, item ->
            relevance.putIfAbsent(item.id, 0.6 - index * 0.05)
        }
        seedRadio.forEachIndexed { index, item ->
            val own = 0.5 * (1.0 - index.toDouble() / seedRadio.size)
            // Close to both this song and the chosen one: keeps the session on course.
            relevance[item.id] = relevance[item.id]?.plus(0.4) ?: own
        }
        val familiar = scripts(current) + scripts(seed)
        val ordered = (radio + sameArtist + seedRadio)
            .filter { it.id != current.id && it.id != seed.id && it.id in relevance && !it.isShort }
            .filterNot { title(it.title) == title(current.title) && sharesArtist(it.channelName, current.channelName) }
            .distinctBy { it.id }
            .distinctBy { title(it.title) to artists(it.channelName) }
            .sortedByDescending { item ->
                var score = relevance.getValue(item.id) + affinity(item.channelName) * 0.25 + (songs[item.id] ?: 0.0).coerceIn(-1.0, 1.0) * 0.1
                val credits = artists(item.channelName)
                if (credits.any { it in playing }) score += if (tired) -0.5 else 0.2
                if (credits.any { it in chosen }) score += 0.1
                // A writing system neither song uses (e.g. Japanese after a Filipino pick).
                if (!familiar.containsAll(scripts(item))) score -= 1.5
                if (item.id in recent) score -= 2.0
                if (item.id in skipped) score -= 1.5
                score
            }
        return spread(ordered)
    }

    /** Non-Latin writing systems in the title and artist. Japanese and Chinese count as one. */
    private fun scripts(item: VideoItem): Set<Character.UnicodeScript> =
        (item.title + item.channelName).filter { it.isLetter() }.mapNotNull { letter ->
            when (val script = Character.UnicodeScript.of(letter.code)) {
                Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON -> null
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> Character.UnicodeScript.HAN
                else -> script
            }
        }.toSet()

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
        private const val SAVE_WEIGHT = 0.75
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
