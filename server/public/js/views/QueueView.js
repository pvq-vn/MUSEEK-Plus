import { escapeHtml, formatDuration } from './PlaylistView.js';

export class QueueView {
  constructor() {
    this.mainList = document.getElementById('queue-list');
    this.drawerList = document.getElementById('drawer-queue-list');
    this.navBadge = document.getElementById('nav-queue-count');
  }

  render(queue) {
    const items = queue?.items || [];
    if (this.navBadge) this.navBadge.textContent = String(items.length);

    const curIdx = items.findIndex((it) => it.is_current);

    const renderMainRow = (item, idx, extraClass = '') => `
      <li class="media-row-card ${item.is_current ? 'is-current' : ''} ${extraClass}">
        <div class="track-cell-main">
          <span class="badge">${idx + 1}</span>
          <img class="track-thumb" src="${escapeHtml(item.thumbnail_url || '')}" alt="" loading="lazy">
          <div>
            <div class="track-title">${escapeHtml(item.title)}</div>
            <div class="track-artist">${escapeHtml(item.artist)} • ${formatDuration(item.duration_sec)} • ${item.user_play_count} lượt nghe</div>
          </div>
        </div>
        <div class="row-actions">
          <button type="button" class="btn btn-sm btn-primary" data-q-action="select" data-queue-id="${item.queue_id}">${item.is_current ? 'Đang phát' : '▶'}</button>
          <button type="button" class="btn btn-sm btn-secondary" data-q-action="up" data-idx="${idx}" title="Đẩy lên">↑</button>
          <button type="button" class="btn btn-sm btn-secondary" data-q-action="down" data-idx="${idx}" title="Đẩy xuống">↓</button>
          <button type="button" class="btn btn-sm btn-ghost" data-q-action="remove" data-queue-id="${item.queue_id}" title="Xóa khỏi hàng đợi">✕</button>
        </div>
      </li>
    `;

    if (this.mainList) {
      if (!items.length) {
        this.mainList.innerHTML = '<li class="account-card"><p class="muted">Danh sách đang phát trống. Chọn phát một Playlist hoặc bấm +Kế / +Cuối ở bất kỳ bài hát nào để thêm vào hàng đợi tạm thời (không ảnh hưởng Playlist gốc).</p></li>';
      } else {
        const parts = [];
        if (curIdx >= 0) {
          parts.push('<li class="queue-section-label">Đang phát</li>');
          parts.push(renderMainRow(items[curIdx], curIdx));
        }
        const upcoming = curIdx >= 0 ? items.slice(curIdx + 1) : items;
        if (upcoming.length > 0) {
          parts.push(`<li class="queue-section-label">Phát tiếp theo (${upcoming.length} bài)</li>`);
          upcoming.forEach((it, relIdx) => {
            const actualIdx = curIdx >= 0 ? curIdx + 1 + relIdx : relIdx;
            parts.push(renderMainRow(it, actualIdx));
          });
        }
        if (curIdx > 0) {
          const prev = items.slice(0, curIdx);
          parts.push(`<li class="queue-section-label">Đã phát trước đó (${prev.length} bài)</li>`);
          prev.forEach((it, actualIdx) => {
            parts.push(renderMainRow(it, actualIdx, 'is-played'));
          });
        }
        this.mainList.innerHTML = parts.join('');
      }
    }

    if (this.drawerList) {
      if (!items.length) {
        this.drawerList.innerHTML = '<li class="muted">Hàng đợi trống</li>';
      } else {
        const preview = items.slice(0, 80);
        this.drawerList.innerHTML = preview.map((item) => `
          <li class="media-row-card ${item.is_current ? 'is-current' : ''}">
            <div class="track-cell-main" style="cursor:pointer" data-q-action="select" data-queue-id="${item.queue_id}">
              <img class="track-thumb" src="${escapeHtml(item.thumbnail_url || '')}" alt="" loading="lazy">
              <div>
                <div class="track-title">${escapeHtml(item.title)}</div>
                <div class="track-artist">${escapeHtml(item.artist)} • ${item.user_play_count} lượt</div>
              </div>
            </div>
            <button type="button" class="btn btn-sm btn-ghost" data-q-action="remove" data-queue-id="${item.queue_id}" aria-label="Xóa">✕</button>
          </li>
        `).join('');
      }
    }
  }
}
