import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import {
  computeSapisidHash,
  buildPlaybackPingUrl,
  buildWatchtimePingUrl,
  PlaybackTrackerService
} from '../src/services/PlaybackTrackerService.js';
import { parseMediaUrl } from '../src/services/MultiPlatformImporter.js';

test('computeSapisidHash matches YouTube SAPISIDHASH SHA-1 specification', () => {
  const ts = 1700000000;
  const sapisid = 'TEST_SAPISID_VALUE';
  const origin = 'https://www.youtube.com';
  const expectedDigest = crypto.createHash('sha1').update(`${ts} ${sapisid} ${origin}`).digest('hex');
  assert.equal(computeSapisidHash(sapisid, origin, ts), `${ts}_${expectedDigest}`);
});

test('PlaybackTrackerService sends full 100% red bar completion ping once >= 90% reached', async () => {
  const requests = [];
  const mockFetch = async (url, opts) => {
    requests.push({ url: String(url), method: opts?.method || 'GET', headers: opts?.headers || {} });
    if (String(url).includes('/youtubei/v1/player')) {
      return {
        ok: true,
        status: 200,
        json: async () => ({
          videoDetails: { lengthSeconds: '200' },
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
  const cookie = 'SAPISID=abc123; SID=xyz';
  const started = await tracker.startSession('dQw4w9WgXcQ', cookie);

  assert.equal(started.synced, true);
  assert.equal(started.durationSec, 200);
  assert.equal(requests.length, 2); // player + initial playback ping
  assert.ok(requests[1].url.includes('/api/stats/playback'));
  assert.ok(requests[1].headers.Authorization.startsWith('SAPISIDHASH '));

  // Progress at 50% -> partial heartbeat
  const mid = await tracker.reportProgress(started.sessionId, {
    currentTimeSec: 100,
    durationSec: 200,
    state: 'playing',
    completionThreshold: 0.90
  });
  assert.equal(mid.completedFullBar, false);
  assert.equal(mid.sentEt, 100);

  // Progress at 92% (184s / 200s) -> must send et=200.000, cmt=200.000, state=ended, final=1!
  const done = await tracker.reportProgress(started.sessionId, {
    currentTimeSec: 184,
    durationSec: 200,
    state: 'playing',
    completionThreshold: 0.90
  });
  assert.equal(done.completedFullBar, true);
  assert.equal(done.sentEt, 200);

  const finalUrl = new URL(requests[requests.length - 1].url);
  assert.equal(finalUrl.searchParams.get('et'), '200.000');
  assert.equal(finalUrl.searchParams.get('cmt'), '200.000');
  assert.equal(finalUrl.searchParams.get('len'), '200.000');
  assert.equal(finalUrl.searchParams.get('state'), 'ended');
  assert.equal(finalUrl.searchParams.get('final'), '1');
  assert.equal(finalUrl.searchParams.get('cpn'), started.cpn);
});

test('buildPlaybackPingUrl and buildWatchtimePingUrl preserve cpn and query parameters', () => {
  const pb = new URL(buildPlaybackPingUrl('https://s.youtube.com/api/stats/playback?ns=yt', {
    videoId: 'vid123',
    cpn: 'CPN_TEST_123456',
    durationSec: 150
  }));
  assert.equal(pb.searchParams.get('docid'), 'vid123');
  assert.equal(pb.searchParams.get('cpn'), 'CPN_TEST_123456');

  const wt = new URL(buildWatchtimePingUrl('https://s.youtube.com/api/stats/watchtime?ns=yt', {
    videoId: 'vid123',
    cpn: 'CPN_TEST_123456',
    st: 10,
    et: 150,
    cmt: 150,
    durationSec: 150,
    state: 'ended',
    isFinal: true
  }));
  assert.equal(wt.searchParams.get('final'), '1');
  assert.equal(wt.searchParams.get('et'), '150.000');
});

test('parseMediaUrl accurately detects YouTube, YT Music, Spotify, Zing MP3, and NCT URLs', () => {
  assert.deepEqual(
    parseMediaUrl('https://www.youtube.com/playlist?list=PL123456')?.platform,
    'youtube'
  );
  assert.equal(parseMediaUrl('https://music.youtube.com/playlist?list=PLxyz')?.kind, 'playlist');
  assert.equal(parseMediaUrl('https://youtu.be/dQw4w9WgXcQ')?.kind, 'video');
  assert.equal(parseMediaUrl('https://www.youtube.com/shorts/abcdefghij')?.id, 'abcdefghij');
  assert.deepEqual(
    { p: parseMediaUrl('https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M')?.platform, k: parseMediaUrl('https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M')?.kind },
    { p: 'spotify', k: 'playlist' }
  );
  assert.equal(parseMediaUrl('https://zingmp3.vn/bai-hat/Lac-Troi/ZW78E99A.html')?.platform, 'zingmp3');
  assert.equal(parseMediaUrl('https://www.nhaccuatui.com/playlist/nhac-tre.abc123XYZ.html')?.platform, 'nct');
});
