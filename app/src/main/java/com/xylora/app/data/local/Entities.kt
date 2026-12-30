package com.xylora.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "watch_progress")
data class WatchProgressEntity(
    @PrimaryKey val videoId: String,
    val title: String = "",
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = 0L
)

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val videoId: String,
    val title: String,
    val quality: String,
    val path: String = "",
    val state: String = "QUEUED",
    val bytesTotal: Long = 0L,
    val bytesDone: Long = 0L,
    val createdAt: Long = 0L,
    val error: String? = null,
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val durationSec: Int = 0,
    val mimeType: String = "video/mp4",
    val videoUrl: String = "",
    val audioUrl: String = "",
    val videoMime: String = "video/mp4",
    val audioMime: String = "audio/mp4",
    val headersJson: String = "",
    val speedBps: Long = 0L,
    val updatedAt: Long = 0L,
    val playlistName: String = ""
) {
    companion object {
        const val QUEUED = "QUEUED"
        const val ACTIVE = "ACTIVE"
        const val PAUSED = "PAUSED"
        const val DONE = "DONE"
        const val FAILED = "FAILED"
    }
}

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey val channelId: String,
    val name: String,
    val avatarUrl: String = "",
    val addedAt: Long = 0L,
    val description: String = "",
    val subscriberCount: Long = 0L
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val timestamp: Long = 0L
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long = 0L
)

@Entity(
    tableName = "playlist_videos",
    primaryKeys = ["playlistId", "videoId"],
    indices = [Index("playlistId")]
)
data class PlaylistVideoEntity(
    val playlistId: String,
    val videoId: String,
    val title: String = "",
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val durationSec: Int = 0,
    val position: Int = 0,
    val addedAt: Long = 0L
)

@Entity(tableName = "watch_later")
data class WatchLaterEntity(
    @PrimaryKey val videoId: String,
    val title: String = "",
    val channelName: String = "",
    val thumbnailUrl: String = "",
    val durationSec: Int = 0,
    val position: Int = 0,
    val addedAt: Long = 0L
)
