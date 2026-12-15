import { Innertube, UniversalCache } from 'youtubei.js';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { buildYouTubeAuthHeader } from './PlaybackTrackerService.js';

const execFileAsync = promisify(execFile);
const USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36';

export class YouTubeAuthExpiredError extends Error {
  constructor(message = 'Phiên đăng nhập YouTube đã hết hạn. Vui lòng đăng nhập lại (khuyên dùng Google OAuth để không bị xoay vòng cookie).') {
    super(message);
    this.name = 'YouTubeAuthExpiredError';
    this.code = 'YOUTUBE_AUTH_EXPIRED';
  }
}

export function parseDurationText(str) {
  if (typeof str === 'number' && Number.isFinite(str)) return Math.max(0, Math.floor(str));
  if (!str) return 0;
  const parts = String(str).trim().split(':').map((p) => Number(p));
  if (parts.some((n) => Number.isNaN(n))) return 0;
  if (parts.length === 3) return parts[0] * 3600 + parts[1] * 60 + parts[2];
  if (parts.length === 2) return parts[0] * 60 + parts[1];
  if (parts.length === 1) return parts[0];
  return 0;
}

export function parseViewCountText(str) {
  if (typeof str === 'number' && Number.isFinite(str)) return Math.max(0, Math.floor(str));
  if (!str) return 0;
  const raw = String(str).replace(/\u00a0/g, ' ').toLowerCase().trim();
  if (/ago|trước|yesterday|hôm qua|\d{4}-\d{2}-\d{2}/i.test(raw)) return 0;
  const numMatch = raw.match(/([\d.,]+)/);
  if (!numMatch) return 0;
  const numStr = numMatch[1];

  const parseScaled = (mult) => {
    let normalized = numStr;
    if (numStr.includes(',') && !numStr.includes('.')) {
      normalized = numStr.replace(',', '.');
    } else if (numStr.includes('.') && numStr.includes(',')) {
      normalized = numStr.replace(/\./g, '').replace(',', '.');
    }
    const parsed = parseFloat(normalized);
    return Number.isFinite(parsed) ? Math.round(parsed * mult) : 0;
  };

  if (raw.includes('tỷ') || /\b[\d.,]+\s*(?:t|b|billion)\b/i.test(raw)) {
    return parseScaled(1_000_000_000);
  }
  if (raw.includes('triệu') || /\b[\d.,]+\s*(?:tr|m|million)\b/i.test(raw)) {
    return parseScaled(1_000_000);
  }
  if (raw.includes('nghìn') || /\b[\d.,]+\s*(?:n|k|thousand)\b/i.test(raw)) {
    return parseScaled(1_000);
  }
  const digits = numStr.replace(/[^\d]/g, '');
  return digits ? Number(digits) : 0;
}

export function parsePublishedDate(str) {
  if (!str) return { published_at: null, published_ts: 0 };
  const s = String(str).replace(/\u00a0/g, ' ').trim();
  const parsed = Date.parse(s);
  if (!Number.isNaN(parsed) && parsed > 0 && /^\d{4}|[A-Za-z]{3,}/.test(s) && !/ago|trước|yesterday|hôm qua/i.test(s)) {
    return {
      published_at: new Date(parsed).toISOString().slice(0, 10),
      published_ts: Math.floor(parsed / 1000)
    };
  }
  const nowSec = Math.floor(Date.now() / 1000);
  if (/yesterday|hôm qua/i.test(s)) {
    const ts = Math.max(0, nowSec - 86400);
    return { published_at: new Date(ts * 1000).toISOString().slice(0, 10), published_ts: ts };
  }
  const m = s.toLowerCase().match(/(\d+)\s*(year|năm|month|tháng|week|tuần|day|ngày|hour|giờ|minute|phút|second|giây)/);
  if (m) {
    const val = Number(m[1]);
    const unit = m[2];
    const mult = {
      year: 31536000, 'năm': 31536000,
      month: 2592000, 'tháng': 2592000,
      week: 604800, 'tuần': 604800,
      day: 86400, 'ngày': 86400,
      hour: 3600, 'giờ': 3600,
      minute: 60, 'phút': 60,
      second: 1, 'giây': 1
    }[unit] || 0;
    const ts = Math.max(0, nowSec - val * mult);
    return {
      published_at: new Date(ts * 1000).toISOString().slice(0, 10),
      published_ts: ts
    };
  }
  return { published_at: s, published_ts: 0 };
}

function pickBestThumb(thumbnails, fallbackVideoId) {
  const arr = Array.isArray(thumbnails) ? thumbnails : (thumbnails?.sources || thumbnails?.thumbnails);
  if (Array.isArray(arr) && arr.length > 0) {
    const sorted = [...arr].sort((a, b) => (b?.width || 0) - (a?.width || 0));
    const best = sorted[0];
    if (best?.url) return best.url;
  }
  if (thumbnails?.url) return thumbnails.url;
  if (fallbackVideoId) return `https://i.ytimg.com/vi/${fallbackVideoId}/hqdefault.jpg`;
  return null;
}

function extractText(val) {
  if (!val) return '';
  if (typeof val === 'string') return val;
  if (typeof val.content === 'string') return val.content;
  if (typeof val.simpleText === 'string') return val.simpleText;
  if (typeof val.text === 'string') return val.text;
  if (Array.isArray(val.runs)) return val.runs.map((r) => r.text || '').join('');
  if (typeof val.toString === 'function' && val.toString() !== '[object Object]') return val.toString();
  return '';
}

function parseMetadataParts(rows) {
  let artist = '';
  let channelId = null;
  let viewCount = 0;
  let pub = { published_at: null, published_ts: 0 };

  if (!Array.isArray(rows)) return { artist, channelId, viewCount, pub };

  for (let rIdx = 0; rIdx < rows.length; rIdx++) {
    const row = rows[rIdx];
    const parts = row?.metadata_parts || row?.metadataParts || [];
    for (const part of parts) {
      const txtObj = part?.text;
      const txt = extractText(txtObj).replace(/\u00a0/g, ' ').trim();
      if (!txt) continue;

      const endpointBrowse = txtObj?.endpoint?.payload?.browseId
        || txtObj?.runs?.[0]?.endpoint?.payload?.browseId
        || txtObj?.commandRuns?.[0]?.onTap?.innertubeCommand?.browseEndpoint?.browseId
        || null;

      if (rIdx === 0 && !artist) {
        artist = txt;
        if (endpointBrowse) channelId = endpointBrowse;
        continue;
      }

      if (/ago|trước|\d{4}-\d{2}-\d{2}/i.test(txt)) {
        if (!pub.published_ts) pub = parsePublishedDate(txt);
      } else if (/[\d]/.test(txt) && (/view|lượt|\bt\b|\btr\b|\bn\b|\bk\b|\bm\b|\bb\b|tỷ/i.test(txt) || /^\d[\d.,\s]*$/.test(txt))) {
        const vc = parseViewCountText(txt);
        if (vc > 0 && !viewCount) viewCount = vc;
      } else if (!artist) {
        artist = txt;
        if (endpointBrowse) channelId = endpointBrowse;
      }
    }
  }
  return { artist, channelId, viewCount, pub };
}

export function normalizePlaylistOrVideoItem(item, defaultSource = 'youtube') {
  if (!item || typeof item !== 'object') return null;

  if (item.contentId || item.lockupMetadataViewModel || (item.metadata?.lockupMetadataViewModel)) {
    const ctype = item.contentType || '';
    if (ctype && ctype !== 'LOCKUP_CONTENT_TYPE_VIDEO') return null;
    const videoId = item.contentId;
    if (!videoId || typeof videoId !== 'string' || videoId.length < 6) return null;

    const lmv = item.metadata?.lockupMetadataViewModel || item.lockupMetadataViewModel || {};
    const title = extractText(lmv.title) || 'Untitled';
    const rows = lmv.metadata?.contentMetadataViewModel?.metadataRows || [];
    const { artist, channelId, viewCount, pub } = parseMetadataParts(rows);

    const tvm = item.contentImage?.thumbnailViewModel || {};
    let durationSec = 0;
    for (const ov of tvm.overlays || []) {
      const badges = ov?.thumbnailBottomOverlayViewModel?.badges || [];
      for (const b of badges) {
        const bText = b?.thumbnailBadgeViewModel?.text;
        const parsedDur = parseDurationText(bText);
        if (parsedDur > 0) {
          durationSec = parsedDur;
          break;
        }
      }
      if (durationSec > 0) break;
    }

    return {
      id: `yt:${videoId}`,
      source: defaultSource,
      source_id: videoId,
      youtube_video_id: videoId,
      title,
      artist: artist || 'YouTube',
      channel_id: channelId,
      thumbnail_url: pickBestThumb(tvm.image?.sources, videoId),
      duration_sec: durationSec,
      view_count: viewCount,
      published_at: pub.published_at,
      published_ts: pub.published_ts
    };
  }

  if (item.type === 'LockupView' || (item.content_id && item.metadata)) {
    if (item.content_type && item.content_type !== 'VIDEO') return null;
    const videoId = item.content_id;
    if (!videoId) return null;

    const title = extractText(item.metadata?.title) || 'Untitled';
    const rows = item.metadata?.metadata?.metadata_rows || [];
    const { artist, channelId, viewCount, pub } = parseMetadataParts(rows);

    let durationSec = item.duration?.seconds || 0;
    if (!durationSec && Array.isArray(item.content_image?.overlays)) {
      for (const ov of item.content_image.overlays) {
        for (const b of ov?.badges || []) {
          const parsedDur = parseDurationText(b?.text);
          if (parsedDur > 0) {
            durationSec = parsedDur;
            break;
          }
        }
        if (durationSec > 0) break;
      }
    }

    return {
      id: `yt:${videoId}`,
      source: defaultSource,
      source_id: videoId,
      youtube_video_id: videoId,
      title,
      artist: artist || 'YouTube',
      channel_id: channelId,
      thumbnail_url: pickBestThumb(item.content_image?.image, videoId),
      duration_sec: durationSec,
      view_count: viewCount,
      published_at: pub.published_at,
      published_ts: pub.published_ts
    };
  }

  if (item.flexColumns || item.flex_columns || item.artists) {
    const videoId = item.id || item.video_id || item.playlistItemData?.videoId
      || item.overlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchEndpoint?.videoId;
    if (!videoId) return null;
    const title = extractText(item.title || item.flex_columns?.[0]?.title || item.flexColumns?.[0]?.musicResponsiveListItemFlexColumnRenderer?.text) || 'Untitled';
    const artist = (Array.isArray(item.artists) ? item.artists.map((a) => a.name).filter(Boolean).join(', ') : '')
      || extractText(item.author?.name || item.author || item.flex_columns?.[1]?.title || item.flexColumns?.[1]?.musicResponsiveListItemFlexColumnRenderer?.text)
      || 'YouTube Music';
    const durationSec = item.duration?.seconds ?? parseDurationText(extractText(item.duration));
    return {
      id: `yt:${videoId}`,
      source: 'youtube_music',
      source_id: videoId,
      youtube_video_id: videoId,
      title,
      artist,
      channel_id: item.artists?.[0]?.channel_id || null,
      thumbnail_url: pickBestThumb(item.thumbnails || item.thumbnail?.contents || item.thumbnail?.musicThumbnailRenderer?.thumbnail?.thumbnails, videoId),
      duration_sec: durationSec,
      view_count: 0,
      published_at: null,
      published_ts: 0
    };
  }

  const videoId = item.id || item.video_id || item.videoId;
  if (!videoId || typeof videoId !== 'string') return null;

  const title = extractText(item.title) || 'Untitled';
  const artist = extractText(item.author?.name || item.author || item.shortBylineText) || 'YouTube';
  const durationSec = item.duration?.seconds
    ?? (item.lengthSeconds ? Number(item.lengthSeconds) || 0 : 0)
    ?? parseDurationText(extractText(item.duration || item.lengthText));
  let viewCount = parseViewCountText(extractText(item.view_count || item.short_view_count));
  let pub = parsePublishedDate(extractText(item.published));
  const videoInfoStr = extractText(item.videoInfo || item.video_info);
  if (videoInfoStr) {
    for (const part of videoInfoStr.split(/[•·]/)) {
      const p = part.trim();
      if (!p) continue;
      if (/ago|trước|yesterday|hôm qua|\d{4}-\d{2}-\d{2}/i.test(p)) {
        if (!pub.published_ts) pub = parsePublishedDate(p);
      } else if (!viewCount) {
        const vc = parseViewCountText(p);
        if (vc > 0) viewCount = vc;
      }
    }
  }

  return {
    id: `yt:${videoId}`,
    source: defaultSource,
    source_id: videoId,
    youtube_video_id: videoId,
    title,
    artist,
    channel_id: item.author?.id || null,
    thumbnail_url: pickBestThumb(item.thumbnails || item.thumbnail, videoId),
    duration_sec: durationSec,
    view_count: viewCount,
    published_at: pub.published_at,
    published_ts: pub.published_ts
  };
}

function collectRawBrowsePlaylistItems(root, out, seenIds) {
  const walk = (node) => {
    if (!node || typeof node !== 'object') return;
    if (Array.isArray(node)) {
      for (const el of node) walk(el);
      return;
    }
    if (node.lockupViewModel) {
      const normalized = normalizePlaylistOrVideoItem(node.lockupViewModel, 'youtube');
      if (normalized && !seenIds.has(normalized.id)) {
        seenIds.add(normalized.id);
        out.push(normalized);
      }
    }
    if (node.playlistVideoRenderer) {
      const normalized = normalizePlaylistOrVideoItem(node.playlistVideoRenderer, 'youtube');
      if (normalized && !seenIds.has(normalized.id)) {
        seenIds.add(normalized.id);
        out.push(normalized);
      }
    }
    if (node.musicResponsiveListItemRenderer) {
      const normalized = normalizePlaylistOrVideoItem(node.musicResponsiveListItemRenderer, 'youtube_music');
      if (normalized && !seenIds.has(normalized.id)) {
        seenIds.add(normalized.id);
        out.push(normalized);
      }
    }
    for (const val of Object.values(node)) walk(val);
  };
  walk(root);
}

export function findContinuationToken(root, seenTokens) {
  const extractItemToken = (item) => {
    if (!item || typeof item !== 'object') return null;
    const ciTok = item.continuationItemRenderer?.continuationEndpoint?.continuationCommand?.token;
    if (ciTok && !seenTokens.has(ciTok)) return ciTok;
    const vmCmd = item.continuationItemViewModel?.continuationCommand;
    const vmTok = vmCmd?.innertubeCommand?.continuationCommand?.token || vmCmd?.token;
    if (vmTok && !seenTokens.has(vmTok)) return vmTok;
    const nextTok = item.nextContinuationData?.continuation;
    if (nextTok && !seenTokens.has(nextTok)) return nextTok;
    return null;
  };

  const scanArray = (arr) => {
    if (!Array.isArray(arr)) return null;
    for (let i = arr.length - 1; i >= 0; i--) {
      const tok = extractItemToken(arr[i]);
      if (tok) return tok;
    }
    return null;
  };

  // 1. Continuation page responses (appendContinuationItemsAction)
  if (Array.isArray(root?.onResponseReceivedActions)) {
    for (const act of root.onResponseReceivedActions) {
      const tok = scanArray(act?.appendContinuationItemsAction?.continuationItems);
      if (tok) return tok;
    }
    return null;
  }

  // 2. Classic / YTM continuationContents
  if (root?.continuationContents) {
    const plc = root.continuationContents.playlistVideoListContinuation;
    if (plc) return scanArray(plc.continuations) || scanArray(plc.contents);
    const msc = root.continuationContents.musicPlaylistShelfContinuation;
    if (msc) return scanArray(msc.continuations) || scanArray(msc.contents);
    return null;
  }

  // 3. Initial browse page: ONLY scan sectionListRenderer.contents[0] (the actual playlist),
  // ignoring sortFilterSubMenuRenderer menu tokens AND sectionListRenderer.contents[1] recommended shelf!
  const twoCol = root?.contents?.twoColumnBrowseResultsRenderer;
  const primarySections = twoCol?.tabs?.[0]?.tabRenderer?.content?.sectionListRenderer?.contents;
  if (Array.isArray(primarySections) && primarySections.length > 0) {
    const itemSecContents = primarySections[0]?.itemSectionRenderer?.contents;
    if (Array.isArray(itemSecContents)) {
      const directTok = scanArray(itemSecContents);
      if (directTok) return directTok;
      for (const entry of itemSecContents) {
        const pvl = entry?.playlistVideoListRenderer;
        if (pvl) {
          const tok = scanArray(pvl.contents) || scanArray(pvl.continuations);
          if (tok) return tok;
        }
      }
    }
    return null;
  }

  // 4. YouTube Music secondaryContents playlist shelf
  const ytmShelf = twoCol?.secondaryContents?.sectionListRenderer?.contents?.[0]?.musicPlaylistShelfRenderer;
  if (ytmShelf) {
    return scanArray(ytmShelf.contents) || scanArray(ytmShelf.continuations);
  }

  // Fallback generic walk skipping sortFilterSubMenuRenderer & header
  let found = null;
  const walk = (node) => {
    if (found || !node || typeof node !== 'object') return;
    if (Array.isArray(node)) {
      for (const el of node) walk(el);
      return;
    }
    if (node.sortFilterSubMenuRenderer) return;
    const tok = extractItemToken(node);
    if (tok) {
      found = tok;
      return;
    }
    for (const [k, val] of Object.entries(node)) {
      if (found || k === 'sortFilterSubMenuRenderer' || k === 'header') continue;
      walk(val);
    }
  };
  walk(root);
  return found;
}

function extractRawBrowsePlaylistMeta(root, fallbackId) {
  const pageTitle = root?.header?.pageHeaderRenderer?.pageTitle
    || extractText(root?.header?.pageHeaderRenderer?.content?.pageHeaderViewModel?.title?.dynamicTextViewModel?.text)
    || extractText(root?.header?.playlistHeaderRenderer?.title)
    || extractText(root?.header?.musicDetailHeaderRenderer?.title)
    || extractText(root?.header?.musicResponsiveHeaderRenderer?.title)
    || `Playlist ${fallbackId}`;
  const description = extractText(root?.header?.playlistHeaderRenderer?.descriptionText)
    || extractText(root?.header?.pageHeaderRenderer?.content?.pageHeaderViewModel?.description?.descriptionPreviewViewModel?.description)
    || '';
  const coverUrl = pickBestThumb(
    root?.header?.pageHeaderRenderer?.content?.pageHeaderViewModel?.heroImage?.contentPreviewImageViewModel?.image?.sources
    || root?.header?.playlistHeaderRenderer?.playlistHeaderBanner?.heroPlaylistThumbnailRenderer?.thumbnail?.thumbnails
    || root?.header?.musicDetailHeaderRenderer?.thumbnail?.croppedSquareThumbnailRenderer?.thumbnail?.thumbnails
  );
  return { title: pageTitle, description, coverUrl };
}

export function extractUserPlaylistsFromBrowseJson(root) {
  const playlists = [];
  const seen = new Set();

  const addPl = (rawId, title, coverUrl) => {
    if (!rawId) return;
    const cleanId = String(rawId).replace(/^VL/, '').trim();
    if (!cleanId || seen.has(cleanId)) return;
    if (cleanId.startsWith('UC') || cleanId.startsWith('FE')) return;
    seen.add(cleanId);
    playlists.push({
      playlistId: cleanId,
      title: String(title || `Playlist ${cleanId}`).trim(),
      cover_url: coverUrl || null,
      source_url: `https://www.youtube.com/playlist?list=${cleanId}`
    });
  };

  const walk = (node) => {
    if (!node || typeof node !== 'object') return;
    if (Array.isArray(node)) {
      for (const el of node) walk(el);
      return;
    }

    if (node.lockupViewModel) {
      const lvm = node.lockupViewModel;
      if (lvm.contentType === 'LOCKUP_CONTENT_TYPE_PLAYLIST' || /^(PL|LL|WL|LM|FL|OLAK)/.test(lvm.contentId || '')) {
        const lmv = lvm.metadata?.lockupMetadataViewModel || {};
        const title = extractText(lmv.title);
        const cover = pickBestThumb(
          lvm.contentImage?.collectionThumbnailViewModel?.primaryThumbnail?.thumbnailViewModel?.image?.sources
          || lvm.contentImage?.thumbnailViewModel?.image?.sources
        );
        addPl(lvm.contentId, title, cover);
      }
    }

    if (node.gridPlaylistRenderer) {
      const g = node.gridPlaylistRenderer;
      addPl(g.playlistId, extractText(g.title), pickBestThumb(g.thumbnail?.thumbnails));
    }

    if (node.playlistRenderer) {
      const p = node.playlistRenderer;
      addPl(p.playlistId, extractText(p.title), pickBestThumb(p.thumbnails?.[0]?.thumbnails || p.thumbnails));
    }

    if (node.musicTwoRowItemRenderer) {
      const m = node.musicTwoRowItemRenderer;
      const browseId = m.navigationEndpoint?.browseEndpoint?.browseId || '';
      if (browseId.startsWith('VL')) {
        addPl(
          browseId.slice(2),
          extractText(m.title),
          pickBestThumb(m.thumbnailRenderer?.musicThumbnailRenderer?.thumbnail?.thumbnails)
        );
      }
    }

    for (const val of Object.values(node)) walk(val);
  };

  walk(root);
  return playlists;
}

export const DIRECT_STREAM_CLIENTS = [
  {
    name: 'IOS_PRODUCER',
    clientName: 'IOS_PRODUCER',
    clientId: '92',
    clientVersion: '0.147.945',
    deviceMake: 'Apple',
    deviceModel: 'iPhone16,2',
    osName: 'iPhone',
    osVersion: '18.3.2.22D82',
    userAgent: 'com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)'
  },
  {
    name: 'VISIONOS',
    clientName: 'VISIONOS',
    clientId: '101',
    clientVersion: '1.02',
    deviceMake: 'Apple',
    deviceModel: 'RealityDevice17,1',
    osName: 'visionOS',
    osVersion: '26.5.23O471',
    userAgent: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15'
  }
];

export function selectBestAudioFormat(formats = [], fallbackFormats = []) {
  const candidates = [];
  const collect = (arr, isProgressive = false) => {
    if (!Array.isArray(arr)) return;
    for (const fmt of arr) {
      if (!fmt || typeof fmt !== 'object') continue;
      const url = fmt.url;
      if (!url || typeof url !== 'string' || !url.startsWith('http')) continue;
      const rawMime = String(fmt.mimeType || fmt.mime_type || '');
      const cleanMime = rawMime.split(';')[0].trim().toLowerCase();
      if (!isProgressive && !cleanMime.startsWith('audio/')) continue;
      if (isProgressive && !cleanMime.startsWith('video/mp4') && !cleanMime.startsWith('audio/')) continue;

      const itag = Number(fmt.itag) || 0;
      const bitrate = Number(fmt.bitrate || fmt.averageBitrate) || 0;
      const contentLength = fmt.contentLength ? Number(fmt.contentLength) : (fmt.content_length ? Number(fmt.content_length) : null);
      const isSurround = /ec-3|ac-3|eac3/i.test(rawMime);
      const audioTrack = fmt.audioTrack || null;

      let score = 0;
      if (isProgressive) {
        score = 200;
      } else if (isSurround) {
        score = 100;
      } else if (itag === 140) {
        score = 1000;
      } else if (cleanMime === 'audio/mp4' && /mp4a/i.test(rawMime)) {
        score = itag === 139 ? 820 : 900;
      } else if (cleanMime === 'audio/mp4') {
        score = 860;
      } else if (itag === 251) {
        score = 780;
      } else if (cleanMime === 'audio/webm') {
        score = 720;
      } else {
        score = 500;
      }

      if (!audioTrack || audioTrack.audioIsDefault === true) {
        score += 50;
      } else if (audioTrack.audioIsDefault === false) {
        score -= 100;
      }

      candidates.push({
        url,
        mimeType: cleanMime || 'audio/mp4',
        contentLength: Number.isFinite(contentLength) && contentLength > 0 ? contentLength : null,
        bitrate: bitrate || 128000,
        itag,
        score
      });
    }
  };

  collect(formats, false);
  if (candidates.length === 0) {
    collect(fallbackFormats, true);
  }
  if (candidates.length === 0) return null;

  candidates.sort((a, b) => (b.score - a.score) || (b.bitrate - a.bitrate));
  const best = candidates[0];
  return {
    url: best.url,
    mimeType: best.mimeType,
    contentLength: best.contentLength,
    bitrate: best.bitrate,
    itag: best.itag
  };
}

export function extractAllVideoFormats(formats = [], fallbackFormats = [], { userAgent = null, clientUsed = null } = {}) {
  const byHeight = new Map();
  const collect = (arr, isMuxed = false) => {
    if (!Array.isArray(arr)) return;
    for (const fmt of arr) {
      if (!fmt || typeof fmt !== 'object') continue;
      const url = fmt.url;
      if (!url || typeof url !== 'string' || !url.startsWith('http')) continue;
      const rawMime = String(fmt.mimeType || fmt.mime_type || '');
      const cleanMime = rawMime.split(';')[0].trim().toLowerCase();
      if (!cleanMime.startsWith('video/')) continue;

      const itag = Number(fmt.itag) || 0;
      const height = Number(fmt.height) || 0;
      if (height <= 0) continue;
      const fps = Number(fmt.fps) || 30;
      const bitrate = Number(fmt.bitrate || fmt.averageBitrate) || 0;
      const rawLabel = String(fmt.qualityLabel || `${height}p`);
      const qualityLabel = height >= 2160
        ? `${height}p (4K)`
        : (height >= 1440 ? `${height}p (2K)` : (rawLabel.includes('60') ? `${height}p60` : `${height}p`));
      const contentLength = fmt.contentLength ? Number(fmt.contentLength) : null;
      const isAvc = /avc1/i.test(rawMime);
      const isVp9 = /vp9|vp09/i.test(rawMime);
      const isAv1 = /av01/i.test(rawMime);

      let codecScore = 500;
      if (height <= 1080 && isAvc) codecScore = 1000;
      else if (height <= 1080 && isVp9) codecScore = 850;
      else if (height <= 1080 && isAv1) codecScore = 700;
      else if (height > 1080 && isVp9) codecScore = 1000;
      else if (height > 1080 && isAvc) codecScore = 950;
      else if (height > 1080 && isAv1) codecScore = 800;
      else if (isMuxed) codecScore = 600;
      if (fps >= 50) codecScore += 40;
      if (isMuxed) codecScore -= 80;

      const candidate = {
        url,
        mimeType: cleanMime || 'video/mp4',
        contentLength: Number.isFinite(contentLength) && contentLength > 0 ? contentLength : null,
        bitrate: bitrate || 1000000,
        itag,
        height,
        fps,
        qualityLabel,
        ...(userAgent ? { userAgent } : {}),
        ...(clientUsed ? { clientUsed } : {})
      };

      const existing = byHeight.get(height);
      if (!existing || codecScore > existing.codecScore || (codecScore === existing.codecScore && candidate.bitrate > existing.item.bitrate)) {
        byHeight.set(height, { item: candidate, codecScore });
      }
    }
  };

  collect(formats, false);
  if (byHeight.size === 0) collect(fallbackFormats, true);
  return [...byHeight.values()]
    .map((v) => v.item)
    .sort((a, b) => (b.height - a.height) || (b.fps - a.fps) || (b.bitrate - a.bitrate));
}

export function mergeVideoFormatLists(primary = [], extra = []) {
  const byHeight = new Map();
  for (const f of primary) {
    if (f?.height > 0) byHeight.set(f.height, f);
  }
  for (const f of extra) {
    if (!f || !(f.height > 0)) continue;
    const existing = byHeight.get(f.height);
    if (!existing || f.height > 1080) {
      byHeight.set(f.height, f);
    }
  }
  return [...byHeight.values()].sort((a, b) => (b.height - a.height) || ((b.fps || 30) - (a.fps || 30)));
}

export function chooseVideoFormat(formats = [], qualityPref = 'max') {
  if (!Array.isArray(formats) || formats.length === 0) return null;
  const sorted = [...formats].sort((a, b) => (b.height || 0) - (a.height || 0));
  const pref = String(qualityPref || 'max').trim().toLowerCase();
  if (!pref || pref === 'max' || pref === 'auto') {
    return sorted[0];
  }
  const m = pref.match(/(\d+)/);
  if (!m) return sorted[0];
  const targetHeight = Number(m[1]);
  const exact = sorted.find((f) => f.height === targetHeight);
  if (exact) return exact;
  return sorted.find((f) => f.height <= targetHeight) || sorted[sorted.length - 1];
}

export function selectBestVideoFormat(formats = [], fallbackFormats = []) {
  return extractAllVideoFormats(formats, fallbackFormats)[0] || null;
}

export class YouTubeService {
  constructor({ fetchImpl = fetch } = {}) {
    this._ytPromise = null;
    this._streamCache = new Map();
    this._videoStreamCache = new Map();
    this._chartsOverviewCache = new Map();
    this._chartsPlaylistCache = new Map();
    this._visitorDataCache = null;
    this.fetch = fetchImpl;
  }

  async getClient() {
    if (!this._ytPromise) {
      this._ytPromise = Innertube.create({
        lang: 'vi',
        location: 'VN',
        retrieve_player: true,
        cache: new UniversalCache(false)
      }).catch((err) => {
        this._ytPromise = null;
        throw err;
      });
    }
    return this._ytPromise;
  }

  async _postBrowse({ origin = 'https://www.youtube.com', clientName = 'WEB', clientVersion = '2.20260301.00.00', body, cookie = null, oauthAccessToken = null }) {
    const headers = {
      'Content-Type': 'application/json',
      'User-Agent': USER_AGENT,
      'Origin': origin,
      'X-Origin': origin,
      'Referer': `${origin}/`
    };
    if (clientName === 'WEB') {
      headers['X-YouTube-Client-Name'] = '1';
      headers['X-YouTube-Client-Version'] = clientVersion;
    }
    if (oauthAccessToken) {
      headers['Authorization'] = `Bearer ${oauthAccessToken}`;
      headers['X-Goog-AuthUser'] = '0';
    } else if (cookie) {
      headers['Cookie'] = cookie;
      headers['X-Goog-AuthUser'] = '0';
      const auth = buildYouTubeAuthHeader(cookie, origin);
      if (auth) headers['Authorization'] = auth;
    }
    const res = await this.fetch(`${origin}/youtubei/v1/browse?prettyPrint=false`, {
      method: 'POST',
      headers,
      body: JSON.stringify({
        context: {
          client: { clientName, clientVersion, hl: 'vi', gl: 'VN' }
        },
        ...body
      })
    });
    if (res.status === 401 || res.status === 403) {
      throw new YouTubeAuthExpiredError(`YouTube xác thực hết hạn (HTTP ${res.status}).`);
    }
    if (!res.ok) {
      throw new Error(`YouTube browse HTTP ${res.status}`);
    }
    return res.json();
  }

  async startOAuthDeviceFlow({ onSuccess, onError } = {}) {
    const yt = await Innertube.create({ lang: 'vi', location: 'VN', retrieve_player: false });

    const pendingPromise = new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('Hết thời gian chờ mã thiết bị Google OAuth.')), 15000);
      yt.session.once('auth-pending', (data) => {
        clearTimeout(timer);
        resolve({
          verification_url: data.verification_url,
          user_code: data.user_code,
          expires_in: data.expires_in || 1800
        });
      });
      yt.session.once('auth-error', (err) => {
        clearTimeout(timer);
        reject(err instanceof Error ? err : new Error(err?.message || 'Google OAuth error'));
      });
    });

    yt.session.on('auth', async ({ credentials }) => {
      let displayName = 'YouTube Google Account';
      let avatarUrl = null;
      try {
        const info = await yt.account.getInfo();
        displayName = info?.contents?.sections?.[0]?.items?.[0]?.title?.toString?.()
          || info?.footers?.[0]?.title?.toString?.()
          || displayName;
        const thumbs = info?.contents?.sections?.[0]?.items?.[0]?.thumbnails;
        if (Array.isArray(thumbs) && thumbs.length > 0) avatarUrl = thumbs[thumbs.length - 1].url || null;
      } catch {
        // Profile fetch is optional; OAuth credentials are valid
      }
      onSuccess?.({ credentials, displayName, avatarUrl });
    });

    yt.session.on('auth-error', (err) => {
      onError?.(err instanceof Error ? err : new Error(err?.message || 'OAuth authorization failed'));
    });

    yt.session.signIn().catch((err) => {
      onError?.(err instanceof Error ? err : new Error(err?.message || 'Sign in failed'));
    });

    return pendingPromise;
  }

  async search(query, { limit = 25, mode = 'all' } = {}) {
    const yt = await this.getClient();
    const results = [];
    const seen = new Set();

    const pushNormalized = (item, sourceTag = 'youtube') => {
      const normalized = normalizePlaylistOrVideoItem(item, sourceTag);
      if (!normalized || seen.has(normalized.id)) return;
      seen.add(normalized.id);
      results.push(normalized);
    };

    if (mode === 'music' || mode === 'all') {
      try {
        const musicRes = await yt.music.search(query, { type: 'song' });
        const shelf = musicRes?.results?.[0]?.contents || musicRes?.songs?.contents || [];
        for (const item of shelf) {
          if (results.length >= limit) break;
          pushNormalized(item, 'youtube_music');
        }
      } catch {
        // Fallback smoothly
      }
    }

    if (results.length < limit) {
      const searchRes = await yt.search(query, { type: 'video' });
      const videos = searchRes?.videos || searchRes?.results || [];
      for (const item of videos) {
        if (results.length >= limit) break;
        if (item.type && item.type !== 'Video' && item.type !== 'LockupView' && !item.id && !item.content_id) continue;
        pushNormalized(item, 'youtube');
      }
    }

    return results.slice(0, limit);
  }

  async getVideoDetails(videoId) {
    const yt = await this.getClient();
    const info = await yt.getBasicInfo(videoId);
    const basic = info.basic_info || {};
    const primary = info.primary_info || {};

    const title = basic.title || extractText(primary.title) || 'Untitled';
    const artist = basic.author || basic.channel?.name || 'YouTube';
    const durationSec = Number(basic.duration || 0) || 0;
    const viewCount = Number(basic.view_count || 0) || parseViewCountText(extractText(primary.view_count));
    const pubRaw = primary.published?.text || basic.publish_date || basic.upload_date || '';
    const pub = parsePublishedDate(pubRaw);

    return {
      id: `yt:${videoId}`,
      source: 'youtube',
      source_id: videoId,
      youtube_video_id: videoId,
      title,
      artist,
      channel_id: basic.channel_id || basic.channel?.id || null,
      thumbnail_url: pickBestThumb(basic.thumbnail, videoId),
      duration_sec: durationSec,
      view_count: viewCount,
      published_at: pub.published_at,
      published_ts: pub.published_ts
    };
  }

  async _getPlaylistViaRawBrowse(playlistId, { cookie = null, oauthAccessToken = null, maxItems = Infinity, onPage = null } = {}) {
    const browseId = playlistId.startsWith('VL') ? playlistId : `VL${playlistId}`;
    let json = await this._postBrowse({
      origin: 'https://www.youtube.com',
      clientName: 'WEB',
      clientVersion: '2.20260301.00.00',
      body: { browseId },
      cookie,
      oauthAccessToken
    });

    const meta = extractRawBrowsePlaylistMeta(json, playlistId);
    const tracks = [];
    const seenIds = new Set();
    const seenTokens = new Set();
    let pageIndex = 1;

    const firstBatch = [];
    collectRawBrowsePlaylistItems(json, firstBatch, seenIds);
    for (const t of firstBatch) {
      if (tracks.length >= maxItems) break;
      tracks.push(t);
    }

    let nextTok = tracks.length < maxItems ? findContinuationToken(json, seenTokens) : null;
    if (onPage && firstBatch.length > 0) {
      await onPage({
        pageIndex,
        tracks: firstBatch,
        totalSoFar: tracks.length,
        title: meta.title,
        description: meta.description,
        cover_url: meta.coverUrl || tracks[0]?.thumbnail_url || null,
        hasMore: Boolean(nextTok)
      });
    }

    let emptyStreak = 0;
    while (nextTok && tracks.length < maxItems && pageIndex < 500) {
      pageIndex++;
      seenTokens.add(nextTok);
      json = await this._postBrowse({
        origin: 'https://www.youtube.com',
        clientName: 'WEB',
        clientVersion: '2.20260301.00.00',
        body: { continuation: nextTok },
        cookie,
        oauthAccessToken
      });
      const batch = [];
      collectRawBrowsePlaylistItems(json, batch, seenIds);
      for (const t of batch) {
        if (tracks.length >= maxItems) break;
        tracks.push(t);
      }
      if (batch.length > 0) emptyStreak = 0;
      else emptyStreak++;
      nextTok = tracks.length < maxItems ? findContinuationToken(json, seenTokens) : null;
      if (onPage && batch.length > 0) {
        await onPage({
          pageIndex,
          tracks: batch,
          totalSoFar: tracks.length,
          title: meta.title,
          description: meta.description,
          cover_url: meta.coverUrl || tracks[0]?.thumbnail_url || null,
          hasMore: Boolean(nextTok)
        });
      }
      if (emptyStreak >= 3) break;
    }

    return {
      playlistId,
      title: meta.title,
      description: meta.description,
      cover_url: meta.coverUrl || tracks[0]?.thumbnail_url || null,
      tracks: Number.isFinite(maxItems) ? tracks.slice(0, maxItems) : tracks
    };
  }

  /**
   * Extract ALL items from a YouTube / YouTube Music playlist via continuation pagination.
   * Supports incremental per-page callback `onPage` so huge playlists (5,000+ songs) appear in < 2s.
   */
  async getFullPlaylist(playlistId, { cookie = null, oauthAccessToken = null, maxItems = Infinity, onPage = null } = {}) {
    const cleanId = String(playlistId || '').replace(/^VL/, '').trim();

    if (oauthAccessToken || cookie) {
      try {
        const authRes = await this._getPlaylistViaRawBrowse(cleanId, { cookie, oauthAccessToken, maxItems, onPage });
        if (authRes.tracks.length > 0) return authRes;
      } catch {
        // Fallback to public paths below (e.g., if cookie expired on a public playlist)
      }
    }

    try {
      const yt = await this.getClient();
      let playlist = await yt.getPlaylist(cleanId);

      const playlistTitle = extractText(playlist.info?.title) || `Playlist ${cleanId}`;
      const playlistDescription = extractText(playlist.info?.description) || '';
      const coverUrl = pickBestThumb(playlist.info?.thumbnails);

      const tracks = [];
      const seen = new Set();
      let pageIndex = 0;

      const consumeBatch = async (items, hasMore) => {
        if (!Array.isArray(items)) return 0;
        pageIndex++;
        const batch = [];
        for (const item of items) {
          if (tracks.length >= maxItems) break;
          const normalized = normalizePlaylistOrVideoItem(item, 'youtube');
          if (!normalized || seen.has(normalized.id)) continue;
          seen.add(normalized.id);
          tracks.push(normalized);
          batch.push(normalized);
        }
        if (onPage && batch.length > 0) {
          await onPage({
            pageIndex,
            tracks: batch,
            totalSoFar: tracks.length,
            title: playlistTitle,
            description: playlistDescription,
            cover_url: coverUrl || tracks[0]?.thumbnail_url || null,
            totalItemsHint: playlist.info?.total_items || null,
            hasMore: Boolean(hasMore && tracks.length < maxItems)
          });
        }
        return batch.length;
      };

      await consumeBatch(playlist.videos || playlist.items || [], playlist.has_continuation);

      while (playlist.has_continuation && tracks.length < maxItems && pageIndex < 500) {
        playlist = await playlist.getContinuation();
        const added = await consumeBatch(playlist.videos || playlist.items || [], playlist.has_continuation);
        if (added === 0) break;
      }

      if (tracks.length > 0) {
        return {
          playlistId: cleanId,
          title: playlistTitle,
          description: playlistDescription,
          cover_url: coverUrl || tracks[0]?.thumbnail_url || null,
          tracks
        };
      }
    } catch {
      // Fallback to raw browse or YT Music
    }

    try {
      const rawRes = await this._getPlaylistViaRawBrowse(cleanId, { cookie: null, oauthAccessToken: null, maxItems, onPage });
      if (rawRes.tracks.length > 0) return rawRes;
    } catch {
      // Try YT Music browse below
    }

    try {
      const yt = await this.getClient();
      const musicPl = await yt.music.getPlaylist(cleanId);
      const tracks = [];
      const seen = new Set();
      for (const item of (musicPl.items || musicPl.contents || [])) {
        if (tracks.length >= maxItems) break;
        const normalized = normalizePlaylistOrVideoItem(item, 'youtube_music');
        if (normalized && !seen.has(normalized.id)) {
          seen.add(normalized.id);
          tracks.push(normalized);
        }
      }
      const title = extractText(musicPl.header?.title) || `Playlist ${cleanId}`;
      const cover = pickBestThumb(musicPl.header?.thumbnails) || tracks[0]?.thumbnail_url || null;
      if (onPage && tracks.length > 0) {
        await onPage({ pageIndex: 1, tracks, totalSoFar: tracks.length, title, description: '', cover_url: cover, hasMore: false });
      }
      return {
        playlistId: cleanId,
        title,
        description: extractText(musicPl.header?.description) || '',
        cover_url: cover,
        tracks
      };
    } catch {
      return {
        playlistId: cleanId,
        title: `Playlist ${cleanId}`,
        description: '',
        cover_url: null,
        tracks: []
      };
    }
  }

  /**
   * Discover all saved/created playlists on the signed-in YouTube & YouTube Music account.
   * Accepts either OAuth2 credentials (persistent, preferred) or browser Cookie.
   * Throws YouTubeAuthExpiredError if credentials expired instead of silently returning empty.
   */
  async listUserPlaylists(authInput, legacyUnused) {
    const auth = typeof authInput === 'string'
      ? { cookie: authInput, oauthCredentials: legacyUnused || null }
      : (authInput || {});
    const { cookie = null, oauthCredentials = null, onTokensUpdated = null } = auth;

    if (!oauthCredentials && !cookie) {
      throw new YouTubeAuthExpiredError('Chưa đăng nhập tài khoản YouTube.');
    }

    const discovered = new Map();
    const register = (pl) => {
      if (!pl?.playlistId) return;
      if (!discovered.has(pl.playlistId)) discovered.set(pl.playlistId, pl);
    };

    let oauthAccessToken = oauthCredentials?.access_token || null;

    if (oauthCredentials) {
      try {
        const ytAuth = await Innertube.create({ lang: 'vi', location: 'VN', retrieve_player: false });
        ytAuth.session.on('update-credentials', ({ credentials }) => {
          oauthAccessToken = credentials?.access_token || oauthAccessToken;
          onTokensUpdated?.(credentials);
        });
        await ytAuth.session.signIn(oauthCredentials);
        oauthAccessToken = ytAuth.session.oauth?.oauth2_tokens?.access_token || oauthAccessToken;
        if (oauthAccessToken) {
          onTokensUpdated?.(ytAuth.session.oauth.oauth2_tokens);
        }
        try {
          const feed = await ytAuth.getPlaylists();
          if (feed?.page) {
            for (const pl of extractUserPlaylistsFromBrowseJson(feed.page)) register(pl);
          }
        } catch {
          // Will also query FEplaylist_aggregation below
        }
      } catch (err) {
        if (!cookie) {
          throw new YouTubeAuthExpiredError(`Phiên Google OAuth hết hạn hoặc bị thu hồi (${err.message}).`);
        }
      }
    }

    // 1. Main YouTube Playlists Aggregation (check auth validity explicitly!)
    const seenTokens = new Set();
    let json = await this._postBrowse({
      origin: 'https://www.youtube.com',
      clientName: 'WEB',
      clientVersion: '2.20260301.00.00',
      body: { browseId: 'FEplaylist_aggregation' },
      cookie: oauthAccessToken ? null : cookie,
      oauthAccessToken
    });
    if (json?.responseContext?.mainAppWebResponseContext?.loggedOut === true) {
      throw new YouTubeAuthExpiredError();
    }
    for (const pl of extractUserPlaylistsFromBrowseJson(json)) register(pl);

    let pages = 0;
    while (pages < 20) {
      pages++;
      const tok = findContinuationToken(json, seenTokens);
      if (!tok) break;
      seenTokens.add(tok);
      json = await this._postBrowse({
        origin: 'https://www.youtube.com',
        clientName: 'WEB',
        clientVersion: '2.20260301.00.00',
        body: { continuation: tok },
        cookie: oauthAccessToken ? null : cookie,
        oauthAccessToken
      });
      for (const pl of extractUserPlaylistsFromBrowseJson(json)) register(pl);
    }

    // 2. YouTube Music Liked / Saved Playlists
    try {
      const ytmJson = await this._postBrowse({
        origin: 'https://music.youtube.com',
        clientName: 'WEB_REMIX',
        clientVersion: '1.20260301.01.00',
        body: { browseId: 'FEmusic_liked_playlists' },
        cookie: oauthAccessToken ? null : cookie,
        oauthAccessToken
      });
      for (const pl of extractUserPlaylistsFromBrowseJson(ytmJson)) register(pl);
    } catch {
      // Optional YT Music shelf
    }

    register({
      playlistId: 'LM',
      title: 'Nhạc đã thích (YouTube Music)',
      cover_url: null,
      source_url: 'https://www.youtube.com/playlist?list=LM'
    });
    register({
      playlistId: 'LL',
      title: 'Video đã thích (YouTube)',
      cover_url: null,
      source_url: 'https://www.youtube.com/playlist?list=LL'
    });

    return {
      playlists: [...discovered.values()],
      oauthAccessToken
    };
  }

  invalidateStreamCache(videoId) {
    if (videoId) {
      this._streamCache.delete(videoId);
      this._videoStreamCache.delete(videoId);
    }
  }

  async _getVisitorData({ forceRefresh = false } = {}) {
    if (!forceRefresh && this._visitorDataCache && this._visitorDataCache.expiresAt > Date.now()) {
      return this._visitorDataCache.value;
    }
    try {
      const res = await this.fetch('https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'User-Agent': USER_AGENT,
          'Origin': 'https://www.youtube.com'
        },
        body: JSON.stringify({
          context: {
            client: {
              clientName: 'WEB',
              clientVersion: '2.20260708.00.00',
              hl: 'en',
              gl: 'VN'
            }
          }
        })
      });
      if (!res.ok) return null;
      const json = await res.json();
      const vd = json?.responseContext?.visitorData || null;
      if (vd) {
        this._visitorDataCache = {
          value: vd,
          expiresAt: Date.now() + 30 * 60 * 1000
        };
      }
      return vd;
    } catch {
      return null;
    }
  }

  async _resolveViaDirectClient(videoId, clientCfg, visitorData) {
    const headers = {
      'Content-Type': 'application/json',
      'User-Agent': clientCfg.userAgent,
      'X-YouTube-Client-Name': clientCfg.clientId,
      'X-YouTube-Client-Version': clientCfg.clientVersion,
      'Origin': 'https://www.youtube.com'
    };
    if (visitorData) {
      headers['X-Goog-Visitor-Id'] = visitorData;
    }

    const clientBody = {
      clientName: clientCfg.clientName,
      clientVersion: clientCfg.clientVersion,
      deviceMake: clientCfg.deviceMake,
      deviceModel: clientCfg.deviceModel,
      osName: clientCfg.osName,
      osVersion: clientCfg.osVersion,
      hl: 'en',
      gl: 'VN'
    };
    if (visitorData) {
      clientBody.visitorData = visitorData;
    }

    const res = await this.fetch('https://www.youtube.com/youtubei/v1/player?prettyPrint=false', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        videoId,
        context: { client: clientBody },
        contentCheckOk: true,
        racyCheckOk: true
      })
    });
    if (!res.ok) {
      throw new Error(`${clientCfg.name} HTTP ${res.status}`);
    }
    const json = await res.json();
    const status = json?.playabilityStatus?.status;
    const streamingData = json?.streamingData;
    if (!streamingData) {
      const reason = json?.playabilityStatus?.reason || status || 'NO_STREAMING_DATA';
      throw new Error(`${clientCfg.name}: ${reason}`);
    }

    const best = selectBestAudioFormat(streamingData.adaptiveFormats || [], streamingData.formats || []);
    if (!best) {
      throw new Error(`${clientCfg.name}: Không có luồng audio trực tiếp (${status || 'UNKNOWN'})`);
    }

    const allVideos = extractAllVideoFormats(streamingData.adaptiveFormats || [], streamingData.formats || [], {
      userAgent: clientCfg.userAgent,
      clientUsed: clientCfg.name
    });
    const vd = json?.videoDetails || {};
    const micro = json?.microformat?.playerMicroformatRenderer || {};
    const pubDate = micro.publishDate || micro.uploadDate || null;
    const pub = pubDate ? parsePublishedDate(pubDate) : { published_at: null, published_ts: 0 };
    const videoMeta = {
      view_count: Number(vd.viewCount) || 0,
      duration_sec: Number(vd.lengthSeconds) || 0,
      published_at: pub.published_at,
      published_ts: pub.published_ts
    };

    if (allVideos.length > 0) {
      const existing = this._videoStreamCache.get(videoId);
      const merged = existing && existing.expiresAt > Date.now()
        ? mergeVideoFormatLists(existing.formats || [], allVideos)
        : allVideos;
      this._videoStreamCache.set(videoId, {
        formats: merged,
        hasUltraHdFetched: Boolean(existing?.hasUltraHdFetched || clientCfg.name === 'VISIONOS'),
        videoMeta,
        expiresAt: Date.now() + 60 * 60 * 1000
      });
    }

    return {
      ...best,
      userAgent: clientCfg.userAgent,
      clientUsed: clientCfg.name,
      videoMeta
    };
  }

  async resolveAllVideoFormats(videoId, { forceRefresh = false } = {}) {
    if (!forceRefresh) {
      const cached = this._videoStreamCache.get(videoId);
      if (cached && cached.expiresAt > Date.now() && cached.hasUltraHdFetched && cached.formats?.length) {
        return cached.formats;
      }
    }
    // Ensure base IOS_PRODUCER streams are fetched
    await this.resolveAudioStream(videoId, { forceRefresh });
    // Also fetch VISIONOS to unlock 1440p (2K) and 2160p (4K) resolutions
    const cached = this._videoStreamCache.get(videoId);
    if (!cached?.hasUltraHdFetched) {
      const visionCfg = DIRECT_STREAM_CLIENTS.find((c) => c.name === 'VISIONOS');
      if (visionCfg) {
        try {
          const visitorData = await this._getVisitorData({ forceRefresh: false });
          await this._resolveViaDirectClient(videoId, visionCfg, visitorData);
        } catch {
          if (cached) cached.hasUltraHdFetched = true;
        }
      }
    }
    const finalCached = this._videoStreamCache.get(videoId);
    return finalCached?.formats || [];
  }

  async resolveVideoStream(videoId, { forceRefresh = false, quality = 'max' } = {}) {
    const formats = await this.resolveAllVideoFormats(videoId, { forceRefresh });
    const chosen = chooseVideoFormat(formats, quality);
    if (chosen) {
      const cached = this._videoStreamCache.get(videoId);
      return {
        ...chosen,
        videoMeta: cached?.videoMeta
      };
    }
    throw new Error(`Không tìm thấy luồng video MV trực tiếp cho video ${videoId}`);
  }

  async resolveAudioStream(videoId, { forceRefresh = false } = {}) {
    if (!forceRefresh) {
      const cached = this._streamCache.get(videoId);
      if (cached && cached.expiresAt > Date.now()) {
        return cached.data;
      }
    }

    let lastErr = null;
    const usedCachedVisitor = !forceRefresh && Boolean(this._visitorDataCache && this._visitorDataCache.expiresAt > Date.now());
    let visitorData = await this._getVisitorData({ forceRefresh });

    for (const clientCfg of DIRECT_STREAM_CLIENTS) {
      try {
        const data = await this._resolveViaDirectClient(videoId, clientCfg, visitorData);
        this._streamCache.set(videoId, {
          data,
          expiresAt: Date.now() + 60 * 60 * 1000
        });
        return data;
      } catch (err) {
        lastErr = err;
      }
    }

    // If visitorData was stale from cache, refresh once and retry primary client
    if (usedCachedVisitor) {
      visitorData = await this._getVisitorData({ forceRefresh: true });
      for (const clientCfg of DIRECT_STREAM_CLIENTS) {
        try {
          const data = await this._resolveViaDirectClient(videoId, clientCfg, visitorData);
          this._streamCache.set(videoId, {
            data,
            expiresAt: Date.now() + 60 * 60 * 1000
          });
          return data;
        } catch (err) {
          lastErr = err;
        }
      }
    }

    try {
      const { stdout } = await execFileAsync('yt-dlp', [
        '-f', '140/bestaudio[ext=m4a]/bestaudio',
        '--get-url',
        '--no-warnings',
        `https://www.youtube.com/watch?v=${videoId}`
      ], { timeout: 15000 });
      const resolvedUrl = stdout.trim().split(/\r?\n/)[0];
      if (resolvedUrl && resolvedUrl.startsWith('http')) {
        const data = {
          url: resolvedUrl,
          mimeType: 'audio/mp4',
          contentLength: null,
          bitrate: 128000,
          itag: 140,
          userAgent: DIRECT_STREAM_CLIENTS[0].userAgent,
          clientUsed: 'yt-dlp'
        };
        this._streamCache.set(videoId, {
          data,
          expiresAt: Date.now() + 60 * 60 * 1000
        });
        return data;
      }
    } catch {
      // yt-dlp unavailable
    }

    throw new Error(`Không thể giải mã luồng âm thanh cho video ${videoId}: ${lastErr?.message || 'No stream formats'}`);
  }

  async getChartsOverview(countryCode = 'VN', { forceRefresh = false } = {}) {
    const code = String(countryCode || 'VN').trim().toUpperCase() || 'VN';
    const now = Date.now();
    if (!forceRefresh) {
      const cached = this._chartsOverviewCache.get(code);
      if (cached && cached.expiresAt > now) return cached.data;
    }

    const KNOWN_TOP_SONGS = {
      VN: 'VLPL4fGSI1pDJn4bRKr6tjRWaGlqRg_zY_is',
      ZZ: 'VLPL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i',
      US: 'VLPL4fGSI1pDJn6O1LS0XSdF3RyO0Rq_LDeI',
      KR: 'VLPL4fGSI1pDJn6jXS_Tv_N9B8Z0HTRVJE0m',
      GB: 'VLPL4fGSI1pDJn6_f5P3MnzXg9l3GDfnSlXa',
      TW: 'VLPL4fGSI1pDJn68Qgd3kW_hKrqMhxAHz62W',
      FR: 'VLPL4fGSI1pDJn7bK3y1Hx-qpHBqfr6cesNs',
      DE: 'VLPL4fGSI1pDJn6KpOXlp0MH8qA9tngXaUJ-',
      AU: 'VLPL4fGSI1pDJn7xvYy-bP6UFeG5tITQgScd',
      CA: 'VLPL4fGSI1pDJn57Q7WbODbmXjyjgXi0BTyD',
      IN: 'VLPL4fGSI1pDJn4pTWyM3t61lOyZ6_4jcNOw'
    };

    const gl = code === 'ZZ' ? 'US' : code;
    const res = await this.fetch('https://music.youtube.com/youtubei/v1/browse?prettyPrint=false', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'User-Agent': USER_AGENT,
        'Origin': 'https://music.youtube.com',
        'Referer': 'https://music.youtube.com/charts'
      },
      body: JSON.stringify({
        context: {
          client: {
            clientName: 'WEB_REMIX',
            clientVersion: '1.20260401.01.00',
            hl: 'vi',
            gl
          }
        },
        browseId: 'FEmusic_charts',
        formData: { selectedValues: [code] }
      })
    });
    if (!res.ok) throw new Error(`YouTube Charts HTTP ${res.status}`);
    const data = await res.json();

    const sections = data?.contents?.singleColumnBrowseResultsRenderer?.tabs?.[0]?.tabRenderer?.content?.sectionListRenderer?.contents || [];
    const countries = [];
    let resolvedCountryName = code === 'ZZ' ? 'Toàn cầu' : code;
    const videoTabs = [];
    const genreTabs = [];
    const topArtists = [];

    const parseTrend = (iconType) => (iconType === 'ARROW_DROP_UP' ? 'up' : iconType === 'ARROW_DROP_DOWN' ? 'down' : 'neutral');
    const classifyTab = (title, idx) => {
      const l = title.toLowerCase();
      if (l.includes('thịnh hành') || l.includes('trending')) return 'trending';
      if (l.includes('trong ngày') || l.includes('daily')) return 'daily_videos';
      if (l.includes('trực tiếp') || l.includes('live')) return 'live_videos';
      if (l.includes('100 video') || l.includes('top 100 music videos')) return 'top_videos';
      return `chart_${idx}`;
    };
    const shortenLabel = (title, isGenre) => {
      const l = title.toLowerCase();
      if (!isGenre) {
        if (l.includes('thịnh hành') || l.includes('trending')) return 'Thịnh hành 20';
        if (l.includes('trong ngày') || l.includes('daily')) return 'MV trong ngày';
        if (l.includes('trực tiếp') || l.includes('live')) return 'Live 100';
        if (l.includes('100 video') || l.includes('top 100 music videos')) return 'Top 100 MV';
        return title.slice(0, 22);
      }
      const mVi = title.match(/nhạc\s+(.+?)\s+hàng đầu/i);
      if (mVi) return mVi[1].trim();
      const mEn = title.match(/Top\s+\d+\s+(.+?)\s+Music Videos/i);
      if (mEn) return mEn[1].trim();
      return title.slice(0, 22);
    };

    for (const sec of sections) {
      if (sec.musicShelfRenderer?.subheaders) {
        const btn = sec.musicShelfRenderer.subheaders[0]?.musicSideAlignedItemRenderer?.startItems?.[0]?.musicSortFilterButtonRenderer;
        const activeTitle = extractText(btn?.title);
        if (activeTitle) resolvedCountryName = activeTitle;
        const opts = btn?.menu?.musicMultiSelectMenuRenderer?.options || [];
        const seen = new Set();
        for (const opt of opts) {
          const item = opt.musicMultiSelectMenuItemRenderer;
          if (!item) continue;
          const name = extractText(item.title);
          let parsedCode = null;
          try {
            const raw = Buffer.from(decodeURIComponent(item.formItemEntityKey || ''), 'base64').toString('utf8');
            parsedCode = raw.match(/menu_\d+([A-Z]{2})/)?.[1] || null;
          } catch {
            parsedCode = null;
          }
          if (parsedCode && name && !seen.has(parsedCode)) {
            seen.add(parsedCode);
            countries.push({ code: parsedCode, name });
          }
        }
      }

      const carousel = sec.musicCarouselShelfRenderer;
      if (!carousel) continue;
      const shelfTitle = extractText(carousel.header?.musicCarouselShelfBasicHeaderRenderer?.title);
      const lowerShelf = shelfTitle.toLowerCase();
      const items = carousel.contents || [];

      if (lowerShelf.includes('nghệ sĩ') || lowerShelf.includes('artist')) {
        items.forEach((entry, idx) => {
          const row = entry.musicResponsiveListItemRenderer;
          if (!row) return;
          const idxObj = row.customIndexColumn?.musicCustomIndexColumnRenderer;
          const rank = Number(extractText(idxObj?.text)) || (idx + 1);
          const trend = parseTrend(idxObj?.icon?.iconType);
          const name = extractText(row.flexColumns?.[0]?.musicResponsiveListItemFlexColumnRenderer?.text);
          const subscribers = extractText(row.flexColumns?.[1]?.musicResponsiveListItemFlexColumnRenderer?.text);
          const thumbs = row.thumbnail?.musicThumbnailRenderer?.thumbnail?.thumbnails || [];
          const thumbnail_url = thumbs.length ? thumbs[thumbs.length - 1].url : null;
          const browseId = row.navigationEndpoint?.browseEndpoint?.browseId || null;
          if (name) topArtists.push({ rank, trend, name, subscribers, thumbnail_url, browseId });
        });
      } else if (!lowerShelf.includes('podcast')) {
        const isGenre = lowerShelf.includes('dòng nhạc') || lowerShelf.includes('genre');
        items.forEach((entry, idx) => {
          const card = entry.musicTwoRowItemRenderer;
          if (!card) return;
          const title = extractText(card.title);
          const browseId = card.navigationEndpoint?.browseEndpoint?.browseId;
          if (!browseId) return;
          const thumbs = card.thumbnailRenderer?.musicThumbnailRenderer?.thumbnail?.thumbnails || [];
          const tab = {
            id: isGenre ? `genre_${idx}` : classifyTab(title, idx),
            shortLabel: shortenLabel(title, isGenre),
            fullTitle: title,
            browseId,
            cover_url: thumbs.length ? thumbs[thumbs.length - 1].url : null,
            isArtistChart: false
          };
          if (isGenre) genreTabs.push(tab);
          else videoTabs.push(tab);
        });
      }
    }

    const tabs = [];
    if (KNOWN_TOP_SONGS[code]) {
      tabs.push({
        id: 'top_songs',
        shortLabel: 'Top 100 Bài hát',
        fullTitle: code === 'ZZ' ? '100 bài hát hàng đầu trên thế giới' : `100 bài hát hàng đầu tại ${resolvedCountryName}`,
        browseId: KNOWN_TOP_SONGS[code],
        cover_url: null,
        isArtistChart: false
      });
    }
    const order = ['trending', 'daily_videos', 'top_videos', 'live_videos'];
    videoTabs.sort((a, b) => {
      const ia = order.indexOf(a.id);
      const ib = order.indexOf(b.id);
      return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib);
    });
    tabs.push(...videoTabs);
    if (topArtists.length > 0) {
      tabs.push({
        id: 'top_artists',
        shortLabel: 'Top Nghệ sĩ',
        fullTitle: `Nghệ sĩ hàng đầu • ${resolvedCountryName}`,
        browseId: null,
        cover_url: null,
        isArtistChart: true
      });
    }
    tabs.push(...genreTabs);

    const overview = {
      countryCode: code,
      countryName: countries.find((c) => c.code === code)?.name || resolvedCountryName,
      countries,
      tabs,
      topArtists
    };
    this._chartsOverviewCache.set(code, { data: overview, expiresAt: now + 15 * 60 * 1000 });
    return overview;
  }

  async getChartPlaylistTracks(browseId, countryCode = 'VN', { forceRefresh = false } = {}) {
    const cleanBrowseId = String(browseId || '').startsWith('VL') ? String(browseId) : `VL${browseId}`;
    const code = String(countryCode || 'VN').trim().toUpperCase() || 'VN';
    const cacheKey = `${code}::${cleanBrowseId}`;
    const now = Date.now();
    if (!forceRefresh) {
      const cached = this._chartsPlaylistCache.get(cacheKey);
      if (cached && cached.expiresAt > now) return cached.data;
    }

    const gl = code === 'ZZ' ? 'US' : code;
    const res = await this.fetch('https://music.youtube.com/youtubei/v1/browse?prettyPrint=false', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'User-Agent': USER_AGENT,
        'Origin': 'https://music.youtube.com',
        'Referer': 'https://music.youtube.com/charts'
      },
      body: JSON.stringify({
        context: {
          client: {
            clientName: 'WEB_REMIX',
            clientVersion: '1.20260401.01.00',
            hl: 'vi',
            gl
          }
        },
        browseId: cleanBrowseId
      })
    });
    if (!res.ok) throw new Error(`YouTube Chart playlist HTTP ${res.status}`);
    const data = await res.json();

    const twoCol = data?.contents?.twoColumnBrowseResultsRenderer;
    const header = twoCol?.tabs?.[0]?.tabRenderer?.content?.sectionListRenderer?.contents?.[0]?.musicResponsiveHeaderRenderer;
    const title = extractText(header?.title) || 'Bảng xếp hạng YouTube';
    const subtitle = [extractText(header?.subtitle), extractText(header?.secondSubtitle)].filter(Boolean).join(' • ');

    const items = twoCol?.secondaryContents?.sectionListRenderer?.contents?.[0]?.musicPlaylistShelfRenderer?.contents || [];
    const seen = new Set();
    const tracks = [];
    items.forEach((entry) => {
      const row = entry.musicResponsiveListItemRenderer;
      if (!row) return;
      const videoId = row.playlistItemData?.videoId
        || row.overlay?.musicItemThumbnailOverlayRenderer?.content?.musicPlayButtonRenderer?.playNavigationEndpoint?.watchEndpoint?.videoId;
      if (!videoId || seen.has(videoId)) return;
      seen.add(videoId);

      const idxObj = row.customIndexColumn?.musicCustomIndexColumnRenderer;
      const rank = Number(extractText(idxObj?.text)) || (tracks.length + 1);
      const iconType = idxObj?.icon?.iconType || '';
      const trend = iconType === 'ARROW_DROP_UP' ? 'up' : iconType === 'ARROW_DROP_DOWN' ? 'down' : 'neutral';

      const trackTitle = extractText(row.flexColumns?.[0]?.musicResponsiveListItemFlexColumnRenderer?.text) || `Video ${videoId}`;
      const artist = extractText(row.flexColumns?.[1]?.musicResponsiveListItemFlexColumnRenderer?.text) || 'YouTube';
      const durStr = extractText(row.fixedColumns?.[0]?.musicResponsiveListItemFixedColumnRenderer?.text) || '';
      const thumbs = row.thumbnail?.musicThumbnailRenderer?.thumbnail?.thumbnails || [];
      const thumbnail_url = thumbs.length ? thumbs[thumbs.length - 1].url : `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`;

      tracks.push({
        rank,
        trend,
        id: `yt:${videoId}`,
        source: 'youtube',
        source_id: videoId,
        youtube_video_id: videoId,
        title: trackTitle,
        artist,
        thumbnail_url,
        duration_sec: parseDurationText(durStr),
        view_count: 0,
        user_play_count: 0
      });
    });

    const result = { title, subtitle, browseId: cleanBrowseId, tracks };
    this._chartsPlaylistCache.set(cacheKey, { data: result, expiresAt: now + 15 * 60 * 1000 });
    return result;
  }
}
