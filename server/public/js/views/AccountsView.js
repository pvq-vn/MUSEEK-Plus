import { escapeHtml, formatDate, formatDuration } from './PlaylistView.js';

function formatRelativeTime(ts) {
  if (!ts) return '';
  const ms = ts < 1e12 ? ts * 1000 : ts;
  const diffSec = Math.max(0, Math.floor((Date.now() - ms) / 1000));
  if (diffSec < 60) return 'Vừa xong';
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} phút trước`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} giờ trước`;
  return formatDate(ms);
}

const PLATFORM_META = {
  youtube: { name: 'YouTube / YouTube Music', desc: 'Đồng bộ Watch History, tính View và chốt vạch đỏ 100% khi nghe gần hết bài.' },
  spotify: { name: 'Spotify', desc: 'Nhập playlist cá nhân & tự động ghép sang luồng âm thanh không quảng cáo.' },
  zingmp3: { name: 'Zing MP3', desc: 'Hỗ trợ import link bài hát & playlist từ Zing MP3.' },
  nct: { name: 'NhacCuaTui', desc: 'Hỗ trợ import link bài hát & playlist từ NhacCuaTui.' }
};

export class AccountsView {
  constructor() {
    this.grid = document.getElementById('accounts-grid');
    this.historyList = document.getElementById('history-list');
    this.ytPill = document.getElementById('yt-connection-pill');
    this.syncBanner = document.getElementById('global-sync-banner');
    this.syncBannerTitle = document.getElementById('sync-banner-title');
    this.syncBannerMeta = document.getElementById('sync-banner-meta');
  }

  renderSyncStatus(status) {
    if (!this.syncBanner) return;
    if (!status || status.state === 'idle') {
      this.syncBanner.classList.add('hidden');
      return;
    }
    this.syncBanner.classList.remove('hidden');
    const plat = (status.platform || '').toUpperCase();
    if (status.state === 'running') {
      const trackProgress = status.currentPlaylistTracks
        ? ` — ${status.currentPlaylistTracks}${status.currentPlaylistTotalHint ? '/' + status.currentPlaylistTotalHint : ''} bài`
        : '';
      this.syncBannerTitle.textContent = `Đang đồng bộ playlist (${plat}): ${status.completedPlaylists}/${status.totalPlaylists || 1}`;
      this.syncBannerMeta.textContent = `${status.currentPlaylistName || 'Đang quét...'}${trackProgress} • Tổng đã nạp: ${status.totalTracksImported} bài`;
    } else if (status.state === 'completed') {
      this.syncBannerTitle.textContent = `Hoàn tất đồng bộ ${plat}!`;
      this.syncBannerMeta.textContent = `Đã cập nhật ${status.importedPlaylists?.length || 0} playlist (${status.totalTracksImported} bài hát).`;
    } else if (status.state === 'error') {
      this.syncBannerTitle.textContent = status.authExpired ? `Phiên ${plat} đã hết hạn` : `Lỗi đồng bộ ${plat}`;
      this.syncBannerMeta.textContent = status.error || 'Không thể lấy danh sách playlist.';
    }
  }

  renderAccounts(accounts) {
    const yt = accounts.find((a) => a.platform === 'youtube');
    if (this.ytPill) {
      if (yt && yt.status === 'connected') {
        this.ytPill.textContent = `YT: ${yt.display_name || 'Đã kết nối'}`;
        this.ytPill.classList.add('is-on');
        this.ytPill.classList.remove('is-off');
      } else if (yt && yt.status === 'expired') {
        this.ytPill.textContent = 'YT: Phiên hết hạn (Đăng nhập lại)';
        this.ytPill.classList.remove('is-on');
        this.ytPill.classList.add('is-off');
      } else {
        this.ytPill.textContent = 'YT: Chưa kết nối';
        this.ytPill.classList.remove('is-on');
        this.ytPill.classList.add('is-off');
      }
    }

    if (!this.grid) return;
    this.grid.innerHTML = accounts.map((acc) => {
      const meta = PLATFORM_META[acc.platform] || { name: acc.platform, desc: '' };
      const connected = acc.status === 'connected';
      const expired = acc.status === 'expired';
      const statusText = connected ? 'Đã kết nối' : (expired ? 'Phiên hết hạn' : 'Chưa kết nối');
      return `
        <article class="account-card">
          <div class="section-toolbar" style="margin-bottom:0">
            <strong>${escapeHtml(meta.name)}</strong>
            <span class="status-pill ${connected ? 'is-on' : 'is-off'}">${statusText}</span>
          </div>
          <p class="muted">${escapeHtml(meta.desc)}</p>
          ${(connected || expired) ? `<div class="muted">Tài khoản: <strong>${escapeHtml(acc.display_name || acc.platform)}</strong></div>` : ''}
          <div class="row-actions">
            <button type="button" class="btn btn-sm btn-primary" data-acc-action="connect" data-platform="${escapeHtml(acc.platform)}">
              ${connected ? 'Cập nhật phiên' : (expired ? 'Đăng nhập lại (OAuth)' : 'Đăng nhập / Kết nối')}
            </button>
            ${(connected || expired) && (acc.platform === 'youtube' || acc.platform === 'spotify')
              ? `<button type="button" class="btn btn-sm btn-secondary" data-acc-action="sync-playlists" data-platform="${escapeHtml(acc.platform)}">↻ Đồng bộ Playlist</button>`
              : ''}
            ${(connected || expired) ? `<button type="button" class="btn btn-sm btn-danger-outline" data-acc-action="disconnect" data-platform="${escapeHtml(acc.platform)}">Ngắt kết nối</button>` : ''}
          </div>
        </article>
      `;
    }).join('');
  }

  renderHistory(items) {
    if (!this.historyList) return;
    if (!items || !items.length) {
      this.historyList.innerHTML = '<div class="account-card"><p class="muted">Chưa có lịch sử nghe nhạc.</p></div>';
      return;
    }

    this.historyList.innerHTML = items.map((h) => `
      <div class="media-row-card">
        <div class="track-cell-main">
          <img class="track-thumb" src="${escapeHtml(h.thumbnail_url || '')}" alt="" loading="lazy">
          <div>
            <div class="track-title">${escapeHtml(h.title)}</div>
            <div class="track-artist">${escapeHtml(h.artist)} • ${formatRelativeTime(h.played_at)} • ${h.user_play_count} lượt • ${formatDuration(h.watched_sec || 0)}/${formatDuration(h.duration_sec || 0)}</div>
          </div>
        </div>
        <div class="row-actions">
          <span class="sync-badge ${h.completed ? 'is-full' : ''}">
            ${h.completed && h.yt_synced ? 'YT 100%' : (h.yt_synced ? 'YT Sync' : (h.completed ? 'Nghe hết' : 'Cục bộ'))}
          </span>
          <button type="button" class="btn btn-sm btn-primary" data-hist-play="${escapeHtml(h.track_id)}" title="Nghe lại">▶</button>
        </div>
      </div>
    `).join('');
  }
}
