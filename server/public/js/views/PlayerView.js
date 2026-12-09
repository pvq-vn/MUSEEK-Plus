import { formatDuration } from './PlaylistView.js';

export class PlayerView {
  constructor() {
    this.audio = document.getElementById('audio-engine');
    this.thumbEl = document.getElementById('player-thumb');
    this.titleEl = document.getElementById('player-title');
    this.artistEl = document.getElementById('player-artist');
    this.playCountEl = document.getElementById('player-playcount-badge');
    this.syncBadgeEl = document.getElementById('player-sync-badge');
    this.playPauseBtn = document.getElementById('btn-player-playpause');
    this.prevBtn = document.getElementById('btn-player-prev');
    this.nextBtn = document.getElementById('btn-player-next');
    this.shuffleBtn = document.getElementById('btn-player-shuffle');
    this.repeatBtn = document.getElementById('btn-player-repeat');
    this.seekInput = document.getElementById('player-seek');
    this.curTimeEl = document.getElementById('player-time-cur');
    this.durTimeEl = document.getElementById('player-time-dur');
    this.volInput = document.getElementById('player-volume');
    this.iframeBox = document.getElementById('yt-iframe-fallback');
    this.iframeMount = document.getElementById('yt-iframe-mount');
    this.closeIframeBtn = document.getElementById('btn-close-iframe');
    this.mvBtn = document.getElementById('btn-player-mv');
    this.mvPanel = document.getElementById('mv-player-panel');
    this.mvVideo = document.getElementById('mv-video-engine');
    this.mvTitleEl = document.getElementById('mv-panel-title');
    this.mvQualitySelect = document.getElementById('mv-quality-select');
    this.mvSpeedSelect = document.getElementById('mv-speed-select');
    this.speedSelect = document.getElementById('player-speed-select');
    this.mvFullscreenBtn = document.getElementById('btn-mv-fullscreen');
    this.mvCloseBtn = document.getElementById('btn-mv-close');
    this.sleepBtn = document.getElementById('btn-player-sleep');

    this._seeking = false;
  }

  renderTrack(track, { ytSynced = false, completedFullBar = false } = {}) {
    if (!track) {
      this.titleEl.textContent = 'Chưa chọn bài hát';
      this.artistEl.textContent = 'Chọn bài từ Playlist hoặc Tìm kiếm';
      this.thumbEl.hidden = true;
      this.playCountEl.textContent = '0 lượt';
      this.updateSyncBadge({ ytSynced: false, completedFullBar: false });
      return;
    }

    this.titleEl.textContent = track.title;
    this.artistEl.textContent = track.artist;
    this.playCountEl.textContent = `${track.user_play_count || 0} lượt`;
    if (track.thumbnail_url) {
      this.thumbEl.src = track.thumbnail_url;
      this.thumbEl.hidden = false;
    } else {
      this.thumbEl.hidden = true;
    }
    this.updateSyncBadge({ ytSynced, completedFullBar });
  }

  updatePlayCount(count) {
    this.playCountEl.textContent = `${count} lượt`;
  }

  updateSyncBadge({ ytSynced = false, completedFullBar = false }) {
    if (!this.syncBadgeEl) return;
    if (completedFullBar && ytSynced) {
      this.syncBadgeEl.textContent = 'YT Synced • Full Red Bar 100%';
      this.syncBadgeEl.classList.add('is-full');
    } else if (ytSynced) {
      this.syncBadgeEl.textContent = 'YT History Syncing...';
      this.syncBadgeEl.classList.remove('is-full');
    } else {
      this.syncBadgeEl.textContent = 'Local Mode (Chưa login YT)';
      this.syncBadgeEl.classList.remove('is-full');
    }
  }

  setPlaying(isPlaying) {
    this.playPauseBtn.textContent = isPlaying ? '⏸' : '▶';
    if ('mediaSession' in navigator) {
      navigator.mediaSession.playbackState = isPlaying ? 'playing' : 'paused';
    }
  }

  setShuffleActive(active) {
    this.shuffleBtn?.classList.toggle('is-active', Boolean(active));
  }

  setRepeatMode(mode) {
    if (!this.repeatBtn) return;
    const isOn = mode === 'one';
    this.repeatBtn.classList.toggle('is-active', isOn);
    this.repeatBtn.textContent = isOn ? '↻1' : '↻';
    this.repeatBtn.title = isOn ? 'Đang lặp lại bài hiện tại (Bấm để tắt)' : 'Lặp lại bài hiện tại';
  }

  updateSleepTimer({ active = false, remainingSec = 0, endOfTrack = false } = {}) {
    if (!this.sleepBtn) return;
    this.sleepBtn.classList.toggle('is-active', Boolean(active));
    if (!active) {
      this.sleepBtn.textContent = '⏱ Hẹn giờ';
    } else if (endOfTrack) {
      this.sleepBtn.textContent = '⏱ Hết bài';
    } else {
      this.sleepBtn.textContent = `⏱ ${formatDuration(remainingSec)}`;
    }
  }

  updateProgress(currentSec, durationSec) {
    const dur = Math.max(0, Number(durationSec) || 0);
    const cur = Math.max(0, Number(currentSec) || 0);
    this.curTimeEl.textContent = formatDuration(cur);
    this.durTimeEl.textContent = formatDuration(dur);
    if (!this._seeking) {
      this.seekInput.max = String(Math.max(1, Math.floor(dur)));
      this.seekInput.value = String(Math.floor(cur));
    }
  }

  showIframeFallback(videoId) {
    if (!this.iframeBox || !this.iframeMount) return;
    this.iframeBox.classList.remove('hidden');
    this.iframeMount.innerHTML = `<iframe width="300" height="170" src="https://www.youtube.com/embed/${encodeURIComponent(videoId)}?autoplay=1" allow="autoplay; encrypted-media" allowfullscreen style="border:0;border-radius:8px;"></iframe>`;
  }

  hideIframeFallback() {
    this.iframeBox?.classList.add('hidden');
    if (this.iframeMount) this.iframeMount.innerHTML = '';
  }

  setMvActive(active) {
    this.mvBtn?.classList.toggle('is-active', Boolean(active));
    if (this.mvBtn) {
      this.mvBtn.textContent = active ? '🎵 Âm thanh' : '🎬 MV';
    }
    this.mvPanel?.classList.toggle('hidden', !active);
  }

  setPlaybackSpeed(rate) {
    const val = String(Number(rate) || 1);
    if (this.speedSelect) this.speedSelect.value = val;
    if (this.mvSpeedSelect) this.mvSpeedSelect.value = val;
  }

  setMvTitle(title) {
    if (this.mvTitleEl) this.mvTitleEl.textContent = title ? `MV: ${title}` : 'Đang xem MV';
  }

  renderMvQualities(qualities = [], selectedPref = 'max') {
    if (!this.mvQualitySelect) return;
    const maxLbl = qualities[0]?.label ? `Tối đa (${qualities[0].label})` : 'Tối đa';
    const opts = [`<option value="max">${maxLbl}</option>`];
    for (const q of qualities) {
      const key = `${q.height}p`;
      opts.push(`<option value="${key}">${q.label}</option>`);
    }
    this.mvQualitySelect.innerHTML = opts.join('');
    this.mvQualitySelect.value = selectedPref || 'max';
  }

  setupMediaSession(track, handlers) {
    if (!('mediaSession' in navigator) || !track) return;
    navigator.mediaSession.metadata = new MediaMetadata({
      title: track.title,
      artist: track.artist,
      album: 'MUSEEK+',
      artwork: track.thumbnail_url ? [{ src: track.thumbnail_url, sizes: '512x512', type: 'image/jpeg' }] : []
    });
    navigator.mediaSession.setActionHandler('play', handlers.onPlay);
    navigator.mediaSession.setActionHandler('pause', handlers.onPause);
    navigator.mediaSession.setActionHandler('previoustrack', handlers.onPrev);
    navigator.mediaSession.setActionHandler('nexttrack', handlers.onNext);
  }
}
