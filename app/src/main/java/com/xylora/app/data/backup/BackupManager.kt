package com.xylora.app.data.backup

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Base64
import androidx.sqlite.db.SupportSQLiteDatabase
import com.xylora.app.di.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Saves the user's library, history and settings to one JSON file and merges it back.
 * Left out on purpose: sign-in cookies and tokens (the file is not encrypted),
 * downloads (their media files are not in the backup) and device-only state.
 */
object BackupManager {
    private const val FORMAT = "xylora-backup"
    private const val VERSION = 1

    private val TABLES = listOf(
        "playlists", "playlist_videos", "watch_later", "subscriptions",
        "watch_progress", "listen_events", "search_history"
    )

    suspend fun export(context: Context, graph: AppGraph, target: Uri) = withContext(Dispatchers.IO) {
        val db = graph.db.openHelper.writableDatabase
        val tables = JSONObject()
        graph.db.runInTransaction {
            TABLES.forEach { tables.put(it, dump(db, it)) }
        }
        val root = JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("createdAt", System.currentTimeMillis())
            .put("tables", tables)
            .put("settings", graph.prefs.exportForBackup())

        val avatar = graph.prefs.current().profileAvatar
        if (avatar.isNotBlank()) {
            Uri.parse(avatar).path?.let(::File)?.takeIf { it.isFile }?.let {
                root.put("avatar", Base64.encodeToString(it.readBytes(), Base64.NO_WRAP))
            }
        }

        val out = context.contentResolver.openOutputStream(target, "wt") ?: error("Can't open the file")
        out.bufferedWriter().use { it.write(root.toString()) }
    }

    suspend fun restore(context: Context, graph: AppGraph, source: Uri) = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(source) ?: error("Can't open the file")
        val root = JSONObject(input.bufferedReader().use { it.readText() })
        require(root.optString("format") == FORMAT) { "Not a Xylora backup" }
        require(root.getInt("version") <= VERSION) { "Backup is from a newer app version" }
        val tables = root.getJSONObject("tables")
        val settings = root.getJSONObject("settings")
        val avatar = root.optString("avatar").takeIf { it.isNotEmpty() }?.let { Base64.decode(it, Base64.NO_WRAP) }

        val db = graph.db.openHelper.writableDatabase
        graph.db.runInTransaction {
            TABLES.forEach { name -> tables.optJSONArray(name)?.let { load(db, name, it) } }
        }
        graph.prefs.importFromBackup(settings)

        if (avatar != null) {
            val file = File(context.filesDir, "avatar_${System.currentTimeMillis()}")
            file.writeBytes(avatar)
            graph.prefs.setProfileAvatar(Uri.fromFile(file).toString())
        }
        graph.rotator.autoFetchProxies = graph.prefs.current().autoFetchProxies
    }

    private fun dump(db: SupportSQLiteDatabase, table: String): JSONArray {
        val rows = JSONArray()
        db.query("SELECT * FROM $table").use { c ->
            while (c.moveToNext()) {
                val row = JSONObject()
                for (i in 0 until c.columnCount) {
                    val value: Any = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        else -> c.getString(i)
                    }
                    row.put(c.getColumnName(i), value)
                }
                rows.put(row)
            }
        }
        return rows
    }

    private fun load(db: SupportSQLiteDatabase, table: String, rows: JSONArray) {
        val columns = db.query("SELECT * FROM $table LIMIT 0").use { it.columnNames.toSet() }
        for (n in 0 until rows.length()) {
            val row = rows.getJSONObject(n)
            val values = ContentValues()
            row.keys().forEach { key ->
                if (key !in columns) return@forEach
                when (val v = row.get(key)) {
                    JSONObject.NULL -> values.putNull(key)
                    is Int -> values.put(key, v.toLong())
                    is Long -> values.put(key, v)
                    is Double -> values.put(key, v)
                    else -> values.put(key, v.toString())
                }
            }
            if (table == "listen_events") {
                // Row ids differ between installs, so match a play by song and start time.
                values.remove("id")
                val exists = db.query(
                    "SELECT 1 FROM listen_events WHERE videoId = ? AND startedAt = ?",
                    arrayOf<Any>(row.getString("videoId"), row.getLong("startedAt"))
                ).use { it.moveToFirst() }
                if (exists) continue
            }
            db.insert(table, SQLiteDatabase.CONFLICT_REPLACE, values)
        }
    }
}
