import { ShuffleEngine } from '../services/ShuffleEngine.js';

export class PlaylistController {
  constructor({ playlistModel, trackModel, queueModel, settingsModel, youTubeService, multiPlatformImporter, accountPlaylistSyncService = null }) {
    this.playlists = playlistModel;
    this.tracks = trackModel;
    this.queue = queueModel;
    this.settings = settingsModel;
    this.yt = youTubeService;
    this.importer = multiPlatformImporter;
    this.syncService = accountPlaylistSyncService;
    this._enrichRunning = new Set();
  }

  list = (req, res) => {
    const items = this.playlists.listPlaylists();
    res.json({ items });
  };

  create = (req, res) => {
    const { name, description, cover_url } = req.body || {};
    if (!name || !String(name).trim()) {
      return res.status(400).json({ error: 'Tên playlist không được để trống.' });
    }
    const playlist = this.playlists.create({ name, description, cover_url });
    res.status(201).json({ playlist });
  };

  getOne = (req, res) => {
    const playlist = this.playlists.getById(req.params.id);
    if (!playlist) return res.status(404).json({ error: 'Không tìm thấy playlist.' });
    res.json({ playlist });
  };

  update = (req, res) => {
    const updated = this.playlists.update(req.params.id, req.body || {});
    if (!updated) return res.status(404).json({ error: 'Không tìm thấy playlist.' });
    res.json({ playlist: updated });
  };

  remove = (req, res) => {
    const ok = this.playlists.delete(req.params.id);
    if (!ok) return res.status(404).json({ error: 'Không tìm thấy playlist.' });
    res.json({ deleted: true });
  };

  batchRemove = (req, res) => {
    const ids = Array.isArray(req.body?.playlistIds) ? req.body.playlistIds.filter(Boolean) : [];
    if (ids.length === 0) {
      return res.status(400).json({ error: 'Cần chọn ít nhất 1 playlist để xóa.' });
    }
    let deletedCount = 0;
    for (const id of ids) {
      if (this.playlists.delete(String(id))) deletedCount++;
    }
    res.json({ deletedCount, requestedCount: ids.length });
  };

  getTracks = (req, res) => {
    const playlist = this.playlists.getById(req.params.id);
    if (!playlist) return res.status(404).json({ error: 'Không tìm thấy playlist.' });

    const data = this.playlists.getTracks(req.params.id, {
      sortBy: req.query.sortBy || 'position',
      sortDir: req.query.sortDir || 'asc',
      search: req.query.search || '',
      page: req.query.page || 1,
      limit: req.query.limit || 200
    });
    res.json({ playlist, ...data });
  };

  addTracks = async (req, res, next) => {
    try {
      const playlist = this.playlists.getById(req.params.id);
      if (!playlist) return res.status(404).json({ error: 'Không tìm thấy playlist.' });

      const body = req.body || {};
      let trackIds = [];

      if (Array.isArray(body.tracks) && body.tracks.length > 0) {
        trackIds = this.tracks.bulkUpsertTracks(body.tracks);
      } else if (body.track) {
        const saved = this.tracks.upsertTrack(body.track);
        trackIds = [saved.id];
      } else if (body.trackId) {
        const existing = this.tracks.getById(body.trackId);
        if (!existing) return res.status(404).json({ error: 'Không tìm thấy bài hát.' });
        trackIds = [existing.id];
      } else if (body.url) {
        const imported = await this.importer.importFromUrl(body.url);
        trackIds = this.tracks.bulkUpsertTracks(imported.tracks);
      } else {
        return res.status(400).json({ error: 'Thiếu dữ liệu bài hát hoặc đường dẫn.' });
      }

      const added = this.playlists.addTracksToPlaylist(playlist.id, trackIds);
      const updated = this.playlists.getById(playlist.id);
      res.status(201).json({ added, playlist: updated });
    } catch (err) {
      next(err);
    }
  };

  removeTrack = (req, res) => {
    const ok = this.playlists.removeTrackFromPlaylist(req.params.id, req.params.trackId);
    if (!ok) return res.status(404).json({ error: 'Không tìm thấy bài hát trong playlist.' });
    res.json({ removed: true, playlist: this.playlists.getById(req.params.id) });
  };

  importUrl = async (req, res, next) => {
    try {
      const { url, targetPlaylistId, playlistName, deduplicate = true, progressive = false } = req.body || {};
      if (!url || !String(url).trim()) {
        return res.status(400).json({ error: 'Vui lòng nhập link playlist hoặc bài hát.' });
      }

      if (this.syncService) {
        const result = await this.syncService.importPlaylistByUrl(String(url).trim(), {
          targetPlaylistId: targetPlaylistId || null,
          playlistName: playlistName || null,
          progressive: Boolean(progressive)
        });
        return res.status(201).json({
          playlist: result.playlist,
          importedCount: result.importedCount,
          addedCount: result.addedCount,
          inProgress: Boolean(result.inProgress),
          deduplicate
        });
      }

      const imported = await this.importer.importFromUrl(String(url).trim());
      if (!Array.isArray(imported.tracks) || imported.tracks.length === 0) {
        return res.status(422).json({
          error: 'Không tìm thấy bài hát nào trong link này (playlist trống hoặc đang ở chế độ riêng tư — hãy đăng nhập tài khoản YouTube trong mục Tài khoản để nhập playlist riêng tư).'
        });
      }
      const trackIds = this.tracks.bulkUpsertTracks(imported.tracks);

      let playlist;
      if (targetPlaylistId) {
        playlist = this.playlists.getById(targetPlaylistId);
        if (!playlist) return res.status(404).json({ error: 'Playlist đích không tồn tại.' });
      } else {
        playlist = this.playlists.create({
          name: String(playlistName || '').trim() || imported.playlistTitle || 'Imported Playlist',
          description: imported.description || '',
          cover_url: imported.cover_url || null,
          source_type: imported.sourceType || 'youtube',
          source_url: imported.sourceUrl || url
        });
      }

      const added = this.playlists.addTracksToPlaylist(playlist.id, trackIds);
      const updatedPlaylist = this.playlists.getById(playlist.id);

      this._scheduleMetadataEnrichment(imported.tracks);

      res.status(201).json({
        playlist: updatedPlaylist,
        importedCount: trackIds.length,
        addedCount: added,
        inProgress: false,
        deduplicate
      });
    } catch (err) {
      next(err);
    }
  };

  syncSinglePlaylist = async (req, res, next) => {
    try {
      if (!this.syncService) {
        return res.status(501).json({ error: 'Dịch vụ đồng bộ chưa sẵn sàng.' });
      }
      const progressive = Boolean(req.body?.progressive);
      const result = await this.syncService.syncSinglePlaylist(req.params.id, { progressive });
      res.json(result);
    } catch (err) {
      next(err);
    }
  };

  syncAllPlaylists = (req, res) => {
    if (!this.syncService) {
      return res.status(501).json({ error: 'Dịch vụ đồng bộ chưa sẵn sàng.' });
    }
    const force = Boolean(req.body?.force);
    const result = this.syncService.syncAllSourcePlaylistsInBackground({ force });
    res.json(result);
  };

  getSources = (req, res) => {
    const playlist = this.playlists.getById(req.params.id);
    if (!playlist) return res.status(404).json({ error: 'Không tìm thấy playlist.' });
    const sources = this.playlists.getAllSyncSources(playlist.id);
    res.json({ playlistId: playlist.id, sources });
  };

  addSource = (req, res) => {
    const playlist = this.playlists.getById(req.params.id);
    if (!playlist) return res.status(404).json({ error: 'Không tìm thấy playlist.' });
    const url = String(req.body?.sourceUrl || req.body?.url || '').trim();
    if (!url) return res.status(400).json({ error: 'Thiếu đường dẫn nguồn playlist.' });
    this.playlists.recordMergedSources(playlist.id, [{
      source_url: url,
      source_title: String(req.body?.sourceTitle || req.body?.title || ''),
      source_type: String(req.body?.sourceType || 'youtube')
    }]);
    res.status(201).json({
      playlist: this.playlists.getById(playlist.id),
      sources: this.playlists.getAllSyncSources(playlist.id)
    });
  };

  getTrackMembership = (req, res) => {
    const trackId = String(req.params.trackId || '').trim();
    if (!trackId) return res.json({ playlistIds: [] });
    const playlistIds = this.playlists.getPlaylistIdsContainingTrack(trackId);
    res.json({ trackId, playlistIds });
  };

  enrichMetadata = async (req, res, next) => {
    try {
      const playlist = this.playlists.getById(req.params.id);
      if (!playlist) return res.status(404).json({ error: 'Không tìm thấy playlist.' });
      const limit = Math.max(1, Math.min(80, Number(req.body?.limit) || 40));
      const missing = this.playlists.getTracksMissingMetadata(playlist.id, limit);
      let updatedCount = 0;

      for (let i = 0; i < missing.length; i += 4) {
        const batch = missing.slice(i, i + 4);
        await Promise.allSettled(
          batch.map(async (item) => {
            try {
              const details = await this.yt.getVideoDetails(item.youtube_video_id);
              if (details.view_count > 0 || details.published_ts > 0 || details.duration_sec > 0) {
                this.tracks.updateMetadata(item.id, details);
                updatedCount++;
              }
            } catch {
              // Skip failed item
            }
          })
        );
      }

      const remaining = this.playlists.getTracksMissingMetadata(playlist.id, 1).length;
      res.json({ updatedCount, checkedCount: missing.length, hasMore: remaining > 0 });
    } catch (err) {
      next(err);
    }
  };

  merge = (req, res) => {
    const { sourcePlaylistIds, targetPlaylistId, newPlaylistName, deduplicate = true } = req.body || {};
    if (!Array.isArray(sourcePlaylistIds) || sourcePlaylistIds.length < 1) {
      return res.status(400).json({ error: 'Cần chọn ít nhất 1 playlist nguồn để nối.' });
    }
    const merged = this.playlists.mergePlaylists({
      sourcePlaylistIds,
      targetPlaylistId: targetPlaylistId || null,
      newPlaylistName: newPlaylistName || null,
      deduplicate: Boolean(deduplicate)
    });
    res.status(201).json({ playlist: merged });
  };

  play = (req, res) => {
    const playlist = this.playlists.getById(req.params.id);
    if (!playlist) return res.status(404).json({ error: 'Không tìm thấy playlist.' });

    const {
      shuffle = false,
      shuffleMode,
      startTrackId = null,
      sortBy = 'position',
      sortDir = 'asc'
    } = req.body || {};

    let orderedTrackIds = [];
    if (shuffle) {
      const meta = this.playlists.getAllTrackShuffleMeta(playlist.id);
      const mode = shuffleMode || this.settings.get('shuffle_mode', 'least_played_tier');
      const shuffled = ShuffleEngine.shuffle(meta, {
        mode,
        excludeTrackId: startTrackId || null
      });
      orderedTrackIds = shuffled.map((item) => item.track_id);
    } else {
      orderedTrackIds = this.playlists.getAllTrackIdsOrdered(playlist.id, { sortBy, sortDir });
    }

    let startIndex = 0;
    if (startTrackId && !shuffle) {
      const idx = orderedTrackIds.indexOf(startTrackId);
      if (idx >= 0) startIndex = idx;
    }

    const queue = this.queue.replaceQueue(orderedTrackIds, {
      startIndex,
      sourcePlaylistId: playlist.id
    });

    res.json({ queue, shuffled: Boolean(shuffle), totalQueued: orderedTrackIds.length });
  };

  _scheduleMetadataEnrichment(tracks) {
    if (!this.yt || !Array.isArray(tracks)) return;
    const candidates = tracks.filter(
      (t) => t.youtube_video_id && (!t.published_ts || !t.view_count) && !this._enrichRunning.has(t.id)
    );
    if (candidates.length === 0) return;

    // Enrich up to 150 items in polite background batches of 4 so sorting by date/views becomes complete
    const toProcess = candidates.slice(0, 150);
    for (const c of toProcess) this._enrichRunning.add(c.id);

    (async () => {
      for (let i = 0; i < toProcess.length; i += 4) {
        const batch = toProcess.slice(i, i + 4);
        await Promise.allSettled(
          batch.map(async (item) => {
            try {
              const details = await this.yt.getVideoDetails(item.youtube_video_id);
              this.tracks.updateMetadata(item.id, details);
            } catch {
              // Ignore transient enrichment failures
            } finally {
              this._enrichRunning.delete(item.id);
            }
          })
        );
      }
    })().catch(() => {});
  }
}
