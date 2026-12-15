import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { createMuseekApp } from '../src/app.js';
import {
  normalizePlaylistOrVideoItem,
  extractUserPlaylistsFromBrowseJson,
  parseViewCountText,
  findContinuationToken,
  YouTubeAuthExpiredError
} from '../src/services/YouTubeService.js';
import { canonicalizeSourceUrl } from '../src/models/PlaylistModel.js';
import { createDatabase } from '../src/models/Database.js';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { PlaybackTrackerService } from '../src/services/PlaybackTrackerService.js';

test('normalizePlaylistOrVideoItem extracts LockupView and raw lockupViewModel items with Vietnamese view counts', () => {
  assert.equal(parseViewCountText('1,9\u00a0T'), 1_900_000_000);
  assert.equal(parseViewCountText('4,5 Tr'), 4_500_000);

  const lockupView = {
    type: 'LockupView',
    content_id: 'kPa7bsKwL-c',
    content_type: 'VIDEO',
    duration: { text: '4:13', seconds: 253 },
    content_image: {
      image: [{ url: 'https://i.ytimg.com/vi/kPa7bsKwL-c/hqdefault.jpg', width: 336, height: 188 }]
    },
    metadata: {
      title: { text: 'Lady Gaga, Bruno Mars - Die With A Smile' },
      metadata: {
        metadata_rows: [
          { metadata_parts: [{ text: { text: 'Lady Gaga', endpoint: { payload: { browseId: 'UCNL1Zad' } } } }] },
          { metadata_parts: [{ text: { text: '1,9\u00a0T' } }, { text: { text: '2 năm trước' } }] }
        ]
      }
    }
  };

  const norm1 = normalizePlaylistOrVideoItem(lockupView);
  assert.equal(norm1.id, 'yt:kPa7bsKwL-c');
  assert.equal(norm1.title, 'Lady Gaga, Bruno Mars - Die With A Smile');
  assert.equal(norm1.artist, 'Lady Gaga');
  assert.equal(norm1.duration_sec, 253);
  assert.equal(norm1.view_count, 1_900_000_000);
  assert.ok(norm1.published_ts > 0);

  const rawLvm = {
    contentId: 'dQw4w9WgXcQ',
    contentType: 'LOCKUP_CONTENT_TYPE_VIDEO',
    contentImage: {
      thumbnailViewModel: {
        image: { sources: [{ url: 'https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg', width: 336 }] },
        overlays: [{ thumbnailBottomOverlayViewModel: { badges: [{ thumbnailBadgeViewModel: { text: '3:33' } }] } }]
      }
    },
    metadata: {
      lockupMetadataViewModel: {
        title: { content: 'Never Gonna Give You Up' },
        metadata: {
          contentMetadataViewModel: {
            metadataRows: [
              { metadataParts: [{ text: { content: 'Rick Astley' } }] },
              { metadataParts: [{ text: { content: '1.5B views' } }, { text: { content: '15 years ago' } }] }
            ]
          }
        }
      }
    }
  };

  const norm2 = normalizePlaylistOrVideoItem(rawLvm);
  assert.equal(norm2.id, 'yt:dQw4w9WgXcQ');
  assert.equal(norm2.duration_sec, 213);
  assert.equal(norm2.view_count, 1_500_000_000);
});

test('extractUserPlaylistsFromBrowseJson extracts both lockupViewModel and musicTwoRowItemRenderer playlists', () => {
  const sampleBrowse = {
    contents: [
      {
        lockupViewModel: {
          contentId: 'PL_USER_1',
          contentType: 'LOCKUP_CONTENT_TYPE_PLAYLIST',
          metadata: { lockupMetadataViewModel: { title: { content: 'My Chill Mix' } } },
          contentImage: {
            collectionThumbnailViewModel: {
              primaryThumbnail: { thumbnailViewModel: { image: { sources: [{ url: 'https://img/1.jpg', width: 400 }] } } }
            }
          }
        }
      },
      {
        musicTwoRowItemRenderer: {
          title: { runs: [{ text: 'YTM Favorites' }] },
          navigationEndpoint: { browseEndpoint: { browseId: 'VLPL_YTM_2' } },
          thumbnailRenderer: { musicThumbnailRenderer: { thumbnail: { thumbnails: [{ url: 'https://img/2.jpg', width: 300 }] } } }
        }
      }
    ]
  };

  const list = extractUserPlaylistsFromBrowseJson(sampleBrowse);
  assert.equal(list.length, 2);
  assert.equal(list[0].playlistId, 'PL_USER_1');
  assert.equal(list[0].title, 'My Chill Mix');
  assert.equal(list[1].playlistId, 'PL_YTM_2');
  assert.equal(list[1].title, 'YTM Favorites');
});

test('Auto-import user playlists on YouTube login is idempotent and empty link import returns HTTP 422', async () => {
  const mockYouTube = {
    async listUserPlaylists() {
      return [
        { playlistId: 'PL_AUTO_1', title: 'Auto Saved 1', cover_url: null, source_url: 'https://www.youtube.com/playlist?list=PL_AUTO_1' },
        { playlistId: 'PL_AUTO_EMPTY', title: 'Empty', cover_url: null, source_url: 'https://www.youtube.com/playlist?list=PL_AUTO_EMPTY' }
      ];
    },
    async getFullPlaylist(id) {
      if (id === 'PL_AUTO_EMPTY') {
        return { playlistId: id, title: 'Empty', tracks: [] };
      }
      return {
        playlistId: id,
        title: 'Auto Saved 1',
        tracks: [
          { id: 'yt:a1', source: 'youtube', source_id: 'a1', youtube_video_id: 'a1', title: 'Song A1', artist: 'Artist A', duration_sec: 180 },
          { id: 'yt:a2', source: 'youtube', source_id: 'a2', youtube_video_id: 'a2', title: 'Song A2', artist: 'Artist B', duration_sec: 200 }
        ]
      };
    }
  };
  const mockTracker = {
    async verifyYouTubeCookies() {
      return { valid: true, displayName: 'Test Channel', avatarUrl: null };
    }
  };

  const { app, db } = createMuseekApp({
    dbPath: ':memory:',
    youTubeService: mockYouTube,
    playbackTrackerService: mockTracker
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. Login with waitForSync=true triggers auto-import
    const loginRes = await fetch(`${baseUrl}/api/accounts/youtube/cookies`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ cookie: 'SAPISID=test; SID=xyz', waitForSync: true })
    }).then((r) => r.json());

    assert.equal(loginRes.account.display_name, 'Test Channel');
    assert.equal(loginRes.autoImport.state, 'completed');
    assert.equal(loginRes.autoImport.importedPlaylists.length, 1);
    assert.equal(loginRes.autoImport.totalTracksImported, 2);

    // 2. Re-sync does not duplicate existing playlist
    await fetch(`${baseUrl}/api/accounts/youtube/sync-playlists`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ waitForSync: true })
    });
    const pls = await fetch(`${baseUrl}/api/playlists`).then((r) => r.json());
    assert.equal(pls.items.length, 1);
    assert.equal(pls.items[0].track_count, 2);
    assert.equal(pls.items[0].unplayed_count, 2);

    // 3. Empty playlist URL returns 422 instead of creating empty playlist
    const emptyImport = await fetch(`${baseUrl}/api/playlists/import`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: 'https://www.youtube.com/playlist?list=PL_AUTO_EMPTY' })
    });
    assert.equal(emptyImport.status, 422);
    const plsAfter = await fetch(`${baseUrl}/api/playlists`).then((r) => r.json());
    assert.equal(plsAfter.items.length, 1);
  } finally {
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});

test('Progressive onPage import, findByYouTubeListId dedupe, single-playlist re-sync, and expired cookie handling', async () => {
  const mockYouTube = {
    async listUserPlaylists() {
      throw new YouTubeAuthExpiredError('Cookie đã hết hạn.');
    },
    async getFullPlaylist(id, { onPage } = {}) {
      const page1 = [
        { id: 'yt:p1', source: 'youtube', source_id: 'p1', youtube_video_id: 'p1', title: 'Track 1', artist: 'A1', duration_sec: 180 },
        { id: 'yt:p2', source: 'youtube', source_id: 'p2', youtube_video_id: 'p2', title: 'Track 2', artist: 'A2', duration_sec: 190 }
      ];
      const page2 = [
        { id: 'yt:p3', source: 'youtube', source_id: 'p3', youtube_video_id: 'p3', title: 'Track 3', artist: 'A3', duration_sec: 200 }
      ];
      if (onPage) {
        await onPage({ pageIndex: 1, tracks: page1, totalSoFar: 2, title: 'My Big Mix', description: '', cover_url: null, hasMore: true });
        await new Promise((r) => setTimeout(r, 20));
        await onPage({ pageIndex: 2, tracks: page2, totalSoFar: 3, title: 'My Big Mix', description: '', cover_url: null, hasMore: false });
      }
      return { playlistId: id, title: 'My Big Mix', tracks: [...page1, ...page2] };
    }
  };
  const mockTracker = {
    async verifyYouTubeCookies() {
      return { valid: true, displayName: 'User', avatarUrl: null };
    }
  };

  const { app, db, controllers } = createMuseekApp({
    dbPath: ':memory:',
    youTubeService: mockYouTube,
    playbackTrackerService: mockTracker
  });

  // Pre-create an empty playlist with old URL (different &si= param) simulating the user's state
  const emptyPl = controllers.playlistController.playlists.create({
    name: 'Âm nhạc 🎶',
    source_type: 'youtube',
    source_url: 'https://youtube.com/playlist?list=PL_BIG_MIX&si=OLD_SI'
  });

  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // 1. Progressive import with a new &si= param updates existing playlist instead of creating duplicate
    const progRes = await fetch(`${baseUrl}/api/playlists/import`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ url: 'https://youtube.com/playlist?list=PL_BIG_MIX&si=NEW_SI', progressive: true })
    }).then((r) => r.json());

    assert.equal(progRes.playlist.id, emptyPl.id);
    assert.equal(progRes.inProgress, true);
    assert.equal(progRes.importedCount, 2);

    // Wait for page 2 background finish
    await new Promise((r) => setTimeout(r, 80));
    const afterFull = await fetch(`${baseUrl}/api/playlists/${emptyPl.id}`).then((r) => r.json());
    assert.equal(afterFull.playlist.track_count, 3);

    // 2. Single-playlist re-sync endpoint
    const resyncRes = await fetch(`${baseUrl}/api/playlists/${emptyPl.id}/sync`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ progressive: false })
    }).then((r) => r.json());
    assert.equal(resyncRes.importedCount, 3);

    // 3. Expired YouTube cookie marks account 'expired' explicitly while still refreshing existing local playlists
    await fetch(`${baseUrl}/api/accounts/youtube/cookies`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ cookie: 'SAPISID=expired', autoImport: false })
    });
    const syncRes = await fetch(`${baseUrl}/api/accounts/youtube/sync-playlists`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ waitForSync: true })
    });
    assert.equal(syncRes.status, 500);
    const accs = await fetch(`${baseUrl}/api/accounts`).then((r) => r.json());
    const ytAcc = accs.items.find((a) => a.platform === 'youtube');
    assert.equal(ytAcc.status, 'expired');
  } finally {
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});

test('PlaybackTrackerService sends Bearer Authorization header when using OAuth accessToken', async () => {
  const seenAuthHeaders = [];
  const mockFetch = async (url, opts) => {
    seenAuthHeaders.push(opts?.headers?.Authorization || '');
    if (String(url).includes('/youtubei/v1/player')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          videoDetails: { lengthSeconds: '120' },
          playbackTracking: {
            videostatsPlaybackUrl: { baseUrl: 'https://s.youtube.com/api/stats/playback?ns=yt' },
            videostatsWatchtimeUrl: { baseUrl: 'https://s.youtube.com/api/stats/watchtime?ns=yt' }
          }
        })
      };
    }
    return { ok: true, status: 204, json: async () => ({}) };
  };

  const tracker = new PlaybackTrackerService({ fetchImpl: mockFetch });
  const started = await tracker.startSession('vidOAuth', { accessToken: 'OAUTH_TOKEN_XYZ' });
  assert.equal(started.synced, true);
  assert.equal(seenAuthHeaders[0], 'Bearer OAUTH_TOKEN_XYZ');
  assert.equal(seenAuthHeaders[1], 'Bearer OAUTH_TOKEN_XYZ');
});

test('Merged playlist syncs ALL merged source URLs even after source playlists are deleted, deduplicating without recreating them', async () => {
  const remoteMap = {
    PL_MAIN_1: [
      { id: 'yt:s1', source: 'youtube', source_id: 's1', youtube_video_id: 's1', title: 'Song 1', artist: 'A1', duration_sec: 180 }
    ],
    PL_SRC_2: [
      { id: 'yt:s2', source: 'youtube', source_id: 's2', youtube_video_id: 's2', title: 'Song 2', artist: 'A2', duration_sec: 190 }
    ],
    PL_SRC_3: [
      { id: 'yt:s3', source: 'youtube', source_id: 's3', youtube_video_id: 's3', title: 'Song 3', artist: 'A3', duration_sec: 200 }
    ]
  };

  const mockYt = {
    async getFullPlaylist(listId, { onPage } = {}) {
      const tracks = remoteMap[listId] || [];
      if (onPage && tracks.length) {
        await onPage({ pageIndex: 1, tracks, totalSoFar: tracks.length, title: listId, hasMore: false });
      }
      return { playlistId: listId, title: listId, description: '', cover_url: null, tracks };
    },
    async listUserPlaylists() {
      return [];
    }
  };

  const { app, db, controllers } = createMuseekApp({ dbPath: ':memory:', youTubeService: mockYt });
  const playlistModel = controllers.playlistController.playlists;
  const trackModel = controllers.playlistController.tracks;
  const server = await new Promise((resolve) => {
    const s = app.listen(0, '127.0.0.1', () => resolve(s));
  });
  const baseUrl = `http://127.0.0.1:${server.address().port}`;

  try {
    // 1. Create playlists 1, 2, 3 with their source URLs and initial tracks
    const pl1 = playlistModel.create({ name: 'Âm nhạc', source_type: 'youtube', source_url: 'https://youtube.com/playlist?list=PL_MAIN_1' });
    const pl2 = playlistModel.create({ name: 'Playlist 2', source_type: 'youtube', source_url: 'https://youtube.com/playlist?list=PL_SRC_2' });
    const pl3 = playlistModel.create({ name: 'Playlist 3', source_type: 'youtube', source_url: 'https://youtube.com/playlist?list=PL_SRC_3' });
    playlistModel.addTracksToPlaylist(pl1.id, trackModel.bulkUpsertTracks(remoteMap.PL_MAIN_1));
    playlistModel.addTracksToPlaylist(pl2.id, trackModel.bulkUpsertTracks(remoteMap.PL_SRC_2));
    playlistModel.addTracksToPlaylist(pl3.id, trackModel.bulkUpsertTracks(remoteMap.PL_SRC_3));

    // 2. Merge playlists 2 and 3 into playlist 1 (Âm nhạc)
    const mergeRes = await fetch(`${baseUrl}/api/playlists/merge`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        sourcePlaylistIds: [pl2.id, pl3.id],
        targetPlaylistId: pl1.id,
        deduplicate: true
      })
    }).then((r) => r.json());
    assert.equal(mergeRes.playlist.id, pl1.id);
    assert.equal(mergeRes.playlist.track_count, 3);
    assert.equal(mergeRes.playlist.merged_source_count, 3);

    // 3. Delete playlists 2 and 3 from the library!
    playlistModel.delete(pl2.id);
    playlistModel.delete(pl3.id);
    assert.equal(playlistModel.listPlaylists().length, 1);

    // Verify all 3 source URLs are STILL preserved on playlist 1
    const syncSources = playlistModel.getAllSyncSources(pl1.id);
    assert.equal(syncSources.length, 3);

    // 4. Add brand-new songs + a duplicate to PL_SRC_2 and PL_SRC_3 on YouTube
    remoteMap.PL_SRC_2.push(
      { id: 'yt:s1', source: 'youtube', source_id: 's1', youtube_video_id: 's1', title: 'Song 1 Dup', artist: 'A1', duration_sec: 180 },
      { id: 'yt:s2_new', source: 'youtube', source_id: 's2_new', youtube_video_id: 's2_new', title: 'New From PL2', artist: 'A2', duration_sec: 210 }
    );
    remoteMap.PL_SRC_3.push(
      { id: 'yt:s3_new', source: 'youtube', source_id: 's3_new', youtube_video_id: 's3_new', title: 'New From PL3', artist: 'A3', duration_sec: 220 }
    );

    // 5. Sync from source inside Playlist 1 (Âm nhạc)
    const syncRes = await fetch(`${baseUrl}/api/playlists/${pl1.id}/sync`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ progressive: false })
    }).then((r) => r.json());

    assert.equal(syncRes.syncedSourcesCount, 3);
    assert.equal(syncRes.addedCount, 2); // Only s2_new and s3_new added; s1 dup skipped!
    assert.equal(syncRes.playlist.track_count, 5);

    // Verify playlists 2 & 3 were NOT recreated outside in the library!
    const allPlaylistsAfter = playlistModel.listPlaylists();
    assert.equal(allPlaylistsAfter.length, 1);
    assert.equal(allPlaylistsAfter[0].id, pl1.id);

    const trackIds = playlistModel.getTracks(pl1.id, { limit: 100 }).items.map((t) => t.id);
    assert.ok(trackIds.includes('yt:s2_new'));
    assert.ok(trackIds.includes('yt:s3_new'));

    // 6. Add a manual local-only track AND delete track s2 (which came from PL_SRC_2) inside Âm nhạc
    const manualTrackId = trackModel.upsertTrack({
      id: 'yt:manual_extra',
      source: 'youtube',
      source_id: 'manual_extra',
      youtube_video_id: 'manual_extra',
      title: 'Manually Added Beyond 5000',
      artist: 'Local User',
      duration_sec: 195
    }).id;
    playlistModel.addTracksToPlaylist(pl1.id, [manualTrackId]);
    playlistModel.removeTrackFromPlaylist(pl1.id, 'yt:s2');

    // Re-sync again from all 3 YouTube sources:
    // - deleted 'yt:s2' MUST NOT reappear (excluded tombstone respected)
    // - manually added 'yt:manual_extra' MUST remain untouched (additive sync only)
    const resyncAfterDelete = await fetch(`${baseUrl}/api/playlists/${pl1.id}/sync`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ progressive: false })
    }).then((r) => r.json());
    assert.equal(resyncAfterDelete.addedCount, 0);
    const idsAfterDeleteSync = playlistModel.getTracks(pl1.id, { limit: 100 }).items.map((t) => t.id);
    assert.equal(idsAfterDeleteSync.includes('yt:s2'), false);
    assert.equal(idsAfterDeleteSync.includes('yt:manual_extra'), true);

    // 7. Explicitly re-adding 'yt:s2' manually clears its exclusion tombstone cleanly
    const reAdded = playlistModel.addTracksToPlaylist(pl1.id, ['yt:s2']);
    assert.equal(reAdded, 1);
    assert.equal(playlistModel.getTracks(pl1.id, { limit: 100 }).items.some((t) => t.id === 'yt:s2'), true);
  } finally {
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});

test('findContinuationToken ignores sortFilterSubMenuRenderer & contents[1] recommendations, follows real playlist pagination', () => {
  const initialPage = {
    contents: {
      twoColumnBrowseResultsRenderer: {
        tabs: [{
          tabRenderer: {
            content: {
              sectionListRenderer: {
                contents: [
                  {
                    itemSectionRenderer: {
                      header: {
                        sortFilterSubMenuRenderer: {
                          subMenuItems: [{
                            title: 'Date added (newest)',
                            serviceEndpoint: { continuationCommand: { token: 'BAD_SORT_TOKEN' } }
                          }]
                        }
                      },
                      contents: [
                        { lockupViewModel: { contentId: 'vid001' } },
                        {
                          continuationItemViewModel: {
                            continuationCommand: {
                              innertubeCommand: {
                                continuationCommand: { token: 'REAL_PAGE_2_TOKEN' }
                              }
                            }
                          }
                        }
                      ]
                    }
                  },
                  {
                    continuationItemViewModel: {
                      continuationCommand: {
                        innertubeCommand: {
                          continuationCommand: { token: 'BAD_RECOMMENDED_SHELF_TOKEN' }
                        }
                      }
                    }
                  }
                ]
              }
            }
          }
        }]
      }
    }
  };

  assert.equal(findContinuationToken(initialPage, new Set()), 'REAL_PAGE_2_TOKEN');
  // Once REAL_PAGE_2_TOKEN is seen, must NOT jump to BAD_SORT_TOKEN or BAD_RECOMMENDED_SHELF_TOKEN
  assert.equal(findContinuationToken(initialPage, new Set(['REAL_PAGE_2_TOKEN'])), null);

  const page2Response = {
    onResponseReceivedActions: [{
      appendContinuationItemsAction: {
        continuationItems: [
          { lockupViewModel: { contentId: 'vid101' } },
          {
            continuationItemRenderer: {
              continuationEndpoint: {
                continuationCommand: { token: 'REAL_PAGE_3_TOKEN' }
              }
            }
          }
        ]
      }
    }]
  };
  assert.equal(findContinuationToken(page2Response, new Set(['REAL_PAGE_2_TOKEN'])), 'REAL_PAGE_3_TOKEN');
  assert.equal(findContinuationToken(page2Response, new Set(['REAL_PAGE_2_TOKEN', 'REAL_PAGE_3_TOKEN'])), null);
});

test('Sort by added_at DESC puts newly synced tracks first, track membership endpoint prevents duplicates, startup auto-sync & legacy migration work safely', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'museek-migration-'));
  const tmpDbPath = path.join(tmpDir, 'legacy.sqlite');

  // 1. Verify safe legacy migration: existing playlists with source_url (without playlist_merged_sources rows) migrate with zero data loss
  const legacyDb = createDatabase(tmpDbPath);
  const now = Date.now();
  legacyDb.prepare(`
    INSERT INTO playlists (id, name, description, source_type, source_url, created_at, updated_at)
    VALUES ('pl_legacy_a', 'Legacy A', '', 'youtube', 'https://music.youtube.com/playlist?list=VLPL_LEGACY_A&si=abc123', ?, ?)
  `).run(now - 5000, now - 5000);
  legacyDb.prepare('DELETE FROM playlist_merged_sources').run();
  legacyDb.close();

  const migratedDb = createDatabase(tmpDbPath);
  const migratedRows = migratedDb.prepare('SELECT source_url FROM playlist_merged_sources WHERE playlist_id = ?').all('pl_legacy_a');
  assert.equal(migratedRows.length, 1);
  assert.equal(migratedRows[0].source_url, 'https://www.youtube.com/playlist?list=PL_LEGACY_A');
  assert.equal(canonicalizeSourceUrl('https://music.youtube.com/playlist?list=VLPL_LEGACY_A&si=xyz'), 'https://www.youtube.com/playlist?list=PL_LEGACY_A');
  migratedDb.close();
  fs.rmSync(tmpDir, { recursive: true, force: true });

  // 2. End-to-end API test: added_at DESC sort, /api/tracks/:id/playlists membership, /api/playlists/sync-all background auto-sync, sync export/import
  const remoteMap = {
    PL_A: [
      { id: 'yt:old_a1', source: 'youtube', source_id: 'old_a1', youtube_video_id: 'old_a1', title: 'Old A1', artist: 'A', duration_sec: 180 }
    ],
    PL_B: [
      { id: 'yt:old_b1', source: 'youtube', source_id: 'old_b1', youtube_video_id: 'old_b1', title: 'Old B1', artist: 'B', duration_sec: 185 }
    ]
  };
  const mockYt = {
    async getFullPlaylist(listId) {
      return { playlistId: listId, title: listId, description: '', cover_url: null, tracks: remoteMap[listId] || [] };
    },
    async listUserPlaylists() { return []; }
  };

  const { app, db, controllers } = createMuseekApp({ dbPath: ':memory:', youTubeService: mockYt });
  const playlistModel = controllers.playlistController.playlists;
  const trackModel = controllers.playlistController.tracks;
  const server = await new Promise((resolve) => {
    const s = app.listen(0, '127.0.0.1', () => resolve(s));
  });
  const baseUrl = `http://127.0.0.1:${server.address().port}`;

  try {
    const plA = playlistModel.create({ name: 'Playlist A', source_type: 'youtube', source_url: 'https://www.youtube.com/playlist?list=PL_A' });
    const plB = playlistModel.create({ name: 'Playlist B', source_type: 'youtube', source_url: 'https://www.youtube.com/playlist?list=PL_B' });
    const plOther = playlistModel.create({ name: 'Other Playlist' });

    playlistModel.addTracksToPlaylist(plA.id, trackModel.bulkUpsertTracks(remoteMap.PL_A));
    playlistModel.addTracksToPlaylist(plB.id, trackModel.bulkUpsertTracks(remoteMap.PL_B));

    // Merge B into A, then delete B
    playlistModel.mergePlaylists({ sourcePlaylistIds: [plB.id], targetPlaylistId: plA.id, deduplicate: true });
    playlistModel.delete(plB.id);

    // Check membership API BEFORE adding to plOther
    const mem1 = await fetch(`${baseUrl}/api/tracks/${encodeURIComponent('yt:old_b1')}/playlists`).then((r) => r.json());
    assert.deepEqual(mem1.playlistIds, [plA.id]);

    // Adding the same track again to plA returns added=0 (no duplicate)
    const dupAdd = await fetch(`${baseUrl}/api/playlists/${plA.id}/tracks`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ trackId: 'yt:old_b1' })
    }).then((r) => r.json());
    assert.equal(dupAdd.added, 0);
    assert.equal(dupAdd.playlist.track_count, 2);

    // Add to plOther -> membership now returns both plA and plOther
    await fetch(`${baseUrl}/api/playlists/${plOther.id}/tracks`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ trackId: 'yt:old_b1' })
    });
    const mem2 = await fetch(`${baseUrl}/api/tracks/${encodeURIComponent('yt:old_b1')}/playlists`).then((r) => r.json());
    assert.equal(mem2.playlistIds.includes(plA.id), true);
    assert.equal(mem2.playlistIds.includes(plOther.id), true);

    // Push brand new track to PL_B on YouTube and trigger non-blocking startup auto-sync
    remoteMap.PL_B.push({
      id: 'yt:brand_new_b2',
      source: 'youtube',
      source_id: 'brand_new_b2',
      youtube_video_id: 'brand_new_b2',
      title: 'Brand New From B',
      artist: 'B',
      duration_sec: 205
    });

    const autoRes = await fetch(`${baseUrl}/api/playlists/sync-all`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ force: true })
    }).then((r) => r.json());
    assert.equal(autoRes.started, true);

    // Poll until background auto-sync finishes
    for (let i = 0; i < 30; i++) {
      const st = await fetch(`${baseUrl}/api/accounts/sync-status`).then((r) => r.json());
      if (!st.status.autoSync.running) break;
      await new Promise((r) => setTimeout(r, 25));
    }

    // Verify added_at DESC sort places 'yt:brand_new_b2' FIRST (index 0)!
    const sorted = await fetch(`${baseUrl}/api/playlists/${plA.id}/tracks?sortBy=added_at&sortDir=desc`).then((r) => r.json());
    assert.equal(sorted.items.length, 3);
    assert.equal(sorted.items[0].id, 'yt:brand_new_b2');
    assert.ok(sorted.items[0].playlist_added_at > sorted.items[1].playlist_added_at);

    // Verify sync export includes playlistMergedSources
    const exported = await fetch(`${baseUrl}/api/sync/export`).then((r) => r.json());
    assert.ok(Array.isArray(exported.playlistMergedSources));
    assert.equal(exported.playlistMergedSources.filter((s) => s.playlist_id === plA.id).length, 2);
  } finally {
    await new Promise((resolve) => server.close(resolve));
    db.close();
  }
});
