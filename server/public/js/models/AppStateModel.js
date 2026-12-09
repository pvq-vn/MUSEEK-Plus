export class AppStateModel extends EventTarget {
  constructor() {
    super();
    this.activeTab = 'library';
    this.playlists = [];
    this.selectedPlaylistId = null;
    this.playlistDetail = null;
    this.playlistTracks = [];
    this.playlistTotal = 0;
    this.playlistPage = 1;
    this.playlistTotalPages = 1;
    this.sortBy = 'position';
    this.sortDir = 'asc';
    this.playlistFilter = '';

    this.searchResults = [];
    this.playlistPreview = null;

    this.queue = { items: [], total: 0, currentIndex: -1, currentItem: null };
    this.accounts = [];
    this.history = [];
    this.settings = {
      theme: 'system',
      yt_completion_threshold: '0.90',
      play_count_threshold_sec: '5',
      shuffle_mode: 'least_played_tier'
    };

    this.repeatMode = 'none'; // none | all | one
    this.smartShuffleEnabled = true;
    this.playbackSession = null;
    this.pendingTrackForPlaylist = null;
  }

  emit(type, detail = {}) {
    this.dispatchEvent(new CustomEvent(type, { detail }));
  }

  setState(patch) {
    Object.assign(this, patch);
    this.emit('change', patch);
  }
}
