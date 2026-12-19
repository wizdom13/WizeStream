package org.schabi.newpipe.settings.export

import android.database.Cursor
import android.util.JsonWriter
import java.io.Writer
import org.schabi.newpipe.database.AppDatabase

/** Stream one profile directly to the selected document without exporting credentials or settings. */
internal class LibreTubeExporter(
    database: AppDatabase,
    private val profile: String,
    private val checkSession: () -> Unit
) {
    private val db = database.openHelper.readableDatabase

    private fun rows(sql: String, vararg args: Any, emit: (Cursor) -> Unit) {
        checkSession()
        db.query(sql, arrayOf(profile, *args)).use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.position % 128 == 0) checkSession()
                emit(cursor)
            }
        }
    }

    fun write(output: Writer, includeHistory: Boolean = false, includePositions: Boolean = false, includeNotifications: Boolean = false) {
        checkSession()
        val json = JsonWriter(output)
        json.beginObject()
        json.name("format").value("Piped")
        json.name("version").value(1L)
        // LibreTube resets preferences on any non-null preferences array.
        val ignored = if (includeNotifications) linkedSetOf<String>() else null
        subscriptions(json, ignored)
        json.name("preferences")
        if (ignored == null) {
            json.nullValue()
        } else {
            json.beginArray().beginObject()
            json.name("key").value("ignored_notification_channels")
            json.name("value").value(ignored.joinToString(","))
            json.endObject().endArray()
        }
        playlists(json)
        if (includeHistory) history(json)
        if (includePositions) positions(json)
        checkSession()
        json.endObject()
        json.flush()
    }

    private fun subscriptions(json: JsonWriter, ignored: MutableSet<String>?) {
        json.name("subscriptions").beginArray()
        rows("SELECT url, name, notification_mode FROM subscriptions WHERE profile_id = ? AND service_id = 0 ORDER BY uid") { row ->
            val id = LibreTubeBackupParser.identifier(row.getString(0), "channel") ?: return@rows
            // A keyword-only subscription must not turn into all notifications.
            if (row.getInt(2) != org.schabi.newpipe.database.subscription.NotificationMode.ENABLED) ignored?.add(id)
            json.beginObject()
            json.name("channelId").value(id)
            json.name("url").value("/channel/$id")
            json.name("name").value(row.getString(1) ?: id)
            json.endObject()
        }
        json.endArray()
        json.name("groups").beginArray()
        rows("SELECT uid, name, sort_order FROM feed_group WHERE profile_id = ? ORDER BY sort_order, uid") { group ->
            json.beginObject()
            json.name("groupName").value(group.getString(1))
            json.name("index").value(group.getInt(2).toLong())
            json.name("channels").beginArray()
            val members = "SELECT s.url FROM subscriptions s JOIN feed_group_subscription_join j ON s.uid = j.subscription_id " +
                "WHERE s.profile_id = ? AND s.service_id = 0 AND j.group_id = ? ORDER BY s.uid"
            rows(members, group.getLong(0)) { row ->
                LibreTubeBackupParser.identifier(row.getString(0), "channel")?.let { json.value(it) }
            }
            json.endArray()
            json.endObject()
        }
        json.endArray()
    }

    private fun playlists(json: JsonWriter) {
        json.name("localPlaylists").beginArray()
        rows("SELECT uid, name FROM playlists WHERE profile_id = ? ORDER BY display_index, uid") { playlist ->
            json.beginObject()
            json.name("playlist").beginObject()
            json.name("name").value(playlist.getString(1))
            json.endObject()
            json.name("videos").beginArray()
            val videos = "SELECT s.url, s.title, s.uploader, s.duration FROM streams s " +
                "JOIN playlist_stream_join j ON s.uid = j.stream_id JOIN playlists p ON p.uid = j.playlist_id " +
                "WHERE p.profile_id = ? AND p.uid = ? AND s.service_id = 0 ORDER BY j.join_index"
            rows(videos, playlist.getLong(0)) { row -> video(json, row) }
            json.endArray()
            json.endObject()
        }
        json.endArray()
        json.name("playlistBookmarks").beginArray()
        val bookmarks = "SELECT url, name, stream_count FROM remote_playlists WHERE profile_id = ? AND service_id = 0 ORDER BY display_index, uid"
        rows(bookmarks) { row ->
            val id = LibreTubeBackupParser.identifier(row.getString(0), "playlist") ?: return@rows
            json.beginObject()
            json.name("playlistId").value(id)
            json.name("playlistName").value(row.getString(1))
            json.name("videos").value(row.getLong(2).coerceIn(0L, Int.MAX_VALUE.toLong()))
            json.endObject()
        }
        json.endArray()
    }

    private fun history(json: JsonWriter) {
        // LibreTube displays descending insertion order and stores one row per video.
        val sql = "SELECT s.url, s.title, s.uploader, s.duration, s.is_short_form_content FROM streams s " +
            "JOIN stream_history h ON h.stream_id = s.uid WHERE h.profile_id = ? AND s.service_id = 0 " +
            "GROUP BY s.uid ORDER BY MAX(h.access_date), s.uid"
        json.name("watchHistory").beginArray()
        rows(sql) { row -> video(json, row, row.getInt(4) != 0) }
        json.endArray()
    }

    private fun positions(json: JsonWriter) {
        val sql = "SELECT s.url, p.progress_time FROM stream_state p JOIN streams s ON s.uid = p.stream_id " +
            "WHERE p.profile_id = ? AND s.service_id = 0 AND p.progress_time >= 0 ORDER BY p.stream_id"
        json.name("watchPositions").beginArray()
        rows(sql) { row ->
            val id = LibreTubeBackupParser.identifier(row.getString(0), "video") ?: return@rows
            json.beginObject()
            json.name("videoId").value(id)
            json.name("position").value(row.getLong(1))
            json.endObject()
        }
        json.endArray()
    }

    private fun video(json: JsonWriter, row: Cursor, short: Boolean? = null) {
        val id = LibreTubeBackupParser.identifier(row.getString(0), "video") ?: return
        json.beginObject()
        json.name("videoId").value(id)
        if (short != null) json.name("isShort").value(short)
        json.name("title").value(row.getString(1))
        json.name("uploader").value(row.getString(2))
        json.name("duration").value(row.getLong(3))
        json.name("thumbnailUrl").value("https://i.ytimg.com/vi/$id/hqdefault.jpg")
        json.endObject()
    }
}
