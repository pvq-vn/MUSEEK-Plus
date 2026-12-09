import { Readable } from 'node:stream';

const DEFAULT_STREAM_UA = 'com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)';

export class StreamController {
  constructor({ youTubeService, trackModel, multiPlatformImporter, fetchImpl = fetch }) {
    this.yt = youTubeService;
    this.tracks = trackModel;
    this.importer = multiPlatformImporter;
    this.fetch = fetchImpl;
  }

  streamAudio = async (req, res) => {
    const videoId = String(req.params.videoId || '').trim();
    if (!videoId) return res.status(400).json({ error: 'Thiếu videoId.' });

    const clientSentRange = Boolean(req.headers.range);
    const forceInitialRefresh = req.query?.refresh === '1';
    const isVideoMode = req.query?.type === 'video';
    const qualityPref = String(req.query?.quality || 'max').trim();

    const fetchUpstream = async (forceRefresh) => {
      const streamInfo = isVideoMode && typeof this.yt.resolveVideoStream === 'function'
        ? await this.yt.resolveVideoStream(videoId, { forceRefresh, quality: qualityPref })
        : await this.yt.resolveAudioStream(videoId, { forceRefresh });

      if (streamInfo.videoMeta && typeof this.tracks?.updateMetadata === 'function') {
        const meta = streamInfo.videoMeta;
        if (meta.view_count > 0 || meta.published_ts > 0 || meta.duration_sec > 0) {
          try {
            this.tracks.updateMetadata(`yt:${videoId}`, meta);
          } catch {
            // Non-fatal metadata enrichment
          }
        }
      }

      const upstreamHeaders = {
        'User-Agent': streamInfo.userAgent || DEFAULT_STREAM_UA,
        // Always include a Range header to prevent YouTube CDN single-connection throttling
        'Range': req.headers.range || 'bytes=0-'
      };
      const upstream = await this.fetch(streamInfo.url, { headers: upstreamHeaders });
      return { streamInfo, upstream };
    };

    try {
      let { streamInfo, upstream } = await fetchUpstream(forceInitialRefresh);

      // If cached URL expired or got 403/410, invalidate cache and retry once with fresh URL
      if (!upstream.ok && upstream.status !== 206 && !forceInitialRefresh && (upstream.status === 403 || upstream.status === 410 || upstream.status === 404)) {
        upstream.body?.cancel?.().catch(() => {});
        if (typeof this.yt.invalidateStreamCache === 'function') {
          this.yt.invalidateStreamCache(videoId);
        }
        ({ streamInfo, upstream } = await fetchUpstream(true));
      }

      if (!upstream.ok && upstream.status !== 206) {
        upstream.body?.cancel?.().catch(() => {});
        return res.status(502).json({
          error: `Upstream trả về HTTP ${upstream.status}`,
          fallback: 'iframe',
          videoId
        });
      }

      const sendPartial = clientSentRange && upstream.status === 206;
      res.status(sendPartial ? 206 : 200);
      res.setHeader('Content-Type', upstream.headers.get('content-type') || streamInfo.mimeType || (isVideoMode ? 'video/mp4' : 'audio/mp4'));
      res.setHeader('Accept-Ranges', 'bytes');
      res.setHeader('Cache-Control', 'no-store');
      if (streamInfo.clientUsed) {
        res.setHeader('X-Museek-Stream-Client', streamInfo.clientUsed);
      }
      if (streamInfo.qualityLabel) {
        res.setHeader('X-Museek-Video-Quality', streamInfo.qualityLabel);
      }

      const contentLength = upstream.headers.get('content-length');
      if (contentLength) res.setHeader('Content-Length', contentLength);
      const contentRange = upstream.headers.get('content-range');
      if (sendPartial && contentRange) {
        res.setHeader('Content-Range', contentRange);
      }

      if (req.method === 'HEAD' || !upstream.body) {
        upstream.body?.cancel?.().catch(() => {});
        return res.end();
      }

      const nodeStream = Readable.fromWeb(upstream.body);
      req.on('close', () => {
        if (!nodeStream.destroyed) nodeStream.destroy();
      });
      nodeStream.on('error', () => {
        if (!res.headersSent) res.status(500).end();
        else res.end();
      });
      nodeStream.pipe(res);
    } catch (err) {
      if (!res.headersSent) {
        res.status(503).json({
          error: err.message,
          fallback: 'iframe',
          videoId
        });
      }
    }
  };

  getVideoQualities = async (req, res) => {
    const videoId = String(req.params.videoId || '').trim();
    if (!videoId) return res.status(400).json({ error: 'Thiếu videoId.' });
    try {
      const formats = typeof this.yt.resolveAllVideoFormats === 'function'
        ? await this.yt.resolveAllVideoFormats(videoId)
        : [];
      res.json({
        videoId,
        qualities: formats.map((f) => ({
          itag: f.itag,
          label: f.qualityLabel || `${f.height}p`,
          height: f.height,
          fps: f.fps || 30,
          mimeType: f.mimeType
        })),
        maxLabel: formats[0]?.qualityLabel || null
      });
    } catch (err) {
      res.status(503).json({ error: err.message, qualities: [] });
    }
  };

  resolveTrack = async (req, res, next) => {
    try {
      const track = this.tracks.getById(req.params.trackId);
      if (!track) return res.status(404).json({ error: 'Không tìm thấy bài hát.' });
      if (track.youtube_video_id) {
        return res.json({ track });
      }
      const resolved = await this.importer.resolveTrackToYouTube(track);
      const updated = this.tracks.updateMetadata(track.id, resolved);
      res.json({ track: updated });
    } catch (err) {
      next(err);
    }
  };
}
