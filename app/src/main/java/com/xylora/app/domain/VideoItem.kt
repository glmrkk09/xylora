package com.xylora.app.domain

import kotlinx.serialization.Serializable

@Serializable
data class VideoItem(
    val id: String,
    val title: String,
    val channelId: String = "",
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val durationSec: Int = 0,
    val views: Long = 0L,
    val uploadedAt: String = "",
    val isLive: Boolean = false,
    /** Extra metadata used by feed parsing (uploader avatar, short-form flag). */
    val channelAvatarUrl: String = "",
    val isShort: Boolean = false
) {
    val watchUrl: String get() = "https://www.youtube.com/watch?v=$id"
}

enum class SearchFilter(val label: String, val pipedFilter: String) {
    ALL("All", "all"),
    VIDEOS("Songs", "videos"),
    CHANNELS("Artists", "channels"),
    PLAYLISTS("Playlists", "playlists"),
    LIVE("Live", "videos"),
    SHORT("Short", "videos")
}

/** Formats numbers the way YouTube does: 1.2M views, 3.4K, 812. */
fun formatCount(value: Long): String = when {
    value <= 0L -> "0"
    value >= 1_000_000_000L -> trimNumber(value / 1_000_000_000.0) + "B"
    value >= 1_000_000L -> trimNumber(value / 1_000_000.0) + "M"
    value >= 1_000L -> trimNumber(value / 1_000.0) + "K"
    else -> value.toString()
}

private fun trimNumber(value: Double): String {
    val rounded = kotlin.math.round(value * 10.0) / 10.0
    return if (rounded == kotlin.math.floor(rounded)) rounded.toLong().toString() else rounded.toString()
}

fun formatDuration(totalSeconds: Int): String {
    if (totalSeconds <= 0) return "0:00"
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val s = totalSeconds % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
}

/** Parses "12:34", "1:02:03" or plain seconds into seconds. */
fun parseDurationText(text: String?): Int {
    if (text.isNullOrBlank()) return 0
    val clean = text.trim()
    if (clean.all { it.isDigit() }) return clean.toIntOrNull() ?: 0
    val parts = clean.split(":").mapNotNull { it.trim().toIntOrNull() }
    return when (parts.size) {
        3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
        2 -> parts[0] * 60 + parts[1]
        1 -> parts[0]
        else -> 0
    }
}

/** Parses "1.2M views", "4,532 watching" or "1,234" into a number. */
fun parseCountText(text: String?): Long {
    if (text.isNullOrBlank()) return 0L
    val cleaned = text.replace(",", "").trim()
    val match = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*([KMBkmb])?").find(cleaned) ?: return 0L
    val base = match.groupValues[1].toDoubleOrNull() ?: return 0L
    val mult = when (match.groupValues[2].uppercase()) {
        "K" -> 1_000.0
        "M" -> 1_000_000.0
        "B" -> 1_000_000_000.0
        else -> 1.0
    }
    return (base * mult).toLong()
}
