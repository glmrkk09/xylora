package com.xylora.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** One play of one song, with the time actually heard. Feeds Replay. */
@Entity(tableName = "listen_events")
data class ListenEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val videoId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String,
    val startedAt: Long,
    val listenedMs: Long
)

@Dao
interface ListenDao {
    @Query("SELECT * FROM listen_events ORDER BY startedAt")
    fun observeAll(): Flow<List<ListenEntity>>

    @Query("SELECT * FROM listen_events ORDER BY startedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<ListenEntity>

    @Insert
    suspend fun insert(event: ListenEntity): Long

    @Query("UPDATE listen_events SET listenedMs = :ms WHERE id = :id")
    suspend fun setListened(id: Long, ms: Long)

    @Query("DELETE FROM listen_events")
    suspend fun clear()
}
