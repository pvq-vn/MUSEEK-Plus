package com.museek.app.service

import com.museek.app.model.MuseekDatabase
import com.museek.app.model.Track
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class BackendSyncService(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    fun pullFromBackend(baseUrl: String, db: MuseekDatabase): Int {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        if (cleanUrl.isBlank()) throw IllegalArgumentException("Chưa nhập URL Server MUSEEK+.")

        val req = Request.Builder().url("$cleanUrl/api/sync/export").get().build()
        val json = http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("Sync failed: HTTP ${res.code}")
            JSONObject(res.body?.string() ?: "{}")
        }

        val tracksArr = json.optJSONArray("tracks")
        val tracksById = mutableMapOf<String, Track>()
        if (tracksArr != null) {
            val list = mutableListOf<Track>()
            for (i in 0 until tracksArr.length()) {
                val o = tracksArr.optJSONObject(i) ?: continue
                val t = Track(
                    id = o.getString("id"),
                    source = o.optString("source", "youtube"),
                    sourceId = o.optString("source_id", o.getString("id")),
                    youtubeVideoId = o.optString("youtube_video_id", "").ifBlank { null },
                    title = o.optString("title", "Untitled"),
                    artist = o.optString("artist", "Unknown"),
                    thumbnailUrl = o.optString("thumbnail_url", "").ifBlank { null },
                    durationSec = o.optInt("duration_sec", 0),
                    viewCount = o.optLong("view_count", 0L),
                    publishedAt = o.optString("published_at", "").ifBlank { null },
                    publishedTs = o.optLong("published_ts", 0L),
                    userPlayCount = o.optInt("user_play_count", 0)
                )
                list.add(t)
                tracksById[t.id] = t
            }
            db.bulkUpsertTracks(list)
        }

        val pls = json.optJSONArray("playlists")
        val existingIds = db.listPlaylists().map { it.id }.toSet()
        var syncedPlaylists = 0
        if (pls != null) {
            for (i in 0 until pls.length()) {
                val p = pls.optJSONObject(i) ?: continue
                val pid = p.getString("id")
                if (!existingIds.contains(pid)) {
                    db.createPlaylist(
                        name = p.optString("name", "Playlist"),
                        description = p.optString("description", ""),
                        coverUrl = p.optString("cover_url", "").ifBlank { null },
                        sourceType = p.optString("source_type", "custom"),
                        sourceUrl = p.optString("source_url", "").ifBlank { null },
                        idOverride = pid
                    )
                }
                syncedPlaylists++
            }
        }

        val ptArr = json.optJSONArray("playlistTracks")
        if (ptArr != null) {
            val grouped = mutableMapOf<String, MutableList<Track>>()
            for (i in 0 until ptArr.length()) {
                val pt = ptArr.optJSONObject(i) ?: continue
                val pid = pt.optString("playlist_id", "")
                val tid = pt.optString("track_id", "")
                val tr = tracksById[tid] ?: continue
                grouped.getOrPut(pid) { mutableListOf() }.add(tr)
            }
            for ((pid, list) in grouped) {
                db.addTracksToPlaylist(pid, list)
            }
        }

        val msArr = json.optJSONArray("playlistMergedSources")
        if (msArr != null) {
            val byPl = mutableMapOf<String, MutableList<com.museek.app.model.MergedPlaylistSource>>()
            for (i in 0 until msArr.length()) {
                val o = msArr.optJSONObject(i) ?: continue
                val pid = o.optString("playlist_id", "")
                val url = o.optString("source_url", "")
                if (pid.isBlank() || url.isBlank()) continue
                byPl.getOrPut(pid) { mutableListOf() }.add(
                    com.museek.app.model.MergedPlaylistSource(
                        sourceUrl = url,
                        sourceTitle = o.optString("source_title", ""),
                        sourceType = o.optString("source_type", "youtube")
                    )
                )
            }
            for ((pid, srcs) in byPl) {
                db.recordMergedSources(pid, srcs)
            }
        }

        val ytCookie = json.optString("youtubeCookie", "")
        if (ytCookie.isNotBlank() && ytCookie != "null") {
            db.saveAccount("youtube", json.optString("youtubeDisplayName", "YouTube Synced"), null, ytCookie, null)
        }
        return syncedPlaylists
    }

    fun pushToBackend(baseUrl: String, db: MuseekDatabase) {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        if (cleanUrl.isBlank()) throw IllegalArgumentException("Chưa nhập URL Server MUSEEK+.")
        val payload = db.exportSyncJson()
        val req = Request.Builder()
            .url("$cleanUrl/api/sync/import")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("Push sync failed: HTTP ${res.code}")
        }
    }
}
