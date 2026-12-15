import crypto from 'node:crypto';

export class AccountController {
  constructor({ accountModel, playbackTrackerService, accountPlaylistSyncService = null, youTubeService = null, fetchImpl = fetch }) {
    this.accounts = accountModel;
    this.tracker = playbackTrackerService;
    this.syncService = accountPlaylistSyncService;
    this.yt = youTubeService;
    this.fetch = fetchImpl;
    this._spotifyPkce = new Map();
    this._ytOAuthState = { state: 'idle', verification_url: null, user_code: null, expires_in: 0, account: null, error: null };
  }

  startYouTubeOAuth = async (req, res, next) => {
    try {
      if (!this.yt) return res.status(501).json({ error: 'YouTubeService chưa sẵn sàng.' });
      this._ytOAuthState = { state: 'pending', verification_url: null, user_code: null, expires_in: 0, account: null, error: null };

      const codeInfo = await this.yt.startOAuthDeviceFlow({
        onSuccess: ({ credentials, displayName, avatarUrl }) => {
          const account = this.accounts.saveAccount('youtube', {
            displayName: displayName || 'YouTube (Google OAuth)',
            avatarUrl,
            credentials: { oauth: credentials },
            status: 'connected'
          });
          this._ytOAuthState = {
            ...this._ytOAuthState,
            state: 'connected',
            account,
            error: null
          };
          this.syncService?.startSyncInBackground('youtube');
        },
        onError: (err) => {
          this._ytOAuthState = {
            ...this._ytOAuthState,
            state: 'error',
            error: err?.message || 'Đăng nhập Google OAuth thất bại.'
          };
        }
      });

      this._ytOAuthState = {
        state: 'pending',
        verification_url: codeInfo.verification_url,
        user_code: codeInfo.user_code,
        expires_in: codeInfo.expires_in,
        account: null,
        error: null
      };
      res.json(this._ytOAuthState);
    } catch (err) {
      next(err);
    }
  };

  getYouTubeOAuthStatus = (req, res) => {
    res.json(this._ytOAuthState);
  };

  list = (req, res) => {
    res.json({ items: this.accounts.listAccounts() });
  };

  _triggerAutoImport = async (platform, { autoImport = true, waitForSync = false } = {}) => {
    if (!this.syncService || !autoImport || (platform !== 'youtube' && platform !== 'spotify')) {
      return null;
    }
    if (waitForSync) {
      return await this.syncService.syncAccountPlaylists(platform);
    }
    return this.syncService.startSyncInBackground(platform);
  };

  connectYouTubeCookies = async (req, res) => {
    const { cookie, skipVerify = false, autoImport = true, waitForSync = false } = req.body || {};
    if (!cookie || !String(cookie).trim()) {
      return res.status(400).json({ error: 'Vui lòng dán chuỗi Cookie từ YouTube.' });
    }

    if (skipVerify) {
      const account = this.accounts.saveAccount('youtube', {
        displayName: 'YouTube (Local Cookie)',
        avatarUrl: null,
        credentials: { cookie: String(cookie).trim() },
        status: 'connected'
      });
      const autoImportStatus = await this._triggerAutoImport('youtube', { autoImport, waitForSync });
      return res.json({ account, autoImport: autoImportStatus });
    }

    try {
      const profile = await this.tracker.verifyYouTubeCookies(String(cookie).trim());
      const account = this.accounts.saveAccount('youtube', {
        displayName: profile.displayName,
        avatarUrl: profile.avatarUrl,
        credentials: { cookie: String(cookie).trim() },
        status: 'connected'
      });
      const autoImportStatus = await this._triggerAutoImport('youtube', { autoImport, waitForSync });
      res.json({ account, autoImport: autoImportStatus });
    } catch (err) {
      res.status(401).json({ error: err.message });
    }
  };

  getSpotifyAuthUrl = (req, res) => {
    const clientId = String(req.query.clientId || '').trim();
    const redirectUri = String(req.query.redirectUri || `${req.protocol}://${req.get('host')}/api/accounts/spotify/callback`).trim();
    if (!clientId) {
      return res.status(400).json({ error: 'Cần nhập Spotify Client ID để tạo link OAuth.' });
    }

    const codeVerifier = crypto.randomBytes(48).toString('base64url');
    const codeChallenge = crypto.createHash('sha256').update(codeVerifier).digest('base64url');
    const state = crypto.randomBytes(16).toString('hex');

    this._spotifyPkce.set(state, { clientId, redirectUri, codeVerifier, createdAt: Date.now() });

    const params = new URLSearchParams({
      response_type: 'code',
      client_id: clientId,
      scope: 'playlist-read-private playlist-read-collaborative user-library-read user-read-recently-played',
      redirect_uri: redirectUri,
      state,
      code_challenge_method: 'S256',
      code_challenge: codeChallenge
    });

    res.json({ authUrl: `https://accounts.spotify.com/authorize?${params.toString()}`, state });
  };

  spotifyCallback = async (req, res) => {
    const { code, state, error } = req.query;
    if (error) {
      return res.status(400).send(`<html><body><h2>Spotify OAuth Error: ${String(error)}</h2></body></html>`);
    }
    const pkce = this._spotifyPkce.get(String(state || ''));
    if (!pkce || !code) {
      return res.status(400).send('<html><body><h2>Phiên đăng nhập Spotify không hợp lệ hoặc đã hết hạn.</h2></body></html>');
    }
    this._spotifyPkce.delete(String(state));

    try {
      const tokenRes = await this.fetch('https://accounts.spotify.com/api/token', {
        method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: new URLSearchParams({
          grant_type: 'authorization_code',
          code: String(code),
          redirect_uri: pkce.redirectUri,
          client_id: pkce.clientId,
          code_verifier: pkce.codeVerifier
        })
      });
      const tokenJson = await tokenRes.json();
      if (!tokenRes.ok) {
        throw new Error(tokenJson.error_description || 'Token exchange failed');
      }

      const meRes = await this.fetch('https://api.spotify.com/v1/me', {
        headers: { Authorization: `Bearer ${tokenJson.access_token}` }
      });
      const me = meRes.ok ? await meRes.json() : {};

      this.accounts.saveAccount('spotify', {
        displayName: me.display_name || me.id || 'Spotify Account',
        avatarUrl: me.images?.[0]?.url || null,
        credentials: {
          clientId: pkce.clientId,
          accessToken: tokenJson.access_token,
          refreshToken: tokenJson.refresh_token || null,
          expiresAt: Date.now() + (tokenJson.expires_in || 3600) * 1000
        },
        status: 'connected'
      });

      await this._triggerAutoImport('spotify', { autoImport: true, waitForSync: false });

      res.send('<html><body><script>window.opener && window.opener.postMessage({ type: "museek-spotify-connected" }, "*"); window.close();</script><h3>Đã kết nối Spotify thành công! Hệ thống đang tự động nhập playlist của bạn.</h3></body></html>');
    } catch (err) {
      res.status(500).send(`<html><body><h2>Lỗi kết nối Spotify: ${err.message}</h2></body></html>`);
    }
  };

  connectPlatform = async (req, res) => {
    const platform = String(req.params.platform || '').toLowerCase();
    const { displayName, token, cookie, autoImport = true, waitForSync = false } = req.body || {};
    if (!['spotify', 'zingmp3', 'nct', 'youtube'].includes(platform)) {
      return res.status(400).json({ error: 'Nền tảng không được hỗ trợ.' });
    }
    if (!token && !cookie) {
      return res.status(400).json({ error: 'Vui lòng nhập token hoặc cookie xác thực.' });
    }

    const account = this.accounts.saveAccount(platform, {
      displayName: displayName || platform.toUpperCase(),
      avatarUrl: null,
      credentials: { accessToken: token || null, cookie: cookie || null },
      status: 'connected'
    });
    const autoImportStatus = await this._triggerAutoImport(platform, { autoImport, waitForSync });
    res.json({ account, autoImport: autoImportStatus });
  };

  syncAccountPlaylists = async (req, res, next) => {
    try {
      const platform = String(req.params.platform || '').toLowerCase();
      if (!this.syncService) {
        return res.status(501).json({ error: 'Dịch vụ đồng bộ chưa sẵn sàng.' });
      }
      const waitForSync = Boolean(req.body?.waitForSync);
      const status = waitForSync
        ? await this.syncService.syncAccountPlaylists(platform)
        : this.syncService.startSyncInBackground(platform);
      res.json({ status });
    } catch (err) {
      next(err);
    }
  };

  getSyncStatus = (req, res) => {
    res.json({ status: this.syncService ? this.syncService.getStatus() : { state: 'idle' } });
  };

  disconnect = (req, res) => {
    const platform = String(req.params.platform || '').toLowerCase();
    const account = this.accounts.disconnectAccount(platform);
    res.json({ account });
  };
}

export class SettingsController {
  constructor({ db, settingsModel, trackModel, playlistModel, accountModel }) {
    this.db = db;
    this.settings = settingsModel;
    this.tracks = trackModel;
    this.playlists = playlistModel;
    this.accounts = accountModel;
  }

  getSettings = (req, res) => {
    res.json({ settings: this.settings.getAll() });
  };

  updateSettings = (req, res) => {
    const updated = this.settings.setMany(req.body || {});
    res.json({ settings: updated });
  };

  health = (req, res) => {
    res.json({
      status: 'ok',
      version: '1.0.0',
      trackCount: this.tracks.countAll(),
      playlistCount: this.playlists.countAll()
    });
  };

  exportSync = (req, res) => {
    const playlists = this.db.prepare('SELECT * FROM playlists ORDER BY created_at ASC').all();
    const tracks = this.db.prepare('SELECT * FROM tracks').all();
    const playlistTracks = this.db.prepare('SELECT * FROM playlist_tracks ORDER BY playlist_id, position ASC').all();
    const playlistMergedSources = this.db.prepare('SELECT playlist_id, source_url, source_title, source_type FROM playlist_merged_sources ORDER BY playlist_id, added_at ASC').all();
    const settings = this.settings.getAll();
    const ytCreds = this.accounts.getAccountCredentials('youtube');

    res.json({
      exportedAt: Date.now(),
      playlists,
      tracks,
      playlistTracks,
      playlistMergedSources,
      settings,
      youtubeCookie: ytCreds?.credentials?.cookie || null,
      youtubeDisplayName: ytCreds?.display_name || null
    });
  };

  importSync = (req, res) => {
    const { playlists = [], tracks = [], playlistTracks = [], playlistMergedSources = [], settings = {}, youtubeCookie, youtubeDisplayName } = req.body || {};
    if (Array.isArray(tracks) && tracks.length > 0) {
      this.tracks.bulkUpsertTracks(tracks);
    }
    for (const pl of playlists) {
      const existing = this.playlists.getById(pl.id);
      if (!existing) {
        this.playlists.create(pl);
      }
    }
    const grouped = new Map();
    for (const pt of playlistTracks) {
      if (!grouped.has(pt.playlist_id)) grouped.set(pt.playlist_id, []);
      grouped.get(pt.playlist_id).push(pt.track_id);
    }
    for (const [plId, tIds] of grouped.entries()) {
      this.playlists.addTracksToPlaylist(plId, tIds);
    }
    if (Array.isArray(playlistMergedSources) && playlistMergedSources.length > 0) {
      const sourcesByPl = new Map();
      for (const s of playlistMergedSources) {
        if (!s?.playlist_id || !s?.source_url) continue;
        if (!sourcesByPl.has(s.playlist_id)) sourcesByPl.set(s.playlist_id, []);
        sourcesByPl.get(s.playlist_id).push(s);
      }
      for (const [plId, srcs] of sourcesByPl.entries()) {
        this.playlists.recordMergedSources(plId, srcs);
      }
    }
    if (settings && typeof settings === 'object') {
      this.settings.setMany(settings);
    }
    if (youtubeCookie) {
      this.accounts.saveAccount('youtube', {
        displayName: youtubeDisplayName || 'YouTube Synced',
        credentials: { cookie: youtubeCookie },
        status: 'connected'
      });
    }
    res.json({ synced: true, playlistCount: this.playlists.countAll(), trackCount: this.tracks.countAll() });
  };
}
