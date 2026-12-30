package com.xylora.app.data.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.xylora.app.domain.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DeviceMusic {
    private const val PREFIX = "device:"

    val permission: String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    fun isLocal(id: String): Boolean = id.startsWith(PREFIX)

    fun allowed(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    suspend fun all(context: Context): List<VideoItem> = withContext(Dispatchers.IO) {
        query(context, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null).map { entity ->
            VideoItem(
                id = entity.videoId,
                title = entity.title,
                channelName = entity.channelName,
                thumbnailUrl = entity.thumbnailUrl,
                durationSec = entity.durationSec,
            )
        }
    }

    suspend fun find(context: Context, id: String): DownloadEntity? = withContext(Dispatchers.IO) {
        val mediaId = id.takeIf(::isLocal)?.removePrefix(PREFIX)?.toLongOrNull() ?: return@withContext null
        query(context, "${MediaStore.Audio.Media._ID} = ?", arrayOf(mediaId.toString())).firstOrNull()
    }

    private fun query(context: Context, selection: String, arguments: Array<String>?): List<DownloadEntity> {
        if (!allowed(context)) return emptyList()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
        )
        val order = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE"
        return runCatching {
            context.contentResolver.query(collection, columns, selection, arguments, order)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        add(
                            DownloadEntity(
                                id = PREFIX + id,
                                videoId = PREFIX + id,
                                title = cursor.getString(1).orEmpty(),
                                quality = "",
                                path = ContentUris.withAppendedId(collection, id).toString(),
                                state = DownloadEntity.DONE,
                                channelName = cursor.getString(2).orEmpty().takeIf { it != MediaStore.UNKNOWN_STRING }.orEmpty(),
                                thumbnailUrl = ContentUris.withAppendedId(ALBUM_ART, cursor.getLong(3)).toString(),
                                durationSec = (cursor.getLong(4) / 1000L).toInt(),
                            )
                        )
                    }
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    private val ALBUM_ART: Uri = Uri.parse("content://media/external/audio/albumart")
}
