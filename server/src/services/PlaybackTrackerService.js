import crypto from 'node:crypto';

const CPN_CHARS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
const USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36';

export function extractCookieValue(cookieStr, name) {
  if (!cookieStr || !name) return null;
  const parts = String(cookieStr).split(';');
  for (const part of parts) {
    const idx = part.indexOf('=');
    if (idx === -1) continue;
    const key = part.slice(0, idx).trim();
    if (key === name) {
      return part.slice(idx + 1).trim();
    }
  }
  return null;
}

export function generateCpn() {
  let out = '';
  const bytes = crypto.randomBytes(16);
  for (let i = 0; i < 16; i++) {
    out += CPN_CHARS[bytes[i] % CPN_CHARS.length];
  }
  return out;
}

/**
 * Compute YouTube SAPISIDHASH Authorization header value.
 * Formula: SAPISIDHASH <ts>_<sha1(ts + " " + sapisid + " " + origin)>
 */
export function computeSapisidHash(sapisid, origin = 'https://www.youtube.com', timestampSec = Math.floor(Date.now() / 1000)) {
  if (!sapisid) return null;
  const input = `${timestampSec} ${sapisid} ${origin}`;
  const hash = crypto.createHash('sha1').update(input).digest('hex');
  return `${timestampSec}_${hash}`;
}

export function buildYouTubeAuthHeader(cookieStr, origin = 'https://www.youtube.com', timestampSec = Math.floor(Date.now() / 1000)) {
  const tokens = [];
  const sapisid = extractCookieValue(cookieStr, 'SAPISID') || extractCookieValue(cookieStr, '__Secure-3PAPISID');
  const p1 = extractCookieValue(cookieStr, '__Secure-1PAPISID');
  const p3 = extractCookieValue(cookieStr, '__Secure-3PAPISID');

  if (sapisid) {
    tokens.push(`SAPISIDHASH ${computeSapisidHash(sapisid, origin, timestampSec)}`);
  }
  if (p1) {
    tokens.push(`SAPISID1PHASH ${computeSapisidHash(p1, origin, timestampSec)}`);
  }
  if (p3) {
    tokens.push(`SAPISID3PHASH ${computeSapisidHash(p3, origin, timestampSec)}`);
  }
  return tokens.join(' ');
}

export function buildPlaybackPingUrl(baseUrl, { videoId, cpn, durationSec = 0, rt = 0.1, lact = 120 }) {
  const url = new URL(baseUrl);
  url.searchParams.set('ver', '2');
  url.searchParams.set('cpn', cpn);
  if (videoId) url.searchParams.set('docid', videoId);
  if (durationSec > 0) url.searchParams.set('len', String(durationSec));
  url.searchParams.set('cmt', '0');
  url.searchParams.set('ei', url.searchParams.get('ei') || '');
  url.searchParams.set('state', 'playing');
  url.searchParams.set('muted', '0');
  url.searchParams.set('volume', '100');
  url.searchParams.set('rt', Number(rt).toFixed(3));
  url.searchParams.set('lact', String(Math.round(lact)));
  return url.toString();
}

export function buildWatchtimePingUrl(baseUrl, {
  videoId,
  cpn,
  st,
  et,
  cmt,
  durationSec,
  state = 'playing',
  isFinal = false,
  rt = 10,
  lact = 1000
}) {
  const url = new URL(baseUrl);
  url.searchParams.set('ver', '2');
  url.searchParams.set('cpn', cpn);
  if (videoId) url.searchParams.set('docid', videoId);
  url.searchParams.set('st', Number(st).toFixed(3));
  url.searchParams.set('et', Number(et).toFixed(3));
  url.searchParams.set('cmt', Number(cmt).toFixed(3));
  if (durationSec > 0) url.searchParams.set('len', Number(durationSec).toFixed(3));
  url.searchParams.set('state', state);
  url.searchParams.set('muted', '0');
  url.searchParams.set('volume', '100');
  url.searchParams.set('rt', Number(rt).toFixed(3));
  url.searchParams.set('lact', String(Math.round(lact)));
  if (isFinal) {
    url.searchParams.set('final', '1');
  }
  return url.toString();
}

/**
 * Handles YouTube Watch History & Full Red Progress Bar tracking.
 * When playback reaches >= completionThreshold (default 90%), sends an authoritative
 * watchtime completion ping with et=durationSec, cmt=durationSec, state=ended, final=1
 * so YouTube marks the full red progress bar (100%) instead of just a sliver at the start.
 */
export class PlaybackTrackerService {
  constructor({ fetchImpl = fetch } = {}) {
    this.fetch = fetchImpl;
    this.sessions = new Map();
  }

  _buildHeaders(authConfig, origin = 'https://www.youtube.com') {
    const cookieStr = typeof authConfig === 'string' ? authConfig : authConfig?.cookie || null;
    const accessToken = typeof authConfig === 'object' ? authConfig?.accessToken || null : null;
    const headers = {
      'User-Agent': USER_AGENT,
      'Origin': origin,
      'Referer': `${origin}/`,
      'X-Goog-AuthUser': '0'
    };
    if (cookieStr) {
      headers['Cookie'] = cookieStr;
    }
    if (accessToken) {
      headers['Authorization'] = `Bearer ${accessToken}`;
    } else if (cookieStr) {
      const auth = buildYouTubeAuthHeader(cookieStr, origin);
      if (auth) headers['Authorization'] = auth;
    }
    return headers;
  }

  async verifyYouTubeCookies(cookieStr) {
    if (!cookieStr || !cookieStr.trim()) {
      throw new Error('Cookie string is empty');
    }
    const sapisid = extractCookieValue(cookieStr, 'SAPISID') || extractCookieValue(cookieStr, '__Secure-3PAPISID');
    if (!sapisid) {
      throw new Error('Cookie thiếu SAPISID hoặc __Secure-3PAPISID. Hãy copy đầy đủ Cookie khi đã đăng nhập YouTube.');
    }

    const origin = 'https://www.youtube.com';
    const headers = {
      ...this._buildHeaders(cookieStr, origin),
      'Content-Type': 'application/json',
      'X-YouTube-Client-Name': '1',
      'X-YouTube-Client-Version': '2.20260301.00.00'
    };

    const res = await this.fetch('https://www.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        context: {
          client: {
            clientName: 'WEB',
            clientVersion: '2.20260301.00.00',
            hl: 'vi',
            gl: 'VN'
          }
        }
      })
    });

    if (!res.ok) {
      throw new Error(`YouTube xác thực thất bại (HTTP ${res.status})`);
    }

    const json = await res.json();
    const header = json?.actions?.[0]?.openPopupAction?.popup?.multiPageMenuRenderer?.header?.activeAccountHeaderRenderer;
    if (!header) {
      throw new Error('Cookie không hợp lệ hoặc phiên đăng nhập YouTube đã hết hạn.');
    }

    const displayName = header?.accountName?.simpleText
      || header?.accountName?.runs?.map((r) => r.text).join('')
      || 'YouTube Account';
    const thumbnails = header?.accountPhoto?.thumbnails || [];
    const avatarUrl = thumbnails.length ? thumbnails[thumbnails.length - 1].url : null;

    return {
      valid: true,
      displayName,
      avatarUrl
    };
  }

  async startSession(videoId, authInput) {
    const sessionId = crypto.randomUUID();
    const cpn = generateCpn();
    const origin = 'https://www.youtube.com';
    const authConfig = typeof authInput === 'string'
      ? (authInput ? { cookie: authInput, accessToken: null } : null)
      : (authInput && (authInput.cookie || authInput.accessToken) ? authInput : null);

    if (!authConfig || !videoId) {
      const localSession = {
        sessionId,
        videoId,
        cpn,
        playbackUrl: null,
        watchtimeUrl: null,
        durationSec: 0,
        lastSegmentStart: 0,
        startedAtMs: Date.now(),
        completionSent: false,
        counted: false,
        origin,
        cookie: null,
        accessToken: null,
        synced: false
      };
      this.sessions.set(sessionId, localSession);
      return { sessionId, cpn, durationSec: 0, synced: false, reason: 'no_youtube_account' };
    }

    try {
      const headers = {
        ...this._buildHeaders(authConfig, origin),
        'Content-Type': 'application/json',
        'X-YouTube-Client-Name': '1',
        'X-YouTube-Client-Version': '2.20260301.00.00'
      };

      const playerRes = await this.fetch('https://www.youtube.com/youtubei/v1/player?prettyPrint=false', {
        method: 'POST',
        headers,
        body: JSON.stringify({
          videoId,
          cpn,
          context: {
            client: {
              clientName: 'WEB',
              clientVersion: '2.20260301.00.00',
              hl: 'vi',
              gl: 'VN'
            }
          }
        })
      });

      const playerData = await playerRes.json();
      const playbackUrl = playerData?.playbackTracking?.videostatsPlaybackUrl?.baseUrl || null;
      const watchtimeUrl = playerData?.playbackTracking?.videostatsWatchtimeUrl?.baseUrl || null;
      const durationSec = Number(playerData?.videoDetails?.lengthSeconds || 0) || 0;

      const session = {
        sessionId,
        videoId,
        cpn,
        playbackUrl,
        watchtimeUrl,
        durationSec,
        lastSegmentStart: 0,
        startedAtMs: Date.now(),
        completionSent: false,
        counted: false,
        origin,
        cookie: authConfig.cookie || null,
        accessToken: authConfig.accessToken || null,
        synced: Boolean(playbackUrl && watchtimeUrl)
      };
      this.sessions.set(sessionId, session);

      if (playbackUrl) {
        const pingUrl = buildPlaybackPingUrl(playbackUrl, { videoId, cpn, durationSec });
        await this.fetch(pingUrl, {
          method: 'GET',
          headers: this._buildHeaders(authConfig, origin)
        });
      }

      return {
        sessionId,
        cpn,
        durationSec,
        synced: session.synced
      };
    } catch (err) {
      const fallbackSession = {
        sessionId,
        videoId,
        cpn,
        playbackUrl: null,
        watchtimeUrl: null,
        durationSec: 0,
        lastSegmentStart: 0,
        startedAtMs: Date.now(),
        completionSent: false,
        counted: false,
        origin,
        cookie: authConfig.cookie || null,
        accessToken: authConfig.accessToken || null,
        synced: false
      };
      this.sessions.set(sessionId, fallbackSession);
      return { sessionId, cpn, durationSec: 0, synced: false, error: err.message };
    }
  }

  getSession(sessionId) {
    return this.sessions.get(sessionId) || null;
  }

  markSessionCounted(sessionId) {
    const s = this.sessions.get(sessionId);
    if (!s) return false;
    if (s.counted) return false;
    s.counted = true;
    return true;
  }

  async reportProgress(sessionId, { currentTimeSec = 0, durationSec = 0, state = 'playing', completionThreshold = 0.90 } = {}) {
    const session = this.sessions.get(sessionId);
    if (!session) {
      return { synced: false, completedFullBar: false, reason: 'session_not_found' };
    }

    const effectiveDuration = Math.max(session.durationSec || 0, Number(durationSec) || 0);
    const clampedPos = Math.max(0, Math.min(effectiveDuration || currentTimeSec, Number(currentTimeSec) || 0));
    const rt = Math.max(0.5, (Date.now() - session.startedAtMs) / 1000);

    const reachedThreshold = effectiveDuration > 0 && (
      state === 'ended'
      || (clampedPos / effectiveDuration) >= completionThreshold
      || (effectiveDuration > 15 && effectiveDuration - clampedPos <= 8)
    );

    if (!session.watchtimeUrl || (!session.cookie && !session.accessToken)) {
      if (reachedThreshold) session.completionSent = true;
      session.lastSegmentStart = clampedPos;
      return {
        synced: false,
        completedFullBar: reachedThreshold && session.completionSent,
        sentEt: reachedThreshold ? effectiveDuration : clampedPos
      };
    }

    const st = Math.min(session.lastSegmentStart, clampedPos);
    const shouldSendFinalFullBar = reachedThreshold && !session.completionSent;
    const et = shouldSendFinalFullBar ? effectiveDuration : clampedPos;
    const cmt = shouldSendFinalFullBar ? effectiveDuration : clampedPos;
    const pingState = shouldSendFinalFullBar ? 'ended' : state;

    const pingUrl = buildWatchtimePingUrl(session.watchtimeUrl, {
      videoId: session.videoId,
      cpn: session.cpn,
      st,
      et,
      cmt,
      durationSec: effectiveDuration,
      state: pingState,
      isFinal: shouldSendFinalFullBar,
      rt,
      lact: Math.round(rt * 1000)
    });

    try {
      const res = await this.fetch(pingUrl, {
        method: 'GET',
        headers: this._buildHeaders({ cookie: session.cookie, accessToken: session.accessToken }, session.origin)
      });
      session.lastSegmentStart = et;
      if (shouldSendFinalFullBar) {
        session.completionSent = true;
      }
      return {
        synced: res.ok,
        status: res.status,
        completedFullBar: shouldSendFinalFullBar || session.completionSent,
        sentEt: et
      };
    } catch (err) {
      return {
        synced: false,
        completedFullBar: false,
        error: err.message
      };
    }
  }
}
