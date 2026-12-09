import test from 'node:test';
import assert from 'node:assert/strict';
import { createDatabase } from '../src/models/Database.js';
import { TrackModel } from '../src/models/TrackModel.js';
import { PlaylistModel } from '../src/models/PlaylistModel.js';
import { QueueModel } from '../src/models/QueueModel.js';

test('Unlimited playlist capacity (>6,000 tracks), initial 0 play count, +1 increment, merge, and 9-way sort', () => {
  const db = createDatabase(':memory:');
  const trackModel = new TrackModel(db);
  const playlistModel = new PlaylistModel(db);
  const queueModel = new QueueModel(db);

  const pl1 = playlistModel.create({ name: 'Mega 1' });
  const pl2 = playlistModel.create({ name: 'Mega 2' });

  const batch1 = [];
  for (let i = 0; i < 3200; i++) {
    batch1.push({
      id: `yt:v1_${i}`,
      source: 'youtube',
      source_id: `v1_${i}`,
      youtube_video_id: `v1_${i}`,
      title: `Song Alpha ${String(i).padStart(4, '0')}`,
      artist: `Artist ${i % 10}`,
      duration_sec: 180 + (i % 60),
      view_count: 1000 + i * 50,
      published_ts: 1700000000 + i * 100
    });
  }
  const batch2 = [];
  for (let i = 0; i < 3200; i++) {
    batch2.push({
      id: `yt:v2_${i}`,
      source: 'youtube',
      source_id: `v2_${i}`,
      youtube_video_id: `v2_${i}`,
      title: `Song Beta ${String(i).padStart(4, '0')}`,
      artist: `Artist ${i % 10}`,
      duration_sec: 200 + (i % 40),
      view_count: 500 + i * 20,
      published_ts: 1600000000 + i * 100
    });
  }

  const ids1 = trackModel.bulkUpsertTracks(batch1);
  const ids2 = trackModel.bulkUpsertTracks(batch2);
  playlistModel.addTracksToPlaylist(pl1.id, ids1);
  playlistModel.addTracksToPlaylist(pl2.id, ids2);

  // Merge two 3,200-track playlists => 6,400 tracks (exceeding YouTube's 5,000 limit!)
  const merged = playlistModel.mergePlaylists({
    sourcePlaylistIds: [pl1.id, pl2.id],
    newPlaylistName: 'Merged 6400'
  });
  assert.equal(merged.track_count, 6400);
  assert.equal(merged.unplayed_count, 6400, 'Every newly added track must start at 0 user plays');

  // Verify incrementing play count adds +1 without resetting on re-upsert
  const updatedTrack = trackModel.incrementPlayCount('yt:v1_0');
  assert.equal(updatedTrack.user_play_count, 1);
  const reUpserted = trackModel.upsertTrack(batch1[0]);
  assert.equal(reUpserted.user_play_count, 1, 'Re-upserting metadata must preserve user_play_count');

  // Verify all 9 sort fields ascending & descending
  const sortFields = ['position', 'added_at', 'published_ts', 'view_count', 'user_play_count', 'title', 'artist', 'duration_sec', 'last_played_at'];
  for (const field of sortFields) {
    const asc = playlistModel.getTracks(merged.id, { sortBy: field, sortDir: 'asc', page: 1, limit: 10 });
    const desc = playlistModel.getTracks(merged.id, { sortBy: field, sortDir: 'desc', page: 1, limit: 10 });
    assert.equal(asc.total, 6400);
    assert.equal(desc.total, 6400);
  }

  const byPlaysDesc = playlistModel.getTracks(merged.id, { sortBy: 'user_play_count', sortDir: 'desc', page: 1, limit: 5 });
  assert.equal(byPlaysDesc.items[0].id, 'yt:v1_0');
  assert.equal(byPlaysDesc.items[0].user_play_count, 1);

  // Verify Play Queue is completely separate from saved playlists
  queueModel.replaceQueue(['yt:v1_0', 'yt:v1_1'], { startIndex: 0, sourcePlaylistId: merged.id });
  queueModel.playNext('yt:v2_5');
  queueModel.addToEnd('yt:v2_9');
  const q = queueModel.getQueue();
  assert.deepEqual(q.items.map((x) => x.id), ['yt:v1_0', 'yt:v2_5', 'yt:v1_1', 'yt:v2_9']);
  assert.equal(playlistModel.getById(pl1.id).track_count, 3200, 'Queue edits must never mutate saved playlists');

  db.close();
});
