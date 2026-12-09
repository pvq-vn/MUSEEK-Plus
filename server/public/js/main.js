import { ApiClient } from './models/ApiClient.js';
import { AppStateModel } from './models/AppStateModel.js';
import { ThemeView } from './views/ThemeView.js';
import { PlaylistView } from './views/PlaylistView.js';
import { SearchView } from './views/SearchView.js';
import { QueueView } from './views/QueueView.js';
import { PlayerView } from './views/PlayerView.js';
import { AccountsView } from './views/AccountsView.js';
import { AppController } from './controllers/AppController.js';

const controller = new AppController({
  api: new ApiClient(),
  state: new AppStateModel(),
  views: {
    theme: new ThemeView(),
    playlist: new PlaylistView(),
    search: new SearchView(),
    queue: new QueueView(),
    player: new PlayerView(),
    accounts: new AccountsView()
  }
});

controller.init().catch((err) => {
  console.error('Failed to initialize MUSEEK+:', err);
});
