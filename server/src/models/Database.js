import { DatabaseSync } from 'node:sqlite';
import fs from 'node:fs';
import path from 'node:path';

/**
 * Create and initialize the SQLite database (Node 24 built-in node:sqlite).
 * Supports unlimited playlists and tracks with WAL mode and foreign keys.
 */
export function createDatabase(dbPath = path.resolve(process.cwd(), 'data', 'museek.db')) {
  if (dbPath !== ':memory:') {
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
  }

  const db = new DatabaseSync(dbPath);
  db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA synchronous = NORMAL;
    PRAGMA foreign_keys = ON;
  `);

  db.exec(`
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
    );

    CREATE INDEX IF NOT EXISTS idx_tracks_source_id ON tracks(source, source_id);
    CREATE INDEX IF NOT EXISTS idx_tracks_yt_id ON tracks(youtube_video_id);
    CREATE INDEX IF NOT EXISTS idx_tracks_play_count ON tracks(user_play_count);
    CREATE INDEX IF NOT EXISTS idx_tracks_view_count ON tracks(view_count);
    CREATE INDEX IF NOT EXISTS idx_tracks_published_ts ON tracks(published_ts);

    CREATE TABLE IF NOT EXISTS playlists (
      id TEXT PRIMARY KEY,
      name TEXT NOT NULL,
      description TEXT DEFAULT '',
      cover_url TEXT,
      source_type TEXT DEFAULT 'custom',
      source_url TEXT,
      created_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    );

    CREATE TABLE IF NOT EXISTS playlist_tracks (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
      track_id TEXT NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
      position INTEGER NOT NULL,
      added_at INTEGER NOT NULL,
      UNIQUE(playlist_id, track_id)
    );

    CREATE INDEX IF NOT EXISTS idx_pt_playlist_pos ON playlist_tracks(playlist_id, position);
    CREATE INDEX IF NOT EXISTS idx_pt_playlist_added ON playlist_tracks(playlist_id, added_at);

    CREATE TABLE IF NOT EXISTS playlist_merged_sources (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
      source_url TEXT NOT NULL,
      source_title TEXT DEFAULT '',
      source_type TEXT DEFAULT 'youtube',
      added_at INTEGER NOT NULL,
      UNIQUE(playlist_id, source_url)
    );

    CREATE INDEX IF NOT EXISTS idx_pms_playlist ON playlist_merged_sources(playlist_id);

    CREATE TABLE IF NOT EXISTS playlist_excluded_tracks (
      playlist_id TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
      track_id TEXT NOT NULL,
      excluded_at INTEGER NOT NULL,
      PRIMARY KEY (playlist_id, track_id)
    );

    CREATE TABLE IF NOT EXISTS play_queue (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      track_id TEXT NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
      position INTEGER NOT NULL,
      source_playlist_id TEXT,
      is_current INTEGER DEFAULT 0,
      added_at INTEGER NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_queue_pos ON play_queue(position);

    CREATE TABLE IF NOT EXISTS play_history (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      track_id TEXT NOT NULL REFERENCES tracks(id) ON DELETE CASCADE,
      played_at INTEGER NOT NULL,
      watched_sec INTEGER DEFAULT 0,
      duration_sec INTEGER DEFAULT 0,
      completed INTEGER DEFAULT 0,
      yt_synced INTEGER DEFAULT 0,
      yt_sync_detail TEXT
    );

    CREATE INDEX IF NOT EXISTS idx_history_played_at ON play_history(played_at DESC);

    CREATE TABLE IF NOT EXISTS platform_accounts (
      platform TEXT PRIMARY KEY,
      display_name TEXT,
      avatar_url TEXT,
      credentials_json TEXT,
      status TEXT DEFAULT 'disconnected',
      connected_at INTEGER DEFAULT 0
    );

    CREATE TABLE IF NOT EXISTS app_settings (
      key TEXT PRIMARY KEY,
      value TEXT NOT NULL
    );
  `);

  const defaultSettings = {
    theme: 'system',
    yt_completion_threshold: '0.90',
    play_count_threshold_sec: '5',
    shuffle_mode: 'least_played_tier',
    audio_quality: 'high'
  };

  const insertSetting = db.prepare('INSERT OR IGNORE INTO app_settings (key, value) VALUES (?, ?)');
  for (const [k, v] of Object.entries(defaultSettings)) {
    insertSetting.run(k, v);
  }

  // Safely migrate legacy single playlists.source_url rows into playlist_merged_sources
  // without altering or deleting any existing playlist or track data.
  const legacyRows = db.prepare(`
    SELECT id, name, source_type, source_url
    FROM playlists
    WHERE source_url IS NOT NULL AND TRIM(source_url) != ''
  `).all();
  if (legacyRows.length > 0) {
    const insSrc = db.prepare(`
      INSERT OR IGNORE INTO playlist_merged_sources (playlist_id, source_url, source_title, source_type, added_at)
      VALUES (?, ?, ?, ?, ?)
    `);
    const now = Date.now();
    legacyRows.forEach((row, idx) => {
      const rawUrl = String(row.source_url || '').trim();
      const listMatch = rawUrl.match(/[?&]list=([A-Za-z0-9_-]+)/);
      const canonical = listMatch
        ? `https://www.youtube.com/playlist?list=${listMatch[1].replace(/^VL/, '')}`
        : rawUrl;
      insSrc.run(row.id, canonical, String(row.name || ''), String(row.source_type || 'youtube'), now + idx);
    });
  }

  return db;
}

/**
 * Run a callback inside an explicit SQLite transaction (node:sqlite DatabaseSync).
 */
export function runInTransaction(db, fn) {
  db.exec('BEGIN');
  try {
    const result = fn();
    db.exec('COMMIT');
    return result;
  } catch (err) {
    try {
      db.exec('ROLLBACK');
    } catch {
      // Ignore rollback errors if connection already rolled back
    }
    throw err;
  }
}
