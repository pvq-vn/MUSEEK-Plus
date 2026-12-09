import express from 'express';
import cors from 'cors';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import { createDatabase } from './models/Database.js';
import { TrackModel } from './models/TrackModel.js';
import { PlaylistModel } from './models/PlaylistModel.js';
import { QueueModel } from './models/QueueModel.js';
import { HistoryModel } from './models/HistoryModel.js';
import { AccountModel, SettingsModel } from './models/AccountModel.js';

import { YouTubeService } from './services/YouTubeService.js';
import { PlaybackTrackerService } from './services/PlaybackTrackerService.js';
import { MultiPlatformImporter } from './services/MultiPlatformImporter.js';
import { AccountPlaylistSyncService } from './services/AccountPlaylistSyncService.js';

import { PlaylistController } from './controllers/PlaylistController.js';
import { SearchController } from './controllers/SearchController.js';
import { QueueController } from './controllers/QueueController.js';
import { PlaybackController } from './controllers/PlaybackController.js';
import { StreamController } from './controllers/StreamController.js';
import { AccountController, SettingsController } from './controllers/AccountController.js';
import { createApiRouter } from './routes/api.js';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

export function createMuseekApp({
  dbPath,
  youTubeService = new YouTubeService(),
  playbackTrackerService = new PlaybackTrackerService()
} = {}) {
  const db = createDatabase(dbPath);

  // Models
  const trackModel = new TrackModel(db);
  const playlistModel = new PlaylistModel(db);
  const queueModel = new QueueModel(db);
  const historyModel = new HistoryModel(db);
  const accountModel = new AccountModel(db);
  const settingsModel = new SettingsModel(db);

  // Services
  const multiPlatformImporter = new MultiPlatformImporter({
    youTubeService,
    accountModel
  });
  const accountPlaylistSyncService = new AccountPlaylistSyncService({
    accountModel,
    playlistModel,
    trackModel,
    youTubeService,
    multiPlatformImporter
  });

  // Controllers
  const controllers = {
    playlistController: new PlaylistController({
      playlistModel,
      trackModel,
      queueModel,
      settingsModel,
      youTubeService,
      multiPlatformImporter,
      accountPlaylistSyncService
    }),
    searchController: new SearchController({
      youTubeService,
      trackModel,
      multiPlatformImporter
    }),
    queueController: new QueueController({
      queueModel,
      trackModel,
      playlistModel,
      settingsModel
    }),
    playbackController: new PlaybackController({
      trackModel,
      historyModel,
      accountModel,
      settingsModel,
      playbackTrackerService
    }),
    streamController: new StreamController({
      youTubeService,
      trackModel,
      multiPlatformImporter
    }),
    accountController: new AccountController({
      accountModel,
      playbackTrackerService,
      accountPlaylistSyncService,
      youTubeService
    }),
    settingsController: new SettingsController({
      db,
      settingsModel,
      trackModel,
      playlistModel,
      accountModel
    })
  };

  const app = express();
  app.use(cors());
  app.use(express.json({ limit: '25mb' }));

  app.use('/api', createApiRouter(controllers));

  const publicDir = path.resolve(__dirname, '..', 'public');
  const viewHtmlPath = path.resolve(__dirname, 'views', 'index.html');
  app.use(express.static(publicDir));

  // ViewController route for SPA shell (Express 5 compatible)
  app.get('/', (req, res) => {
    res.sendFile(viewHtmlPath);
  });
  app.get('/{*splat}', (req, res, next) => {
    if (req.path.startsWith('/api/')) return next();
    res.sendFile(viewHtmlPath);
  });

  // Global error handler
  app.use((err, req, res, _next) => {
    const status = err.status || 500;
    res.status(status).json({
      error: err.message || 'Lỗi máy chủ nội bộ.'
    });
  });

  return { app, db, controllers };
}

// Start server when run directly
const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  const port = Number(process.env.PORT || 3000);
  const { app } = createMuseekApp();
  app.listen(port, '0.0.0.0', () => {
    console.log(`MUSEEK+ Server running at http://localhost:${port}`);
  });
}
