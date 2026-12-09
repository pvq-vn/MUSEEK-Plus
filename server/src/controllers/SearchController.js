import { parseMediaUrl } from '../services/MultiPlatformImporter.js';

export class SearchController {
  constructor({ youTubeService, trackModel, multiPlatformImporter }) {
    this.yt = youTubeService;
    this.tracks = trackModel;
    this.importer = multiPlatformImporter;
  }

  search = async (req, res, next) => {
    try {
      const q = String(req.query.q || '').trim();
      const source = String(req.query.source || 'all').toLowerCase();
      const limit = Math.max(1, Math.min(50, Number(req.query.limit) || 25));

      if (!q) {
        return res.json({ items: [], localItems: [], detectedUrl: null });
      }

      const detectedUrl = parseMediaUrl(q);
      if (detectedUrl) {
        try {
          const preview = await this.importer.importFromUrl(q);
          return res.json({
            items: preview.tracks.slice(0, 50),
            localItems: [],
            detectedUrl,
            playlistPreview: {
              title: preview.playlistTitle,
              totalTracks: preview.tracks.length,
              sourceType: preview.sourceType,
              url: q
            }
          });
        } catch (err) {
          return res.status(400).json({ error: err.message, detectedUrl });
        }
      }

      const localItems = this.tracks.searchLocal(q, limit);
      if (source === 'local') {
        return res.json({ items: localItems, localItems, detectedUrl: null });
      }

      const ytMode = source === 'music' ? 'music' : 'all';
      const ytItems = await this.yt.search(q, { limit, mode: ytMode });

      // Attach local play counts if any match exists in SQLite
      const enriched = ytItems.map((item) => {
        const local = this.tracks.getById(item.id);
        return local ? { ...item, user_play_count: local.user_play_count } : { ...item, user_play_count: 0 };
      });

      res.json({ items: enriched, localItems, detectedUrl: null });
    } catch (err) {
      next(err);
    }
  };

  resolveUrl = async (req, res, next) => {
    try {
      const { url } = req.body || {};
      const parsed = parseMediaUrl(url);
      if (!parsed) {
        return res.status(400).json({ error: 'URL không được nhận diện.' });
      }
      const preview = await this.importer.importFromUrl(url);
      res.json({ parsed, preview: { ...preview, tracks: preview.tracks.slice(0, 100), totalTracks: preview.tracks.length } });
    } catch (err) {
      next(err);
    }
  };

  getCharts = async (req, res, next) => {
    try {
      const country = String(req.query.country || 'VN').trim().toUpperCase() || 'VN';
      const tabId = String(req.query.tab || '').trim();
      const browseIdParam = String(req.query.browseId || '').trim();
      const refresh = req.query.refresh === '1' || req.query.refresh === 'true';

      const overview = await this.yt.getChartsOverview(country, { forceRefresh: refresh });
      let activeTab = overview.tabs.find((t) => (tabId && t.id === tabId) || (browseIdParam && t.browseId === browseIdParam))
        || overview.tabs[0]
        || null;

      let chartTracks = [];
      let chartTitle = activeTab?.fullTitle || `Bảng xếp hạng • ${overview.countryName}`;
      let chartSubtitle = '';
      if (activeTab && !activeTab.isArtistChart && activeTab.browseId) {
        const plData = await this.yt.getChartPlaylistTracks(activeTab.browseId, country, { forceRefresh: refresh });
        chartTitle = plData.title || chartTitle;
        chartSubtitle = plData.subtitle || '';
        chartTracks = plData.tracks.map((item) => {
          const local = this.tracks.getById(item.id);
          return local ? { ...item, user_play_count: local.user_play_count } : item;
        });
      }

      res.json({
        countryCode: overview.countryCode,
        countryName: overview.countryName,
        countries: overview.countries,
        tabs: overview.tabs,
        activeTabId: activeTab?.id || null,
        chartTitle,
        chartSubtitle,
        isArtistChart: Boolean(activeTab?.isArtistChart),
        tracks: chartTracks,
        artists: activeTab?.isArtistChart ? overview.topArtists : []
      });
    } catch (err) {
      next(err);
    }
  };
}
