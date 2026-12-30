package com.xylora.app.data.local

/** Likes are kept on the device, in a "Liked videos" playlist in Library. */
const val LIKED_ID = "local:liked"

suspend fun LibraryDao.toggleLiked(videoId: String, title: String, channelName: String, thumbnailUrl: String, durationSec: Int) {
    if (getPlaylistVideos(LIKED_ID).any { it.videoId == videoId }) {
        deletePlaylistVideo(LIKED_ID, videoId)
        return
    }
    if (getPlaylist(LIKED_ID) == null) {
        upsertPlaylist(PlaylistEntity(LIKED_ID, "Liked videos", System.currentTimeMillis()))
    }
    upsertPlaylistVideo(
        PlaylistVideoEntity(
            playlistId = LIKED_ID,
            videoId = videoId,
            title = title,
            channelName = channelName,
            thumbnailUrl = thumbnailUrl,
            durationSec = durationSec,
            position = maxPlaylistPosition(LIKED_ID) + 1,
            addedAt = System.currentTimeMillis()
        )
    )
}
