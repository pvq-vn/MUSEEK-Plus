export class AccountModel {
  constructor(db) {
    this.db = db;
  }

  listAccounts() {
    const rows = this.db.prepare(`
      SELECT platform, display_name, avatar_url, status, connected_at
      FROM platform_accounts
      ORDER BY platform ASC
    `).all();

    const byPlatform = new Map(rows.map((r) => [r.platform, r]));
    const supported = ['youtube', 'spotify', 'zingmp3', 'nct'];
    return supported.map((platform) => byPlatform.get(platform) || {
      platform,
      display_name: null,
      avatar_url: null,
      status: 'disconnected',
      connected_at: 0
    });
  }

  saveAccount(platform, { displayName = null, avatarUrl = null, credentials = {}, status = 'connected' }) {
    const now = Date.now();
    this.db.prepare(`
      INSERT INTO platform_accounts (platform, display_name, avatar_url, credentials_json, status, connected_at)
      VALUES (?, ?, ?, ?, ?, ?)
      ON CONFLICT(platform) DO UPDATE SET
        display_name = excluded.display_name,
        avatar_url = excluded.avatar_url,
        credentials_json = excluded.credentials_json,
        status = excluded.status,
        connected_at = excluded.connected_at
    `).run(platform, displayName, avatarUrl, JSON.stringify(credentials), status, now);

    return this.db.prepare(`
      SELECT platform, display_name, avatar_url, status, connected_at
      FROM platform_accounts WHERE platform = ?
    `).get(platform);
  }

  getAccountCredentials(platform) {
    const row = this.db.prepare('SELECT * FROM platform_accounts WHERE platform = ?').get(platform);
    if (!row || !row.credentials_json) return null;
    try {
      return {
        ...row,
        credentials: JSON.parse(row.credentials_json)
      };
    } catch {
      return null;
    }
  }

  disconnectAccount(platform) {
    this.db.prepare('DELETE FROM platform_accounts WHERE platform = ?').run(platform);
    return {
      platform,
      display_name: null,
      avatar_url: null,
      status: 'disconnected',
      connected_at: 0
    };
  }

  markStatus(platform, status) {
    this.db.prepare('UPDATE platform_accounts SET status = ? WHERE platform = ?').run(status, platform);
    return this.db.prepare(`
      SELECT platform, display_name, avatar_url, status, connected_at
      FROM platform_accounts WHERE platform = ?
    `).get(platform) || null;
  }

  updateCredentials(platform, patch) {
    const existing = this.getAccountCredentials(platform);
    if (!existing) return null;
    const merged = { ...existing.credentials, ...patch };
    this.db.prepare('UPDATE platform_accounts SET credentials_json = ?, status = ? WHERE platform = ?')
      .run(JSON.stringify(merged), 'connected', platform);
    return merged;
  }
}

export class SettingsModel {
  constructor(db) {
    this.db = db;
  }

  getAll() {
    const rows = this.db.prepare('SELECT key, value FROM app_settings').all();
    const out = {};
    for (const r of rows) out[r.key] = r.value;
    return out;
  }

  get(key, fallback = null) {
    const row = this.db.prepare('SELECT value FROM app_settings WHERE key = ?').get(key);
    return row ? row.value : fallback;
  }

  set(key, value) {
    this.db.prepare(`
      INSERT INTO app_settings (key, value) VALUES (?, ?)
      ON CONFLICT(key) DO UPDATE SET value = excluded.value
    `).run(String(key), String(value));
    return this.get(key);
  }

  setMany(obj) {
    const stmt = this.db.prepare(`
      INSERT INTO app_settings (key, value) VALUES (?, ?)
      ON CONFLICT(key) DO UPDATE SET value = excluded.value
    `);
    for (const [k, v] of Object.entries(obj || {})) {
      if (v !== undefined && v !== null) {
        stmt.run(String(k), String(v));
      }
    }
    return this.getAll();
  }
}
