export class ApiClient {
  async request(url, options = {}) {
    const res = await fetch(url, {
      headers: {
        'Content-Type': 'application/json',
        ...(options.headers || {})
      },
      ...options
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error(data.error || `HTTP ${res.status}`);
    }
    return data;
  }

  getPlaylists() {
    return this.request('/api/playlists');
  }
  createPlaylist(payload) {
    return this.request('/api/playlists', { method: 'POST', body: JSON.stringify(payload) });
  }
  deletePlaylist(id) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}`, { method: 'DELETE' });
  }
  batchDeletePlaylists(playlistIds) {
    return this.request('/api/playlists/batch-delete', { method: 'POST', body: JSON.stringify({ playlistIds }) });
  }
  getPlaylistTracks(id, params = {}) {
    const qs = new URLSearchParams(params).toString();
    return this.request(`/api/playlists/${encodeURIComponent(id)}/tracks?${qs}`);
  }
  addTracksToPlaylist(id, payload) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}/tracks`, { method: 'POST', body: JSON.stringify(payload) });
  }
  removeTrackFromPlaylist(id, trackId) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}/tracks/${encodeURIComponent(trackId)}`, { method: 'DELETE' });
  }
  importPlaylistUrl(payload) {
    return this.request('/api/playlists/import', { method: 'POST', body: JSON.stringify(payload) });
  }
  syncPlaylist(id, payload = { progressive: true }) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}/sync`, { method: 'POST', body: JSON.stringify(payload) });
  }
  syncAllPlaylists(force = false) {
    return this.request('/api/playlists/sync-all', { method: 'POST', body: JSON.stringify({ force }) });
  }
  getPlaylistSources(id) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}/sources`);
  }
  addPlaylistSource(id, payload) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}/sources`, { method: 'POST', body: JSON.stringify(payload) });
  }
  enrichPlaylistMetadata(id, limit = 40) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}/enrich-metadata`, { method: 'POST', body: JSON.stringify({ limit }) });
  }
  mergePlaylists(payload) {
    return this.request('/api/playlists/merge', { method: 'POST', body: JSON.stringify(payload) });
  }
  playPlaylist(id, payload) {
    return this.request(`/api/playlists/${encodeURIComponent(id)}/play`, { method: 'POST', body: JSON.stringify(payload) });
  }

  search(q, source = 'all') {
    return this.request(`/api/search?q=${encodeURIComponent(q)}&source=${encodeURIComponent(source)}`);
  }
  getCharts({ country = 'VN', tab = '', browseId = '', refresh = false } = {}) {
    const qs = new URLSearchParams({ country });
    if (tab) qs.set('tab', tab);
    if (browseId) qs.set('browseId', browseId);
    if (refresh) qs.set('refresh', '1');
    return this.request(`/api/charts?${qs.toString()}`);
  }

  getQueue() {
    return this.request('/api/queue');
  }
  playNow(payload) {
    return this.request('/api/queue/play-now', { method: 'POST', body: JSON.stringify(payload) });
  }
  playNext(payload) {
    return this.request('/api/queue/play-next', { method: 'POST', body: JSON.stringify(payload) });
  }
  addToEnd(payload) {
    return this.request('/api/queue/add-end', { method: 'POST', body: JSON.stringify(payload) });
  }
  selectQueue(payload) {
    return this.request('/api/queue/select', { method: 'POST', body: JSON.stringify(payload) });
  }
  nextQueue(wrap = false) {
    return this.request('/api/queue/next', { method: 'POST', body: JSON.stringify({ wrap }) });
  }
  prevQueue(wrap = false) {
    return this.request('/api/queue/previous', { method: 'POST', body: JSON.stringify({ wrap }) });
  }
  reorderQueue(fromIndex, toIndex) {
    return this.request('/api/queue/reorder', { method: 'POST', body: JSON.stringify({ fromIndex, toIndex }) });
  }
  shuffleQueue(mode) {
    return this.request('/api/queue/shuffle', { method: 'POST', body: JSON.stringify({ mode }) });
  }
  saveQueueAsPlaylist(name) {
    return this.request('/api/queue/save-as-playlist', { method: 'POST', body: JSON.stringify({ name }) });
  }
  removeQueueItem(queueId) {
    return this.request(`/api/queue/${encodeURIComponent(queueId)}`, { method: 'DELETE' });
  }
  clearQueue() {
    return this.request('/api/queue', { method: 'DELETE' });
  }

  startPlayback(payload) {
    return this.request('/api/playback/start', { method: 'POST', body: JSON.stringify(payload) });
  }
  countPlay(payload) {
    return this.request('/api/playback/count', { method: 'POST', body: JSON.stringify(payload) });
  }
  reportProgress(payload) {
    return this.request('/api/playback/progress', { method: 'POST', body: JSON.stringify(payload) });
  }
  getHistory() {
    return this.request('/api/history');
  }

  resolveTrack(trackId) {
    return this.request(`/api/tracks/${encodeURIComponent(trackId)}/resolve`);
  }
  getTrackPlaylists(trackId) {
    return this.request(`/api/tracks/${encodeURIComponent(trackId)}/playlists`);
  }
  getVideoQualities(videoId) {
    return this.request(`/api/stream/${encodeURIComponent(videoId)}/qualities`);
  }

  getAccounts() {
    return this.request('/api/accounts');
  }
  connectYouTubeCookies(cookie) {
    return this.request('/api/accounts/youtube/cookies', { method: 'POST', body: JSON.stringify({ cookie }) });
  }
  startYouTubeOAuth() {
    return this.request('/api/accounts/youtube/oauth/start', { method: 'POST', body: JSON.stringify({}) });
  }
  getYouTubeOAuthStatus() {
    return this.request('/api/accounts/youtube/oauth/status');
  }
  connectPlatform(platform, payload) {
    return this.request(`/api/accounts/${encodeURIComponent(platform)}/connect`, { method: 'POST', body: JSON.stringify(payload) });
  }
  syncAccountPlaylists(platform) {
    return this.request(`/api/accounts/${encodeURIComponent(platform)}/sync-playlists`, { method: 'POST', body: JSON.stringify({}) });
  }
  getAccountSyncStatus() {
    return this.request('/api/accounts/sync-status');
  }
  disconnectPlatform(platform) {
    return this.request(`/api/accounts/${encodeURIComponent(platform)}`, { method: 'DELETE' });
  }

  getSettings() {
    return this.request('/api/settings');
  }
  updateSettings(payload) {
    return this.request('/api/settings', { method: 'PATCH', body: JSON.stringify(payload) });
  }
}
