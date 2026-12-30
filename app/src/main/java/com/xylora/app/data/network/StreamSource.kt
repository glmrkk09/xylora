package com.xylora.app.data.network

import com.xylora.app.domain.Channel
import com.xylora.app.domain.Playlist
import com.xylora.app.domain.PlaylistDetail
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.VideoItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** One page of mixed search/browse results. [next] is an opaque source-specific page token. */
data class SourcePage(
    val videos: List<VideoItem> = emptyList(),
    val channels: List<Channel> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val next: Any? = null
)

/** A single resolution/fallback layer. Lower [priority] values are tried first. */
interface StreamSource {
    suspend fun resolve(videoId: String): StreamInfo?
    suspend fun search(query: String): List<VideoItem>
    val priority: Int

    /** [videoHeight] 0 means audio is enough; sources that always return every stream ignore it. */
    suspend fun resolve(videoId: String, videoHeight: Int): StreamInfo? = resolve(videoId)

    val name: String get() = this::class.simpleName ?: "Source"

    suspend fun searchPage(
        query: String,
        filter: SearchFilter = SearchFilter.ALL,
        next: Any? = null
    ): SourcePage? {
        if (next != null) return null
        return SourcePage(videos = search(query))
    }

    suspend fun suggestions(query: String): List<String> = emptyList()

    suspend fun channel(channelId: String): Channel? = null

    suspend fun channelVideos(channelId: String, tab: String, next: Any? = null): SourcePage? = null

    suspend fun playlist(playlistId: String, next: Any? = null): PlaylistDetail? = null

    suspend fun trending(): SourcePage? = null
}

/** Transient status messages shown as a bottom-center pill ("Switching source…"). */
class MessageBus {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun emit(message: String) {
        _messages.tryEmit(message)
    }
}
