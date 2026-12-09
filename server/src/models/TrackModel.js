import { runInTransaction } from './Database.js';

export class TrackModel {
  constructor(db) {
    this.db = db;
    this._stmtInsertOrUpdate = db.prepare(`
      INSERT INTO tracks (
        id, source, source_id, youtube_video_id, title, artist, channel_id,
        thumbnail_url, duration_sec, view_count, published_at, published_ts,
        user_play_count, last_played_at, created_at
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0, ?)
      ON CONFLICT(id) DO UPDATE SET
        youtube_video_id = COALESCE(NULLIF(excluded.youtube_video_id, ''), tracks.youtube_video_id),
        title = COALESCE(NULLIF(excluded.title, ''), tracks.title),
        artist = COALESCE(NULLIF(excluded.artist, ''), tracks.artist),
        channel_id = COALESCE(NULLIF(excluded.channel_id, ''), tracks.channel_id),
        thumbnail_url = COALESCE(NULLIF(excluded.thumbnail_url, ''), tracks.thumbnail_url),
        duration_sec = CASE WHEN excluded.duration_sec > 0 THEN excluded.duration_sec ELSE tracks.duration_sec END,
        view_count = CASE WHEN excluded.view_count > 0 THEN excluded.view_count ELSE tracks.view_count END,
        published_at = COALESCE(NULLIF(excluded.published_at, ''), tracks.published_at),
        published_ts = CASE WHEN excluded.published_ts > 0 THEN excluded.published_ts ELSE tracks.published_ts END
    `);
    this._stmtResetPlayCount = db.prepare('UPDATE tracks SET user_play_count = 0, last_played_at = 0 WHERE id = ?');
    this._stmtGetById = db.prepare('SELECT * FROM tracks WHERE id = ?');
    this._stmtGetByYtId = db.prepare('SELECT * FROM tracks WHERE youtube_video_id = ? LIMIT 1');
    this._stmtIncrementPlayCount = db.prepare(`
      UPDATE tracks
      SET user_play_count = user_play_count + 1,
          last_played_at = ?
      WHERE id = ?
    `);
    this._stmtUpdateMeta = db.prepare(`
      UPDATE tracks
      SET
        view_count = CASE WHEN ? > 0 THEN ? ELSE view_count END,
        published_at = COALESCE(NULLIF(?, ''), published_at),
        published_ts = CASE WHEN ? > 0 THEN ? ELSE published_ts END,
        duration_sec = CASE WHEN ? > 0 THEN ? ELSE duration_sec END,
        youtube_video_id = COALESCE(NULLIF(?, ''), youtube_video_id)
      WHERE id = ?
    `);
  }

  normalizeTrack(track) {
    const source = track.source || 'youtube';
    const sourceId = String(track.source_id || track.sourceId || track.youtube_video_id || track.youtubeVideoId || '').trim();
    const id = track.id || `${source}:${sourceId}`;
    const ytId = track.youtube_video_id ?? track.youtubeVideoId ?? (source === 'youtube' ? sourceId : null);
    return {
      id,
      source,
      source_id: sourceId || id,
      youtube_video_id: ytId || null,
      title: String(track.title || 'Untitled').trim(),
      artist: String(track.artist || 'Unknown Artist').trim(),
      channel_id: track.channel_id ?? track.channelId ?? null,
      thumbnail_url: track.thumbnail_url ?? track.thumbnailUrl ?? null,
      duration_sec: Math.max(0, Math.floor(Number(track.duration_sec ?? track.durationSec ?? 0) || 0)),
      view_count: Math.max(0, Math.floor(Number(track.view_count ?? track.viewCount ?? 0) || 0)),
      published_at: track.published_at ?? track.publishedAt ?? null,
      published_ts: Math.max(0, Math.floor(Number(track.published_ts ?? track.publishedTs ?? 0) || 0)),
      created_at: Math.floor(Number(track.created_at ?? Date.now()) || Date.now()),
      resetPlayCount: Boolean(track.resetPlayCount)
    };
  }

  upsertTrack(rawTrack) {
    const t = this.normalizeTrack(rawTrack);
    this._stmtInsertOrUpdate.run(
      t.id, t.source, t.source_id, t.youtube_video_id, t.title, t.artist, t.channel_id,
      t.thumbnail_url, t.duration_sec, t.view_count, t.published_at, t.published_ts, t.created_at
    );
    if (t.resetPlayCount) {
      this._stmtResetPlayCount.run(t.id);
    }
    return this.getById(t.id);
  }

  bulkUpsertTracks(rawTracks) {
    if (!Array.isArray(rawTracks) || rawTracks.length === 0) return [];
    const now = Date.now();
    return runInTransaction(this.db, () => {
      const ids = [];
      for (let i = 0; i < rawTracks.length; i++) {
        const t = this.normalizeTrack({ ...rawTracks[i], created_at: rawTracks[i].created_at ?? now + i });
        this._stmtInsertOrUpdate.run(
          t.id, t.source, t.source_id, t.youtube_video_id, t.title, t.artist, t.channel_id,
          t.thumbnail_url, t.duration_sec, t.view_count, t.published_at, t.published_ts, t.created_at
        );
        if (t.resetPlayCount) {
          this._stmtResetPlayCount.run(t.id);
        }
        ids.push(t.id);
      }
      return ids;
    });
  }

  getById(id) {
    return this._stmtGetById.get(id) || null;
  }

  getByYouTubeId(videoId) {
    return this._stmtGetByYtId.get(videoId) || null;
  }

  searchLocal(query, limit = 50) {
    const q = `%${String(query || '').trim()}%`;
    return this.db.prepare(`
      SELECT * FROM tracks
      WHERE title LIKE ? COLLATE NOCASE OR artist LIKE ? COLLATE NOCASE
      ORDER BY user_play_count ASC, view_count DESC
      LIMIT ?
    `).all(q, q, Math.max(1, Math.min(500, Number(limit) || 50)));
  }

  incrementPlayCount(trackId) {
    const now = Date.now();
    this._stmtIncrementPlayCount.run(now, trackId);
    return this.getById(trackId);
  }

  updateMetadata(trackId, { view_count = 0, published_at = null, published_ts = 0, duration_sec = 0, youtube_video_id = null } = {}) {
    const vc = Math.max(0, Math.floor(Number(view_count) || 0));
    const pts = Math.max(0, Math.floor(Number(published_ts) || 0));
    const dur = Math.max(0, Math.floor(Number(duration_sec) || 0));
    this._stmtUpdateMeta.run(vc, vc, published_at || '', pts, pts, dur, dur, youtube_video_id || '', trackId);
    return this.getById(trackId);
  }

  countAll() {
    const row = this.db.prepare('SELECT COUNT(*) AS count FROM tracks').get();
    return row ? row.count : 0;
  }
}
