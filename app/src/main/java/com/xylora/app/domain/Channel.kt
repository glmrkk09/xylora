package com.xylora.app.domain

import kotlinx.serialization.Serializable

@Serializable
data class Channel(
    val id: String,
    val name: String,
    val avatarUrl: String = "",
    val subscriberCount: Long = 0L,
    val description: String = "",
    val bannerUrl: String = "",
    val videoCount: Long = 0L
)

@Serializable
data class Playlist(
    val id: String,
    val title: String,
    val channelName: String = "",
    val videoCount: Int = 0,
    val thumbnailUrl: String = "",
    val channelId: String = ""
)

data class PlaylistDetail(
    val id: String,
    val title: String,
    val channelName: String,
    val channelId: String,
    val thumbnailUrl: String,
    val videoCount: Int,
    val videos: List<VideoItem>,
    val next: Any? = null
)
