import test from 'node:test';
import assert from 'node:assert/strict';
import express from 'express';
import {
  YouTubeService,
  selectBestAudioFormat,
  selectBestVideoFormat,
  extractAllVideoFormats,
  chooseVideoFormat,
  parseViewCountText,
  parsePublishedDate,
  DIRECT_STREAM_CLIENTS
} from '../src/services/YouTubeService.js';
import { StreamController } from '../src/controllers/StreamController.js';
import { createDatabase } from '../src/models/Database.js';
import { TrackModel } from '../src/models/TrackModel.js';
import { PlaylistModel } from '../src/models/PlaylistModel.js';

test('selectBestAudioFormat prefers default itag 140 audio/mp4 over surround ec-3 and dubbed tracks', () => {
  const formats = [
    {
      itag: 328,
      mimeType: 'audio/mp4; codecs="ec-3"',
      bitrate: 384000,
      url: 'https://rr1.googlevideo.com/videoplayback?itag=328'
    },
    {
      itag: 140,
      mimeType: 'audio/mp4; codecs="mp4a.40.2"',
      bitrate: 130000,
      audioTrack: { audioIsDefault: false },
      url: 'https://rr1.googlevideo.com/videoplayback?itag=140&dub=1'
    },
    {
      itag: 140,
      mimeType: 'audio/mp4; codecs="mp4a.40.2"',
      bitrate: 129500,
      contentLength: '3854113',
      audioTrack: { audioIsDefault: true },
      url: 'https://rr1.googlevideo.com/videoplayback?itag=140&orig=1'
    },
    {
      itag: 251,
      mimeType: 'audio/webm; codecs="opus"',
      bitrate: 160000,
      url: 'https://rr1.googlevideo.com/videoplayback?itag=251'
    }
  ];

  const picked = selectBestAudioFormat(formats);
  assert.ok(picked);
  assert.equal(picked.itag, 140);
  assert.equal(picked.mimeType, 'audio/mp4');
  assert.equal(picked.contentLength, 3854113);
  assert.equal(picked.url, 'https://rr1.googlevideo.com/videoplayback?itag=140&orig=1');
});

test('YouTubeService.resolveAudioStream uses IOS_PRODUCER with visitorData and falls back to VISIONOS', async () => {
  const calls = [];
  const mockFetch = async (url, opts) => {
    const body = JSON.parse(opts.body);
    calls.push({ url, headers: opts.headers, clientName: body?.context?.client?.clientName });

    if (url.includes('/visitor_id')) {
      return new Response(JSON.stringify({ responseContext: { visitorData: 'CgthYmNkZWYxMjM0NQ==' } }), {
        status: 200,
        headers: { 'content-type': 'application/json' }
      });
    }

    const cn = body?.context?.client?.clientName;
    if (cn === 'IOS_PRODUCER') {
      // Simulate IOS_PRODUCER returning unplayable on first video to test VISIONOS fallback
      return new Response(JSON.stringify({ playabilityStatus: { status: 'UNPLAYABLE', reason: 'Temporary block' } }), {
        status: 200,
        headers: { 'content-type': 'application/json' }
      });
    }

    if (cn === 'VISIONOS') {
      return new Response(JSON.stringify({
        playabilityStatus: { status: 'OK' },
        streamingData: {
          adaptiveFormats: [
            {
              itag: 140,
              mimeType: 'audio/mp4; codecs="mp4a.40.2"',
              bitrate: 129500,
              contentLength: '123456',
              url: 'https://rr2.googlevideo.com/videoplayback?itag=140&client=visionos'
            }
          ]
        }
      }), {
        status: 200,
        headers: { 'content-type': 'application/json' }
      });
    }

    return new Response('{}', { status: 404 });
  };

  const yt = new YouTubeService({ fetchImpl: mockFetch });
  const stream = await yt.resolveAudioStream('8nsV1giVLOQ');

  assert.equal(stream.clientUsed, 'VISIONOS');
  assert.equal(stream.itag, 140);
  assert.equal(stream.userAgent, DIRECT_STREAM_CLIENTS[1].userAgent);
  assert.equal(stream.url, 'https://rr2.googlevideo.com/videoplayback?itag=140&client=visionos');

  const iosCall = calls.find((c) => c.clientName === 'IOS_PRODUCER');
  assert.ok(iosCall);
  assert.equal(iosCall.headers['X-YouTube-Client-Name'], '92');
  assert.equal(iosCall.headers['X-Goog-Visitor-Id'], 'CgthYmNkZWYxMjM0NQ==');
  assert.equal(iosCall.headers['User-Agent'], DIRECT_STREAM_CLIENTS[0].userAgent);
});

test('StreamController sends matching UA + Range and automatically retries once on 403', async () => {
  let resolveCount = 0;
  let invalidated = false;
  const upstreamCalls = [];

  const mockYt = {
    async resolveAudioStream(videoId, { forceRefresh } = {}) {
      resolveCount++;
      return {
        url: forceRefresh
          ? `https://rr1.googlevideo.com/fresh/${videoId}`
          : `https://rr1.googlevideo.com/stale/${videoId}`,
        mimeType: 'audio/mp4',
        userAgent: DIRECT_STREAM_CLIENTS[0].userAgent,
        clientUsed: 'IOS_PRODUCER'
      };
    },
    invalidateStreamCache() {
      invalidated = true;
    }
  };

  const mockFetch = async (url, opts) => {
    upstreamCalls.push({ url, headers: opts.headers });
    if (url.includes('/stale/')) {
      return new Response('Forbidden', { status: 403 });
    }
    return new Response(new Uint8Array([0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70]), {
      status: 206,
      headers: {
        'content-type': 'audio/mp4',
        'content-length': '8',
        'content-range': 'bytes 0-7/8'
      }
    });
  };

  const ctrl = new StreamController({
    youTubeService: mockYt,
    trackModel: {},
    multiPlatformImporter: {},
    fetchImpl: mockFetch
  });

  const app = express();
  app.get('/api/stream/:videoId', ctrl.streamAudio);

  const server = await new Promise((resolve) => {
    const s = app.listen(0, '127.0.0.1', () => resolve(s));
  });
  const base = `http://127.0.0.1:${server.address().port}`;

  try {
    // 1. With explicit Range header -> gets 206 after auto-retrying stale 403
    const r1 = await fetch(`${base}/api/stream/8nsV1giVLOQ`, {
      headers: { Range: 'bytes=0-7' }
    });
    assert.equal(r1.status, 206);
    assert.equal(r1.headers.get('content-type'), 'audio/mp4');
    assert.equal(r1.headers.get('content-range'), 'bytes 0-7/8');
    assert.equal(r1.headers.get('x-museek-stream-client'), 'IOS_PRODUCER');
    const buf1 = Buffer.from(await r1.arrayBuffer());
    assert.equal(buf1.subarray(4, 8).toString('ascii'), 'ftyp');
    assert.equal(invalidated, true);
    assert.equal(resolveCount, 2);
    assert.equal(upstreamCalls[0].headers['User-Agent'], DIRECT_STREAM_CLIENTS[0].userAgent);
    assert.equal(upstreamCalls[0].headers['Range'], 'bytes=0-7');

    // 2. Without client Range header -> upstream STILL gets Range: bytes=0-, client gets 200
    const r2 = await fetch(`${base}/api/stream/8nsV1giVLOQ?refresh=1`);
    assert.equal(r2.status, 200);
    assert.equal(r2.headers.get('content-range'), null);
    assert.equal(upstreamCalls[upstreamCalls.length - 1].headers['Range'], 'bytes=0-');
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});

test('selectBestVideoFormat, parseViewCountText, and zeros-last sorting work accurately', () => {
  const allVids = extractAllVideoFormats([
    { itag: 134, mimeType: 'video/mp4; codecs="avc1.4D401E"', height: 360, qualityLabel: '360p', bitrate: 500000, url: 'https://rr1.googlevideo.com/v?itag=134' },
    { itag: 136, mimeType: 'video/mp4; codecs="avc1.4D401F"', height: 720, qualityLabel: '720p', bitrate: 1500000, url: 'https://rr1.googlevideo.com/v?itag=136' },
    { itag: 137, mimeType: 'video/mp4; codecs="avc1.640028"', height: 1080, qualityLabel: '1080p', bitrate: 3000000, url: 'https://rr1.googlevideo.com/v?itag=137' },
    { itag: 313, mimeType: 'video/webm; codecs="vp9"', height: 2160, qualityLabel: '2160p', bitrate: 12000000, url: 'https://rr1.googlevideo.com/v?itag=313' }
  ]);
  assert.equal(allVids.length, 4);
  assert.equal(allVids[0].height, 2160);
  assert.equal(allVids[0].qualityLabel, '2160p (4K)');
  assert.equal(chooseVideoFormat(allVids, 'max').itag, 313);
  assert.equal(chooseVideoFormat(allVids, '1080p').itag, 137);
  assert.equal(chooseVideoFormat(allVids, '720p').itag, 136);
  assert.equal(chooseVideoFormat(allVids, '1440p').itag, 137); // Falls back to nearest <= 1440p

  const bestVid = selectBestVideoFormat([
    { itag: 134, mimeType: 'video/mp4; codecs="avc1.4D401E"', height: 360, qualityLabel: '360p', bitrate: 500000, url: 'https://rr1.googlevideo.com/v?itag=134' },
    { itag: 136, mimeType: 'video/mp4; codecs="avc1.4D401F"', height: 720, qualityLabel: '720p', bitrate: 1500000, url: 'https://rr1.googlevideo.com/v?itag=136' }
  ]);
  assert.ok(bestVid);
  assert.equal(bestVid.itag, 136);
  assert.equal(bestVid.qualityLabel, '720p');

  assert.equal(parseViewCountText('1.234.567 lượt xem'), 1234567);
  assert.equal(parseViewCountText('1,234,567 views'), 1234567);
  assert.equal(parseViewCountText('2\u00a0Tr lượt xem'), 2000000);
  assert.equal(parseViewCountText('662\u00a0N lượt xem'), 662000);
  assert.equal(parseViewCountText('1 tháng trước'), 0);
  assert.ok(parsePublishedDate('5 phút trước').published_ts > 0);
  assert.ok(parsePublishedDate('hôm qua').published_ts > 0);

  const db = createDatabase(':memory:');
  try {
    const trackModel = new TrackModel(db);
    const playlistModel = new PlaylistModel(db);
    const pl = playlistModel.create({ name: 'Sort Test' });
    const ids = trackModel.bulkUpsertTracks([
      { id: 'yt:zero', source_id: 'zero', title: 'Unknown Views', artist: 'A', view_count: 0, published_ts: 0 },
      { id: 'yt:high', source_id: 'high', title: 'High Views', artist: 'B', view_count: 5000000, published_ts: 1700000000 },
      { id: 'yt:low', source_id: 'low', title: 'Low Views', artist: 'C', view_count: 10000, published_ts: 1600000000 }
    ]);
    playlistModel.addTracksToPlaylist(pl.id, ids);

    // Ascending view_count puts known low -> high first, unknown 0 LAST!
    const ascViews = playlistModel.getTracks(pl.id, { sortBy: 'view_count', sortDir: 'asc' }).items;
    assert.deepEqual(ascViews.map((t) => t.id), ['yt:low', 'yt:high', 'yt:zero']);

    // Descending view_count puts high -> low -> unknown 0 LAST!
    const descViews = playlistModel.getTracks(pl.id, { sortBy: 'view_count', sortDir: 'desc' }).items;
    assert.deepEqual(descViews.map((t) => t.id), ['yt:high', 'yt:low', 'yt:zero']);

    // user_play_count keeps 0 first on ASC (unplayed tracks)
    trackModel.incrementPlayCount('yt:high');
    const ascPlays = playlistModel.getTracks(pl.id, { sortBy: 'user_play_count', sortDir: 'asc' }).items;
    assert.equal(ascPlays[ascPlays.length - 1].id, 'yt:high');
    assert.equal(ascPlays[ascPlays.length - 1].user_play_count, 1);
  } finally {
    db.close();
  }
});
