import { Router } from 'express';

export function createApiRouter(controllers) {
  const router = Router();
  const {
    playlistController,
    searchController,
    queueController,
    playbackController,
    streamController,
    accountController,
    settingsController
  } = controllers;

  // Health & Settings & Sync
  router.get('/health', settingsController.health);
  router.get('/settings', settingsController.getSettings);
  router.patch('/settings', settingsController.updateSettings);
  router.get('/sync/export', settingsController.exportSync);
  router.post('/sync/import', settingsController.importSync);

  // Playlists (Unlimited capacity, multi-criteria sort, import, merge, smart shuffle play)
  router.get('/playlists', playlistController.list);
  router.post('/playlists', playlistController.create);
  router.post('/playlists/import', playlistController.importUrl);
  router.post('/playlists/merge', playlistController.merge);
  router.post('/playlists/batch-delete', playlistController.batchRemove);
  router.post('/playlists/sync-all', playlistController.syncAllPlaylists);
  router.get('/playlists/:id', playlistController.getOne);
  router.patch('/playlists/:id', playlistController.update);
  router.delete('/playlists/:id', playlistController.remove);
  router.get('/playlists/:id/sources', playlistController.getSources);
  router.post('/playlists/:id/sources', playlistController.addSource);
  router.get('/playlists/:id/tracks', playlistController.getTracks);
  router.post('/playlists/:id/tracks', playlistController.addTracks);
  router.delete('/playlists/:id/tracks/:trackId', playlistController.removeTrack);
  router.post('/playlists/:id/sync', playlistController.syncSinglePlaylist);
  router.post('/playlists/:id/enrich-metadata', playlistController.enrichMetadata);
  router.post('/playlists/:id/play', playlistController.play);

  // Search, Charts & URL preview
  router.get('/search', searchController.search);
  router.get('/charts', searchController.getCharts);
  router.post('/search/resolve-url', searchController.resolveUrl);

  // Now Playing Queue (separated from saved playlists)
  router.get('/queue', queueController.getQueue);
  router.post('/queue/play-now', queueController.playNow);
  router.post('/queue/play-next', queueController.playNext);
  router.post('/queue/add-end', queueController.addToEnd);
  router.post('/queue/select', queueController.select);
  router.post('/queue/next', queueController.next);
  router.post('/queue/previous', queueController.previous);
  router.post('/queue/reorder', queueController.reorder);
  router.post('/queue/shuffle', queueController.shuffleRemaining);
  router.post('/queue/save-as-playlist', queueController.saveAsPlaylist);
  router.delete('/queue/:queueId', queueController.removeItem);
  router.delete('/queue', queueController.clear);

  // Playback tracking (YouTube history + 100% red bar + user play count)
  router.post('/playback/start', playbackController.start);
  router.post('/playback/count', playbackController.countPlay);
  router.post('/playback/progress', playbackController.progress);
  router.get('/history', playbackController.getHistory);

  // Audio/Video stream proxy, MV qualities & track resolver
  router.get('/stream/:videoId/qualities', streamController.getVideoQualities);
  router.get('/stream/:videoId', streamController.streamAudio);
  router.get('/tracks/:trackId/resolve', streamController.resolveTrack);
  router.get('/tracks/:trackId/playlists', playlistController.getTrackMembership);

  // Platform accounts & auto-import playlists
  router.get('/accounts', accountController.list);
  router.get('/accounts/sync-status', accountController.getSyncStatus);
  router.post('/accounts/youtube/oauth/start', accountController.startYouTubeOAuth);
  router.get('/accounts/youtube/oauth/status', accountController.getYouTubeOAuthStatus);
  router.post('/accounts/youtube/cookies', accountController.connectYouTubeCookies);
  router.get('/accounts/spotify/auth-url', accountController.getSpotifyAuthUrl);
  router.get('/accounts/spotify/callback', accountController.spotifyCallback);
  router.post('/accounts/:platform/sync-playlists', accountController.syncAccountPlaylists);
  router.post('/accounts/:platform/connect', accountController.connectPlatform);
  router.delete('/accounts/:platform', accountController.disconnect);

  return router;
}
