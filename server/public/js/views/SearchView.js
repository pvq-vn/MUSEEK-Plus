import { escapeHtml, formatCount, formatDuration } from './PlaylistView.js';

const PINNED_COUNTRY_CODES = ['VN', 'ZZ', 'US', 'KR', 'JP', 'GB', 'TW', 'TH', 'ID', 'FR', 'DE', 'AU', 'CA', 'IN'];

export class SearchView {
  constructor() {
    this.form = document.getElementById('search-form');
    this.input = document.getElementById('search-input');
    this.sourceSelect = document.getElementById('search-source');
    this.resultsEl = document.getElementById('search-results');
    this.resultsBar = document.getElementById('search-results-bar');
    this.resultsCount = document.getElementById('search-results-count');
    this.backToChartsBtn = document.getElementById('btn-back-to-charts');
    this.urlBanner = document.getElementById('search-url-banner');
    this.urlBannerTitle = document.getElementById('url-banner-title');
    this.urlBannerMeta = document.getElementById('url-banner-meta');
    this.urlImportBtn = document.getElementById('btn-url-import-now');

    // Charts elements
    this.chartsSection = document.getElementById('charts-section');
    this.chartsCountrySelect = document.getElementById('charts-country-select');
    this.chartsRefreshBtn = document.getElementById('btn-charts-refresh');
    this.chartsTablist = document.getElementById('charts-tablist');
    this.chartsActionBar = document.getElementById('charts-action-bar');
    this.chartsActiveTitle = document.getElementById('charts-active-title');
    this.chartsActiveSubtitle = document.getElementById('charts-active-subtitle');
    this.chartsList = document.getElementById('charts-list');
  }

  bindSearch(onSearch, onImportPreview, onClearToCharts) {
    this.input?.addEventListener('keydown', (event) => {
      if (event.key === 'Enter') {
        event.preventDefault();
        if (event.isComposing || event.keyCode === 229) return;
        this.form.requestSubmit();
      }
    });

    this.input?.addEventListener('input', () => {
      if (!this.input.value.trim()) {
        onClearToCharts?.();
      }
    });

    this.form?.addEventListener('submit', (event) => {
      event.preventDefault();
      const query = this.input.value.trim();
      const source = this.sourceSelect.value;
      if (query) onSearch(query, source);
      else onClearToCharts?.();
    });

    this.urlImportBtn?.addEventListener('click', () => {
      onImportPreview?.();
    });

    this.backToChartsBtn?.addEventListener('click', () => {
      if (this.input) this.input.value = '';
      onClearToCharts?.();
    });
  }

  showChartsMode() {
    this.urlBanner?.classList.add('hidden');
    this.resultsBar?.classList.add('hidden');
    if (this.resultsEl) this.resultsEl.innerHTML = '';
    this.chartsSection?.classList.remove('hidden');
  }

  renderLoading() {
    this.urlBanner?.classList.add('hidden');
    this.chartsSection?.classList.add('hidden');
    this.resultsBar?.classList.remove('hidden');
    if (this.resultsCount) this.resultsCount.textContent = 'Đang tìm kiếm...';
    this.resultsEl.innerHTML = '<div class="account-card"><p class="muted">Đang tìm kiếm trên hệ thống...</p></div>';
  }

  renderResults(items, playlistPreview = null) {
    this.chartsSection?.classList.add('hidden');
    this.resultsBar?.classList.remove('hidden');
    if (this.resultsCount) this.resultsCount.textContent = `Tìm thấy ${items?.length || 0} kết quả`;

    if (playlistPreview) {
      this.urlBanner.classList.remove('hidden');
      this.urlBannerTitle.textContent = playlistPreview.title;
      this.urlBannerMeta.textContent = `${playlistPreview.sourceType.toUpperCase()} • ${playlistPreview.totalTracks} bài hát`;
    } else {
      this.urlBanner.classList.add('hidden');
    }

    if (!items || items.length === 0) {
      this.resultsEl.innerHTML = '<div class="account-card"><p class="muted">Không tìm thấy kết quả phù hợp.</p></div>';
      return;
    }

    this.resultsEl.innerHTML = items.map((t, idx) => `
      <div class="media-row-card" data-result-index="${idx}">
        <div class="track-cell-main">
          <img class="track-thumb" src="${escapeHtml(t.thumbnail_url || '')}" alt="" loading="lazy">
          <div>
            <div class="track-title">${escapeHtml(t.title)}</div>
            <div class="track-artist">${escapeHtml(t.artist)} • ${formatDuration(t.duration_sec)} ${t.view_count ? '• ' + formatCount(t.view_count) + ' views' : ''} • ${t.user_play_count || 0} lượt của bạn</div>
          </div>
        </div>
        <div class="row-actions">
          <button type="button" class="btn btn-sm btn-primary" data-search-action="play-now" data-idx="${idx}">▶ Phát</button>
          <button type="button" class="btn btn-sm btn-secondary" data-search-action="play-next" data-idx="${idx}" title="Thêm ngay sau bài đang phát">+Kế</button>
          <button type="button" class="btn btn-sm btn-secondary" data-search-action="add-end" data-idx="${idx}" title="Thêm vào cuối hàng đợi">+Cuối</button>
          <button type="button" class="btn btn-sm btn-secondary" data-search-action="add-pl" data-idx="${idx}" title="Lưu vào Playlist">+Playlist</button>
        </div>
      </div>
    `).join('');
  }

  renderChartsLoading() {
    if (this.chartsList) {
      this.chartsList.innerHTML = '<div class="account-card"><p class="muted">Đang tải bảng xếp hạng từ YouTube Charts...</p></div>';
    }
  }

  renderChartsError(msg) {
    if (this.chartsList) {
      this.chartsList.innerHTML = `<div class="account-card"><p class="muted">Không thể tải bảng xếp hạng: ${escapeHtml(msg)}</p></div>`;
    }
  }

  renderCharts(data) {
    if (!data) return;

    // Populate country selector with pinned popular regions first
    if (this.chartsCountrySelect && Array.isArray(data.countries) && data.countries.length > 0) {
      const pinned = PINNED_COUNTRY_CODES.map((c) => data.countries.find((x) => x.code === c)).filter(Boolean);
      const rest = data.countries.filter((x) => !PINNED_COUNTRY_CODES.includes(x.code));
      const ordered = [...pinned, ...rest];
      this.chartsCountrySelect.innerHTML = ordered
        .map((c) => `<option value="${escapeHtml(c.code)}">${escapeHtml(c.name)} (${c.code === 'ZZ' ? 'Global' : escapeHtml(c.code)})</option>`)
        .join('');
      this.chartsCountrySelect.value = data.countryCode;
    }

    // Accessible single-row horizontal scrollable tablist (Modern Web Guidance)
    if (this.chartsTablist) {
      const tabs = data.tabs || [];
      this.chartsTablist.innerHTML = tabs.map((tab) => {
        const selected = tab.id === data.activeTabId;
        return `
          <button type="button"
            role="tab"
            class="chart-tab-btn"
            aria-selected="${selected ? 'true' : 'false'}"
            data-chart-tab="${escapeHtml(tab.id)}"
            data-chart-browse="${escapeHtml(tab.browseId || '')}">
            ${escapeHtml(tab.shortLabel)}
          </button>
        `;
      }).join('');
      const selectedBtn = this.chartsTablist.querySelector('[aria-selected="true"]');
      selectedBtn?.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    }

    const isArtist = Boolean(data.isArtistChart);
    if (this.chartsActionBar) {
      this.chartsActionBar.classList.toggle('hidden', isArtist || !data.tracks?.length);
      if (this.chartsActiveTitle) this.chartsActiveTitle.textContent = data.chartTitle || 'Bảng xếp hạng YouTube';
      if (this.chartsActiveSubtitle) {
        this.chartsActiveSubtitle.textContent = data.chartSubtitle || `${data.tracks?.length || 0} bài hát • ${data.countryName || data.countryCode}`;
      }
    }

    if (!this.chartsList) return;

    const trendMarkup = (trend) => {
      if (trend === 'up') return '<span class="chart-trend is-up" title="Tăng hạng">▲</span>';
      if (trend === 'down') return '<span class="chart-trend is-down" title="Giảm hạng">▼</span>';
      return '<span class="chart-trend is-neutral" title="Giữ nguyên">•</span>';
    };

    if (isArtist) {
      const artists = data.artists || [];
      if (!artists.length) {
        this.chartsList.innerHTML = '<div class="account-card"><p class="muted">Chưa có dữ liệu nghệ sĩ hàng đầu cho quốc gia này.</p></div>';
        return;
      }
      this.chartsList.innerHTML = artists.map((a) => `
        <div class="media-row-card chart-artist-card" data-chart-artist="${escapeHtml(a.name)}" role="button" tabindex="0">
          <div class="track-cell-main">
            <div class="chart-rank-col ${a.rank <= 3 ? `rank-${a.rank}` : ''}">
              <span class="chart-rank-num">${a.rank}</span>
              ${trendMarkup(a.trend)}
            </div>
            <img class="track-thumb chart-artist-avatar" src="${escapeHtml(a.thumbnail_url || '')}" alt="" loading="lazy">
            <div>
              <div class="track-title">${escapeHtml(a.name)}</div>
              <div class="track-artist">${escapeHtml(a.subscribers || 'Nghệ sĩ trên YouTube Charts')}</div>
            </div>
          </div>
          <button type="button" class="btn btn-sm btn-secondary" data-chart-artist="${escapeHtml(a.name)}">⌕ Tìm nhạc</button>
        </div>
      `).join('');
      return;
    }

    const tracks = data.tracks || [];
    if (!tracks.length) {
      this.chartsList.innerHTML = '<div class="account-card"><p class="muted">Không có bài hát trong bảng xếp hạng này.</p></div>';
      return;
    }

    this.chartsList.innerHTML = tracks.map((t, idx) => `
      <div class="media-row-card" data-chart-track-idx="${idx}">
        <div class="track-cell-main">
          <div class="chart-rank-col ${t.rank <= 3 ? `rank-${t.rank}` : ''}">
            <span class="chart-rank-num">${t.rank}</span>
            ${trendMarkup(t.trend)}
          </div>
          <img class="track-thumb" src="${escapeHtml(t.thumbnail_url || '')}" alt="" loading="lazy">
          <div>
            <div class="track-title">${escapeHtml(t.title)}</div>
            <div class="track-artist">${escapeHtml(t.artist)}${t.duration_sec ? ' • ' + formatDuration(t.duration_sec) : ''}${t.user_play_count ? ' • ' + t.user_play_count + ' lượt của bạn' : ''}</div>
          </div>
        </div>
        <div class="row-actions">
          <button type="button" class="btn btn-sm btn-primary" data-chart-action="play-now" data-idx="${idx}">▶</button>
          <button type="button" class="btn btn-sm btn-secondary" data-chart-action="play-next" data-idx="${idx}" title="Phát kế tiếp">+Kế</button>
          <button type="button" class="btn btn-sm btn-secondary" data-chart-action="add-end" data-idx="${idx}" title="Thêm cuối hàng đợi">+Cuối</button>
          <button type="button" class="btn btn-sm btn-secondary" data-chart-action="add-pl" data-idx="${idx}" title="Lưu vào Playlist">+PL</button>
        </div>
      </div>
    `).join('');
  }
}
