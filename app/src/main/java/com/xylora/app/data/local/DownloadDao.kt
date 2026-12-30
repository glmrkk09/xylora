package com.xylora.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE state = :state ORDER BY createdAt DESC")
    fun observeByState(state: String): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE videoId = :videoId AND state = 'DONE' LIMIT 1")
    suspend fun findCompleted(videoId: String): DownloadEntity?

    @Query("SELECT videoId FROM downloads WHERE state != 'FAILED'")
    suspend fun videoIdsInUse(): List<String>

    @Query("SELECT * FROM downloads WHERE state = 'DONE'")
    suspend fun completed(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id = :id")
    fun observe(id: String): Flow<DownloadEntity?>

    @Query("SELECT * FROM downloads WHERE state IN ('QUEUED','ACTIVE') ORDER BY createdAt ASC")
    suspend fun queuedOrActive(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE state = 'QUEUED' ORDER BY createdAt ASC LIMIT :limit")
    suspend fun nextQueued(limit: Int): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<DownloadEntity>)

    @Query("UPDATE downloads SET state = :state, error = :error, updatedAt = :now WHERE id = :id")
    suspend fun setState(id: String, state: String, error: String?, now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET bytesDone = :done, bytesTotal = :total, speedBps = :speed, updatedAt = :now WHERE id = :id")
    suspend fun updateProgress(id: String, done: Long, total: Long, speed: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE downloads SET path = :path WHERE id = :id")
    suspend fun setPath(id: String, path: String)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM downloads WHERE id IN (:ids)")
    suspend fun deleteMany(ids: List<String>)

    @Query("DELETE FROM downloads WHERE state = 'DONE'")
    suspend fun deleteCompleted()

    @Query("SELECT COUNT(*) FROM downloads")
    suspend fun count(): Int

    @Query("UPDATE downloads SET state = 'QUEUED' WHERE state = 'ACTIVE'")
    suspend fun resetActiveToQueued(): Int

    @Query("SELECT * FROM downloads WHERE state = 'QUEUED' ORDER BY createdAt ASC")
    suspend fun allQueued(): List<DownloadEntity>
}
