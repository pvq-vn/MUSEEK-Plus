import { runInTransaction } from './Database.js';

export class QueueModel {
  constructor(db) {
    this.db = db;
  }

  getQueue() {
    const items = this.db.prepare(`
      SELECT
        q.id AS queue_id,
        q.position AS queue_position,
        q.source_playlist_id,
        q.is_current,
        q.added_at AS queue_added_at,
        t.*
      FROM play_queue q
      JOIN tracks t ON t.id = q.track_id
      ORDER BY q.position ASC, q.id ASC
    `).all();

    const currentIndex = items.findIndex((item) => item.is_current === 1);
    return {
      items,
      total: items.length,
      currentIndex,
      currentItem: currentIndex >= 0 ? items[currentIndex] : null
    };
  }

  replaceQueue(trackIds, { startIndex = 0, sourcePlaylistId = null } = {}) {
    const now = Date.now();
    return runInTransaction(this.db, () => {
      this.db.exec('DELETE FROM play_queue');
      if (!Array.isArray(trackIds) || trackIds.length === 0) {
        return this.getQueue();
      }
      const safeStart = Math.max(0, Math.min(trackIds.length - 1, Math.floor(Number(startIndex) || 0)));
      const stmt = this.db.prepare(`
        INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at)
        VALUES (?, ?, ?, ?, ?)
      `);
      for (let i = 0; i < trackIds.length; i++) {
        stmt.run(trackIds[i], i, sourcePlaylistId, i === safeStart ? 1 : 0, now + i);
      }
      return this.getQueue();
    });
  }

  playNow(trackId, { sourcePlaylistId = null } = {}) {
    return runInTransaction(this.db, () => {
      const queue = this.getQueue();
      if (queue.items.length === 0) {
        this.db.prepare(`
          INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at)
          VALUES (?, 0, ?, 1, ?)
        `).run(trackId, sourcePlaylistId, Date.now());
        return this.getQueue();
      }

      const currentIdx = queue.currentIndex >= 0 ? queue.currentIndex : 0;
      const insertPos = queue.items[currentIdx] ? queue.items[currentIdx].queue_position + 1 : 0;
      this.db.prepare('UPDATE play_queue SET position = position + 1 WHERE position >= ?').run(insertPos);
      this.db.prepare('UPDATE play_queue SET is_current = 0').run();
      this.db.prepare(`
        INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at)
        VALUES (?, ?, ?, 1, ?)
      `).run(trackId, insertPos, sourcePlaylistId, Date.now());
      return this.getQueue();
    });
  }

  playNext(trackId, { sourcePlaylistId = null } = {}) {
    return runInTransaction(this.db, () => {
      const current = this.db.prepare('SELECT * FROM play_queue WHERE is_current = 1 ORDER BY position ASC LIMIT 1').get();
      if (!current) {
        const maxRow = this.db.prepare('SELECT COALESCE(MAX(position), -1) AS max_pos FROM play_queue').get();
        const isFirst = (maxRow?.max_pos ?? -1) < 0;
        this.db.prepare(`
          INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at)
          VALUES (?, ?, ?, ?, ?)
        `).run(trackId, (maxRow?.max_pos ?? -1) + 1, sourcePlaylistId, isFirst ? 1 : 0, Date.now());
        return this.getQueue();
      }

      const insertPos = current.position + 1;
      this.db.prepare('UPDATE play_queue SET position = position + 1 WHERE position >= ?').run(insertPos);
      this.db.prepare(`
        INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at)
        VALUES (?, ?, ?, 0, ?)
      `).run(trackId, insertPos, sourcePlaylistId, Date.now());
      return this.getQueue();
    });
  }

  addToEnd(trackId, { sourcePlaylistId = null } = {}) {
    return runInTransaction(this.db, () => {
      const maxRow = this.db.prepare('SELECT COALESCE(MAX(position), -1) AS max_pos FROM play_queue').get();
      const nextPos = (maxRow?.max_pos ?? -1) + 1;
      const hasCurrent = this.db.prepare('SELECT 1 FROM play_queue WHERE is_current = 1 LIMIT 1').get();
      this.db.prepare(`
        INSERT INTO play_queue (track_id, position, source_playlist_id, is_current, added_at)
        VALUES (?, ?, ?, ?, ?)
      `).run(trackId, nextPos, sourcePlaylistId, hasCurrent ? 0 : 1, Date.now());
      return this.getQueue();
    });
  }

  setCurrentByQueueId(queueId) {
    return runInTransaction(this.db, () => {
      const target = this.db.prepare('SELECT id FROM play_queue WHERE id = ?').get(queueId);
      if (!target) return this.getQueue();
      this.db.prepare('UPDATE play_queue SET is_current = 0').run();
      this.db.prepare('UPDATE play_queue SET is_current = 1 WHERE id = ?').run(queueId);
      return this.getQueue();
    });
  }

  setCurrentByIndex(index) {
    return runInTransaction(this.db, () => {
      const items = this.db.prepare('SELECT id FROM play_queue ORDER BY position ASC, id ASC').all();
      if (items.length === 0) return this.getQueue();
      const safeIdx = Math.max(0, Math.min(items.length - 1, Math.floor(Number(index) || 0)));
      this.db.prepare('UPDATE play_queue SET is_current = 0').run();
      this.db.prepare('UPDATE play_queue SET is_current = 1 WHERE id = ?').run(items[safeIdx].id);
      return this.getQueue();
    });
  }

  next({ wrap = false } = {}) {
    const q = this.getQueue();
    if (q.items.length === 0) return q;
    let nextIdx = q.currentIndex + 1;
    if (nextIdx >= q.items.length) {
      if (!wrap) return { ...q, ended: true };
      nextIdx = 0;
    }
    return this.setCurrentByIndex(nextIdx);
  }

  previous({ wrap = false } = {}) {
    const q = this.getQueue();
    if (q.items.length === 0) return q;
    let prevIdx = q.currentIndex - 1;
    if (prevIdx < 0) {
      prevIdx = wrap ? q.items.length - 1 : 0;
    }
    return this.setCurrentByIndex(prevIdx);
  }

  removeQueueItem(queueId) {
    return runInTransaction(this.db, () => {
      const q = this.getQueue();
      const idx = q.items.findIndex((i) => i.queue_id === Number(queueId));
      if (idx === -1) return q;
      const wasCurrent = q.items[idx].is_current === 1;
      this.db.prepare('DELETE FROM play_queue WHERE id = ?').run(Number(queueId));
      const remaining = this.db.prepare('SELECT id FROM play_queue ORDER BY position ASC, id ASC').all();
      const updatePos = this.db.prepare('UPDATE play_queue SET position = ?, is_current = ? WHERE id = ?');
      const nextCurrentIdx = wasCurrent && remaining.length > 0 ? Math.min(idx, remaining.length - 1) : -1;
      for (let i = 0; i < remaining.length; i++) {
        const keepCurrent = wasCurrent ? (i === nextCurrentIdx ? 1 : 0) : (remaining[i].id === q.currentItem?.queue_id ? 1 : 0);
        updatePos.run(i, keepCurrent, remaining[i].id);
      }
      return this.getQueue();
    });
  }

  moveQueueItem(fromIndex, toIndex) {
    return runInTransaction(this.db, () => {
      const items = this.db.prepare('SELECT id FROM play_queue ORDER BY position ASC, id ASC').all();
      if (fromIndex < 0 || fromIndex >= items.length || toIndex < 0 || toIndex >= items.length) {
        return this.getQueue();
      }
      const [moved] = items.splice(fromIndex, 1);
      items.splice(toIndex, 0, moved);
      const stmt = this.db.prepare('UPDATE play_queue SET position = ? WHERE id = ?');
      for (let i = 0; i < items.length; i++) {
        stmt.run(i, items[i].id);
      }
      return this.getQueue();
    });
  }

  clearQueue() {
    this.db.exec('DELETE FROM play_queue');
    return this.getQueue();
  }
}
