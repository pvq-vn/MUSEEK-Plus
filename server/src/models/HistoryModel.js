export class HistoryModel {
  constructor(db) {
    this.db = db;
  }

  logPlayStart(trackId, durationSec = 0) {
    const res = this.db.prepare(`
      INSERT INTO play_history (track_id, played_at, watched_sec, duration_sec, completed, yt_synced, yt_sync_detail)
      VALUES (?, ?, 0, ?, 0, 0, NULL)
    `).run(trackId, Date.now(), Math.max(0, Math.floor(Number(durationSec) || 0)));
    return Number(res.lastInsertRowid);
  }

  updatePlaySync(historyId, { watchedSec = 0, durationSec, completed = false, ytSynced = false, ytSyncDetail = null }) {
    const existing = this.db.prepare('SELECT * FROM play_history WHERE id = ?').get(historyId);
    if (!existing) return null;
    this.db.prepare(`
      UPDATE play_history
      SET
        watched_sec = MAX(watched_sec, ?),
        duration_sec = CASE WHEN ? > 0 THEN ? ELSE duration_sec END,
        completed = MAX(completed, ?),
        yt_synced = MAX(yt_synced, ?),
        yt_sync_detail = COALESCE(?, yt_sync_detail)
      WHERE id = ?
    `).run(
      Math.max(0, Math.floor(Number(watchedSec) || 0)),
      Math.max(0, Math.floor(Number(durationSec) || 0)),
      Math.max(0, Math.floor(Number(durationSec) || 0)),
      completed ? 1 : 0,
      ytSynced ? 1 : 0,
      ytSyncDetail,
      historyId
    );
    return this.db.prepare('SELECT * FROM play_history WHERE id = ?').get(historyId);
  }

  getRecentHistory(limit = 50) {
    return this.db.prepare(`
      SELECT
        h.*,
        t.title,
        t.artist,
        t.thumbnail_url,
        t.youtube_video_id,
        t.source,
        t.user_play_count
      FROM play_history h
      JOIN tracks t ON t.id = h.track_id
      ORDER BY h.played_at DESC, h.id DESC
      LIMIT ?
    `).all(Math.max(1, Math.min(500, Number(limit) || 50)));
  }
}
