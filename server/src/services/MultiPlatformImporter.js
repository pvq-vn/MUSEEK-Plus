import { parseDurationText } from './YouTubeService.js';

/**
 * Parse URLs from YouTube, YouTube Music, Spotify, Zing MP3, and NhacCuaTui.
 */
export function parseMediaUrl(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return null;
  const trimmed = rawUrl.trim();
  let url;
  try {
    url = new URL(trimmed);
  } catch {
    return null;
  }

  const host = url.hostname.replace(/^www\./, '').toLowerCase();

  // YouTube & YouTube Music
  if (host === 'youtube.com' || host === 'm.youtube.com' || host === 'music.youtube.com' || host === 'youtu.be') {
    const listId = url.searchParams.get('list');
    const vParam = url.searchParams.get('v');

    if (listId && !url.pathname.startsWith('/watch')) {
      return { platform: 'youtube', kind: 'playlist', id: listId, url: trimmed };
    }
    if (listId && url.pathname.startsWith('/playlist')) {
      return { platform: 'youtube', kind: 'playlist', id: listId, url: trimmed };
    }
    if (listId && vParam) {
      // User pasted a watch link inside a playlist; treat as playlist if list is non-auto-mix (allow RDCLAK YT Music playlists)
      if (!listId.startsWith('RD') || listId.startsWith('RDCLAK')) {
        return { platform: 'youtube', kind: 'playlist', id: listId, videoId: vParam, url: trimmed };
      }
      return { platform: 'youtube', kind: 'video', id: vParam, url: trimmed };
    }
    if (vParam) {
      return { platform: 'youtube', kind: 'video', id: vParam, url: trimmed };
    }
    if (host === 'youtu.be') {
      const id = url.pathname.split('/').filter(Boolean)[0];
      if (id) return { platform: 'youtube', kind: 'video', id, url: trimmed };
    }
    const shortsMatch = url.pathname.match(/^\/(shorts|live|embed)\/([a-zA-Z0-9_-]{6,})/);
    if (shortsMatch) {
      return { platform: 'youtube', kind: 'video', id: shortsMatch[2], url: trimmed };
    }
  }

  // Spotify
  if (host === 'open.spotify.com') {
    const parts = url.pathname.split('/').filter(Boolean);
    // Optional locale prefix e.g. /intl-vi/track/...
    const cleanParts = parts[0]?.startsWith('intl-') ? parts.slice(1) : parts;
    const type = cleanParts[0];
    const id = cleanParts[1];
    if (id && (type === 'playlist' || type === 'album' || type === 'track')) {
      return { platform: 'spotify', kind: type, id, url: trimmed };
    }
  }

  // Zing MP3
  if (host === 'zingmp3.vn') {
    const m = url.pathname.match(/\/(bai-hat|album|playlist)\/[^/]+\/([A-Z0-9]+)\.html/i);
    if (m) {
      const kind = m[1].toLowerCase() === 'bai-hat' ? 'track' : 'playlist';
      return { platform: 'zingmp3', kind, id: m[2], url: trimmed };
    }
  }

  // NhacCuaTui
  if (host === 'nhaccuatui.com') {
    const m = url.pathname.match(/\/(bai-hat|playlist)\/[^.]+\.([a-zA-Z0-9]+)\.html/i);
    if (m) {
      const kind = m[1].toLowerCase() === 'bai-hat' ? 'track' : 'playlist';
      return { platform: 'nct', kind, id: m[2], url: trimmed };
    }
  }

  return null;
}

export class MultiPlatformImporter {
  constructor({ youTubeService, accountModel = null, fetchImpl = fetch }) {
    this.yt = youTubeService;
    this.accountModel = accountModel;
    this.fetch = fetchImpl;
  }

  async resolveTrackToYouTube(track) {
    if (track.youtube_video_id) return track;
    try {
      const matches = await this.yt.search(`${track.title} ${track.artist} audio`, { limit: 1, mode: 'music' });
      if (matches.length > 0) {
        return {
          ...track,
          youtube_video_id: matches[0].youtube_video_id,
          duration_sec: track.duration_sec || matches[0].duration_sec,
          view_count: track.view_count || matches[0].view_count,
          published_at: track.published_at || matches[0].published_at,
          published_ts: track.published_ts || matches[0].published_ts,
          thumbnail_url: track.thumbnail_url || matches[0].thumbnail_url
        };
      }
    } catch {
      // Leave unresolved; can be resolved on play
    }
    return track;
  }

  async _importSpotify(parsed) {
    const account = this.accountModel?.getAccountCredentials('spotify');
    const accessToken = account?.credentials?.accessToken || null;

    if (accessToken) {
      try {
        return await this._importSpotifyViaApi(parsed, accessToken);
      } catch {
        // Fallback to embed scraper if token expired
      }
    }
    return this._importSpotifyViaEmbed(parsed);
  }

  async _importSpotifyViaApi(parsed, accessToken) {
    const headers = { Authorization: `Bearer ${accessToken}` };
    if (parsed.kind === 'track') {
      const res = await this.fetch(`https://api.spotify.com/v1/tracks/${parsed.id}`, { headers });
      if (!res.ok) throw new Error(`Spotify API ${res.status}`);
      const item = await res.json();
      const raw = {
        id: `sp:${item.id}`,
        source: 'spotify',
        source_id: item.id,
        title: item.name,
        artist: (item.artists || []).map((a) => a.name).join(', ') || 'Spotify',
        thumbnail_url: item.album?.images?.[0]?.url || null,
        duration_sec: Math.round((item.duration_ms || 0) / 1000)
      };
      const matched = await this.resolveTrackToYouTube(raw);
      return {
        playlistTitle: raw.title,
        sourceType: 'spotify',
        sourceUrl: parsed.url,
        tracks: [matched]
      };
    }

    const endpoint = parsed.kind === 'album'
      ? `https://api.spotify.com/v1/albums/${parsed.id}`
      : `https://api.spotify.com/v1/playlists/${parsed.id}`;
    const metaRes = await this.fetch(endpoint, { headers });
    if (!metaRes.ok) throw new Error(`Spotify API ${metaRes.status}`);
    const meta = await metaRes.json();

    const tracks = [];
    let nextUrl = parsed.kind === 'album'
      ? `https://api.spotify.com/v1/albums/${parsed.id}/tracks?limit=50`
      : `https://api.spotify.com/v1/playlists/${parsed.id}/tracks?limit=100`;

    while (nextUrl) {
      const pageRes = await this.fetch(nextUrl, { headers });
      if (!pageRes.ok) break;
      const pageData = await pageRes.json();
      for (const entry of pageData.items || []) {
        const t = entry.track || entry;
        if (!t || !t.id) continue;
        tracks.push({
          id: `sp:${t.id}`,
          source: 'spotify',
          source_id: t.id,
          title: t.name || 'Untitled',
          artist: (t.artists || []).map((a) => a.name).join(', ') || 'Spotify',
          thumbnail_url: t.album?.images?.[0]?.url || meta.images?.[0]?.url || null,
          duration_sec: Math.round((t.duration_ms || 0) / 1000)
        });
      }
      nextUrl = pageData.next;
    }

    return {
      playlistTitle: meta.name || `Spotify ${parsed.kind}`,
      cover_url: meta.images?.[0]?.url || null,
      sourceType: 'spotify',
      sourceUrl: parsed.url,
      tracks
    };
  }

  async _importSpotifyViaEmbed(parsed) {
    const embedUrl = `https://open.spotify.com/embed/${parsed.kind}/${parsed.id}`;
    const res = await this.fetch(embedUrl, {
      headers: { 'User-Agent': 'Mozilla/5.0' }
    });
    if (!res.ok) {
      throw new Error(`Không thể đọc Spotify (${res.status}). Hãy kết nối tài khoản Spotify trong mục Tài khoản.`);
    }
    const html = await res.text();
    const match = html.match(/<script id="__NEXT_DATA__" type="application\/json">([\s\S]*?)<\/script>/);
    if (!match) {
      throw new Error('Không tìm thấy dữ liệu Spotify embed.');
    }
    const nextData = JSON.parse(match[1]);
    const entity = nextData?.props?.pageProps?.state?.data?.entity || {};
    const title = entity.name || entity.title || `Spotify ${parsed.kind}`;
    const coverUrl = entity.coverArt?.sources?.[0]?.url || null;

    let tracks = [];
    if (parsed.kind === 'track') {
      const raw = {
        id: `sp:${parsed.id}`,
        source: 'spotify',
        source_id: parsed.id,
        title,
        artist: (entity.artists || []).map((a) => a.name).join(', ') || entity.subtitle || 'Spotify',
        thumbnail_url: coverUrl,
        duration_sec: Math.round((entity.duration || 0) / 1000)
      };
      tracks = [await this.resolveTrackToYouTube(raw)];
    } else {
      const list = entity.trackList || [];
      tracks = list.map((item, idx) => ({
        id: `sp:${item.uri?.split(':').pop() || `${parsed.id}_${idx}`}`,
        source: 'spotify',
        source_id: item.uri?.split(':').pop() || `${parsed.id}_${idx}`,
        title: item.title || 'Untitled',
        artist: item.subtitle || 'Spotify',
        thumbnail_url: coverUrl,
        duration_sec: Math.round((item.duration || 0) / 1000)
      }));
    }

    return {
      playlistTitle: title,
      cover_url: coverUrl,
      sourceType: 'spotify',
      sourceUrl: parsed.url,
      tracks
    };
  }

  async _importVietnamesePlatform(parsed) {
    const res = await this.fetch(parsed.url, {
      headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)' }
    });
    if (!res.ok) {
      throw new Error(`Không thể truy cập ${parsed.platform.toUpperCase()} (HTTP ${res.status})`);
    }
    const html = await res.text();
    const ogTitle = html.match(/<meta[^>]+property="og:title"[^>]+content="([^"]+)"/i)?.[1]
      || html.match(/<title>([^<]+)<\/title>/i)?.[1]
      || `${parsed.platform.toUpperCase()} ${parsed.id}`;
    const ogImage = html.match(/<meta[^>]+property="og:image"[^>]+content="([^"]+)"/i)?.[1] || null;
    const ogDesc = html.match(/<meta[^>]+property="og:description"[^>]+content="([^"]+)"/i)?.[1] || '';

    const cleanTitle = ogTitle.replace(/\s*[-|]\s*(Zing MP3|NhacCuaTui).*$/i, '').trim();
    const rawTrack = {
      id: `${parsed.platform}:${parsed.id}`,
      source: parsed.platform,
      source_id: parsed.id,
      title: cleanTitle,
      artist: ogDesc.slice(0, 80) || parsed.platform.toUpperCase(),
      thumbnail_url: ogImage,
      duration_sec: parseDurationText(0)
    };
    const matched = await this.resolveTrackToYouTube(rawTrack);
    return {
      playlistTitle: cleanTitle,
      cover_url: ogImage,
      sourceType: parsed.platform,
      sourceUrl: parsed.url,
      tracks: [matched]
    };
  }

  async listSpotifyUserPlaylists(accessToken) {
    if (!accessToken) throw new Error('Chưa kết nối tài khoản Spotify.');
    const playlists = [];
    let nextUrl = 'https://api.spotify.com/v1/me/playlists?limit=50';
    while (nextUrl) {
      const res = await this.fetch(nextUrl, {
        headers: { Authorization: `Bearer ${accessToken}` }
      });
      if (!res.ok) throw new Error(`Spotify API HTTP ${res.status}`);
      const data = await res.json();
      for (const item of data.items || []) {
        if (!item?.id) continue;
        playlists.push({
          playlistId: item.id,
          title: item.name || `Spotify ${item.id}`,
          cover_url: item.images?.[0]?.url || null,
          source_url: item.external_urls?.spotify || `https://open.spotify.com/playlist/${item.id}`
        });
      }
      nextUrl = data.next || null;
    }
    return playlists;
  }

  async importFromUrl(rawUrl, options = {}) {
    const parsed = parseMediaUrl(rawUrl);
    if (!parsed) {
      throw new Error('Link không hợp lệ. Hỗ trợ YouTube, YouTube Music, Spotify, Zing MP3 và NhacCuaTui.');
    }

    if (parsed.platform === 'youtube') {
      const ytCreds = this.accountModel?.getAccountCredentials('youtube')?.credentials || {};
      const ytCookie = options.cookie ?? ytCreds.cookie ?? null;
      const oauthAccessToken = options.oauthAccessToken ?? ytCreds.oauth?.access_token ?? null;
      if (parsed.kind === 'playlist') {
        const pl = await this.yt.getFullPlaylist(parsed.id, {
          cookie: ytCookie,
          oauthAccessToken,
          maxItems: options.maxItems,
          onPage: options.onPage
        });
        return {
          playlistTitle: pl.title,
          description: pl.description,
          cover_url: pl.cover_url,
          sourceType: 'youtube',
          sourceUrl: parsed.url,
          tracks: pl.tracks
        };
      }
      const track = await this.yt.getVideoDetails(parsed.id);
      return {
        playlistTitle: track.title,
        cover_url: track.thumbnail_url,
        sourceType: 'youtube',
        sourceUrl: parsed.url,
        tracks: [track]
      };
    }

    if (parsed.platform === 'spotify') {
      return this._importSpotify(parsed);
    }

    return this._importVietnamesePlatform(parsed);
  }
}
