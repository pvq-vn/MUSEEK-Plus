export function formatDuration(sec) {
  const s = Math.max(0, Math.floor(Number(sec) || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const rem = s % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(rem).padStart(2, '0')}`;
  return `${m}:${String(rem).padStart(2, '0')}`;
}

export function formatCount(num) {
  const n = Number(num) || 0;
  if (n >= 1_000_000_000) return `${(n / 1_000_000_000).toFixed(1)}B`;
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`;
  return String(n);
}

export function formatDate(tsOrStr) {
  if (!tsOrStr) return '—';
  if (typeof tsOrStr === 'number' && tsOrStr > 0) {
    const ms = tsOrStr < 1e12 ? tsOrStr * 1000 : tsOrStr;
    return new Date(ms).toLocaleDateString('vi-VN');
  }
  return String(tsOrStr);
}

export function escapeHtml(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

export class PlaylistView {
  constructor() {
    this.sidebarList = document.getElementById('sidebar-playlist-list');
    this.overviewEl = document.getElementById('library-overview');
    this.detailEl = document.getElementById('playlist-detail');
    this.gridEl = document.getElementById('playlist-grid');
    this.tbodyEl = document.getElementById('playlist-tracks-tbody');
    this.tableEl = document.getElementById('tracks-table');
    this.sortStatusEl = document.getElementById('tracks-sort-status');
    this.sortSelect = document.getElementById('playlist-sort-select');
    this.sortDirBtn = document.getElementById('btn-sort-dir');
    this.filterInput = document.getElementById('playlist-filter-input');
    this.pageIndicator = document.getElementById('page-indicator');
    this.prevPageBtn = document.getElementById('btn-prev-page');
    this.nextPageBtn = document.getElementById('btn-next-page');
  }

  renderSidebar(playlists, selectedId) {
    if (!this.sidebarList) return;
    if (!playlists.length) {
      this.sidebarList.innerHTML = '<li class="muted">Chưa có playlist</li>';
      return;
    }
    this.sidebarList.innerHTML = playlists.map((pl) => `
      <li>
        <button type="button" class="sidebar-pl-btn ${pl.id === selectedId ? 'is-active' : ''}" data-pl-id="${escapeHtml(pl.id)}">
          <span class="sidebar-pl-name">${escapeHtml(pl.name)}</span>
          <span class="badge">${pl.track_count}</span>
        </button>
      </li>
    `).join('');
  }

  renderOverview(playlists, { multiSelectMode = false, selectedIds = new Set() } = {}) {
    this.overviewEl.classList.remove('hidden');
    this.detailEl.classList.add('hidden');

    const msBar = document.getElementById('library-multiselect-bar');
    if (msBar) {
      msBar.classList.toggle('hidden', !multiSelectMode);
      const countEl = document.getElementById('ms-selected-count');
      if (countEl) countEl.textContent = `Đã chọn ${selectedIds.size} playlist`;
      const mergeBtn = document.getElementById('btn-ms-merge');
      const delBtn = document.getElementById('btn-ms-delete');
      if (mergeBtn) {
        mergeBtn.disabled = selectedIds.size < 2;
        mergeBtn.textContent = `⇄ Nối (${selectedIds.size})`;
      }
      if (delBtn) {
        delBtn.disabled = selectedIds.size === 0;
        delBtn.textContent = `🗑 Xóa (${selectedIds.size})`;
      }
    }

    if (!playlists.length) {
      this.gridEl.innerHTML = `
        <div class="account-card">
          <h3>Chưa có playlist nào</h3>
          <p class="muted">Bấm "Nhập Link Playlist / Bài hát" để convert playlist YouTube (hỗ trợ cả &gt;5000 bài), Spotify, Zing MP3 hoặc tạo playlist mới.</p>
        </div>
      `;
      return;
    }

    this.gridEl.innerHTML = playlists.map((pl) => {
      const cover = pl.effective_cover_url || 'data:image/svg+xml;utf8,<svg xmlns="http://www.w3.org/2000/svg" width="320" height="180"><rect width="320" height="180" fill="%231e293b"/><text x="50%" y="50%" fill="%2394a3b8" dominant-baseline="middle" text-anchor="middle" font-size="28">MUSEEK+</text></svg>';
      const isSelected = multiSelectMode && selectedIds.has(pl.id);
      return `
        <article class="playlist-card ${isSelected ? 'is-selected' : ''}" data-open-pl="${escapeHtml(pl.id)}" tabindex="0">
          ${multiSelectMode ? `<label class="pl-select-badge"><input type="checkbox" data-ms-pl="${escapeHtml(pl.id)}" ${isSelected ? 'checked' : ''} aria-label="Chọn ${escapeHtml(pl.name)}"></label>` : ''}
          <img class="playlist-card-cover" src="${escapeHtml(cover)}" alt="" loading="lazy">
          <h3>${escapeHtml(pl.name)}</h3>
          <div class="muted">${pl.track_count} bài hát • ${pl.unplayed_count} bài chưa nghe</div>
          <div class="row-actions">
            <span class="pill">${escapeHtml((pl.source_type || 'custom').toUpperCase())}</span>
            <span class="muted">${formatDuration(pl.total_duration_sec)}</span>
          </div>
        </article>
      `;
    }).join('');
  }

  renderDetail(state) {
    const pl = state.playlistDetail;
    if (!pl) {
      this.renderOverview(state.playlists);
      return;
    }

    this.overviewEl.classList.add('hidden');
    this.detailEl.classList.remove('hidden');

    document.getElementById('detail-name').textContent = pl.name;
    document.getElementById('detail-source-badge').textContent = (pl.source_type || 'custom').toUpperCase();
    document.getElementById('detail-stats').textContent = `${pl.track_count} bài hát (không giới hạn) • ${pl.unplayed_count} bài chưa nghe (0 lượt) • Tổng ${formatDuration(pl.total_duration_sec)}`;

    const coverEl = document.getElementById('detail-cover');
    coverEl.src = pl.effective_cover_url || 'data:image/svg+xml;utf8,<svg xmlns="http://www.w3.org/2000/svg" width="140" height="140"><rect width="140" height="140" fill="%231e293b"/><text x="50%" y="50%" fill="%2394a3b8" dominant-baseline="middle" text-anchor="middle" font-size="24">♫</text></svg>';

    if (this.sortSelect) this.sortSelect.value = state.sortBy;
    if (this.sortDirBtn) {
      this.sortDirBtn.dataset.dir = state.sortDir;
      this.sortDirBtn.textContent = state.sortDir === 'desc' ? '↓ Giảm dần' : '↑ Tăng dần';
    }

    // Update aria-sort on table headers per sortable-table guidance
    const headers = this.tableEl?.tHead?.rows?.[0]?.cells || [];
    for (const th of headers) {
      if (th.dataset.sort && th.dataset.sort === state.sortBy) {
        th.setAttribute('aria-sort', state.sortDir === 'desc' ? 'descending' : 'ascending');
      } else {
        th.removeAttribute('aria-sort');
      }
    }

    if (this.sortStatusEl) {
      this.sortStatusEl.textContent = `Đã sắp xếp theo ${state.sortBy}, ${state.sortDir}, ${state.playlistTracks.length} dòng`;
    }

    if (!state.playlistTracks.length) {
      this.tbodyEl.innerHTML = '<tr><td colspan="8" class="muted">Không có bài hát nào. Hãy thêm từ Tìm kiếm hoặc Nhập Link!</td></tr>';
    } else {
      this.tbodyEl.innerHTML = state.playlistTracks.map((t, idx) => {
        const deferredClass = idx >= 12 ? 'track-row-deferred' : '';
        return `
          <tr class="${deferredClass}" data-track-id="${escapeHtml(t.id)}">
            <td>${t.playlist_position + 1}</td>
            <td>
              <div class="track-cell-main">
                <img class="track-thumb" src="${escapeHtml(t.thumbnail_url || '')}" alt="" loading="lazy">
                <div>
                  <div class="track-title">${escapeHtml(t.title)}</div>
                  <div class="track-artist">${escapeHtml(t.artist)}</div>
                </div>
              </div>
            </td>
            <td><span class="badge">${t.user_play_count} lượt</span></td>
            <td class="hide-mobile">${t.view_count > 0 ? formatCount(t.view_count) : '—'}</td>
            <td class="hide-mobile">${t.published_ts > 0 ? formatDate(t.published_ts) : (t.published_at || '—')}</td>
            <td class="hide-tablet">${formatDate(t.playlist_added_at)}</td>
            <td>${formatDuration(t.duration_sec)}</td>
            <td>
              <div class="row-actions">
                <button type="button" class="btn btn-sm btn-primary" data-action="play-track" data-track-id="${escapeHtml(t.id)}" title="Phát ngay">▶</button>
                <button type="button" class="btn btn-sm btn-secondary" data-action="play-next" data-track-id="${escapeHtml(t.id)}" title="Phát ngay sau bài đang phát">+Kế</button>
                <button type="button" class="btn btn-sm btn-secondary" data-action="add-end" data-track-id="${escapeHtml(t.id)}" title="Thêm vào cuối hàng đợi">+Cuối</button>
                <button type="button" class="btn btn-sm btn-secondary" data-action="add-to-pl" data-track-id="${escapeHtml(t.id)}" title="Thêm vào Playlist khác">+PL</button>
                <button type="button" class="btn btn-sm btn-ghost" data-action="remove-from-pl" data-track-id="${escapeHtml(t.id)}" title="Xóa khỏi playlist">✕</button>
              </div>
            </td>
          </tr>
        `;
      }).join('');
    }

    this.pageIndicator.textContent = `Trang ${state.playlistPage} / ${state.playlistTotalPages} (${state.playlistTotal} bài)`;
    this.prevPageBtn.disabled = state.playlistPage <= 1;
    this.nextPageBtn.disabled = state.playlistPage >= state.playlistTotalPages;
  }
}
