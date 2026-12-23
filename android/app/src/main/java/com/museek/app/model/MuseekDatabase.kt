package com.museek.app.model

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class MuseekDatabase(context: Context) : SQLiteOpenHelper(context, "museek_plus.db", null, 5) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    private fun ensureMergedSourcesTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS playlist_merged_sources (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                source_url TEXT NOT NULL,
                source_title TEXT DEFAULT '',
                source_type TEXT DEFAULT 'youtube',
                added_at INTEGER NOT NULL,
                UNIQUE(playlist_id, source_url)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pms_playlist ON playlist_merged_sources(playlist_id)")
        migrateLegacyPlaylistSources(db)
    }

    /**
     * Safely migrates every existing playlists.source_url into playlist_merged_sources
     * (canonicalizing YouTube playlist links) without modifying or deleting any playlist/track data.
     */
    private fun migrateLegacyPlaylistSources(db: SQLiteDatabase) {
        val toInsert = mutableListOf<Triple<String, String, Pair<String, String>>>()
        db.rawQuery(
            "SELECT id, name, source_type, source_url FROM playlists WHERE source_url IS NOT NULL AND TRIM(source_url) != ''",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val pid = c.getString(0) ?: continue
                val name = c.getString(1) ?: ""
                val sType = c.getString(2) ?: "youtube"
                val rawUrl = c.getString(3)?.trim().orEmpty()
                if (rawUrl.isNotBlank()) {
                    val canonical = canonicalizeSourceUrl(rawUrl)
                    toInsert.add(Triple(pid, canonical, name to sType))
                }
            }
        }
        if (toInsert.isEmpty()) return
        val now = System.currentTimeMillis()
        val stmt = db.compileStatement(
            "INSERT OR IGNORE INTO playlist_merged_sources (playlist_id, source_url, source_title, source_type, added_at) VALUES (?, ?, ?, ?, ?)"
        )
        for (i in toInsert.indices) {
            val (pid, url, meta) = toInsert[i]
            stmt.clearBindings()
            stmt.bindString(1, pid)
            stmt.bindString(2, url)
            stmt.bindString(3, meta.first)
            stmt.bindString(4, meta.second)
            stmt.bindLong(5, now + i)
            stmt.executeInsert()
        }
    }

    companion object {
        const val DEFAULT_MUSIC_SEEDED_KEY = "default_music_playlist_seeded"
        const val DEFAULT_MUSIC_PLAYLIST_NAME = "Âm nhạc 🎶"

        val DEFAULT_MUSIC_PLAYLIST_SOURCES: List<MergedPlaylistSource> = listOf(
            MergedPlaylistSource(
                sourceUrl = "https://youtube.com/playlist?list=PLWRJ-RXvPTRA&si=NQWeecZe6TDVVjHB",
                sourceTitle = "ÂM NHẠC",
                sourceType = "youtube"
            ),
            MergedPlaylistSource(
                sourceUrl = "https://youtube.com/playlist?list=PLeF5Zdq9cJZI&si=Ybiqt2IMvY5K43oI",
                sourceTitle = "Âm nhạc 🎶",
                sourceType = "youtube"
            )
        )

        fun canonicalizeSourceUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) return ""
            val parsed = MultiPlatformUrlParser.parse(trimmed)
            if (parsed != null && parsed.platform == "youtube" && parsed.kind == "playlist") {
                val cleanListId = parsed.id.removePrefix("VL").trim()
                if (cleanListId.isNotBlank()) {
                    return "https://www.youtube.com/playlist?list=$cleanListId"
                }
            }
            return trimmed
        }

        fun normalizeSourceKey(rawUrl: String): String {
            val canonical = canonicalizeSourceUrl(rawUrl)
            if (canonical.isBlank()) return ""
            val parsed = MultiPlatformUrlParser.parse(canonical)
            return if (parsed != null) {
                "${parsed.platform}:${parsed.kind}:${parsed.id.removePrefix("VL").trim()}"
            } else {
                canonical
            }
        }

        fun hasAnyMatchingSource(
            existingSourceUrls: Collection<String>,
            targetSources: List<MergedPlaylistSource>
        ): Boolean {
            if (existingSourceUrls.isEmpty() || targetSources.isEmpty()) return false
            val targetKeys = targetSources.map { normalizeSourceKey(it.sourceUrl) }.filter { it.isNotBlank() }.toSet()
            if (targetKeys.isEmpty()) return false
            return existingSourceUrls.any { url ->
                val key = normalizeSourceKey(url)
                key.isNotBlank() && targetKeys.contains(key)
            }
        }
    }

    private fun ensureExcludedTracksTable(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS playlist_excluded_tracks (
                playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                track_id TEXT NOT NULL,
                excluded_at INTEGER NOT NULL,
                PRIMARY KEY (playlist_id, track_id)
            )
        """.trimIndent())
    }

    /**
     * Safely upgrades play_queue with queue_tier (0 = USER priority queue, 1 = SYSTEM queue).
     * All existing queue rows automatically become SYSTEM (DEFAULT 1) with zero data loss.
     */
    private fun ensurePlayQueueTierColumn(db: SQLiteDatabase) {
        var hasTier = false
        db.rawQuery("PRAGMA table_info(play_queue)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIdx >= 0 && c.getString(nameIdx) == "queue_tier") {
                    hasTier = true
                    break
                }
            }
        }
        if (!hasTier) {
            db.execSQL("ALTER TABLE play_queue ADD COLUMN queue_tier INTEGER NOT NULL DEFAULT 1")
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pq_tier_pos ON play_queue(queue_tier, position)")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS tracks (
                id TEXT PRIMARY KEY,
                source TEXT NOT NULL,
                source_id TEXT NOT NULL,
                youtube_video_id TEXT,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                channel_id TEXT,
                thumbnail_url TEXT,
                duration_sec INTEGER DEFAULT 0,
                view_count INTEGER DEFAULT 0,
                published_at TEXT,
                published_ts INTEGER DEFAULT 0,
                user_play_count INTEGER NOT NULL DEFAULT 0,
                last_played_at INTEGER DEFAULT 0,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tracks_play_count ON tracks(user_play_count)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tracks_view_count ON tracks(view_count)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tracks_published_ts ON tracks(published_ts)")

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS playlists (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT DEFAULT '',
                cover_url TEXT,
                source_type TEXT DEFAULT 'custom',
                source_url TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS playlist_tracks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
                track_id TEXT NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                added_at INTEGER NOT NULL,
                UNIQUE(playlist_id, track_id)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pt_playlist_pos ON playlist_tracks(playlist_id, position)")

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS play_queue (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                track_id TEXT NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                source_playlist_id TEXT,
                is_current INTEGER DEFAULT 0,
                added_at INTEGER NOT NULL,
                queue_tier INTEGER NOT NULL DEFAULT 1
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS play_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                track_id TEXT NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
                played_at INTEGER NOT NULL,
                watched_sec INTEGER DEFAULT 0,
                duration_sec INTEGER DEFAULT 0,
                completed INTEGER DEFAULT 0,
                yt_synced INTEGER DEFAULT 0,
                yt_sync_detail TEXT
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS platform_accounts (
                platform TEXT PRIMARY KEY,
                display_name TEXT,
                avatar_url TEXT,
                cookie TEXT,
                access_token TEXT,
                status TEXT DEFAULT 'disconnected',
                connected_at INTEGER DEFAULT 0
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS app_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
        """.trimIndent())

        val defaults = mapOf(
            "theme" to "system",
            "yt_completion_threshold" to "0.90",
            "play_count_threshold_sec" to "5",
            "shuffle_mode" to "least_played_tier",
            "mv_quality_pref" to "max",
            "backend_url" to ""
        )
        for ((k, v) in defaults) {
            db.execSQL("INSERT OR IGNORE INTO app_settings (key, value) VALUES (?, ?)", arrayOf(k, v))
        }
        ensureMergedSourcesTable(db)
        ensureExcludedTracksTable(db)
        ensurePlayQueueTierColumn(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ensureMergedSourcesTable(db)
        ensureExcludedTracksTable(db)
        ensurePlayQueueTierColumn(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (!db.isReadOnly) {
            ensureMergedSourcesTable(db)
            ensureExcludedTracksTable(db)
            ensurePlayQueueTierColumn(db)
        }
    }

    // --- Tracks ---

    fun upsertTrack(track: Track): Track {
        bulkUpsertTracks(listOf(track))
        return getTrackById(track.id) ?: track
    }

    fun bulkUpsertTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            // Two-statement upsert avoids ON CONFLICT DO UPDATE (which requires SQLite 3.24 / Android 11+)
            // so Android 8.0, 9, and 10 (API 26-29) work with zero SQLiteException.
            val insertSql = """
                INSERT OR IGNORE INTO tracks (
                    id, source, source_id, youtube_video_id, title, artist, channel_id,
                    thumbnail_url, duration_sec, view_count, published_at, published_ts,
                    user_play_count, last_played_at, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0, ?)
            """.trimIndent()
            val updateSql = """
                UPDATE tracks SET
                    youtube_video_id = COALESCE(NULLIF(?, ''), youtube_video_id),
                    title = COALESCE(NULLIF(?, ''), title),
                    artist = COALESCE(NULLIF(?, ''), artist),
                    channel_id = COALESCE(NULLIF(?, ''), channel_id),
                    thumbnail_url = COALESCE(NULLIF(?, ''), thumbnail_url),
                    duration_sec = CASE WHEN ? > 0 THEN ? ELSE duration_sec END,
                    view_count = CASE WHEN ? > 0 THEN ? ELSE view_count END,
                    published_at = COALESCE(NULLIF(?, ''), published_at),
                    published_ts = CASE WHEN ? > 0 THEN ? ELSE published_ts END
                WHERE id = ?
            """.trimIndent()
            val insertStmt = db.compileStatement(insertSql)
            val updateStmt = db.compileStatement(updateSql)
            for (t in tracks) {
                insertStmt.clearBindings()
                insertStmt.bindString(1, t.id)
                insertStmt.bindString(2, t.source)
                insertStmt.bindString(3, t.sourceId)
                if (t.youtubeVideoId != null) insertStmt.bindString(4, t.youtubeVideoId) else insertStmt.bindNull(4)
                insertStmt.bindString(5, t.title)
                insertStmt.bindString(6, t.artist)
                if (t.channelId != null) insertStmt.bindString(7, t.channelId) else insertStmt.bindNull(7)
                if (t.thumbnailUrl != null) insertStmt.bindString(8, t.thumbnailUrl) else insertStmt.bindNull(8)
                insertStmt.bindLong(9, t.durationSec.toLong())
                insertStmt.bindLong(10, t.viewCount)
                if (t.publishedAt != null) insertStmt.bindString(11, t.publishedAt) else insertStmt.bindNull(11)
                insertStmt.bindLong(12, t.publishedTs)
                insertStmt.bindLong(13, t.createdAt)
                val insertedRow = insertStmt.executeInsert()

                if (insertedRow == -1L) {
                    updateStmt.clearBindings()
                    updateStmt.bindString(1, t.youtubeVideoId ?: "")
                    updateStmt.bindString(2, t.title)
                    updateStmt.bindString(3, t.artist)
                    updateStmt.bindString(4, t.channelId ?: "")
                    updateStmt.bindString(5, t.thumbnailUrl ?: "")
                    updateStmt.bindLong(6, t.durationSec.toLong())
                    updateStmt.bindLong(7, t.durationSec.toLong())
                    updateStmt.bindLong(8, t.viewCount)
                    updateStmt.bindLong(9, t.viewCount)
                    updateStmt.bindString(10, t.publishedAt ?: "")
                    updateStmt.bindLong(11, t.publishedTs)
                    updateStmt.bindLong(12, t.publishedTs)
                    updateStmt.bindString(13, t.id)
                    updateStmt.executeUpdateDelete()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getTrackById(id: String): Track? {
        readableDatabase.rawQuery("SELECT * FROM tracks WHERE id = ?", arrayOf(id)).use { c ->
            return if (c.moveToFirst()) cursorToTrack(c) else null
        }
    }

    fun incrementUserPlayCount(trackId: String): Track? {
        val now = System.currentTimeMillis()
        writableDatabase.execSQL(
            "UPDATE tracks SET user_play_count = user_play_count + 1, last_played_at = ? WHERE id = ?",
            arrayOf<Any>(now, trackId)
        )
        return getTrackById(trackId)
    }

    fun updateTrackMetadata(trackId: String, viewCount: Long, publishedAt: String?, publishedTs: Long, durationSec: Int) {
        writableDatabase.execSQL(
            """
            UPDATE tracks SET
                view_count = CASE WHEN ? > 0 THEN ? ELSE view_count END,
                published_at = COALESCE(NULLIF(?, ''), published_at),
                published_ts = CASE WHEN ? > 0 THEN ? ELSE published_ts END,
                duration_sec = CASE WHEN ? > 0 THEN ? ELSE duration_sec END
            WHERE id = ?
            """.trimIndent(),
            arrayOf<Any>(viewCount, viewCount, publishedAt ?: "", publishedTs, publishedTs, durationSec, durationSec, trackId)
        )
    }

    fun searchLocalTracks(query: String, limit: Int = 50): List<Track> {
        val q = "%${query.trim()}%"
        val out = mutableListOf<Track>()
        readableDatabase.rawQuery(
            "SELECT * FROM tracks WHERE title LIKE ? COLLATE NOCASE OR artist LIKE ? COLLATE NOCASE ORDER BY user_play_count ASC LIMIT ?",
            arrayOf(q, q, limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(cursorToTrack(c))
        }
        return out
    }

    // --- Playlists (Unlimited capacity) ---

    fun listPlaylists(): List<Playlist> {
        val sql = """
            SELECT
                p.*,
                COUNT(t.id) AS track_count,
                COALESCE(SUM(t.duration_sec), 0) AS total_duration_sec,
                COALESCE(SUM(CASE WHEN t.user_play_count = 0 THEN 1 ELSE 0 END), 0) AS unplayed_count,
                COALESCE(
                    NULLIF(p.cover_url, ''),
                    (SELECT t2.thumbnail_url FROM playlist_tracks pt2 JOIN tracks t2 ON t2.id = pt2.track_id
                     WHERE pt2.playlist_id = p.id AND t2.thumbnail_url IS NOT NULL AND t2.thumbnail_url != ''
                     ORDER BY pt2.position ASC LIMIT 1)
                ) AS effective_cover_url,
                (SELECT COUNT(*) FROM playlist_merged_sources pms WHERE pms.playlist_id = p.id) AS merged_source_count
            FROM playlists p
            LEFT JOIN playlist_tracks pt ON pt.playlist_id = p.id
            LEFT JOIN tracks t ON t.id = pt.track_id
            GROUP BY p.id
            ORDER BY p.updated_at DESC, p.created_at DESC
        """.trimIndent()
        val list = mutableListOf<Playlist>()
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) list.add(cursorToPlaylist(c))
        }
        return list
    }

    fun createPlaylist(name: String, description: String = "", coverUrl: String? = null, sourceType: String = "custom", sourceUrl: String? = null, idOverride: String? = null): Playlist {
        val now = System.currentTimeMillis()
        val id = idOverride ?: "pl_${UUID.randomUUID()}"
        val cleanName = name.trim().ifEmpty { "Playlist mới" }
        val canonicalUrl = sourceUrl?.trim()?.takeIf { it.isNotBlank() }?.let { canonicalizeSourceUrl(it) }
        val cv = ContentValues().apply {
            put("id", id)
            put("name", cleanName)
            put("description", description)
            put("cover_url", coverUrl)
            put("source_type", sourceType)
            put("source_url", canonicalUrl)
            put("created_at", now)
            put("updated_at", now)
        }
        writableDatabase.insert("playlists", null, cv)
        if (!canonicalUrl.isNullOrBlank()) {
            recordMergedSources(id, listOf(MergedPlaylistSource(canonicalUrl, cleanName, sourceType)))
        }
        return listPlaylists().first { it.id == id }
    }

    fun deletePlaylist(playlistId: String) {
        writableDatabase.delete("playlists", "id = ?", arrayOf(playlistId))
    }

    fun findPlaylistBySourceUrl(sourceUrl: String?): Playlist? {
        if (sourceUrl.isNullOrBlank()) return null
        readableDatabase.rawQuery("SELECT id FROM playlists WHERE source_url = ? LIMIT 1", arrayOf(sourceUrl)).use { c ->
            if (!c.moveToFirst()) return null
            val id = c.getString(0)
            return listPlaylists().firstOrNull { it.id == id }
        }
    }

    fun findPlaylistByYouTubeListId(listId: String?): Playlist? {
        if (listId.isNullOrBlank()) return null
        val clean = listId.removePrefix("VL").trim()
        readableDatabase.rawQuery(
            "SELECT id FROM playlists WHERE source_url LIKE ? OR source_url LIKE ? ORDER BY updated_at DESC LIMIT 1",
            arrayOf("%list=$clean", "%list=$clean&%")
        ).use { c ->
            if (!c.moveToFirst()) return null
            val id = c.getString(0)
            return listPlaylists().firstOrNull { it.id == id }
        }
    }

    fun listPlaylistsWithSourceUrl(): List<Playlist> =
        listPlaylists().filter { !it.sourceUrl.isNullOrBlank() || it.mergedSourceCount > 0 }

    fun playlistExists(playlistId: String): Boolean {
        if (playlistId.isBlank()) return false
        readableDatabase.rawQuery("SELECT 1 FROM playlists WHERE id = ? LIMIT 1", arrayOf(playlistId)).use { c ->
            return c.moveToFirst()
        }
    }

    /**
     * One-time initialization of the starter merged music playlist for new installs / devices that
     * have never had these sources initialized before:
     * - Checks persistent flag [DEFAULT_MUSIC_SEEDED_KEY] so deleting the playlist later NEVER recreates it.
     * - Checks all existing playlists.source_url and playlist_merged_sources.source_url for any matching
     *   YouTube playlist ID so existing devices that already have either source NEVER get a duplicate.
     * - Creates a completely standard merged playlist (no "Default" label/badge) synced by the existing
     *   multi-source background sync engine.
     */
    @Synchronized
    fun ensureDefaultMergedMusicPlaylistIfNeeded(): Boolean {
        if (getSetting(DEFAULT_MUSIC_SEEDED_KEY, "") == "1") return false

        val existingSourceUrls = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT source_url FROM playlists WHERE source_url IS NOT NULL AND TRIM(source_url) != ''",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val u = c.getString(0)?.trim().orEmpty()
                if (u.isNotBlank()) existingSourceUrls.add(u)
            }
        }
        readableDatabase.rawQuery(
            "SELECT source_url FROM playlist_merged_sources WHERE source_url IS NOT NULL AND TRIM(source_url) != ''",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val u = c.getString(0)?.trim().orEmpty()
                if (u.isNotBlank()) existingSourceUrls.add(u)
            }
        }

        if (hasAnyMatchingSource(existingSourceUrls, DEFAULT_MUSIC_PLAYLIST_SOURCES)) {
            setSetting(DEFAULT_MUSIC_SEEDED_KEY, "1")
            return false
        }

        val pl = createPlaylist(
            name = DEFAULT_MUSIC_PLAYLIST_NAME,
            description = "",
            coverUrl = null,
            sourceType = "merged",
            sourceUrl = null
        )
        recordMergedSources(pl.id, DEFAULT_MUSIC_PLAYLIST_SOURCES)
        setSetting(DEFAULT_MUSIC_SEEDED_KEY, "1")
        return true
    }

    fun getPlaylistIdsContainingTrack(trackId: String): Set<String> {
        val tid = trackId.trim()
        if (tid.isBlank()) return emptySet()
        var ytId = when {
            tid.startsWith("yt:") -> tid.removePrefix("yt:")
            tid.startsWith("youtube:") -> tid.removePrefix("youtube:")
            else -> ""
        }
        if (ytId.isBlank()) {
            readableDatabase.rawQuery(
                "SELECT youtube_video_id FROM tracks WHERE id = ? LIMIT 1",
                arrayOf(tid)
            ).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) {
                    ytId = c.getString(0).trim()
                }
            }
        }
        val out = HashSet<String>()
        if (ytId.isNotBlank()) {
            readableDatabase.rawQuery(
                """
                SELECT DISTINCT pt.playlist_id
                FROM playlist_tracks pt
                LEFT JOIN tracks t ON t.id = pt.track_id
                WHERE pt.track_id = ? OR t.youtube_video_id = ?
                """.trimIndent(),
                arrayOf(tid, ytId)
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(c.getString(0))
                }
            }
        } else {
            readableDatabase.rawQuery(
                "SELECT playlist_id FROM playlist_tracks WHERE track_id = ?",
                arrayOf(tid)
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(c.getString(0))
                }
            }
        }
        return out
    }

    fun removeSyncSource(playlistId: String, sourceUrl: String) {
        val canonical = canonicalizeSourceUrl(sourceUrl)
        writableDatabase.delete(
            "playlist_merged_sources",
            "playlist_id = ? AND (source_url = ? OR source_url = ?)",
            arrayOf(playlistId, sourceUrl.trim(), canonical)
        )
        writableDatabase.execSQL(
            "UPDATE playlists SET source_url = NULL WHERE id = ? AND (source_url = ? OR source_url = ?)",
            arrayOf<Any>(playlistId, sourceUrl.trim(), canonical)
        )
    }

    fun getExcludedTrackIds(playlistId: String): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT track_id FROM playlist_excluded_tracks WHERE playlist_id = ?",
            arrayOf(playlistId)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(c.getString(0))
            }
        }
        return out
    }

    /**
     * Adds tracks to a playlist.
     * - When respectExclusions = true (sync/resync from YouTube/merged sources): tracks that the user
     *   previously deleted from this playlist are skipped so they NEVER reappear on re-sync.
     * - When respectExclusions = false (user manually adds a track): clears any prior exclusion for
     *   those tracks so explicit re-adding works naturally.
     */
    fun addTracksToPlaylist(playlistId: String, tracks: List<Track>, respectExclusions: Boolean = false): Int {
        if (tracks.isEmpty()) return 0
        val excluded = if (respectExclusions) getExcludedTrackIds(playlistId) else emptySet()
        val eligible = if (excluded.isEmpty()) tracks else tracks.filter { !excluded.contains(it.id) }
        if (eligible.isEmpty()) return 0

        bulkUpsertTracks(eligible)
        val db = writableDatabase
        var inserted = 0
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            var nextPos = 0
            var maxAddedAt = 0L
            db.rawQuery(
                "SELECT COALESCE(MAX(position), -1), COALESCE(MAX(added_at), 0) FROM playlist_tracks WHERE playlist_id = ?",
                arrayOf(playlistId)
            ).use { c ->
                if (c.moveToFirst()) {
                    nextPos = c.getInt(0) + 1
                    maxAddedAt = c.getLong(1)
                }
            }
            // Guarantee strictly newer added_at than every existing track in this playlist
            var nextAddedAt = maxOf(now, maxAddedAt + 1L)
            val stmt = db.compileStatement(
                "INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at) VALUES (?, ?, ?, ?)"
            )
            val clearExclusionStmt = if (!respectExclusions) {
                db.compileStatement("DELETE FROM playlist_excluded_tracks WHERE playlist_id = ? AND track_id = ?")
            } else null

            for (i in eligible.indices) {
                val tid = eligible[i].id
                if (clearExclusionStmt != null) {
                    clearExclusionStmt.clearBindings()
                    clearExclusionStmt.bindString(1, playlistId)
                    clearExclusionStmt.bindString(2, tid)
                    clearExclusionStmt.executeUpdateDelete()
                }
                stmt.clearBindings()
                stmt.bindString(1, playlistId)
                stmt.bindString(2, tid)
                stmt.bindLong(3, nextPos.toLong())
                stmt.bindLong(4, nextAddedAt)
                if (stmt.executeInsert() > 0) {
                    inserted++
                    nextPos++
                    nextAddedAt++
                }
            }
            if (inserted > 0) {
                db.execSQL("UPDATE playlists SET updated_at = ? WHERE id = ?", arrayOf<Any>(System.currentTimeMillis(), playlistId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return inserted
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("playlist_tracks", "playlist_id = ? AND track_id = ?", arrayOf(playlistId, trackId))
            db.execSQL(
                "INSERT OR REPLACE INTO playlist_excluded_tracks (playlist_id, track_id, excluded_at) VALUES (?, ?, ?)",
                arrayOf<Any>(playlistId, trackId, now)
            )
            db.execSQL("UPDATE playlists SET updated_at = ? WHERE id = ?", arrayOf<Any>(now, playlistId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getDatabaseStats(): DatabaseStats {
        var pls = 0
        var trks = 0
        var plays = 0L
        readableDatabase.rawQuery("SELECT COUNT(*) FROM playlists", null).use { c ->
            if (c.moveToFirst()) pls = c.getInt(0)
        }
        readableDatabase.rawQuery("SELECT COUNT(*), COALESCE(SUM(user_play_count), 0) FROM tracks", null).use { c ->
            if (c.moveToFirst()) {
                trks = c.getInt(0)
                plays = c.getLong(1)
            }
        }
        return DatabaseStats(pls, trks, plays)
    }

    fun getTracksMissingMetadata(playlistId: String, limit: Int = 80): List<Track> {
        val sql = """
            SELECT t.*, pt.position AS playlist_position, pt.added_at AS playlist_added_at
            FROM playlist_tracks pt
            JOIN tracks t ON t.id = pt.track_id
            WHERE pt.playlist_id = ?
              AND t.youtube_video_id IS NOT NULL
              AND t.youtube_video_id != ''
              AND (t.view_count = 0 OR t.published_ts = 0)
            ORDER BY pt.position ASC
            LIMIT ?
        """.trimIndent()
        val out = mutableListOf<Track>()
        readableDatabase.rawQuery(sql, arrayOf(playlistId, limit.toString())).use { c ->
            while (c.moveToNext()) out.add(cursorToTrack(c))
        }
        return out
    }

    fun getPlaylistTracks(
        playlistId: String,
        sortField: SortField = SortField.POSITION,
        sortDir: SortDirection = SortDirection.ASC,
        filter: String = ""
    ): List<Track> {
        val trimFilter = filter.trim()
        val where = if (trimFilter.isNotEmpty()) {
            "WHERE pt.playlist_id = ? AND (t.title LIKE ? COLLATE NOCASE OR t.artist LIKE ? COLLATE NOCASE)"
        } else {
            "WHERE pt.playlist_id = ?"
        }
        val args = if (trimFilter.isNotEmpty()) {
            arrayOf(playlistId, "%$trimFilter%", "%$trimFilter%")
        } else {
            arrayOf(playlistId)
        }
        val tieBreakDir = if (sortDir == SortDirection.DESC) "DESC" else "ASC"
        val orderClause = if (sortField.zerosLast) {
            "CASE WHEN ${sortField.sqlColumn} > 0 THEN 0 ELSE 1 END ASC, ${sortField.sqlColumn} ${sortDir.sqlDir}, pt.position $tieBreakDir, pt.id $tieBreakDir"
        } else {
            "${sortField.sqlColumn} ${sortDir.sqlDir}, pt.position $tieBreakDir, pt.id $tieBreakDir"
        }
        val sql = """
            SELECT t.*, pt.position AS playlist_position, pt.added_at AS playlist_added_at
            FROM playlist_tracks pt
            JOIN tracks t ON t.id = pt.track_id
            $where
            ORDER BY $orderClause
        """.trimIndent()
        val out = mutableListOf<Track>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(cursorToTrack(c))
        }
        return out
    }

    fun getMergedSources(playlistId: String): List<MergedPlaylistSource> {
        val out = mutableListOf<MergedPlaylistSource>()
        readableDatabase.rawQuery(
            "SELECT source_url, source_title, source_type FROM playlist_merged_sources WHERE playlist_id = ? ORDER BY added_at ASC, id ASC",
            arrayOf(playlistId)
        ).use { c ->
            while (c.moveToNext()) {
                val url = c.getString(0)?.trim().orEmpty()
                if (url.isNotBlank()) {
                    out.add(
                        MergedPlaylistSource(
                            sourceUrl = url,
                            sourceTitle = c.getString(1) ?: "",
                            sourceType = c.getString(2) ?: "youtube"
                        )
                    )
                }
            }
        }
        return out
    }

    /**
     * Returns ALL unique remote source URLs linked to a playlist:
     * its own source_url (if any) PLUS every merged source playlist URL (even if those source playlists
     * were later deleted from the library).
     */
    fun getAllSyncSources(playlistId: String): List<MergedPlaylistSource> {
        val result = linkedMapOf<String, MergedPlaylistSource>()
        fun addUnique(src: MergedPlaylistSource) {
            val u = src.sourceUrl.trim()
            if (u.isBlank()) return
            val parsed = MultiPlatformUrlParser.parse(u)
            val dedupeKey = if (parsed != null) "${parsed.platform}:${parsed.kind}:${parsed.id}" else u
            if (!result.containsKey(dedupeKey)) {
                result[dedupeKey] = src.copy(sourceUrl = u)
            }
        }

        readableDatabase.rawQuery(
            "SELECT name, source_type, source_url FROM playlists WHERE id = ? LIMIT 1",
            arrayOf(playlistId)
        ).use { c ->
            if (c.moveToFirst()) {
                val u = c.getString(2)?.trim().orEmpty()
                if (u.isNotBlank()) {
                    addUnique(MergedPlaylistSource(u, c.getString(0) ?: "", c.getString(1) ?: "youtube"))
                }
            }
        }
        getMergedSources(playlistId).forEach(::addUnique)
        return result.values.toList()
    }

    fun findPlaylistWithMergedYouTubeListId(listId: String?): Playlist? {
        if (listId.isNullOrBlank()) return null
        val clean = listId.removePrefix("VL").trim()
        readableDatabase.rawQuery(
            "SELECT playlist_id FROM playlist_merged_sources WHERE source_url LIKE ? OR source_url LIKE ? ORDER BY added_at DESC LIMIT 1",
            arrayOf("%list=$clean", "%list=$clean&%")
        ).use { c ->
            if (!c.moveToFirst()) return null
            val id = c.getString(0)
            return listPlaylists().firstOrNull { it.id == id }
        }
    }

    fun recordMergedSources(destPlaylistId: String, sources: List<MergedPlaylistSource>) {
        if (sources.isEmpty()) return
        val db = writableDatabase
        val existingKeys = getMergedSources(destPlaylistId).map { src ->
            val p = MultiPlatformUrlParser.parse(src.sourceUrl)
            if (p != null) "${p.platform}:${p.kind}:${p.id.removePrefix("VL")}" else canonicalizeSourceUrl(src.sourceUrl)
        }.toMutableSet()
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val stmt = db.compileStatement(
                "INSERT OR IGNORE INTO playlist_merged_sources (playlist_id, source_url, source_title, source_type, added_at) VALUES (?, ?, ?, ?, ?)"
            )
            var offset = 0L
            for (s in sources) {
                val cleanUrl = canonicalizeSourceUrl(s.sourceUrl)
                if (cleanUrl.isBlank()) continue
                val p = MultiPlatformUrlParser.parse(cleanUrl)
                val dedupeKey = if (p != null) "${p.platform}:${p.kind}:${p.id.removePrefix("VL")}" else cleanUrl
                if (!existingKeys.add(dedupeKey)) continue
                stmt.clearBindings()
                stmt.bindString(1, destPlaylistId)
                stmt.bindString(2, cleanUrl)
                stmt.bindString(3, s.sourceTitle)
                stmt.bindString(4, s.sourceType)
                stmt.bindLong(5, now + offset++)
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun mergePlaylists(
        sourcePlaylistIds: List<String>,
        newName: String,
        deduplicate: Boolean = true,
        targetPlaylistId: String? = null
    ): Playlist {
        // Capture ALL source URLs (direct + transitive merged sources) BEFORE combining,
        // so deleting the original playlists later still preserves every source URL for future sync!
        val collectedSources = mutableListOf<MergedPlaylistSource>()
        if (!targetPlaylistId.isNullOrBlank()) {
            collectedSources.addAll(getAllSyncSources(targetPlaylistId))
        }
        for (srcId in sourcePlaylistIds) {
            collectedSources.addAll(getAllSyncSources(srcId))
        }

        val destId = if (!targetPlaylistId.isNullOrBlank()) {
            targetPlaylistId
        } else {
            createPlaylist(
                name = newName.trim().ifEmpty { "Playlist Tổng Hợp" },
                description = "Nối từ ${sourcePlaylistIds.size} playlist",
                sourceType = "merged"
            ).id
        }
        val seen = HashSet<String>()
        if (deduplicate && !targetPlaylistId.isNullOrBlank()) {
            getPlaylistTracks(destId, SortField.POSITION, SortDirection.ASC).forEach { seen.add(it.id) }
        }
        val combined = mutableListOf<Track>()
        for (srcId in sourcePlaylistIds) {
            if (srcId == destId) continue
            val list = getPlaylistTracks(srcId, SortField.POSITION, SortDirection.ASC)
            for (t in list) {
                if (!deduplicate || seen.add(t.id)) {
                    combined.add(t)
                }
            }
        }
        addTracksToPlaylist(destId, combined)
        recordMergedSources(destId, collectedSources)
        return listPlaylists().first { it.id == destId }
    }

    // --- Two-Tier Play Queue (Tier 0 = USER High Priority, Tier 1 = SYSTEM Recommended) ---

    fun getQueue(): List<QueueItem> {
        val sql = """
            SELECT q.id AS queue_id, q.position AS queue_position, q.source_playlist_id, q.is_current, q.queue_tier, t.*
            FROM play_queue q
            JOIN tracks t ON t.id = q.track_id
            ORDER BY q.queue_tier ASC, q.position ASC, q.id ASC
        """.trimIndent()
        val out = mutableListOf<QueueItem>()
        readableDatabase.rawQuery(sql, null).use { c ->
            val tierIdx = c.getColumnIndex("queue_tier")
            while (c.moveToNext()) {
                out.add(
                    QueueItem(
                        queueId = c.getLong(c.getColumnIndexOrThrow("queue_id")),
                        queuePosition = c.getInt(c.getColumnIndexOrThrow("queue_position")),
                        sourcePlaylistId = c.getString(c.getColumnIndexOrThrow("source_playlist_id")),
                        isCurrent = c.getInt(c.getColumnIndexOrThrow("is_current")) == 1,
                        track = cursorToTrack(c),
                        tier = if (tierIdx >= 0) QueueTier.fromDb(c.getInt(tierIdx)) else QueueTier.SYSTEM
                    )
                )
            }
        }
        return out
    }

    fun getQueueByTier(tier: QueueTier): List<QueueItem> {
        val sql = """
            SELECT q.id AS queue_id, q.position AS queue_position, q.source_playlist_id, q.is_current, q.queue_tier, t.*
            FROM play_queue q
            JOIN tracks t ON t.id = q.track_id
            WHERE q.queue_tier = ?
            ORDER BY q.position ASC, q.id ASC
        """.trimIndent()
        val out = mutableListOf<QueueItem>()
        readableDatabase.rawQuery(sql, arrayOf(tier.dbValue.toString())).use { c ->
            val tierIdx = c.getColumnIndex("queue_tier")
            while (c.moveToNext()) {
                out.add(
                    QueueItem(
                        queueId = c.getLong(c.getColumnIndexOrThrow("queue_id")),
                        queuePosition = c.getInt(c.getColumnIndexOrThrow("queue_position")),
                        sourcePlaylistId = c.getString(c.getColumnIndexOrThrow("source_playlist_id")),
                        isCurrent = c.getInt(c.getColumnIndexOrThrow("is_current")) == 1,
                        track = cursorToTrack(c),
                        tier = if (tierIdx >= 0) QueueTier.fromDb(c.getInt(tierIdx)) else tier
                    )
                )
            }
        }
        return out
    }

    fun getSystemQueuePlaylistId(): String? {
        val saved = getSetting("system_queue_playlist_id", "").trim()
        val candidate = if (saved.isNotBlank()) {
            saved
        } else {
            var dominant: String? = null
            readableDatabase.rawQuery(
                """
                SELECT source_playlist_id
                FROM play_queue
                WHERE queue_tier = 1 AND source_playlist_id IS NOT NULL AND TRIM(source_playlist_id) != ''
                GROUP BY source_playlist_id
                ORDER BY COUNT(*) DESC
                LIMIT 1
                """.trimIndent(),
                null
            ).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) dominant = c.getString(0).trim()
            }
            dominant?.also { setSetting("system_queue_playlist_id", it) }
        }
        if (candidate.isNullOrBlank()) return null
        readableDatabase.rawQuery("SELECT id FROM playlists WHERE id = ? LIMIT 1", arrayOf(candidate)).use { c ->
            return if (c.moveToFirst()) candidate else null
        }
    }

    private fun getSystemDismissedTrackIds(): MutableSet<String> {
        val raw = getSetting("system_queue_dismissed_ids", "").trim()
        if (raw.isBlank()) return HashSet()
        return raw.split('\n').map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()
    }

    private fun saveSystemDismissedTrackIds(ids: Set<String>) {
        val trimmed = if (ids.size > 500) ids.toList().takeLast(500) else ids.toList()
        setSetting("system_queue_dismissed_ids", trimmed.joinToString("\n"))
    }

    fun replaceQueue(tracks: List<Track>, startIndex: Int = 0, sourcePlaylistId: String? = null) {
        replaceSystemQueue(tracks, startIndex, sourcePlaylistId, makeCurrent = true, clearDismissed = true)
    }

    fun replaceSystemQueue(
        tracks: List<Track>,
        startIndex: Int = 0,
        sourcePlaylistId: String? = null,
        makeCurrent: Boolean = true,
        clearDismissed: Boolean = true
    ) {
        bulkUpsertTracks(tracks)
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            if (makeCurrent) {
                db.execSQL("UPDATE play_queue SET is_current = 0")
            }
            db.execSQL("DELETE FROM play_queue WHERE queue_tier = 1")
            val safeStart = if (!makeCurrent || tracks.isEmpty()) -1 else startIndex.coerceIn(0, tracks.size - 1)
            val stmt = db.compileStatement(
                "INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at, queue_tier) VALUES (?, ?, ?, ?, ?, 1)"
            )
            for (i in tracks.indices) {
                stmt.clearBindings()
                stmt.bindString(1, tracks[i].id)
                stmt.bindLong(2, i.toLong())
                if (sourcePlaylistId != null) stmt.bindString(3, sourcePlaylistId) else stmt.bindNull(3)
                stmt.bindLong(4, if (i == safeStart) 1L else 0L)
                stmt.bindLong(5, now + i)
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        setSetting("system_queue_playlist_id", sourcePlaylistId ?: "")
        if (clearDismissed) {
            setSetting("system_queue_dismissed_ids", "")
        }
    }

    fun replaceUserQueue(tracks: List<Track>, currentIndex: Int = -1) {
        bulkUpsertTracks(tracks)
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            if (currentIndex >= 0) {
                db.execSQL("UPDATE play_queue SET is_current = 0")
            }
            db.execSQL("DELETE FROM play_queue WHERE queue_tier = 0")
            val safeCur = if (currentIndex < 0 || tracks.isEmpty()) -1 else currentIndex.coerceIn(0, tracks.size - 1)
            val stmt = db.compileStatement(
                "INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at, queue_tier) VALUES (?, ?, NULL, ?, ?, 0)"
            )
            for (i in tracks.indices) {
                stmt.clearBindings()
                stmt.bindString(1, tracks[i].id)
                stmt.bindLong(2, i.toLong())
                stmt.bindLong(3, if (i == safeCur) 1L else 0L)
                stmt.bindLong(4, now + i)
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Atomically clears the finished USER queue (tier 0) and commits the pre-shuffled SYSTEM queue (tier 1)
     * with index 0 marked as current.
     */
    fun commitPreShuffledSystemAndClearUser(shuffledSystemTracks: List<Track>, sourcePlaylistId: String?) {
        bulkUpsertTracks(shuffledSystemTracks)
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM play_queue WHERE queue_tier = 0")
            db.execSQL("DELETE FROM play_queue WHERE queue_tier = 1")
            val stmt = db.compileStatement(
                "INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at, queue_tier) VALUES (?, ?, ?, ?, ?, 1)"
            )
            for (i in shuffledSystemTracks.indices) {
                stmt.clearBindings()
                stmt.bindString(1, shuffledSystemTracks[i].id)
                stmt.bindLong(2, i.toLong())
                if (sourcePlaylistId != null) stmt.bindString(3, sourcePlaylistId) else stmt.bindNull(3)
                stmt.bindLong(4, if (i == 0) 1L else 0L)
                stmt.bindLong(5, now + i)
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Reconciles SYSTEM queue (tier 1) against its linked source playlist so newly synced/merged/added tracks
     * appear automatically and deleted playlist tracks are removed — eliminating Playlist vs Queue count drift
     * without interrupting the currently playing track or touching USER queue (tier 0).
     */
    fun reconcileSystemQueueWithSourcePlaylist(playlistId: String): Int {
        val sysQueue = getQueueByTier(QueueTier.SYSTEM)
        if (sysQueue.isEmpty()) return 0
        val playlistTracks = getPlaylistTracks(playlistId, SortField.POSITION, SortDirection.ASC)
        if (playlistTracks.isEmpty()) return 0

        val dismissed = getSystemDismissedTrackIds()
        val playlistIdSet = playlistTracks.map { it.id }.toHashSet()
        val seenInSystem = HashSet<String>(sysQueue.size)
        val removedQueueIds = mutableListOf<Long>()

        for (item in sysQueue) {
            seenInSystem.add(item.track.id)
            if (item.sourcePlaylistId == playlistId && !playlistIdSet.contains(item.track.id) && !item.isCurrent) {
                removedQueueIds.add(item.queueId)
            }
        }

        val missingTracks = playlistTracks.filter { !seenInSystem.contains(it.id) && !dismissed.contains(it.id) }
        val totalChanges = removedQueueIds.size + missingTracks.size
        if (totalChanges == 0) return 0

        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            for (qid in removedQueueIds) {
                db.delete("play_queue", "id = ?", arrayOf(qid.toString()))
            }
            if (missingTracks.isNotEmpty()) {
                var nextPos = 0
                db.rawQuery("SELECT COALESCE(MAX(position), -1) FROM play_queue WHERE queue_tier = 1", null).use { c ->
                    if (c.moveToFirst()) nextPos = c.getInt(0) + 1
                }
                val stmt = db.compileStatement(
                    "INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at, queue_tier) VALUES (?, ?, ?, 0, ?, 1)"
                )
                for (i in missingTracks.indices) {
                    stmt.clearBindings()
                    stmt.bindString(1, missingTracks[i].id)
                    stmt.bindLong(2, (nextPos + i).toLong())
                    stmt.bindString(3, playlistId)
                    stmt.bindLong(4, now + i)
                    stmt.executeInsert()
                }
            }
            // Re-compact SYSTEM positions cleanly (0..N-1)
            val orderedIds = mutableListOf<Long>()
            db.rawQuery("SELECT id FROM play_queue WHERE queue_tier = 1 ORDER BY position ASC, id ASC", null).use { c ->
                while (c.moveToNext()) orderedIds.add(c.getLong(0))
            }
            val posStmt = db.compileStatement("UPDATE play_queue SET position = ? WHERE id = ?")
            for (i in orderedIds.indices) {
                posStmt.clearBindings()
                posStmt.bindLong(1, i.toLong())
                posStmt.bindLong(2, orderedIds[i])
                posStmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return totalChanges
    }

    /**
     * Standardized "Play Now" queue behavior:
     * - Plays [track] immediately and pushes the previously playing track (A) to be the VERY NEXT
     *   upcoming item, keeping all other tracks in their exact relative order.
     * - Case 1 ([track] not in active tier): inserts right BEFORE A -> [..., X(cur), A, B, C, D...].
     * - Case 2 ([track] already in active tier): lifts ONE matching occurrence (nearest upcoming first)
     *   right BEFORE A -> [..., C(cur), A, B, D...] without leaving an old copy behind (while still
     *   preserving any extra intentional duplicates).
     */
    fun playNowSmart(track: Track, sourcePlaylistId: String? = null): Pair<Long, QueueTier> {
        upsertTrack(track)
        val allQ = getQueue()
        val current = allQ.firstOrNull { it.isCurrent }

        if (allQ.isEmpty()) {
            replaceSystemQueue(listOf(track), 0, sourcePlaylistId, makeCurrent = true, clearDismissed = false)
            val createdId = getQueue().firstOrNull()?.queueId ?: -1L
            return createdId to QueueTier.SYSTEM
        }

        if (current != null && current.track.id == track.id) {
            return current.queueId to current.tier
        }

        val targetTier = current?.tier ?: if (allQ.any { it.tier == QueueTier.USER }) QueueTier.USER else QueueTier.SYSTEM
        val tierItems = allQ.filter { it.tier == targetTier }
        val curIdx = tierItems.indexOfFirst { it.isCurrent }

        val existingItem: QueueItem? = if (curIdx >= 0) {
            tierItems.drop(curIdx + 1).firstOrNull { it.track.id == track.id }
                ?: tierItems.take(curIdx).lastOrNull { it.track.id == track.id }
        } else {
            tierItems.firstOrNull { it.track.id == track.id }
        }

        val db = writableDatabase
        var resultQueueId = -1L
        db.beginTransaction()
        try {
            val curPos = if (curIdx >= 0) tierItems[curIdx].queuePosition else (tierItems.firstOrNull()?.queuePosition ?: 0)
            if (existingItem != null) {
                val oldPos = existingItem.queuePosition
                if (oldPos > curPos) {
                    // C was after A: shift [curPos .. oldPos-1] right by +1, place C at curPos (right before A!)
                    db.execSQL(
                        "UPDATE play_queue SET position = position + 1 WHERE queue_tier = ? AND position >= ? AND position < ?",
                        arrayOf(targetTier.dbValue, curPos, oldPos)
                    )
                    db.execSQL("UPDATE play_queue SET is_current = 0")
                    db.execSQL(
                        "UPDATE play_queue SET position = ?, is_current = 1 WHERE id = ?",
                        arrayOf<Any>(curPos, existingItem.queueId)
                    )
                } else if (oldPos < curPos) {
                    // C was before A: shift [oldPos+1 .. curPos-1] left by -1, place C at curPos - 1 (immediately before A!)
                    db.execSQL(
                        "UPDATE play_queue SET position = position - 1 WHERE queue_tier = ? AND position > ? AND position < ?",
                        arrayOf(targetTier.dbValue, oldPos, curPos)
                    )
                    db.execSQL("UPDATE play_queue SET is_current = 0")
                    db.execSQL(
                        "UPDATE play_queue SET position = ?, is_current = 1 WHERE id = ?",
                        arrayOf<Any>(curPos - 1, existingItem.queueId)
                    )
                } else {
                    db.execSQL("UPDATE play_queue SET is_current = 0")
                    db.execSQL("UPDATE play_queue SET is_current = 1 WHERE id = ?", arrayOf<Any>(existingItem.queueId))
                }
                resultQueueId = existingItem.queueId
            } else {
                // Brand-new track X not in tier: insert right at curPos (BEFORE A), pushing A to curPos + 1!
                db.execSQL(
                    "UPDATE play_queue SET position = position + 1 WHERE queue_tier = ? AND position >= ?",
                    arrayOf(targetTier.dbValue, curPos)
                )
                db.execSQL("UPDATE play_queue SET is_current = 0")
                val cv = ContentValues().apply {
                    put("track_id", track.id)
                    put("position", curPos)
                    put("source_playlist_id", sourcePlaylistId)
                    put("is_current", 1)
                    put("added_at", System.currentTimeMillis())
                    put("queue_tier", targetTier.dbValue)
                }
                resultQueueId = db.insert("play_queue", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return resultQueueId to targetTier
    }

    /**
     * Promotes a specific tapped [queueId] inside QueueView to play immediately right BEFORE the
     * previously playing track in the same tier (pushing A to upcoming index 0 and preserving relative order).
     */
    fun promoteExistingQueueItemToPlayNow(queueId: Long): QueueItem? {
        val allQ = getQueue()
        val target = allQ.firstOrNull { it.queueId == queueId } ?: return null
        val current = allQ.firstOrNull { it.isCurrent }
        if (target.isCurrent) return target
        if (current == null || current.tier != target.tier) {
            setCurrentQueueId(target.queueId)
            return target.copy(isCurrent = true)
        }

        val curPos = current.queuePosition
        val oldPos = target.queuePosition
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (oldPos > curPos) {
                db.execSQL(
                    "UPDATE play_queue SET position = position + 1 WHERE queue_tier = ? AND position >= ? AND position < ?",
                    arrayOf(target.tier.dbValue, curPos, oldPos)
                )
                db.execSQL("UPDATE play_queue SET is_current = 0")
                db.execSQL(
                    "UPDATE play_queue SET position = ?, is_current = 1 WHERE id = ?",
                    arrayOf<Any>(curPos, target.queueId)
                )
            } else if (oldPos < curPos) {
                db.execSQL(
                    "UPDATE play_queue SET position = position - 1 WHERE queue_tier = ? AND position > ? AND position < ?",
                    arrayOf(target.tier.dbValue, oldPos, curPos)
                )
                db.execSQL("UPDATE play_queue SET is_current = 0")
                db.execSQL(
                    "UPDATE play_queue SET position = ?, is_current = 1 WHERE id = ?",
                    arrayOf<Any>(curPos - 1, target.queueId)
                )
            } else {
                db.execSQL("UPDATE play_queue SET is_current = 0")
                db.execSQL("UPDATE play_queue SET is_current = 1 WHERE id = ?", arrayOf<Any>(target.queueId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return getQueue().firstOrNull { it.queueId == queueId }
    }

    fun playNow(track: Track, sourcePlaylistId: String? = null) {
        playNowSmart(track, sourcePlaylistId)
    }

    /**
     * Adds track via "Phát ngay sau bài đang phát" into HIGH-PRIORITY USER QUEUE (tier 0).
     * - If currently playing inside USER queue: inserts immediately after current USER item.
     * - If currently playing inside SYSTEM queue (or USER queue was empty): creates/prepends at position 0 of USER queue
     *   so it plays immediately after the current SYSTEM track finishes.
     */
    fun enqueueUserPlayNext(track: Track, sourcePlaylistId: String? = null): Long {
        upsertTrack(track)
        val allQ = getQueue()
        val current = allQ.firstOrNull { it.isCurrent }
        val db = writableDatabase
        var insertedId = -1L
        db.beginTransaction()
        try {
            val insertPos = if (current?.tier == QueueTier.USER) current.queuePosition + 1 else 0
            db.execSQL(
                "UPDATE play_queue SET position = position + 1 WHERE queue_tier = 0 AND position >= ?",
                arrayOf(insertPos)
            )
            val cv = ContentValues().apply {
                put("track_id", track.id)
                put("position", insertPos)
                put("source_playlist_id", sourcePlaylistId)
                put("is_current", if (current == null) 1 else 0)
                put("added_at", System.currentTimeMillis())
                put("queue_tier", QueueTier.USER.dbValue)
            }
            insertedId = db.insert("play_queue", null, cv)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return insertedId
    }

    /**
     * Adds track via "Thêm vào cuối hàng đợi" to the end of HIGH-PRIORITY USER QUEUE (tier 0).
     * Automatically initializes USER queue if it was empty.
     */
    fun enqueueUserAddToEnd(track: Track, sourcePlaylistId: String? = null): Long {
        upsertTrack(track)
        val allQ = getQueue()
        val hasCurrent = allQ.any { it.isCurrent }
        val userItems = allQ.filter { it.tier == QueueTier.USER }
        val nextPos = (userItems.maxOfOrNull { it.queuePosition } ?: -1) + 1
        val cv = ContentValues().apply {
            put("track_id", track.id)
            put("position", nextPos)
            put("source_playlist_id", sourcePlaylistId)
            put("is_current", if (hasCurrent) 0 else 1)
            put("added_at", System.currentTimeMillis())
            put("queue_tier", QueueTier.USER.dbValue)
        }
        return writableDatabase.insert("play_queue", null, cv)
    }

    fun playNext(track: Track, sourcePlaylistId: String? = null) {
        enqueueUserPlayNext(track, sourcePlaylistId)
    }

    fun addToEnd(track: Track, sourcePlaylistId: String? = null) {
        enqueueUserAddToEnd(track, sourcePlaylistId)
    }

    fun setCurrentQueueId(queueId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE play_queue SET is_current = 0")
            db.execSQL("UPDATE play_queue SET is_current = 1 WHERE id = ?", arrayOf(queueId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun removeQueueItem(queueId: Long): QueueItem? {
        val target = getQueue().firstOrNull { it.queueId == queueId }
        writableDatabase.delete("play_queue", "id = ?", arrayOf(queueId.toString()))
        if (target != null && target.tier == QueueTier.SYSTEM) {
            val linkedPl = getSystemQueuePlaylistId()
            if (linkedPl != null && target.sourcePlaylistId == linkedPl) {
                val dismissed = getSystemDismissedTrackIds()
                dismissed.add(target.track.id)
                saveSystemDismissedTrackIds(dismissed)
            }
        }
        return target
    }

    fun moveQueueItemInTier(tier: QueueTier, fromIdx: Int, toIdx: Int) {
        val q = getQueueByTier(tier).toMutableList()
        if (fromIdx !in q.indices || toIdx !in q.indices || fromIdx == toIdx) return
        val moved = q.removeAt(fromIdx)
        q.add(toIdx, moved)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement("UPDATE play_queue SET position = ? WHERE id = ?")
            for (i in q.indices) {
                stmt.clearBindings()
                stmt.bindLong(1, i.toLong())
                stmt.bindLong(2, q[i].queueId)
                stmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun moveQueueItemToTopInTier(tier: QueueTier, queueId: Long): QueueItem? {
        val currentList = getQueueByTier(tier)
        val target = currentList.firstOrNull { it.queueId == queueId } ?: return null
        val reordered = TwoTierQueuePlanner.reorderMoveToTopOfTier(currentList, queueId)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement("UPDATE play_queue SET position = ? WHERE id = ?")
            for (item in reordered) {
                stmt.clearBindings()
                stmt.bindLong(1, item.queuePosition.toLong())
                stmt.bindLong(2, item.queueId)
                stmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return reordered.firstOrNull { it.queueId == queueId } ?: target
    }

    fun moveQueueItem(fromIdx: Int, toIdx: Int) {
        moveQueueItemInTier(QueueTier.SYSTEM, fromIdx, toIdx)
    }

    fun clearUserQueue() {
        writableDatabase.execSQL("DELETE FROM play_queue WHERE queue_tier = 0")
    }

    fun clearSystemQueue() {
        writableDatabase.execSQL("DELETE FROM play_queue WHERE queue_tier = 1")
        setSetting("system_queue_playlist_id", "")
        setSetting("system_queue_dismissed_ids", "")
    }

    fun clearQueue() {
        writableDatabase.execSQL("DELETE FROM play_queue")
        setSetting("system_queue_playlist_id", "")
        setSetting("system_queue_dismissed_ids", "")
    }

    // --- History, Accounts, Settings ---

    fun logPlayStart(trackId: String, durationSec: Int): Long {
        val cv = ContentValues().apply {
            put("track_id", trackId)
            put("played_at", System.currentTimeMillis())
            put("watched_sec", 0)
            put("duration_sec", durationSec)
            put("completed", 0)
            put("yt_synced", 0)
        }
        return writableDatabase.insert("play_history", null, cv)
    }

    fun updateHistorySync(historyId: Long, watchedSec: Int, durationSec: Int, completed: Boolean, ytSynced: Boolean, detail: String?) {
        writableDatabase.execSQL(
            """
            UPDATE play_history SET
                watched_sec = MAX(watched_sec, ?),
                duration_sec = CASE WHEN ? > 0 THEN ? ELSE duration_sec END,
                completed = MAX(completed, ?),
                yt_synced = MAX(yt_synced, ?),
                yt_sync_detail = COALESCE(?, yt_sync_detail)
            WHERE id = ?
            """.trimIndent(),
            arrayOf<Any?>(watchedSec, durationSec, durationSec, if (completed) 1 else 0, if (ytSynced) 1 else 0, detail, historyId)
        )
    }

    fun getRecentHistory(limit: Int = 60): List<PlayHistoryEntry> {
        val sql = """
            SELECT h.*, t.title, t.artist, t.thumbnail_url, t.youtube_video_id, t.user_play_count
            FROM play_history h
            JOIN tracks t ON t.id = h.track_id
            ORDER BY h.played_at DESC, h.id DESC
            LIMIT ?
        """.trimIndent()
        val out = mutableListOf<PlayHistoryEntry>()
        readableDatabase.rawQuery(sql, arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                out.add(
                    PlayHistoryEntry(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        trackId = c.getString(c.getColumnIndexOrThrow("track_id")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        artist = c.getString(c.getColumnIndexOrThrow("artist")),
                        thumbnailUrl = c.getString(c.getColumnIndexOrThrow("thumbnail_url")),
                        youtubeVideoId = c.getString(c.getColumnIndexOrThrow("youtube_video_id")),
                        userPlayCount = c.getInt(c.getColumnIndexOrThrow("user_play_count")),
                        playedAt = c.getLong(c.getColumnIndexOrThrow("played_at")),
                        watchedSec = c.getInt(c.getColumnIndexOrThrow("watched_sec")),
                        durationSec = c.getInt(c.getColumnIndexOrThrow("duration_sec")),
                        completed = c.getInt(c.getColumnIndexOrThrow("completed")) == 1,
                        ytSynced = c.getInt(c.getColumnIndexOrThrow("yt_synced")) == 1,
                        ytSyncDetail = c.getString(c.getColumnIndexOrThrow("yt_sync_detail"))
                    )
                )
            }
        }
        return out
    }

    fun saveAccount(platform: String, displayName: String?, avatarUrl: String?, cookie: String?, accessToken: String?) {
        val cv = ContentValues().apply {
            put("platform", platform)
            put("display_name", displayName ?: platform.uppercase())
            put("avatar_url", avatarUrl)
            put("cookie", cookie)
            put("access_token", accessToken)
            put("status", "connected")
            put("connected_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("platform_accounts", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun disconnectAccount(platform: String) {
        writableDatabase.delete("platform_accounts", "platform = ?", arrayOf(platform))
    }

    fun listAccounts(): List<AccountSession> {
        val map = mutableMapOf<String, AccountSession>()
        readableDatabase.rawQuery("SELECT * FROM platform_accounts", null).use { c ->
            while (c.moveToNext()) {
                val p = c.getString(c.getColumnIndexOrThrow("platform"))
                map[p] = AccountSession(
                    platform = p,
                    displayName = c.getString(c.getColumnIndexOrThrow("display_name")),
                    avatarUrl = c.getString(c.getColumnIndexOrThrow("avatar_url")),
                    status = c.getString(c.getColumnIndexOrThrow("status")),
                    connectedAt = c.getLong(c.getColumnIndexOrThrow("connected_at")),
                    cookie = c.getString(c.getColumnIndexOrThrow("cookie")),
                    accessToken = c.getString(c.getColumnIndexOrThrow("access_token"))
                )
            }
        }
        return listOf("youtube", "spotify", "zingmp3", "nct").map { p ->
            map[p] ?: AccountSession(p, null, null, "disconnected", 0L)
        }
    }

    fun getAccount(platform: String): AccountSession? = listAccounts().firstOrNull { it.platform == platform && it.status == "connected" }

    fun getSetting(key: String, defaultValue: String = ""): String {
        readableDatabase.rawQuery("SELECT value FROM app_settings WHERE key = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else defaultValue
        }
    }

    fun setSetting(key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        writableDatabase.insertWithOnConflict("app_settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun exportSyncJson(): JSONObject {
        val playlistsArr = JSONArray()
        for (p in listPlaylists()) {
            playlistsArr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("description", p.description)
                put("cover_url", p.coverUrl ?: "")
                put("source_type", p.sourceType)
                put("source_url", p.sourceUrl ?: "")
            })
        }
        val tracksArr = JSONArray()
        readableDatabase.rawQuery("SELECT * FROM tracks", null).use { c ->
            while (c.moveToNext()) {
                val t = cursorToTrack(c)
                tracksArr.put(JSONObject().apply {
                    put("id", t.id)
                    put("source", t.source)
                    put("source_id", t.sourceId)
                    put("youtube_video_id", t.youtubeVideoId ?: "")
                    put("title", t.title)
                    put("artist", t.artist)
                    put("thumbnail_url", t.thumbnailUrl ?: "")
                    put("duration_sec", t.durationSec)
                    put("view_count", t.viewCount)
                    put("published_at", t.publishedAt ?: "")
                    put("published_ts", t.publishedTs)
                })
            }
        }
        val ptArr = JSONArray()
        readableDatabase.rawQuery("SELECT playlist_id, track_id FROM playlist_tracks ORDER BY playlist_id, position ASC", null).use { c ->
            while (c.moveToNext()) {
                ptArr.put(JSONObject().apply {
                    put("playlist_id", c.getString(0))
                    put("track_id", c.getString(1))
                })
            }
        }
        val mergedSourcesArr = JSONArray()
        readableDatabase.rawQuery("SELECT playlist_id, source_url, source_title, source_type FROM playlist_merged_sources ORDER BY playlist_id, added_at ASC", null).use { c ->
            while (c.moveToNext()) {
                mergedSourcesArr.put(JSONObject().apply {
                    put("playlist_id", c.getString(0))
                    put("source_url", c.getString(1))
                    put("source_title", c.getString(2) ?: "")
                    put("source_type", c.getString(3) ?: "youtube")
                })
            }
        }
        val yt = getAccount("youtube")
        return JSONObject().apply {
            put("playlists", playlistsArr)
            put("tracks", tracksArr)
            put("playlistTracks", ptArr)
            put("playlistMergedSources", mergedSourcesArr)
            put("youtubeCookie", yt?.cookie ?: JSONObject.NULL)
            put("youtubeDisplayName", yt?.displayName ?: JSONObject.NULL)
        }
    }

    private fun cursorToTrack(c: Cursor): Track {
        val posIdx = c.getColumnIndex("playlist_position")
        val addedIdx = c.getColumnIndex("playlist_added_at")
        return Track(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            source = c.getString(c.getColumnIndexOrThrow("source")),
            sourceId = c.getString(c.getColumnIndexOrThrow("source_id")),
            youtubeVideoId = c.getString(c.getColumnIndexOrThrow("youtube_video_id")),
            title = c.getString(c.getColumnIndexOrThrow("title")),
            artist = c.getString(c.getColumnIndexOrThrow("artist")),
            channelId = c.getString(c.getColumnIndexOrThrow("channel_id")),
            thumbnailUrl = c.getString(c.getColumnIndexOrThrow("thumbnail_url")),
            durationSec = c.getInt(c.getColumnIndexOrThrow("duration_sec")),
            viewCount = c.getLong(c.getColumnIndexOrThrow("view_count")),
            publishedAt = c.getString(c.getColumnIndexOrThrow("published_at")),
            publishedTs = c.getLong(c.getColumnIndexOrThrow("published_ts")),
            userPlayCount = c.getInt(c.getColumnIndexOrThrow("user_play_count")),
            lastPlayedAt = c.getLong(c.getColumnIndexOrThrow("last_played_at")),
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            playlistPosition = if (posIdx >= 0) c.getInt(posIdx) else 0,
            playlistAddedAt = if (addedIdx >= 0) c.getLong(addedIdx) else 0L
        )
    }

    private fun cursorToPlaylist(c: Cursor): Playlist {
        val msIdx = c.getColumnIndex("merged_source_count")
        return Playlist(
            id = c.getString(c.getColumnIndexOrThrow("id")),
            name = c.getString(c.getColumnIndexOrThrow("name")),
            description = c.getString(c.getColumnIndexOrThrow("description")) ?: "",
            coverUrl = c.getString(c.getColumnIndexOrThrow("cover_url")),
            sourceType = c.getString(c.getColumnIndexOrThrow("source_type")) ?: "custom",
            sourceUrl = c.getString(c.getColumnIndexOrThrow("source_url")),
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
            trackCount = c.getInt(c.getColumnIndexOrThrow("track_count")),
            totalDurationSec = c.getLong(c.getColumnIndexOrThrow("total_duration_sec")),
            unplayedCount = c.getInt(c.getColumnIndexOrThrow("unplayed_count")),
            effectiveCoverUrl = c.getString(c.getColumnIndexOrThrow("effective_cover_url")),
            mergedSourceCount = if (msIdx >= 0) c.getInt(msIdx) else 0
        )
    }
}
