package com.xylora.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {
    // Playlists
    @Query("SELECT * FROM playlists ORDER BY title COLLATE NOCASE ASC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observePlaylistsRecent(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun getPlaylist(id: String): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(entity: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: String)

    @Query("DELETE FROM playlist_videos WHERE playlistId = :id")
    suspend fun deletePlaylistVideos(id: String)

    @Transaction
    suspend fun removePlaylist(id: String) {
        deletePlaylistVideos(id)
        deletePlaylist(id)
    }

    // Playlist videos
    @Query("SELECT * FROM playlist_videos WHERE playlistId = :playlistId ORDER BY position ASC")
    fun observePlaylistVideos(playlistId: String): Flow<List<PlaylistVideoEntity>>

    @Query("SELECT * FROM playlist_videos WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getPlaylistVideos(playlistId: String): List<PlaylistVideoEntity>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_videos WHERE playlistId = :playlistId")
    suspend fun maxPlaylistPosition(playlistId: String): Int

    @Query("SELECT COUNT(*) FROM playlist_videos WHERE playlistId = :playlistId")
    suspend fun countPlaylistVideos(playlistId: String): Int

    @Query("SELECT COUNT(*) FROM playlist_videos")
    fun observePlaylistVideoCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylistVideo(entity: PlaylistVideoEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylistVideos(entities: List<PlaylistVideoEntity>)

    @Query("DELETE FROM playlist_videos WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun deletePlaylistVideo(playlistId: String, videoId: String)

    @Query("UPDATE playlist_videos SET position = :position WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun updatePlaylistVideoPosition(playlistId: String, videoId: String, position: Int)

    // Watch Later
    @Query("SELECT * FROM watch_later ORDER BY position ASC, addedAt DESC")
    fun observeWatchLater(): Flow<List<WatchLaterEntity>>

    @Query("SELECT * FROM watch_later ORDER BY position ASC, addedAt DESC")
    suspend fun getWatchLater(): List<WatchLaterEntity>

    @Query("SELECT videoId FROM watch_later")
    suspend fun watchLaterIds(): List<String>

    @Query("SELECT COALESCE(MAX(position), -1) FROM watch_later")
    suspend fun maxWatchLaterPosition(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWatchLater(entity: WatchLaterEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWatchLaterAll(entities: List<WatchLaterEntity>)

    @Query("DELETE FROM watch_later WHERE videoId = :videoId")
    suspend fun deleteWatchLater(videoId: String)

    @Query("UPDATE watch_later SET position = :position WHERE videoId = :videoId")
    suspend fun updateWatchLaterPosition(videoId: String, position: Int)
}
