package com.xylora.app.data.lyrics

import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray

/**
 * On-demand romanization (romaji, pinyin, revised romanization...) and English
 * translation of lyrics,
 * ported from ReChord's LyricsTranslation (GPL-3.0; see NOTICE). The text is
 * sent to Google Translate's unofficial endpoint, only when the user asks.
 */
object LyricsRomanization {
    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    private const val MAX_BATCH_CHARS = 3_500
    private val marker = Regex("\\uE000[^\\uE000\\uE001]*[\\uE000\\uE001]")

    private val cache = lru()
    private val translations = lru()

    private fun lru() = object : LinkedHashMap<List<String>, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<String>, List<String>>) = size > 12
    }

    /** Whether any line has letters outside the Latin script. */
    fun isNeeded(lines: List<LyricLine>): Boolean = texts(lines).any { text ->
        text.codePoints().anyMatch {
            Character.isLetter(it) && Character.UnicodeScript.of(it) != Character.UnicodeScript.LATIN
        }
    }

    fun canTranslate(lines: List<LyricLine>): Boolean = texts(lines).any { text ->
        text.codePoints().anyMatch { Character.isLetter(it) }
    }

    /**
     * A reading for each of [lines], index for index, or null if it could not
     * be had. A line that is already Latin keeps its own text.
     */
    suspend fun romanize(lines: List<LyricLine>): List<LyricLine>? {
        val texts = texts(lines)
        if (texts.isEmpty()) return null
        val romanized = synchronized(cache) { cache[texts] } ?: fetch {
            batches(texts).flatMap { request(it, "rm") ?: return@fetch null }
                .takeIf { it != texts }
                ?.also { synchronized(cache) { cache[texts] = it } }
        } ?: return null
        return rebuild(lines, romanized)
    }

    suspend fun translate(lines: List<LyricLine>): List<LyricLine>? {
        val texts = texts(lines)
        if (texts.isEmpty()) return null
        val translated = synchronized(translations) { translations[texts] } ?: fetch {
            batches(texts).flatMap { translateBatch(it) ?: return@fetch null }
                .also { synchronized(translations) { translations[texts] = it } }
        } ?: return null
        return rebuild(lines, translated)
    }

    private suspend fun translateBatch(batch: List<String>): List<String>? {
        request(batch, "t")?.let { return it }
        if (batch.size == 1) return null
        val half = batch.size / 2
        val head = translateBatch(batch.subList(0, half)) ?: return null
        val tail = translateBatch(batch.subList(half, batch.size)) ?: return null
        return head + tail
    }

    private inline fun fetch(block: () -> List<String>?): List<String>? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun rebuild(lines: List<LyricLine>, replacements: List<String>): List<LyricLine> {
        val next = replacements.iterator()
        fun replaced(line: LyricLine): LyricLine =
            if (line.text.isBlank()) line else line.copy(text = next.next(), words = emptyList(), timingSource = line.takeIf { it.isWordSynced })
        return lines.map { line ->
            val lead = replaced(line)
            lead.copy(background = line.background?.let(::replaced))
        }
    }

    /** Every non-blank text, each lead followed by its background vocal. */
    private fun texts(lines: List<LyricLine>): List<String> =
        lines.flatMap { listOfNotNull(it.text, it.background?.text) }.filter { it.isNotBlank() }

    private fun batches(texts: List<String>): List<List<String>> {
        val result = mutableListOf<MutableList<String>>()
        var length = 0
        for (text in texts) {
            if (result.isEmpty() || length + text.length + 8 > MAX_BATCH_CHARS) {
                result += mutableListOf<String>()
                length = 0
            }
            result.last() += text
            length += text.length + 8
        }
        return result
    }

    private suspend fun request(batch: List<String>, mode: String): List<String>? {
        val payload = buildString {
            batch.forEachIndexed { index, text ->
                if (index > 0) append("\n\uE000${index.toString().padStart(4, '0')}\uE001\n")
                append(text)
            }
        }
        val form = FormBody.Builder()
            .add("client", "dict-chrome-ex")
            .add("sl", "auto")
            .add("tl", "en")
            .add("dt", mode)
            .add("q", payload)
            .build()
        val call = LyricsTransport.client.newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
            .newCall(Request.Builder().url(ENDPOINT).header("Accept", "application/json").post(form).build())
        val body = runInterruptible(Dispatchers.IO) {
            call.execute().use { if (it.isSuccessful) it.body?.string() else null }
        } ?: return null

        val segments = JSONArray(body).getJSONArray(0)
        val column = if (mode == "rm") 3 else 0
        val joined = (0 until segments.length()).joinToString("") { index ->
            val segment = segments.getJSONArray(index)
            if (segment.isNull(column)) "" else segment.getString(column)
        }
        return joined.split(marker).map(String::trim)
            .takeIf { parts -> parts.size == batch.size && parts.none { it.isEmpty() } }
    }
}
