package com.xylora.app.playback

import com.xylora.app.domain.VideoItem

/** The playlist being played, in the order it was shown. Empty when no playlist is playing. */
object PlayQueue {
    var items: List<VideoItem> = emptyList()

    operator fun contains(id: String) = items.any { it.id == id }

    fun after(id: String): VideoItem? {
        val index = items.indexOfFirst { it.id == id }
        return if (index >= 0) items.getOrNull(index + 1) else null
    }

    /** True on the playlist's last video, where autoplay stops. */
    fun finished(id: String) = id in this && after(id) == null
}
