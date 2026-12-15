import crypto from 'node:crypto';
import { runInTransaction } from './Database.js';

const SORT_COLUMN_MAP = Object.freeze({
  position: { col: 'pt.position', zerosLast: false },
  added_at: { col: 'pt.added_at', zerosLast: false },
  published_ts: { col: 't.published_ts', zerosLast: true },
  view_count: { col: 't.view_count', zerosLast: true },
  user_play_count: { col: 't.user_play_count', zerosLast: false },
  title: { col: 't.title COLLATE NOCASE', zerosLast: false },
  artist: { col: 't.artist COLLATE NOCASE', zerosLast: false },
  duration_sec: { col: 't.duration_sec', zerosLast: true },
  last_played_at: { col: 't.last_played_at', zerosLast: true }
});

export function canonicalizeSourceUrl(rawUrl) {
  const trimmed = String(rawUrl || '').trim();
  if (!trimmed) return '';
  const listMatch = trimmed.match(/[?&]list=([A-Za-z0-9_-]+)/);
  if (listMatch && /youtube\.com|youtu\.be/i.test(trimmed)) {
    const cleanId = listMatch[1].replace(/^VL/, '').trim();
    if (cleanId) return `https://www.youtube.com/playlist?list=${cleanId}`;
  }
  return trimmed;
}

function buildOrderBy(sortBy, sortDir) {
  const spec = SORT_COLUMN_MAP[sortBy] || SORT_COLUMN_MAP.position;
  const direction = String(sortDir).toLowerCase() === 'desc' ? 'DESC' : 'ASC';
  if (spec.zerosLast) {
    return `CASE WHEN ${spec.col} > 0 THEN 0 ELSE 1 END ASC, ${spec.col} ${direction}, pt.position ${direction}, pt.id ${direction}`;
  }
  return `${spec.col} ${direction}, pt.position ${direction}, pt.id ${direction}`;
}

export class PlaylistModel {
  constructor(db) {
    this.db = db;
  }

  listPlaylists() {
    return this.db.prepare(`
      SELECT
        p.*,
        COUNT(pt.id) AS track_count,
        COALESCE(SUM(t.duration_sec), 0) AS total_duration_sec,
        COALESCE(SUM(CASE WHEN t.user_play_count = 0 THEN 1 ELSE 0 END), 0) AS unplayed_count,
        COALESCE(
          NULLIF(p.cover_url, ''),
          (
            SELECT t2.thumbnail_url
            FROM playlist_tracks pt2
            JOIN tracks t2 ON t2.id = pt2.track_id
            WHERE pt2.playlist_id = p.id AND t2.thumbnail_url IS NOT NULL AND t2.thumbnail_url != ''
            ORDER BY pt2.position ASC
            LIMIT 1
          )
        ) AS effective_cover_url,
        (SELECT COUNT(*) FROM playlist_merged_sources pms WHERE pms.playlist_id = p.id) AS merged_source_count
      FROM playlists p
      LEFT JOIN playlist_tracks pt ON pt.playlist_id = p.id
      LEFT JOIN tracks t ON t.id = pt.track_id
      GROUP BY p.id
      ORDER BY p.updated_at DESC, p.created_at DESC
    `).all();
  }

  getById(id) {
    return this.db.prepare(`
      SELECT
        p.*,
        COUNT(pt.id) AS track_count,
        COALESCE(SUM(t.duration_sec), 0) AS total_duration_sec,
        COALESCE(SUM(CASE WHEN t.user_play_count = 0 THEN 1 ELSE 0 END), 0) AS unplayed_count,
        COALESCE(
          NULLIF(p.cover_url, ''),
          (
            SELECT t2.thumbnail_url
            FROM playlist_tracks pt2
            JOIN tracks t2 ON t2.id = pt2.track_id
            WHERE pt2.playlist_id = p.id AND t2.thumbnail_url IS NOT NULL AND t2.thumbnail_url != ''
            ORDER BY pt2.position ASC
            LIMIT 1
          )
        ) AS effective_cover_url,
        (SELECT COUNT(*) FROM playlist_merged_sources pms WHERE pms.playlist_id = p.id) AS merged_source_count
      FROM playlists p
      LEFT JOIN playlist_tracks pt ON pt.playlist_id = p.id
      LEFT JOIN tracks t ON t.id = pt.track_id
      WHERE p.id = ?
      GROUP BY p.id
    `).get(id) || null;
  }

  create({ id, name, description = '', cover_url = null, source_type = 'custom', source_url = null }) {
    const now = Date.now();
    const playlistId = id || `pl_${crypto.randomUUID()}`;
    const cleanName = String(name || 'Playlist mới').trim();
    const canonicalUrl = source_url ? canonicalizeSourceUrl(source_url) : null;
    this.db.prepare(`
      INSERT INTO playlists (id, name, description, cover_url, source_type, source_url, created_at, updated_at)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?)
    `).run(playlistId, cleanName, String(description || ''), cover_url, source_type, canonicalUrl, now, now);
    if (canonicalUrl) {
      this.recordMergedSources(playlistId, [{ source_url: canonicalUrl, source_title: cleanName, source_type }]);
    }
    return this.getById(playlistId);
  }

  update(id, { name, description, cover_url }) {
    const existing = this.getById(id);
    if (!existing) return null;
    const now = Date.now();
    this.db.prepare(`
      UPDATE playlists
      SET name = ?, description = ?, cover_url = ?, updated_at = ?
      WHERE id = ?
    `).run(
      name !== undefined ? String(name).trim() : existing.name,
      description !== undefined ? String(description) : existing.description,
      cover_url !== undefined ? cover_url : existing.cover_url,
      now,
      id
    );
    return this.getById(id);
  }

  delete(id) {
    const info = this.db.prepare('DELETE FROM playlists WHERE id = ?').run(id);
    return info.changes > 0;
  }

  findBySourceUrl(sourceUrl) {
    if (!sourceUrl) return null;
    const row = this.db.prepare('SELECT id FROM playlists WHERE source_url = ? LIMIT 1').get(sourceUrl);
    return row ? this.getById(row.id) : null;
  }

  findByYouTubeListId(listId) {
    if (!listId) return null;
    const cleanId = String(listId).replace(/^VL/, '').trim();
    const row = this.db.prepare(`
      SELECT id FROM playlists
      WHERE source_url LIKE ? OR source_url LIKE ?
      ORDER BY updated_at DESC
      LIMIT 1
    `).get(`%list=${cleanId}`, `%list=${cleanId}&%`);
    return row ? this.getById(row.id) : null;
  }

  listPlaylistsWithSourceUrl() {
    return this.db.prepare(`
      SELECT DISTINCT p.*
      FROM playlists p
      LEFT JOIN playlist_merged_sources pms ON pms.playlist_id = p.id
      WHERE (p.source_url IS NOT NULL AND TRIM(p.source_url) != '')
         OR pms.id IS NOT NULL
      ORDER BY p.updated_at DESC, p.created_at DESC
    `).all();
  }

  getPlaylistIdsContainingTrack(trackId) {
    const id = String(trackId || '').trim();
    if (!id) return [];
    let ytId = '';
    if (id.startsWith('yt:')) ytId = id.slice(3);
    else if (id.startsWith('youtube:')) ytId = id.slice('youtube:'.length);
    if (!ytId) {
      const tRow = this.db.prepare('SELECT youtube_video_id FROM tracks WHERE id = ?').get(id);
      ytId = String(tRow?.youtube_video_id || '').trim();
    }
    if (ytId) {
      return this.db.prepare(`
        SELECT DISTINCT pt.playlist_id
        FROM playlist_tracks pt
        LEFT JOIN tracks t ON t.id = pt.track_id
        WHERE pt.track_id = ? OR t.youtube_video_id = ?
      `).all(id, ytId).map((r) => r.playlist_id);
    }
    return this.db.prepare('SELECT playlist_id FROM playlist_tracks WHERE track_id = ?')
      .all(id)
      .map((r) => r.playlist_id);
  }

  removeSyncSource(playlistId, sourceUrl) {
    const raw = String(sourceUrl || '').trim();
    const canonical = canonicalizeSourceUrl(raw);
    this.db.prepare('DELETE FROM playlist_merged_sources WHERE playlist_id = ? AND (source_url = ? OR source_url = ?)')
      .run(playlistId, raw, canonical);
    this.db.prepare('UPDATE playlists SET source_url = NULL WHERE id = ? AND (source_url = ? OR source_url = ?)')
      .run(playlistId, raw, canonical);
  }

  getExcludedTrackIds(playlistId) {
    const rows = this.db.prepare('SELECT track_id FROM playlist_excluded_tracks WHERE playlist_id = ?').all(playlistId);
    return new Set(rows.map((r) => r.track_id));
  }

  addTracksToPlaylist(playlistId, trackIds, { addedAt, respectExclusions = false } = {}) {
    if (!Array.isArray(trackIds) || trackIds.length === 0) return 0;
    const excluded = respectExclusions ? this.getExcludedTrackIds(playlistId) : new Set();
    const eligible = excluded.size > 0 ? trackIds.filter((tid) => !excluded.has(tid)) : trackIds;
    if (eligible.length === 0) return 0;

    const baseTime = addedAt ?? Date.now();
    return runInTransaction(this.db, () => {
      const maxRow = this.db.prepare(`
        SELECT COALESCE(MAX(position), -1) AS max_pos, COALESCE(MAX(added_at), 0) AS max_added_at
        FROM playlist_tracks
        WHERE playlist_id = ?
      `).get(playlistId);
      let nextPos = (maxRow?.max_pos ?? -1) + 1;
      let nextAddedAt = Math.max(baseTime, (maxRow?.max_added_at ?? 0) + 1);
      const insertStmt = this.db.prepare(`
        INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at)
        VALUES (?, ?, ?, ?)
      `);
      const clearExclusionStmt = !respectExclusions
        ? this.db.prepare('DELETE FROM playlist_excluded_tracks WHERE playlist_id = ? AND track_id = ?')
        : null;

      let inserted = 0;
      for (let i = 0; i < eligible.length; i++) {
        if (clearExclusionStmt) {
          clearExclusionStmt.run(playlistId, eligible[i]);
        }
        const res = insertStmt.run(playlistId, eligible[i], nextPos, nextAddedAt);
        if (res.changes > 0) {
          nextPos++;
          nextAddedAt++;
          inserted++;
        }
      }
      if (inserted > 0) {
        this.db.prepare('UPDATE playlists SET updated_at = ? WHERE id = ?').run(Date.now(), playlistId);
      }
      return inserted;
    });
  }

  removeTrackFromPlaylist(playlistId, trackId) {
    return runInTransaction(this.db, () => {
      const now = Date.now();
      const res = this.db.prepare('DELETE FROM playlist_tracks WHERE playlist_id = ? AND track_id = ?').run(playlistId, trackId);
      if (res.changes > 0) {
        this.db.prepare(`
          INSERT OR REPLACE INTO playlist_excluded_tracks (playlist_id, track_id, excluded_at)
          VALUES (?, ?, ?)
        `).run(playlistId, trackId, now);
        this.db.prepare('UPDATE playlists SET updated_at = ? WHERE id = ?').run(now, playlistId);
      }
      return res.changes > 0;
    });
  }

  getTracks(playlistId, { sortBy = 'position', sortDir = 'asc', search = '', page = 1, limit = 100 } = {}) {
    const orderBy = buildOrderBy(sortBy, sortDir);
    const direction = String(sortDir).toLowerCase() === 'desc' ? 'DESC' : 'ASC';
    const safePage = Math.max(1, Math.floor(Number(page) || 1));
    const safeLimit = Math.max(1, Math.min(5000, Math.floor(Number(limit) || 100)));
    const offset = (safePage - 1) * safeLimit;
    const trimmedSearch = String(search || '').trim();

    let whereSql = 'WHERE pt.playlist_id = ?';
    const params = [playlistId];
    if (trimmedSearch) {
      whereSql += ' AND (t.title LIKE ? COLLATE NOCASE OR t.artist LIKE ? COLLATE NOCASE)';
      const likeVal = `%${trimmedSearch}%`;
      params.push(likeVal, likeVal);
    }

    const totalRow = this.db.prepare(`
      SELECT COUNT(*) AS total
      FROM playlist_tracks pt
      JOIN tracks t ON t.id = pt.track_id
      ${whereSql}
    `).get(...params);
    const total = totalRow ? totalRow.total : 0;

    const items = this.db.prepare(`
      SELECT
        t.*,
        pt.position AS playlist_position,
        pt.added_at AS playlist_added_at
      FROM playlist_tracks pt
      JOIN tracks t ON t.id = pt.track_id
      ${whereSql}
      ORDER BY ${orderBy}
      LIMIT ? OFFSET ?
    `).all(...params, safeLimit, offset);

    return {
      items,
      total,
      page: safePage,
      limit: safeLimit,
      totalPages: Math.max(1, Math.ceil(total / safeLimit)),
      sortBy: SORT_COLUMN_MAP[sortBy] ? sortBy : 'position',
      sortDir: direction.toLowerCase()
    };
  }

  getAllTrackIdsOrdered(playlistId, { sortBy = 'position', sortDir = 'asc' } = {}) {
    const orderBy = buildOrderBy(sortBy, sortDir);
    return this.db.prepare(`
      SELECT t.id AS track_id
      FROM playlist_tracks pt
      JOIN tracks t ON t.id = pt.track_id
      WHERE pt.playlist_id = ?
      ORDER BY ${orderBy}
    `).all(playlistId).map((r) => r.track_id);
  }

  getTracksMissingMetadata(playlistId, limit = 80) {
    return this.db.prepare(`
      SELECT t.*
      FROM playlist_tracks pt
      JOIN tracks t ON t.id = pt.track_id
      WHERE pt.playlist_id = ?
        AND t.youtube_video_id IS NOT NULL
        AND TRIM(t.youtube_video_id) != ''
        AND (t.view_count = 0 OR t.published_ts = 0)
      ORDER BY pt.position ASC
      LIMIT ?
    `).all(playlistId, Math.max(1, Math.min(300, Number(limit) || 80)));
  }

  getAllTrackShuffleMeta(playlistId) {
    return this.db.prepare(`
      SELECT
        pt.track_id,
        pt.position,
        pt.added_at,
        t.user_play_count,
        t.last_played_at
      FROM playlist_tracks pt
      JOIN tracks t ON t.id = pt.track_id
      WHERE pt.playlist_id = ?
      ORDER BY pt.position ASC
    `).all(playlistId);
  }

  getMergedSources(playlistId) {
    return this.db.prepare(`
      SELECT source_url, source_title, source_type
      FROM playlist_merged_sources
      WHERE playlist_id = ?
      ORDER BY added_at ASC, id ASC
    `).all(playlistId);
  }

  getAllSyncSources(playlistId) {
    const out = [];
    const seen = new Set();
    const addUnique = (src) => {
      const url = String(src?.source_url || '').trim();
      if (!url) return;
      const listMatch = url.match(/[?&]list=([A-Za-z0-9_-]+)/);
      const key = listMatch ? `yt:list:${listMatch[1].replace(/^VL/, '')}` : url;
      if (seen.has(key)) return;
      seen.add(key);
      out.push({
        source_url: url,
        source_title: String(src?.source_title || ''),
        source_type: String(src?.source_type || 'youtube')
      });
    };

    const pl = this.db.prepare('SELECT name, source_type, source_url FROM playlists WHERE id = ?').get(playlistId);
    if (pl?.source_url) {
      addUnique({ source_url: pl.source_url, source_title: pl.name || '', source_type: pl.source_type || 'youtube' });
    }
    for (const row of this.getMergedSources(playlistId)) {
      addUnique(row);
    }
    return out;
  }

  findByMergedYouTubeListId(listId) {
    if (!listId) return null;
    const cleanId = String(listId).replace(/^VL/, '').trim();
    const row = this.db.prepare(`
      SELECT playlist_id FROM playlist_merged_sources
      WHERE source_url LIKE ? OR source_url LIKE ?
      ORDER BY added_at DESC
      LIMIT 1
    `).get(`%list=${cleanId}`, `%list=${cleanId}&%`);
    return row ? this.getById(row.playlist_id) : null;
  }

  recordMergedSources(destId, sources) {
    if (!Array.isArray(sources) || sources.length === 0) return;
    const existingKeys = new Set(
      this.getMergedSources(destId).map((s) => {
        const u = canonicalizeSourceUrl(s.source_url);
        const m = u.match(/[?&]list=([A-Za-z0-9_-]+)/);
        return m ? `yt:list:${m[1].replace(/^VL/, '')}` : u;
      })
    );
    const stmt = this.db.prepare(`
      INSERT OR IGNORE INTO playlist_merged_sources (playlist_id, source_url, source_title, source_type, added_at)
      VALUES (?, ?, ?, ?, ?)
    `);
    const now = Date.now();
    let offset = 0;
    for (let i = 0; i < sources.length; i++) {
      const s = sources[i];
      const url = canonicalizeSourceUrl(s?.source_url || '');
      if (!url) continue;
      const m = url.match(/[?&]list=([A-Za-z0-9_-]+)/);
      const dedupeKey = m ? `yt:list:${m[1].replace(/^VL/, '')}` : url;
      if (existingKeys.has(dedupeKey)) continue;
      existingKeys.add(dedupeKey);
      stmt.run(destId, url, String(s?.source_title || ''), String(s?.source_type || 'youtube'), now + offset++);
    }
  }

  mergePlaylists({ sourcePlaylistIds, targetPlaylistId = null, newPlaylistName = null, deduplicate = true }) {
    if (!Array.isArray(sourcePlaylistIds) || sourcePlaylistIds.length < 1) {
      throw new Error('At least one source playlist is required to merge.');
    }

    return runInTransaction(this.db, () => {
      // Collect all source URLs (direct + transitive merged sources) BEFORE merging,
      // so deleting source playlists from the library later still lets destination sync all of them!
      const collectedSources = [];
      if (targetPlaylistId) {
        collectedSources.push(...this.getAllSyncSources(targetPlaylistId));
      }
      for (const srcId of sourcePlaylistIds) {
        collectedSources.push(...this.getAllSyncSources(srcId));
      }

      let destId = targetPlaylistId;
      if (destId) {
        const dest = this.getById(destId);
        if (!dest) throw new Error(`Target playlist not found: ${destId}`);
      } else {
        const name = String(newPlaylistName || '').trim() || `Merged Playlist (${new Date().toLocaleDateString('vi-VN')})`;
        const created = this.create({
          name,
          description: `Nối từ ${sourcePlaylistIds.length} playlist`,
          source_type: 'merged'
        });
        destId = created.id;
      }

      const maxRow = this.db.prepare('SELECT COALESCE(MAX(position), -1) AS max_pos FROM playlist_tracks WHERE playlist_id = ?').get(destId);
      let nextPos = (maxRow?.max_pos ?? -1) + 1;

      const existingTrackIds = new Set();
      if (deduplicate) {
        const existingRows = this.db.prepare('SELECT track_id FROM playlist_tracks WHERE playlist_id = ?').all(destId);
        for (const r of existingRows) existingTrackIds.add(r.track_id);
      }

      const selectSourceTracks = this.db.prepare(`
        SELECT track_id, added_at
        FROM playlist_tracks
        WHERE playlist_id = ?
        ORDER BY position ASC
      `);
      const insertStmt = this.db.prepare(`
        INSERT OR IGNORE INTO playlist_tracks (playlist_id, track_id, position, added_at)
        VALUES (?, ?, ?, ?)
      `);

      const now = Date.now();
      let offset = 0;
      for (const srcId of sourcePlaylistIds) {
        if (srcId === destId) continue;
        const rows = selectSourceTracks.all(srcId);
        for (const row of rows) {
          if (deduplicate && existingTrackIds.has(row.track_id)) continue;
          const res = insertStmt.run(destId, row.track_id, nextPos, row.added_at || (now + offset));
          if (res.changes > 0) {
            nextPos++;
            offset++;
            existingTrackIds.add(row.track_id);
          }
        }
      }

      this.recordMergedSources(destId, collectedSources);
      this.db.prepare('UPDATE playlists SET updated_at = ? WHERE id = ?').run(Date.now(), destId);
      return this.getById(destId);
    });
  }

  countAll() {
    const row = this.db.prepare('SELECT COUNT(*) AS count FROM playlists').get();
    return row ? row.count : 0;
  }
}
