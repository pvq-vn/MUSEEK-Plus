import { parseMediaUrl } from './MultiPlatformImporter.js';
import { YouTubeAuthExpiredError } from './YouTubeService.js';

export class AccountPlaylistSyncService {
  constructor({ accountModel, playlistModel, trackModel, youTubeService, multiPlatformImporter }) {
    this.accounts = accountModel;
    this.playlists = playlistModel;
    this.tracks = trackModel;
    this.yt = youTubeService;
    this.importer = multiPlatformImporter;

    this._status = this._idleStatus();
    this._activePromise = null;
    this._autoSyncRunning = false;
    this._lastAutoSyncAt = 0;
    this._autoSyncState = {
      running: false,
      totalPlaylists: 0,
      completedPlaylists: 0,
      totalAdded: 0,
      startedAt: 0,
      finishedAt: 0
    };
  }

  _idleStatus() {
    return {
      state: 'idle',
      platform: null,
      phase: '',
      totalPlaylists: 0,
      completedPlaylists: 0,
      totalTracksImported: 0,
      currentPlaylistName: '',
      currentPlaylistTracks: 0,
      currentPlaylistTotalHint: '',
      importedPlaylists: [],
      authExpired: false,
      error: null,
      startedAt: 0,
      finishedAt: 0
    };
  }

  getStatus() {
    return {
      ...this._status,
      autoSync: { ...this._autoSyncState }
    };
  }

  _getYouTubeAuth() {
    const row = this.accounts.getAccountCredentials('youtube');
    if (!row || row.status === 'disconnected') return { cookie: null, oauthCredentials: null };
    return {
      cookie: row.credentials?.cookie || null,
      oauthCredentials: row.credentials?.oauth || null
    };
  }

  async _importOrUpdatePlaylistPagewise({
    playlistIdToUse = null,
    targetPlaylistId = null,
    playlistName = null,
    sourceUrl,
    sourceType = 'youtube',
    ytListId = null,
    cookie = null,
    oauthAccessToken = null,
    progressive = false,
    respectExclusions = false
  }) {
    if (!ytListId) {
      const imported = await this.importer.importFromUrl(sourceUrl, { cookie, oauthAccessToken });
      if (!Array.isArray(imported.tracks) || imported.tracks.length === 0) {
        const err = new Error('Không tìm thấy bài hát nào trong link này (playlist trống hoặc đang ở chế độ riêng tư).');
        err.status = 422;
        throw err;
      }
      const trackIds = this.tracks.bulkUpsertTracks(imported.tracks);
      let playlist = targetPlaylistId
        ? this.playlists.getById(targetPlaylistId)
        : this.playlists.findBySourceUrl(sourceUrl);
      if (!playlist) {
        playlist = this.playlists.create({
          name: String(playlistName || '').trim() || imported.playlistTitle || 'Imported Playlist',
          description: imported.description || '',
          cover_url: imported.cover_url || null,
          source_type: imported.sourceType || sourceType,
          source_url: imported.sourceUrl || sourceUrl
        });
      } else if (targetPlaylistId && sourceUrl) {
        this.playlists.recordMergedSources(playlist.id, [{
          source_url: imported.sourceUrl || sourceUrl,
          source_title: imported.playlistTitle || playlistName || '',
          source_type: imported.sourceType || sourceType
        }]);
      }
      const addedCount = this.playlists.addTracksToPlaylist(playlist.id, trackIds, { respectExclusions });
      return {
        playlist: this.playlists.getById(playlist.id),
        importedCount: trackIds.length,
        addedCount,
        inProgress: false
      };
    }

    let resolvedPlaylist = playlistIdToUse
      ? this.playlists.getById(playlistIdToUse)
      : (targetPlaylistId
        ? this.playlists.getById(targetPlaylistId)
        : (this.playlists.findByYouTubeListId(ytListId) || this.playlists.findBySourceUrl(sourceUrl)));

    let firstPageDone = false;
    let firstPageResolve;
    let firstPageReject;
    const firstPagePromise = new Promise((res, rej) => {
      firstPageResolve = res;
      firstPageReject = rej;
    });

    let totalImported = 0;
    let totalAdded = 0;

    const handleBatch = async (batchTracks, { title, description, coverUrl, totalItemsHint, hasMore } = {}) => {
      const batchIds = this.tracks.bulkUpsertTracks(batchTracks);
      if (!resolvedPlaylist) {
        resolvedPlaylist = this.playlists.create({
          name: String(playlistName || '').trim() || title || `Playlist ${ytListId}`,
          description: description || '',
          cover_url: coverUrl || null,
          source_type: sourceType,
          source_url: sourceUrl
        });
      } else if (targetPlaylistId && sourceUrl) {
        this.playlists.recordMergedSources(resolvedPlaylist.id, [{
          source_url: sourceUrl,
          source_title: title || playlistName || '',
          source_type: sourceType
        }]);
      }
      const added = this.playlists.addTracksToPlaylist(resolvedPlaylist.id, batchIds, { respectExclusions });
      totalImported += batchIds.length;
      totalAdded += added;

      this._status.currentPlaylistName = resolvedPlaylist.name;
      this._status.currentPlaylistTracks = totalImported;
      this._status.currentPlaylistTotalHint = totalItemsHint ? String(totalItemsHint) : '';
      this._status.totalTracksImported += batchIds.length;

      if (!firstPageDone) {
        firstPageDone = true;
        firstPageResolve({
          playlist: this.playlists.getById(resolvedPlaylist.id),
          importedCount: totalImported,
          addedCount: totalAdded,
          inProgress: Boolean(progressive && hasMore)
        });
      }
    };

    const runFull = this.yt.getFullPlaylist(ytListId, {
      cookie,
      oauthAccessToken,
      onPage: async (pageInfo) => {
        await handleBatch(pageInfo.tracks, {
          title: pageInfo.title,
          description: pageInfo.description,
          coverUrl: pageInfo.cover_url,
          totalItemsHint: pageInfo.totalItemsHint,
          hasMore: pageInfo.hasMore
        });
      }
    }).then(async (fullResult) => {
      if (!firstPageDone && fullResult && Array.isArray(fullResult.tracks) && fullResult.tracks.length > 0) {
        await handleBatch(fullResult.tracks, {
          title: fullResult.title,
          description: fullResult.description,
          coverUrl: fullResult.cover_url,
          hasMore: false
        });
      }
      if (!firstPageDone) {
        firstPageDone = true;
        const err = new Error('Không tìm thấy bài hát nào trong link này (playlist trống hoặc đang ở chế độ riêng tư — hãy đăng nhập tài khoản YouTube trong mục Tài khoản để nhập playlist riêng tư).');
        err.status = 422;
        firstPageReject(err);
        return null;
      }
      if (this._status.state === 'running' && this._status.phase === 'single_import') {
        this._status.state = 'completed';
        this._status.completedPlaylists = 1;
        this._status.importedPlaylists = resolvedPlaylist ? [{
          id: resolvedPlaylist.id,
          name: resolvedPlaylist.name,
          trackCount: totalImported,
          addedCount: totalAdded
        }] : [];
        this._status.finishedAt = Date.now();
      }
      return {
        playlist: resolvedPlaylist ? this.playlists.getById(resolvedPlaylist.id) : null,
        importedCount: totalImported,
        addedCount: totalAdded,
        inProgress: false
      };
    }).catch((err) => {
      if (!firstPageDone) {
        firstPageDone = true;
        firstPageReject(err);
      }
      if (this._status.state === 'running' && this._status.phase === 'single_import') {
        this._status.state = 'error';
        this._status.error = err.message;
        this._status.finishedAt = Date.now();
      }
      throw err;
    });

    if (progressive) {
      this._status = {
        ...this._idleStatus(),
        state: 'running',
        platform: 'youtube',
        phase: 'single_import',
        totalPlaylists: 1,
        completedPlaylists: 0,
        currentPlaylistName: playlistName || `Playlist ${ytListId}`,
        startedAt: Date.now()
      };
      this._activePromise = runFull.catch(() => {});
      return await firstPagePromise;
    }

    const finalRes = await runFull;
    if (!finalRes) {
      return await firstPagePromise;
    }
    return finalRes;
  }

  async importPlaylistByUrl(rawUrl, { targetPlaylistId = null, playlistName = null, progressive = false } = {}) {
    const parsed = parseMediaUrl(rawUrl);
    if (!parsed) {
      const err = new Error('Link không hợp lệ. Hỗ trợ YouTube, YouTube Music, Spotify, Zing MP3 và NhacCuaTui.');
      err.status = 400;
      throw err;
    }
    const { cookie, oauthCredentials } = this._getYouTubeAuth();
    return this._importOrUpdatePlaylistPagewise({
      targetPlaylistId,
      playlistName,
      sourceUrl: rawUrl,
      sourceType: parsed.platform,
      ytListId: parsed.platform === 'youtube' && parsed.kind === 'playlist' ? parsed.id : null,
      cookie,
      oauthAccessToken: oauthCredentials?.access_token || null,
      progressive
    });
  }

  async syncSinglePlaylist(playlistId, { progressive = false } = {}) {
    const pl = this.playlists.getById(playlistId);
    if (!pl) {
      const err = new Error('Không tìm thấy playlist.');
      err.status = 404;
      throw err;
    }

    const sources = this.playlists.getAllSyncSources(playlistId);
    if (sources.length === 0) {
      const err = new Error('Playlist này được tạo thủ công và chưa gộp từ link nguồn nào để đồng bộ.');
      err.status = 400;
      throw err;
    }

    const { cookie, oauthCredentials } = this._getYouTubeAuth();
    const oauthAccessToken = oauthCredentials?.access_token || null;

    if (sources.length === 1) {
      const src = sources[0];
      const parsed = parseMediaUrl(src.source_url);
      return this._importOrUpdatePlaylistPagewise({
        playlistIdToUse: pl.id,
        sourceUrl: src.source_url,
        sourceType: src.source_type || pl.source_type || 'youtube',
        ytListId: parsed?.platform === 'youtube' && parsed?.kind === 'playlist' ? parsed.id : null,
        cookie,
        oauthAccessToken,
        progressive,
        respectExclusions: true
      });
    }

    // Multi-source merged playlist sync: sync EVERY merged source straight into pl.id,
    // deduplicating automatically and NEVER recreating deleted source playlists!
    const runAllSources = async () => {
      let totalImported = 0;
      let totalAdded = 0;
      let syncedCount = 0;
      for (const src of sources) {
        const parsed = parseMediaUrl(src.source_url);
        if (!parsed) continue;
        this._status.currentPlaylistName = `${pl.name} ← ${src.source_title || parsed.id}`;
        try {
          const res = await this._importOrUpdatePlaylistPagewise({
            playlistIdToUse: pl.id,
            sourceUrl: src.source_url,
            sourceType: src.source_type || parsed.platform || 'youtube',
            ytListId: parsed.platform === 'youtube' && parsed.kind === 'playlist' ? parsed.id : null,
            cookie,
            oauthAccessToken,
            progressive: false,
            respectExclusions: true
          });
          totalImported += res?.importedCount || 0;
          totalAdded += res?.addedCount || 0;
          syncedCount++;
        } catch {
          // Continue syncing remaining merged sources even if one fails
        }
        this._status.completedPlaylists = syncedCount;
      }

      const updated = this.playlists.getById(pl.id);
      if (this._status.state === 'running' && this._status.phase === 'multi_source_sync') {
        this._status.state = 'completed';
        this._status.importedPlaylists = [{
          id: pl.id,
          name: pl.name,
          trackCount: totalImported,
          addedCount: totalAdded
        }];
        this._status.finishedAt = Date.now();
      }
      return {
        playlist: updated,
        importedCount: totalImported,
        addedCount: totalAdded,
        syncedSourcesCount: syncedCount,
        totalSourcesCount: sources.length,
        inProgress: false
      };
    };

    if (progressive) {
      this._status = {
        ...this._idleStatus(),
        state: 'running',
        platform: 'youtube',
        phase: 'multi_source_sync',
        totalPlaylists: sources.length,
        completedPlaylists: 0,
        currentPlaylistName: `${pl.name} (${sources.length} nguồn gộp)`,
        startedAt: Date.now()
      };
      this._activePromise = runAllSources().catch((err) => {
        this._status.state = 'error';
        this._status.error = err.message;
        this._status.finishedAt = Date.now();
      });
      return {
        playlist: pl,
        importedCount: 0,
        addedCount: 0,
        syncedSourcesCount: 0,
        totalSourcesCount: sources.length,
        inProgress: true
      };
    }

    return runAllSources();
  }

  /**
   * Non-blocking background auto-sync for ALL playlists that have any linked source(s)
   * (including merged playlists whose sources A, B, C remain tracked in playlist_merged_sources).
   */
  syncAllSourcePlaylistsInBackground({ force = false, minIntervalMs = 5 * 60 * 1000 } = {}) {
    const now = Date.now();
    if (!force && this._lastAutoSyncAt && (now - this._lastAutoSyncAt) < minIntervalMs) {
      return { started: false, skipped: true, reason: 'recently_synced' };
    }
    if (this._autoSyncRunning || this._status.state === 'running') {
      return { started: false, skipped: true, reason: 'already_running' };
    }

    const targets = this.playlists.listPlaylistsWithSourceUrl();
    if (targets.length === 0) {
      return { started: false, skipped: true, reason: 'no_source_playlists' };
    }

    this._autoSyncRunning = true;
    this._lastAutoSyncAt = now;
    this._autoSyncState = {
      running: true,
      totalPlaylists: targets.length,
      completedPlaylists: 0,
      totalAdded: 0,
      startedAt: now,
      finishedAt: 0
    };

    (async () => {
      try {
        for (const pl of targets) {
          try {
            const res = await this.syncSinglePlaylist(pl.id, { progressive: false });
            this._autoSyncState.totalAdded += Number(res?.addedCount || 0);
          } catch {
            // Isolate individual playlist errors
          } finally {
            this._autoSyncState.completedPlaylists += 1;
          }
        }
      } finally {
        this._autoSyncRunning = false;
        this._autoSyncState.running = false;
        this._autoSyncState.finishedAt = Date.now();
      }
    })();

    return { started: true, playlistCount: targets.length, autoSync: { ...this._autoSyncState } };
  }

  startSyncInBackground(platform) {
    if (this._activePromise && this._status.state === 'running') {
      return this.getStatus();
    }
    this._status = {
      ...this._idleStatus(),
      state: 'running',
      platform,
      phase: 'account_sync',
      currentPlaylistName: 'Đang đồng bộ playlist đã lưu và tài khoản...',
      startedAt: Date.now()
    };

    this._activePromise = this.syncAccountPlaylists(platform)
      .catch((err) => {
        this._status = {
          ...this._status,
          state: 'error',
          authExpired: err?.code === 'YOUTUBE_AUTH_EXPIRED' || this._status.authExpired,
          error: err.message,
          finishedAt: Date.now()
        };
      })
      .finally(() => {
        this._activePromise = null;
      });

    return this.getStatus();
  }

  async syncAccountPlaylists(platform) {
    const cleanPlatform = String(platform || '').toLowerCase();
    const creds = this.accounts.getAccountCredentials(cleanPlatform);
    if (!creds) {
      throw new Error(`Chưa kết nối tài khoản ${cleanPlatform.toUpperCase()}.`);
    }

    this._status = {
      ...this._idleStatus(),
      state: 'running',
      platform: cleanPlatform,
      phase: 'account_sync',
      currentPlaylistName: 'Đang kiểm tra playlist hiện có...',
      startedAt: Date.now()
    };

    let cookie = creds.credentials?.cookie || null;
    const oauthCredentials = creds.credentials?.oauth || null;
    let oauthAccessToken = oauthCredentials?.access_token || null;

    // Step A: Refresh all existing saved playlists (including all merged source URLs recorded on each playlist)
    const allLocalPlaylists = this.playlists.listPlaylists();
    const syncedListIds = new Set();

    for (const existingPl of allLocalPlaylists) {
      const sources = this.playlists.getAllSyncSources(existingPl.id).filter((s) => {
        const p = parseMediaUrl(s.source_url);
        return p && p.platform === cleanPlatform;
      });
      if (sources.length === 0) continue;

      for (const src of sources) {
        const parsed = parseMediaUrl(src.source_url);
        if (parsed?.id) syncedListIds.add(parsed.id);
        this._status.totalPlaylists++;
        this._status.currentPlaylistName = sources.length > 1
          ? `${existingPl.name} ← ${src.source_title || parsed?.id || ''}`
          : existingPl.name;
        try {
          const res = await this._importOrUpdatePlaylistPagewise({
            playlistIdToUse: existingPl.id,
            sourceUrl: src.source_url,
            sourceType: src.source_type || existingPl.source_type || cleanPlatform,
            ytListId: parsed?.platform === 'youtube' && parsed?.kind === 'playlist' ? parsed.id : null,
            cookie,
            oauthAccessToken,
            progressive: false,
            respectExclusions: true
          });
          if (res?.importedCount > 0) {
            this._status.importedPlaylists.push({
              id: existingPl.id,
              name: existingPl.name,
              trackCount: res.importedCount,
              addedCount: res.addedCount
            });
          }
        } catch {
          // Continue refreshing other playlists/sources
        }
        this._status.completedPlaylists++;
      }
    }

    // Step B: Discover all playlists from the authenticated account
    let summaries = [];
    try {
      if (cleanPlatform === 'youtube') {
        const listRes = await this.yt.listUserPlaylists({
          cookie,
          oauthCredentials,
          onTokensUpdated: (updatedTokens) => {
            this.accounts.updateCredentials('youtube', { oauth: updatedTokens });
          }
        });
        if (Array.isArray(listRes)) {
          summaries = listRes;
        } else {
          summaries = listRes.playlists || [];
          oauthAccessToken = listRes.oauthAccessToken || oauthAccessToken;
        }
      } else if (cleanPlatform === 'spotify') {
        const token = creds.credentials?.accessToken;
        if (!token) throw new Error('Thiếu Spotify Access Token để đồng bộ playlist.');
        summaries = await this.importer.listSpotifyUserPlaylists(token);
      } else {
        throw new Error('Tự động đồng bộ playlist hiện hỗ trợ YouTube và Spotify.');
      }
    } catch (err) {
      if (err instanceof YouTubeAuthExpiredError || err?.code === 'YOUTUBE_AUTH_EXPIRED') {
        this.accounts.markStatus('youtube', 'expired');
        this._status.authExpired = true;
        this._status.state = 'error';
        this._status.error = err.message;
        this._status.finishedAt = Date.now();
        throw err;
      }
      throw err;
    }

    const pendingSummaries = summaries.filter((s) => !syncedListIds.has(s.playlistId));
    this._status.totalPlaylists += pendingSummaries.length;

    for (const summary of pendingSummaries) {
      this._status.currentPlaylistName = summary.title || summary.playlistId;
      this._status.currentPlaylistTracks = 0;
      try {
        const res = await this._importOrUpdatePlaylistPagewise({
          playlistName: summary.title,
          sourceUrl: summary.source_url,
          sourceType: `${cleanPlatform}_account`,
          ytListId: cleanPlatform === 'youtube' ? summary.playlistId : null,
          cookie,
          oauthAccessToken,
          progressive: false
        });
        if (res?.playlist && res.importedCount > 0) {
          this._status.importedPlaylists.push({
            id: res.playlist.id,
            name: res.playlist.name,
            trackCount: res.importedCount,
            addedCount: res.addedCount
          });
        }
      } catch {
        // Skip empty/inaccessible individual playlists like empty WL/LL
      }
      this._status.completedPlaylists++;
    }

    this._status.state = 'completed';
    this._status.currentPlaylistName = '';
    this._status.finishedAt = Date.now();
    return this.getStatus();
  }
}
