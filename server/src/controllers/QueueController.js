import { ShuffleEngine } from '../services/ShuffleEngine.js';

export class QueueController {
  constructor({ queueModel, trackModel, playlistModel, settingsModel }) {
    this.queue = queueModel;
    this.tracks = trackModel;
    this.playlists = playlistModel;
    this.settings = settingsModel;
  }

  _ensureTrackId(body) {
    if (body?.track) {
      const saved = this.tracks.upsertTrack(body.track);
      return saved.id;
    }
    if (body?.trackId) {
      const existing = this.tracks.getById(body.trackId);
      return existing ? existing.id : null;
    }
    return null;
  }

  getQueue = (req, res) => {
    res.json({ queue: this.queue.getQueue() });
  };

  playNow = (req, res) => {
    const trackId = this._ensureTrackId(req.body);
    if (!trackId) return res.status(400).json({ error: 'Không tìm thấy thông tin bài hát.' });
    const queue = this.queue.playNow(trackId, { sourcePlaylistId: req.body?.sourcePlaylistId || null });
    res.json({ queue });
  };

  playNext = (req, res) => {
    const trackId = this._ensureTrackId(req.body);
    if (!trackId) return res.status(400).json({ error: 'Không tìm thấy thông tin bài hát.' });
    const queue = this.queue.playNext(trackId, { sourcePlaylistId: req.body?.sourcePlaylistId || null });
    res.json({ queue });
  };

  addToEnd = (req, res) => {
    const trackId = this._ensureTrackId(req.body);
    if (!trackId) return res.status(400).json({ error: 'Không tìm thấy thông tin bài hát.' });
    const queue = this.queue.addToEnd(trackId, { sourcePlaylistId: req.body?.sourcePlaylistId || null });
    res.json({ queue });
  };

  select = (req, res) => {
    const { queueId, index } = req.body || {};
    let queue;
    if (queueId !== undefined && queueId !== null) {
      queue = this.queue.setCurrentByQueueId(Number(queueId));
    } else if (index !== undefined && index !== null) {
      queue = this.queue.setCurrentByIndex(Number(index));
    } else {
      return res.status(400).json({ error: 'Thiếu queueId hoặc index.' });
    }
    res.json({ queue });
  };

  next = (req, res) => {
    const wrap = Boolean(req.body?.wrap);
    res.json({ queue: this.queue.next({ wrap }) });
  };

  previous = (req, res) => {
    const wrap = Boolean(req.body?.wrap);
    res.json({ queue: this.queue.previous({ wrap }) });
  };

  reorder = (req, res) => {
    const { fromIndex, toIndex } = req.body || {};
    if (typeof fromIndex !== 'number' || typeof toIndex !== 'number') {
      return res.status(400).json({ error: 'fromIndex và toIndex phải là số.' });
    }
    res.json({ queue: this.queue.moveQueueItem(fromIndex, toIndex) });
  };

  shuffleRemaining = (req, res) => {
    const currentQueue = this.queue.getQueue();
    if (currentQueue.items.length <= 1) {
      return res.json({ queue: currentQueue });
    }
    const mode = req.body?.mode || this.settings.get('shuffle_mode', 'least_played_tier');
    const currentItem = currentQueue.currentItem;
    const shuffled = ShuffleEngine.shuffle(currentQueue.items, {
      mode,
      excludeTrackId: currentItem ? currentItem.id : null
    });
    const queue = this.queue.replaceQueue(
      shuffled.map((i) => i.id),
      { startIndex: 0, sourcePlaylistId: currentItem?.source_playlist_id || null }
    );
    res.json({ queue });
  };

  saveAsPlaylist = (req, res) => {
    const currentQueue = this.queue.getQueue();
    if (currentQueue.items.length === 0) {
      return res.status(400).json({ error: 'Danh sách đang phát đang trống.' });
    }
    const name = String(req.body?.name || '').trim() || `Hàng đợi (${new Date().toLocaleDateString('vi-VN')})`;
    const playlist = this.playlists.create({
      name,
      description: 'Lưu từ danh sách đang phát',
      source_type: 'custom'
    });
    const added = this.playlists.addTracksToPlaylist(
      playlist.id,
      currentQueue.items.map((item) => item.id)
    );
    res.status(201).json({ playlist: this.playlists.getById(playlist.id), added });
  };

  removeItem = (req, res) => {
    res.json({ queue: this.queue.removeQueueItem(req.params.queueId) });
  };

  clear = (req, res) => {
    res.json({ queue: this.queue.clearQueue() });
  };
}
