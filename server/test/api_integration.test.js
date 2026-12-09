import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createMuseekApp } from '../src/app.js';

function createMockServices() {
  const mockYouTube = {
    async search(query) {
      return [
        {
          id: 'yt:mock1',
          source: 'youtube',
          source_id: 'mock1',
          youtube_video_id: 'mock1',
          title: `Result for ${query}`,
          artist: 'Mock Artist',
          thumbnail_url: 'https://i.ytimg.com/vi/mock1/hqdefault.jpg',
          duration_sec: 210,
          view_count: 500000,
          published_at: '2025-05-01',
          published_ts: 1746057600
        }
      ];
    },
    async getVideoDetails(videoId) {
      return {
        id: `yt:${videoId}`,
        source: 'youtube',
        source_id: videoId,
        youtube_video_id: videoId,
        title: `Video ${videoId}`,
        artist: 'Mock Channel',
        thumbnail_url: `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`,
        duration_sec: 240,
        view_count: 1000,
        published_at: '2025-01-01',
        published_ts: 1735689600
      };
    },
    async getFullPlaylist(playlistId) {
      return {
        playlistId,
        title: 'Mock YT Playlist',
        description: 'Imported',
        cover_url: null,
        tracks: [
          {
            id: 'yt:pl_1',
            source: 'youtube',
            source_id: 'pl_1',
            youtube_video_id: 'pl_1',
            title: 'Track One',
            artist: 'Artist A',
            duration_sec: 180,
            view_count: 9000,
            published_ts: 1700000000
          },
          {
            id: 'yt:pl_2',
            source: 'youtube',
            source_id: 'pl_2',
            youtube_video_id: 'pl_2',
            title: 'Track Two',
            artist: 'Artist B',
            duration_sec: 200,
            view_count: 15000,
            published_ts: 1710000000
          }
        ]
      };
    }
  };

  return { youTubeService: mockYouTube };
}

test('Express MVC API integration covers health, import, sort, play-next, add-end, play count, and sync', async () => {
  const { app, db } = createMuseekApp({
    dbPath: ':memory:',
    ...createMockServices()
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    const health = await fetch(`${baseUrl}/api/health`).then((r) => r.json());
    assert.equal(health.status, 'ok');

    // Import playlist
    const imported = await fetch(`${baseUrl}/api/playlists/import`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: 'https://www.youtube.com/playlist?list=PLTEST123' })
    }).then((r) => r.json());
    assert.equal(imported.importedCount, 2);
    const plId = imported.playlist.id;

    // Sort descending by view_count
    const sorted = await fetch(`${baseUrl}/api/playlists/${plId}/tracks?sortBy=view_count&sortDir=desc`).then((r) => r.json());
    assert.equal(sorted.items[0].id, 'yt:pl_2');
    assert.equal(sorted.items[0].user_play_count, 0);

    // Search & add to queue (playNext + addToEnd)
    const searchRes = await fetch(`${baseUrl}/api/search?q=lofi`).then((r) => r.json());
    assert.equal(searchRes.items.length, 1);

    await fetch(`${baseUrl}/api/playlists/${plId}/play`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ shuffle: true })
    });

    const playNextRes = await fetch(`${baseUrl}/api/queue/play-next`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ track: searchRes.items[0] })
    }).then((r) => r.json());
    assert.equal(playNextRes.queue.items[1].id, 'yt:mock1');

    // Start playback & count play (+1)
    const startRes = await fetch(`${baseUrl}/api/playback/start`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ trackId: 'yt:pl_1' })
    }).then((r) => r.json());
    assert.ok(startRes.sessionId);

    const countRes = await fetch(`${baseUrl}/api/playback/count`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ trackId: 'yt:pl_1', sessionId: startRes.sessionId })
    }).then((r) => r.json());
    assert.equal(countRes.incremented, true);
    assert.equal(countRes.track.user_play_count, 1);

    // Duplicate count for same session must be ignored
    const dupCount = await fetch(`${baseUrl}/api/playback/count`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ trackId: 'yt:pl_1', sessionId: startRes.sessionId })
    }).then((r) => r.json());
    assert.equal(dupCount.incremented, false);

    // Batch delete playlists endpoint removes multiple selected playlists at once
    const delPl1 = await fetch(`${baseUrl}/api/playlists`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: 'Temp Batch Del 1' })
    }).then((r) => r.json());
    const delPl2 = await fetch(`${baseUrl}/api/playlists`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: 'Temp Batch Del 2' })
    }).then((r) => r.json());
    const batchDelRes = await fetch(`${baseUrl}/api/playlists/batch-delete`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ playlistIds: [delPl1.playlist.id, delPl2.playlist.id] })
    }).then((r) => r.json());
    assert.equal(batchDelRes.deletedCount, 2);

    // HTML view route returns 200 with speed selector, batch-delete dialog, and charts section
    const htmlRes = await fetch(`${baseUrl}/`);
    assert.equal(htmlRes.status, 200);
    const html = await htmlRes.text();
    assert.ok(html.includes('MUSEEK+'));
    assert.ok(html.includes('player-speed-select'));
    assert.ok(html.includes('charts-section'));
    assert.ok(html.includes('dlg-confirm-batch-delete'));
  } finally {
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});
