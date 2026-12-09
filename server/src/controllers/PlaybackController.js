export class PlaybackController {
  constructor({ trackModel, historyModel, accountModel, settingsModel, playbackTrackerService }) {
    this.tracks = trackModel;
    this.history = historyModel;
    this.accounts = accountModel;
    this.settings = settingsModel;
    this.tracker = playbackTrackerService;
  }

  start = async (req, res, next) => {
    try {
      const { trackId, track: rawTrack } = req.body || {};
      let track = trackId ? this.tracks.getById(trackId) : null;
      if (!track && rawTrack) {
        track = this.tracks.upsertTrack(rawTrack);
      }
      if (!track) {
        return res.status(400).json({ error: 'Thiếu thông tin bài hát để bắt đầu phát.' });
      }

      const ytAccount = this.accounts.getAccountCredentials('youtube');
      const ytAuth = {
        cookie: ytAccount?.credentials?.cookie || null,
        accessToken: ytAccount?.credentials?.oauth?.access_token || null
      };
      const ytVideoId = track.youtube_video_id || (track.source === 'youtube' ? track.source_id : null);

      const sessionInfo = await this.tracker.startSession(ytVideoId, ytAuth);
      const effectiveDuration = Math.max(track.duration_sec || 0, sessionInfo.durationSec || 0);
      if (sessionInfo.durationSec > 0 && track.duration_sec === 0) {
        track = this.tracks.updateMetadata(track.id, { duration_sec: sessionInfo.durationSec });
      }

      const historyId = this.history.logPlayStart(track.id, effectiveDuration);
      if (sessionInfo.synced) {
        this.history.updatePlaySync(historyId, {
          watchedSec: 0,
          durationSec: effectiveDuration,
          ytSynced: true,
          ytSyncDetail: `playback_init:cpn=${sessionInfo.cpn}`
        });
      }

      res.json({
        sessionId: sessionInfo.sessionId,
        historyId,
        ytSynced: Boolean(sessionInfo.synced),
        track
      });
    } catch (err) {
      next(err);
    }
  };

  countPlay = (req, res) => {
    const { trackId, sessionId } = req.body || {};
    if (!trackId) return res.status(400).json({ error: 'Thiếu trackId.' });

    if (sessionId) {
      const allowed = this.tracker.markSessionCounted(sessionId);
      if (!allowed) {
        const current = this.tracks.getById(trackId);
        return res.json({ incremented: false, track: current });
      }
    }

    const updated = this.tracks.incrementPlayCount(trackId);
    if (!updated) return res.status(404).json({ error: 'Không tìm thấy bài hát.' });
    res.json({ incremented: true, track: updated });
  };

  progress = async (req, res, next) => {
    try {
      const { sessionId, historyId, currentTimeSec = 0, durationSec = 0, state = 'playing' } = req.body || {};
      const threshold = Math.max(0.5, Math.min(0.99, Number(this.settings.get('yt_completion_threshold', '0.90')) || 0.90));

      const result = await this.tracker.reportProgress(sessionId, {
        currentTimeSec: Number(currentTimeSec) || 0,
        durationSec: Number(durationSec) || 0,
        state,
        completionThreshold: threshold
      });

      if (historyId) {
        this.history.updatePlaySync(Number(historyId), {
          watchedSec: Math.round(Number(currentTimeSec) || 0),
          durationSec: Math.round(Number(durationSec) || 0),
          completed: Boolean(result.completedFullBar),
          ytSynced: Boolean(result.synced),
          ytSyncDetail: result.completedFullBar
            ? `full_red_bar:et=${Math.round(result.sentEt || 0)}`
            : (result.synced ? `heartbeat:et=${Math.round(result.sentEt || 0)}` : null)
        });
      }

      res.json(result);
    } catch (err) {
      next(err);
    }
  };

  getHistory = (req, res) => {
    const limit = Math.max(1, Math.min(300, Number(req.query.limit) || 60));
    res.json({ items: this.history.getRecentHistory(limit) });
  };
}
