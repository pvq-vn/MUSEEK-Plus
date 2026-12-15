import { escapeHtml } from '../views/PlaylistView.js';

export class AppController {
  constructor({ api, state, views }) {
    this.api = api;
    this.state = state;
    this.views = views;
    this._countedCurrentSession = false;
    this._lastHeartbeatAt = 0;
    this._completionSent = false;
    this._activeVideoId = null;
    this._streamRetryCount = 0;
    this._mvEnabled = false;
    this._mvQualityPref = 'max';
    this._playbackSpeed = Number(localStorage.getItem('museek_speed') || 1) || 1;
    this._sleepTimer = { active: false, remainingSec: 0, endOfTrack: false };
    this._sleepInterval = null;
    this._multiSelectMode = false;
    this._multiSelectedIds = new Set();
    this._chartsState = {
      country: localStorage.getItem('museek_chart_country') || 'VN',
      activeTabId: '',
      data: null,
      loaded: false
    };
  }

  async init() {
    this._bindNavigation();
    this._bindDialogs();
    this._bindPlaylistEvents();
    this._bindSearchEvents();
    this._bindQueueEvents();
    this._bindPlayerEvents();
    this._bindAccountEvents();
    this._bindSettingsEvents();

    this.views.theme.bind((nextMode) => {
      this.api.updateSettings({ theme: nextMode }).catch(() => {});
    });

    await this.refreshAll();
    this._triggerAutoSyncOnStartup();
  }

  async _triggerAutoSyncOnStartup() {
    const pill = document.getElementById('auto-sync-pill');
    try {
      const res = await this.api.syncAllPlaylists(false);
      if (!res?.started) return;
      pill?.classList.remove('hidden');
      this._pollBackgroundSyncQuietly(pill);
    } catch {
      pill?.classList.add('hidden');
    }
  }

  _pollBackgroundSyncQuietly(pill) {
    clearInterval(this._bgAutoSyncTimer);
    let lastAdded = 0;
    const startedAt = Date.now();
    const tick = async () => {
      try {
        const res = await this.api.getAccountSyncStatus();
        const auto = res?.status?.autoSync;
        const added = Number(auto?.totalAdded || 0);
        if (added > lastAdded) {
          lastAdded = added;
          await this.refreshPlaylistsOnly();
          if (this.state.selectedPlaylistId) {
            await this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage });
          }
        }
        const done = !auto || !auto.running;
        const timedOut = Date.now() - startedAt > 5 * 60 * 1000;
        if (done || timedOut) {
          clearInterval(this._bgAutoSyncTimer);
          pill?.classList.add('hidden');
          if (added > 0) {
            await this.refreshPlaylistsOnly();
            if (this.state.selectedPlaylistId) {
              await this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage });
            }
            this.showToast(`Tự động đồng bộ: đã thêm ${added} bài mới từ các nguồn playlist.`);
          }
        }
      } catch {
        clearInterval(this._bgAutoSyncTimer);
        pill?.classList.add('hidden');
      }
    };
    this._bgAutoSyncTimer = setInterval(tick, 2200);
  }

  showToast(msg) {
    const container = document.getElementById('toast-container');
    if (!container) return;
    const el = document.createElement('div');
    el.className = 'toast';
    el.textContent = msg;
    container.appendChild(el);
    setTimeout(() => el.remove(), 3600);
  }

  async refreshAll() {
    const [plRes, qRes, accRes, setRes, histRes] = await Promise.all([
      this.api.getPlaylists(),
      this.api.getQueue(),
      this.api.getAccounts(),
      this.api.getSettings(),
      this.api.getHistory()
    ]);

    this.state.playlists = plRes.items || [];
    this.state.queue = qRes.queue || { items: [], total: 0, currentIndex: -1, currentItem: null };
    this.state.accounts = accRes.items || [];
    this.state.settings = { ...this.state.settings, ...(setRes.settings || {}) };
    this.state.history = histRes.items || [];

    this.views.playlist.renderSidebar(this.state.playlists, this.state.selectedPlaylistId);
    if (this.state.selectedPlaylistId) {
      await this.openPlaylist(this.state.selectedPlaylistId);
    } else {
      this.views.playlist.renderOverview(this.state.playlists);
    }
    this.views.queue.render(this.state.queue);
    this.views.accounts.renderAccounts(this.state.accounts);
    this.views.accounts.renderHistory(this.state.history);
    this.views.player.setShuffleActive(this.state.smartShuffleEnabled);
    this.views.player.setRepeatMode(this.state.repeatMode);
    this.views.player.setPlaybackSpeed(this._playbackSpeed);
    if (this.state.queue.currentItem) {
      this.views.player.renderTrack(this.state.queue.currentItem);
    }
  }

  switchTab(tabName) {
    this.state.activeTab = tabName;
    const titles = {
      library: 'Thư viện Playlist',
      search: 'Tìm kiếm & Nhập Link',
      queue: 'Danh sách đang phát',
      accounts: 'Tài khoản & Lịch sử'
    };
    document.getElementById('page-title').textContent = titles[tabName] || 'MUSEEK+';

    for (const sec of document.querySelectorAll('.view-section')) {
      sec.classList.toggle('is-active', sec.id === `view-${tabName}`);
    }
    for (const btn of document.querySelectorAll('[data-nav]')) {
      btn.classList.toggle('is-active', btn.dataset.nav === tabName);
    }
    if (tabName === 'accounts') {
      this.api.getHistory().then((res) => {
        this.state.history = res.items || [];
        this.views.accounts.renderHistory(this.state.history);
      }).catch(() => {});
    } else if (tabName === 'search' && !this._chartsState.loaded) {
      this.loadCharts({ country: this._chartsState.country });
    }
  }

  _bindNavigation() {
    document.addEventListener('click', (e) => {
      const navBtn = e.target.closest('[data-nav]');
      if (navBtn) {
        this.switchTab(navBtn.dataset.nav);
      }
    });
  }

  _bindDialogs() {
    // Polyfill light dismiss fallback for Safari per dialog guidance
    if (!('closedBy' in HTMLDialogElement.prototype)) {
      const outside = (e, dialog) => {
        const r = dialog.getBoundingClientRect();
        return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
      };
      for (const dialog of document.querySelectorAll('dialog[closedby="any"]')) {
        let pressedOutside = false;
        dialog.addEventListener('pointerdown', (e) => { pressedOutside = outside(e, dialog); });
        dialog.addEventListener('pointerup', (e) => { if (pressedOutside && outside(e, dialog)) dialog.close(); });
      }
    }

    // Reset returnValue on close per dialog guidance
    for (const dialog of document.querySelectorAll('dialog')) {
      dialog.addEventListener('close', () => {
        dialog.returnValue = '';
      });
    }

    // Create Playlist Dialog
    const dlgCreate = document.getElementById('dlg-create-playlist');
    const openCreate = () => {
      document.getElementById('form-create-playlist').reset();
      dlgCreate.showModal();
    };
    document.getElementById('btn-open-create-pl')?.addEventListener('click', openCreate);
    document.getElementById('btn-lib-create')?.addEventListener('click', openCreate);
    dlgCreate.addEventListener('close', async () => {
      const rv = dlgCreate.returnValue;
      // Handled via form submit below before close clears returnValue
      void rv;
    });
    document.getElementById('form-create-playlist')?.addEventListener('submit', async (e) => {
      const submitter = e.submitter;
      if (!submitter || submitter.value !== 'confirm') return;
      const name = document.getElementById('input-pl-name').value.trim();
      const description = document.getElementById('input-pl-desc').value.trim();
      if (!name) return;
      try {
        const res = await this.api.createPlaylist({ name, description });
        this.showToast(`Đã tạo playlist "${res.playlist.name}"`);
        await this.refreshPlaylistsOnly();
        await this.openPlaylist(res.playlist.id);
      } catch (err) {
        this.showToast(err.message);
      }
    });

    // Import URL Dialog
    const dlgImport = document.getElementById('dlg-import-url');
    const openImport = (preselectedPlaylistId = '') => {
      document.getElementById('form-import-url').reset();
      const sel = document.getElementById('select-import-target');
      sel.innerHTML = '<option value="">-- Tạo Playlist mới tự động --</option>'
        + this.state.playlists.map((p) => `<option value="${escapeHtml(p.id)}">${escapeHtml(p.name)} (${p.track_count} bài)</option>`).join('');
      if (preselectedPlaylistId) sel.value = preselectedPlaylistId;
      dlgImport.showModal();
    };
    document.getElementById('btn-open-import')?.addEventListener('click', () => openImport());
    document.getElementById('btn-lib-import')?.addEventListener('click', () => openImport());
    document.getElementById('btn-detail-import-into')?.addEventListener('click', () => openImport(this.state.selectedPlaylistId || ''));

    document.getElementById('form-import-url')?.addEventListener('submit', async (e) => {
      if (e.submitter?.value !== 'confirm') return;
      const url = document.getElementById('input-import-url').value.trim();
      const targetPlaylistId = document.getElementById('select-import-target').value || null;
      const playlistName = document.getElementById('input-import-name').value.trim() || null;
      if (!url) return;
      this.showToast('Đang tải bài hát từ link...');
      try {
        const res = await this.api.importPlaylistUrl({ url, targetPlaylistId, playlistName, progressive: true });
        this.showToast(res.inProgress
          ? `Đã mở "${res.playlist.name}" (${res.importedCount} bài đầu) — đang tải phần còn lại...`
          : `Đã nhập ${res.importedCount} bài vào "${res.playlist.name}"`);
        await this.refreshPlaylistsOnly();
        await this.openPlaylist(res.playlist.id);
        this.switchTab('library');
        if (res.inProgress) this.pollAccountSyncStatus();
      } catch (err) {
        this.showToast(`Lỗi nhập link: ${err.message}`);
      }
    });

    // Merge Playlists Dialog
    const dlgMerge = document.getElementById('dlg-merge-playlists');
    const mergeTargetSel = document.getElementById('select-merge-target');
    const mergeNameWrap = document.getElementById('merge-new-name-wrap');
    const syncMergeTargetVisibility = () => {
      if (!mergeNameWrap || !mergeTargetSel) return;
      mergeNameWrap.classList.toggle('hidden', Boolean(mergeTargetSel.value));
    };
    mergeTargetSel?.addEventListener('change', syncMergeTargetVisibility);

    this._openMergeDialog = (preselectedIds = [], defaultTargetId = '') => {
      const preSet = new Set(Array.isArray(preselectedIds) ? preselectedIds : (preselectedIds ? [preselectedIds] : []));
      if (mergeTargetSel) {
        mergeTargetSel.innerHTML = '<option value="">-- Tạo Playlist mới --</option>'
          + this.state.playlists.map((p) => `<option value="${escapeHtml(p.id)}">${escapeHtml(p.name)} (${p.track_count} bài)</option>`).join('');
        mergeTargetSel.value = defaultTargetId || '';
        syncMergeTargetVisibility();
      }
      const list = document.getElementById('merge-source-list');
      list.innerHTML = this.state.playlists.map((p) => `
        <label class="checkbox-inline">
          <input type="checkbox" name="mergeSrc" value="${escapeHtml(p.id)}" ${preSet.has(p.id) ? 'checked' : ''}>
          <span>${escapeHtml(p.name)} (${p.track_count} bài)</span>
        </label>
      `).join('') || '<p class="muted">Cần ít nhất 2 playlist để nối.</p>';
      dlgMerge.showModal();
    };
    document.getElementById('btn-open-merge')?.addEventListener('click', () => this._openMergeDialog([], ''));
    document.getElementById('btn-lib-merge')?.addEventListener('click', () => this._openMergeDialog([], ''));
    document.getElementById('btn-detail-merge')?.addEventListener('click', () => this._openMergeDialog([], this.state.selectedPlaylistId || ''));
    document.getElementById('form-merge-playlists')?.addEventListener('submit', async (e) => {
      if (e.submitter?.value !== 'confirm') return;
      const targetPlaylistId = mergeTargetSel?.value || null;
      const checked = [...document.querySelectorAll('input[name="mergeSrc"]:checked')].map((i) => i.value);
      const minNeeded = targetPlaylistId ? 1 : 2;
      if (checked.length < minNeeded) {
        this.showToast(targetPlaylistId
          ? 'Hãy chọn ít nhất 1 playlist nguồn để gộp vào playlist đích.'
          : 'Hãy chọn ít nhất 2 playlist để nối.');
        return;
      }
      const newPlaylistName = document.getElementById('input-merge-name').value.trim();
      const deduplicate = document.getElementById('input-merge-dedupe').checked;
      try {
        const res = await this.api.mergePlaylists({
          sourcePlaylistIds: checked,
          targetPlaylistId,
          newPlaylistName,
          deduplicate
        });
        this._multiSelectMode = false;
        this._multiSelectedIds.clear();
        this.showToast(`Đã nối thành công: "${res.playlist.name}" (${res.playlist.track_count} bài)`);
        await this.refreshPlaylistsOnly();
        await this.openPlaylist(res.playlist.id);
      } catch (err) {
        this.showToast(err.message);
      }
    });

    // Confirm Batch Delete Playlists Dialog
    const dlgBatchDel = document.getElementById('dlg-confirm-batch-delete');
    dlgBatchDel?.addEventListener('close', async () => {
      const rv = dlgBatchDel.returnValue;
      dlgBatchDel.returnValue = '';
      if (rv !== 'confirm') return;
      const ids = [...this._multiSelectedIds];
      if (!ids.length) return;
      try {
        const res = await this.api.batchDeletePlaylists(ids);
        this._multiSelectMode = false;
        this._multiSelectedIds.clear();
        if (this.state.selectedPlaylistId && ids.includes(this.state.selectedPlaylistId)) {
          this.state.selectedPlaylistId = null;
          this.state.playlistDetail = null;
        }
        this.showToast(`Đã xóa ${res.deletedCount} playlist.`);
        await this.refreshPlaylistsOnly();
      } catch (err) {
        this.showToast(err.message);
      }
    });

    // Add Track To Playlist Dialog (visual checklist with "Đã có" status & duplicate guard)
    const dlgAddToPl = document.getElementById('dlg-add-to-playlist');
    const addToPlList = document.getElementById('add-to-pl-list');
    document.getElementById('btn-close-add-to-pl')?.addEventListener('click', () => dlgAddToPl?.close());
    addToPlList?.addEventListener('click', async (e) => {
      const row = e.target.closest('[data-add-pl-id]');
      if (!row || row.disabled || row.dataset.included === 'true') return;
      const plId = row.dataset.addPlId;
      const track = this.state.pendingTrackForPlaylist;
      if (!plId || !track) return;

      row.disabled = true;
      const statusEl = row.querySelector('.add-pl-status');
      if (statusEl) statusEl.textContent = 'Đang thêm...';
      try {
        const res = await this.api.addTracksToPlaylist(plId, { track });
        row.dataset.included = 'true';
        row.classList.add('is-included');
        if (statusEl) {
          statusEl.className = 'add-pl-status badge-included';
          statusEl.textContent = '✓ Đã có';
        }
        const countEl = row.querySelector('.add-pl-count');
        if (countEl && res.playlist) {
          countEl.textContent = `${res.playlist.track_count} bài hát`;
        }
        this.showToast(res.added > 0
          ? `Đã thêm "${track.title}" vào "${res.playlist?.name || 'playlist'}"`
          : `"${track.title}" đã có trong playlist này.`);
        await this.refreshPlaylistsOnly();
        if (this.state.selectedPlaylistId === plId) {
          await this.openPlaylist(plId, { page: this.state.playlistPage });
        }
      } catch (err) {
        row.disabled = false;
        if (statusEl) statusEl.textContent = '+ Thêm';
        this.showToast(err.message);
      }
    });

    // Playlist Sync Sources Dialog
    const dlgSources = document.getElementById('dlg-playlist-sources');
    document.getElementById('btn-close-pl-sources')?.addEventListener('click', () => dlgSources?.close());
    document.getElementById('btn-detail-sources')?.addEventListener('click', () => this.openPlaylistSourcesModal());
    document.getElementById('form-add-pl-source')?.addEventListener('submit', async (e) => {
      e.preventDefault();
      const plId = this.state.selectedPlaylistId;
      const input = document.getElementById('input-add-source-url');
      const url = input?.value?.trim() || '';
      if (!plId || !url) return;
      try {
        await this.api.addPlaylistSource(plId, { sourceUrl: url });
        if (input) input.value = '';
        await this.openPlaylistSourcesModal();
        await this.openPlaylist(plId, { page: this.state.playlistPage });
        this.showToast('Đã thêm link nguồn đồng bộ vào playlist.');
      } catch (err) {
        this.showToast(`Lỗi thêm nguồn: ${err.message}`);
      }
    });
    document.getElementById('btn-sources-sync-now')?.addEventListener('click', async () => {
      dlgSources?.close();
      document.getElementById('btn-detail-sync')?.click();
    });
  }

  async openPlaylistSourcesModal() {
    const plId = this.state.selectedPlaylistId;
    if (!plId) return;
    const dlg = document.getElementById('dlg-playlist-sources');
    const listEl = document.getElementById('playlist-sources-list');
    if (listEl) listEl.innerHTML = '<p class="muted">Đang tải danh sách nguồn...</p>';
    if (dlg && !dlg.open) dlg.showModal();
    try {
      const res = await this.api.getPlaylistSources(plId);
      const sources = res.sources || [];
      if (!sources.length) {
        listEl.innerHTML = '<p class="muted">Playlist này chưa có link nguồn YouTube nào. Bạn có thể dán link playlist vào ô bên dưới để gắn nguồn đồng bộ.</p>';
      } else {
        listEl.innerHTML = sources.map((s, idx) => `
          <div class="source-item">
            <strong>${idx + 1}. ${escapeHtml(s.source_title || 'Playlist nguồn')}</strong>
            <div class="muted source-url-text">${escapeHtml(s.source_url)}</div>
          </div>
        `).join('');
      }
    } catch (err) {
      if (listEl) listEl.innerHTML = `<p class="muted">Lỗi tải nguồn: ${escapeHtml(err.message)}</p>`;
    }
  }

  async openAddToPlaylistModal(track) {
    if (!this.state.playlists.length) {
      this.showToast('Hãy tạo ít nhất 1 playlist trước.');
      return;
    }
    this.state.pendingTrackForPlaylist = track;
    document.getElementById('add-to-pl-track-name').textContent = `${track.title} — ${track.artist}`;
    const listEl = document.getElementById('add-to-pl-list');
    if (listEl) {
      listEl.innerHTML = '<p class="muted">Đang kiểm tra các playlist đã chứa bài hát này...</p>';
    }
    document.getElementById('dlg-add-to-playlist').showModal();

    const trackId = track.id || (track.youtube_video_id ? `yt:${track.youtube_video_id}` : '');
    let containingSet = new Set();
    if (trackId) {
      try {
        const res = await this.api.getTrackPlaylists(trackId);
        containingSet = new Set(res.playlistIds || []);
      } catch {
        // Fallback cleanly if endpoint fails
      }
    }

    if (listEl) {
      listEl.innerHTML = this.state.playlists.map((p) => {
        const included = containingSet.has(p.id);
        return `
          <button
            type="button"
            class="add-pl-row ${included ? 'is-included' : ''}"
            data-add-pl-id="${escapeHtml(p.id)}"
            data-included="${included ? 'true' : 'false'}"
            ${included ? 'disabled aria-disabled="true"' : ''}
          >
            <span class="add-pl-info">
              <span class="add-pl-name">${escapeHtml(p.name)}</span>
              <span class="add-pl-count muted">${p.track_count} bài hát</span>
            </span>
            <span class="add-pl-status ${included ? 'badge-included' : 'badge-add'}">
              ${included ? '✓ Đã có' : '+ Thêm'}
            </span>
          </button>
        `;
      }).join('');
    }
  }

  async refreshPlaylistsOnly() {
    const res = await this.api.getPlaylists();
    this.state.playlists = res.items || [];
    const validIds = new Set(this.state.playlists.map((p) => p.id));
    for (const id of [...this._multiSelectedIds]) {
      if (!validIds.has(id)) this._multiSelectedIds.delete(id);
    }
    this.views.playlist.renderSidebar(this.state.playlists, this.state.selectedPlaylistId);
    if (!this.state.selectedPlaylistId) {
      this.views.playlist.renderOverview(this.state.playlists, {
        multiSelectMode: this._multiSelectMode,
        selectedIds: this._multiSelectedIds
      });
    }
  }

  async openPlaylist(playlistId, { page = 1 } = {}) {
    this.state.selectedPlaylistId = playlistId;
    this.state.playlistPage = page;
    const res = await this.api.getPlaylistTracks(playlistId, {
      sortBy: this.state.sortBy,
      sortDir: this.state.sortDir,
      search: this.state.playlistFilter,
      page: this.state.playlistPage,
      limit: 150
    });
    this.state.playlistDetail = res.playlist;
    this.state.playlistTracks = res.items || [];
    this.state.playlistTotal = res.total || 0;
    this.state.playlistTotalPages = res.totalPages || 1;
    const syncBtn = document.getElementById('btn-detail-sync');
    const canSync = Boolean(res.playlist?.source_url || (res.playlist?.merged_source_count || 0) > 0);
    if (syncBtn) {
      syncBtn.classList.toggle('hidden', !canSync);
      const srcCount = res.playlist?.merged_source_count || 0;
      syncBtn.textContent = srcCount > 1 ? `↻ Đồng bộ ${srcCount} nguồn gộp` : '↻ Đồng bộ nguồn';
    }
    this.views.playlist.renderSidebar(this.state.playlists, playlistId);
    this.views.playlist.renderDetail(this.state);
  }

  _bindPlaylistEvents() {
    document.getElementById('sidebar-playlist-list')?.addEventListener('click', (e) => {
      const btn = e.target.closest('[data-pl-id]');
      if (btn) {
        this.switchTab('library');
        this.openPlaylist(btn.dataset.plId);
      }
    });

    document.getElementById('playlist-grid')?.addEventListener('click', (e) => {
      const card = e.target.closest('[data-open-pl]');
      if (!card) return;
      const plId = card.dataset.openPl;
      if (this._multiSelectMode) {
        if (this._multiSelectedIds.has(plId)) this._multiSelectedIds.delete(plId);
        else this._multiSelectedIds.add(plId);
        this.views.playlist.renderOverview(this.state.playlists, {
          multiSelectMode: this._multiSelectMode,
          selectedIds: this._multiSelectedIds
        });
        return;
      }
      this.openPlaylist(plId);
    });

    document.getElementById('btn-lib-multiselect')?.addEventListener('click', () => {
      if (!this.state.playlists.length) return;
      this._multiSelectMode = !this._multiSelectMode;
      this._multiSelectedIds.clear();
      this.views.playlist.renderOverview(this.state.playlists, {
        multiSelectMode: this._multiSelectMode,
        selectedIds: this._multiSelectedIds
      });
    });

    document.getElementById('btn-ms-cancel')?.addEventListener('click', () => {
      this._multiSelectMode = false;
      this._multiSelectedIds.clear();
      this.views.playlist.renderOverview(this.state.playlists, {
        multiSelectMode: false,
        selectedIds: this._multiSelectedIds
      });
    });

    document.getElementById('btn-ms-select-all')?.addEventListener('click', () => {
      if (this._multiSelectedIds.size === this.state.playlists.length) {
        this._multiSelectedIds.clear();
      } else {
        this._multiSelectedIds = new Set(this.state.playlists.map((p) => p.id));
      }
      this.views.playlist.renderOverview(this.state.playlists, {
        multiSelectMode: this._multiSelectMode,
        selectedIds: this._multiSelectedIds
      });
    });

    document.getElementById('btn-ms-merge')?.addEventListener('click', () => {
      if (this._multiSelectedIds.size < 2) return;
      this._openMergeDialog?.([...this._multiSelectedIds]);
    });

    document.getElementById('btn-ms-delete')?.addEventListener('click', () => {
      const count = this._multiSelectedIds.size;
      if (count === 0) return;
      const titleEl = document.getElementById('dlg-batch-del-title');
      const msgEl = document.getElementById('batch-del-message');
      const confirmBtn = document.getElementById('btn-confirm-batch-delete');
      if (titleEl) titleEl.textContent = `Xóa ${count} playlist đã chọn?`;
      if (msgEl) msgEl.textContent = `Bạn có chắc muốn xóa ${count} playlist khỏi MUSEEK+? Thao tác này chỉ xóa trong ứng dụng và không ảnh hưởng playlist gốc trên YouTube.`;
      if (confirmBtn) confirmBtn.textContent = `Xóa (${count})`;
      document.getElementById('dlg-confirm-batch-delete')?.showModal();
    });

    document.getElementById('btn-back-library')?.addEventListener('click', () => {
      this.state.selectedPlaylistId = null;
      this.state.playlistDetail = null;
      this.views.playlist.renderSidebar(this.state.playlists, null);
      this.views.playlist.renderOverview(this.state.playlists, {
        multiSelectMode: this._multiSelectMode,
        selectedIds: this._multiSelectedIds
      });
    });

    document.getElementById('btn-delete-playlist')?.addEventListener('click', async () => {
      if (!this.state.selectedPlaylistId) return;
      await this.api.deletePlaylist(this.state.selectedPlaylistId);
      this.state.selectedPlaylistId = null;
      this.state.playlistDetail = null;
      this.showToast('Đã xóa playlist.');
      await this.refreshPlaylistsOnly();
    });

    document.getElementById('btn-detail-sync')?.addEventListener('click', async () => {
      if (!this.state.selectedPlaylistId) return;
      this.showToast('Đang đồng bộ lại bài hát từ link nguồn...');
      try {
        const res = await this.api.syncPlaylist(this.state.selectedPlaylistId, { progressive: true });
        await this.refreshPlaylistsOnly();
        await this.openPlaylist(this.state.selectedPlaylistId, { page: 1 });
        if (res.inProgress) {
          this.pollAccountSyncStatus();
        } else {
          this.showToast(`Đã đồng bộ ${res.importedCount} bài hát (thêm mới ${res.addedCount} bài).`);
        }
      } catch (err) {
        this.showToast(`Lỗi đồng bộ: ${err.message}`);
      }
    });

    document.getElementById('btn-detail-enrich')?.addEventListener('click', async () => {
      if (!this.state.selectedPlaylistId) return;
      this.showToast('Đang tải lượt xem & ngày phát hành từ YouTube...');
      try {
        const res = await this.api.enrichPlaylistMetadata(this.state.selectedPlaylistId, 40);
        await this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage });
        this.showToast(res.updatedCount > 0
          ? `Đã cập nhật dữ liệu cho ${res.updatedCount} bài hát.`
          : 'Các bài hát đã có đủ dữ liệu lượt xem & ngày phát hành.');
      } catch (err) {
        this.showToast(`Lỗi cập nhật dữ liệu: ${err.message}`);
      }
    });

    // Sort select & direction toggle
    const DESC_DEFAULT_SORTS = new Set(['view_count', 'published_ts', 'added_at', 'last_played_at', 'duration_sec']);
    document.getElementById('playlist-sort-select')?.addEventListener('change', (e) => {
      this.state.sortBy = e.target.value;
      this.state.sortDir = DESC_DEFAULT_SORTS.has(this.state.sortBy) ? 'desc' : 'asc';
      if (this.state.selectedPlaylistId) this.openPlaylist(this.state.selectedPlaylistId, { page: 1 });
    });

    document.getElementById('btn-sort-dir')?.addEventListener('click', () => {
      this.state.sortDir = this.state.sortDir === 'asc' ? 'desc' : 'asc';
      if (this.state.selectedPlaylistId) this.openPlaylist(this.state.selectedPlaylistId, { page: 1 });
    });

    // Invoker command (--sort) on sortable table + click fallback per sortable-table guidance
    const table = document.getElementById('tracks-table');
    const handleHeaderSort = (button) => {
      const th = button.closest('th');
      const col = th?.dataset?.sort;
      if (!col || !this.state.selectedPlaylistId) return;
      if (this.state.sortBy === col) {
        this.state.sortDir = this.state.sortDir === 'asc' ? 'desc' : 'asc';
      } else {
        this.state.sortBy = col;
        this.state.sortDir = 'asc';
      }
      this.openPlaylist(this.state.selectedPlaylistId, { page: 1 });
    };

    table?.addEventListener('command', (event) => {
      if (event.command === '--sort') handleHeaderSort(event.source);
    });
    if (!('commandForElement' in HTMLButtonElement.prototype)) {
      for (const btn of table?.tHead?.querySelectorAll('button[command="--sort"]') || []) {
        btn.addEventListener('click', () => handleHeaderSort(btn));
      }
    }

    // Filter inside playlist (IME-safe)
    const filterInput = document.getElementById('playlist-filter-input');
    let filterTimer = null;
    filterInput?.addEventListener('input', () => {
      clearTimeout(filterTimer);
      filterTimer = setTimeout(() => {
        this.state.playlistFilter = filterInput.value.trim();
        if (this.state.selectedPlaylistId) this.openPlaylist(this.state.selectedPlaylistId, { page: 1 });
      }, 220);
    });

    // Pagination
    document.getElementById('btn-prev-page')?.addEventListener('click', () => {
      if (this.state.playlistPage > 1) this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage - 1 });
    });
    document.getElementById('btn-next-page')?.addEventListener('click', () => {
      if (this.state.playlistPage < this.state.playlistTotalPages) this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage + 1 });
    });

    // Smart Shuffle & Ordered Play
    document.getElementById('btn-smart-shuffle-play')?.addEventListener('click', () => this.playCurrentPlaylist(true));
    document.getElementById('btn-ordered-play')?.addEventListener('click', () => this.playCurrentPlaylist(false));

    // Track row actions
    document.getElementById('playlist-tracks-tbody')?.addEventListener('click', async (e) => {
      const btn = e.target.closest('[data-action]');
      if (!btn) return;
      const action = btn.dataset.action;
      const trackId = btn.dataset.trackId;
      if (action === 'play-track') {
        const res = await this.api.playNow({ trackId, sourcePlaylistId: this.state.selectedPlaylistId });
        this.applyQueueAndPlay(res.queue, true);
      } else if (action === 'play-next') {
        const res = await this.api.playNext({ trackId, sourcePlaylistId: this.state.selectedPlaylistId });
        this.state.queue = res.queue;
        this.views.queue.render(this.state.queue);
        this.showToast('Đã chèn bài ngay sau bài đang phát.');
      } else if (action === 'add-end') {
        const res = await this.api.addToEnd({ trackId, sourcePlaylistId: this.state.selectedPlaylistId });
        this.state.queue = res.queue;
        this.views.queue.render(this.state.queue);
        this.showToast('Đã thêm bài vào cuối danh sách đang phát.');
      } else if (action === 'add-to-pl') {
        const track = this.state.playlistTracks.find((t) => t.id === trackId);
        if (track) this.openAddToPlaylistModal(track);
      } else if (action === 'remove-from-pl') {
        await this.api.removeTrackFromPlaylist(this.state.selectedPlaylistId, trackId);
        await this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage });
        await this.refreshPlaylistsOnly();
      }
    });
  }

  async playCurrentPlaylist(shuffle) {
    if (!this.state.selectedPlaylistId) return;
    const res = await this.api.playPlaylist(this.state.selectedPlaylistId, {
      shuffle,
      shuffleMode: this.state.settings.shuffle_mode,
      sortBy: this.state.sortBy,
      sortDir: this.state.sortDir
    });
    this.state.smartShuffleEnabled = shuffle;
    this.views.player.setShuffleActive(shuffle);
    this.applyQueueAndPlay(res.queue, true);
    this.showToast(shuffle
      ? `Đang phát ngẫu nhiên thông minh toàn bộ ${res.totalQueued} bài (ưu tiên ít nghe nhất)`
      : `Đang phát ${res.totalQueued} bài theo thứ tự đang sắp xếp`);
  }

  _bindSearchEvents() {
    this.views.search.bindSearch(async (query, source) => {
      this.views.search.renderLoading();
      try {
        const res = await this.api.search(query, source);
        this.state.searchResults = res.items || [];
        this.state.playlistPreview = res.playlistPreview || null;
        this.views.search.renderResults(this.state.searchResults, this.state.playlistPreview);
      } catch (err) {
        this.views.search.renderResults([], null);
        this.showToast(err.message);
      }
    }, async () => {
      const preview = this.state.playlistPreview;
      if (!preview?.url) return;
      this.showToast('Đang nhập playlist từ link...');
      try {
        const res = await this.api.importPlaylistUrl({ url: preview.url, progressive: true });
        this.showToast(res.inProgress
          ? `Đã tạo "${res.playlist.name}" (${res.importedCount} bài đầu) — đang tải tiếp...`
          : `Đã lưu "${res.playlist.name}" (${res.importedCount} bài)`);
        await this.refreshPlaylistsOnly();
        await this.openPlaylist(res.playlist.id);
        this.switchTab('library');
        if (res.inProgress) this.pollAccountSyncStatus();
      } catch (err) {
        this.showToast(err.message);
      }
    }, () => {
      this.state.searchResults = [];
      this.state.playlistPreview = null;
      this.views.search.showChartsMode();
      if (!this._chartsState.loaded) {
        this.loadCharts({ country: this._chartsState.country });
      }
    });

    // YouTube Music Charts events
    this.views.search.chartsCountrySelect?.addEventListener('change', (e) => {
      const code = e.target.value || 'VN';
      this._chartsState.country = code;
      try { localStorage.setItem('museek_chart_country', code); } catch {}
      this.loadCharts({ country: code, tab: this._chartsState.activeTabId });
    });

    this.views.search.chartsRefreshBtn?.addEventListener('click', () => {
      this.loadCharts({ country: this._chartsState.country, tab: this._chartsState.activeTabId, refresh: true });
    });

    this.views.search.chartsTablist?.addEventListener('click', (e) => {
      const btn = e.target.closest('[data-chart-tab]');
      if (!btn) return;
      const tabId = btn.dataset.chartTab;
      const browseId = btn.dataset.chartBrowse || '';
      this._chartsState.activeTabId = tabId;
      this.loadCharts({ country: this._chartsState.country, tab: tabId, browseId });
    });

    document.getElementById('btn-charts-play')?.addEventListener('click', () => this.playActiveChart(false));
    document.getElementById('btn-charts-shuffle')?.addEventListener('click', () => this.playActiveChart(true));
    document.getElementById('btn-charts-save-pl')?.addEventListener('click', () => this.saveActiveChartAsPlaylist());

    this.views.search.chartsList?.addEventListener('click', async (e) => {
      const artistEl = e.target.closest('[data-chart-artist]');
      if (artistEl) {
        const artistName = artistEl.dataset.chartArtist;
        if (artistName && this.views.search.input) {
          this.views.search.input.value = artistName;
          this.views.search.sourceSelect.value = 'all';
          this.views.search.form.requestSubmit();
        }
        return;
      }

      const btn = e.target.closest('[data-chart-action]');
      if (!btn) return;
      const tracks = this._chartsState.data?.tracks || [];
      const track = tracks[Number(btn.dataset.idx)];
      if (!track) return;
      const action = btn.dataset.chartAction;
      if (action === 'play-now') {
        const res = await this.api.playNow({ track });
        this.applyQueueAndPlay(res.queue, true);
      } else if (action === 'play-next') {
        const res = await this.api.playNext({ track });
        this.state.queue = res.queue;
        this.views.queue.render(this.state.queue);
        this.showToast(`Đã thêm "${track.title}" ngay sau bài đang phát.`);
      } else if (action === 'add-end') {
        const res = await this.api.addToEnd({ track });
        this.state.queue = res.queue;
        this.views.queue.render(this.state.queue);
        this.showToast(`Đã thêm "${track.title}" vào cuối hàng đợi.`);
      } else if (action === 'add-pl') {
        this.openAddToPlaylistModal(track);
      }
    });

    document.getElementById('search-results')?.addEventListener('click', async (e) => {
      const btn = e.target.closest('[data-search-action]');
      if (!btn) return;
      const track = this.state.searchResults[Number(btn.dataset.idx)];
      if (!track) return;
      const action = btn.dataset.searchAction;

      if (action === 'play-now') {
        const res = await this.api.playNow({ track });
        this.applyQueueAndPlay(res.queue, true);
      } else if (action === 'play-next') {
        const res = await this.api.playNext({ track });
        this.state.queue = res.queue;
        this.views.queue.render(this.state.queue);
        this.showToast(`Đã thêm "${track.title}" ngay sau bài đang phát.`);
      } else if (action === 'add-end') {
        const res = await this.api.addToEnd({ track });
        this.state.queue = res.queue;
        this.views.queue.render(this.state.queue);
        this.showToast(`Đã thêm "${track.title}" vào cuối hàng đợi.`);
      } else if (action === 'add-pl') {
        this.openAddToPlaylistModal(track);
      }
    });
  }

  async loadCharts({ country = 'VN', tab = '', browseId = '', refresh = false } = {}) {
    this.views.search.renderChartsLoading();
    try {
      const data = await this.api.getCharts({ country, tab, browseId, refresh });
      this._chartsState.country = data.countryCode;
      this._chartsState.activeTabId = data.activeTabId || '';
      this._chartsState.data = data;
      this._chartsState.loaded = true;
      this.views.search.renderCharts(data);
    } catch (err) {
      this.views.search.renderChartsError(err.message);
    }
  }

  async playActiveChart(shuffle = false) {
    const tracks = this._chartsState.data?.tracks || [];
    if (!tracks.length) return;
    try {
      let ordered = [...tracks];
      if (shuffle) {
        for (let i = ordered.length - 1; i > 0; i--) {
          const j = Math.floor(Math.random() * (i + 1));
          [ordered[i], ordered[j]] = [ordered[j], ordered[i]];
        }
      }
      await this.api.clearQueue();
      const first = await this.api.playNow({ track: ordered[0] });
      for (const t of ordered.slice(1)) {
        await this.api.addToEnd({ track: t });
      }
      const qRes = await this.api.getQueue();
      this.state.smartShuffleEnabled = shuffle;
      this.views.player.setShuffleActive(shuffle);
      await this.applyQueueAndPlay(qRes.queue || first.queue, true);
      this.showToast(shuffle ? `Đang phát trộn ${ordered.length} bài từ BXH.` : `Đang phát ${ordered.length} bài từ BXH.`);
    } catch (err) {
      this.showToast(`Lỗi phát BXH: ${err.message}`);
    }
  }

  async saveActiveChartAsPlaylist() {
    const data = this._chartsState.data;
    const tracks = data?.tracks || [];
    if (!tracks.length) return;
    try {
      const name = data.chartTitle || `Bảng xếp hạng YouTube (${data.countryName || data.countryCode})`;
      const created = await this.api.createPlaylist({
        name,
        description: `Lưu từ YouTube Charts (${data.countryName || data.countryCode})`,
        cover_url: tracks[0]?.thumbnail_url || null
      });
      await this.api.addTracksToPlaylist(created.playlist.id, { tracks });
      await this.refreshPlaylistsOnly();
      this.showToast(`Đã lưu BXH "${name}" (${tracks.length} bài) vào Thư viện.`);
    } catch (err) {
      this.showToast(`Lỗi lưu BXH: ${err.message}`);
    }
  }

  _bindQueueEvents() {
    const handleQueueClick = async (e) => {
      const el = e.target.closest('[data-q-action]');
      if (!el) return;
      const action = el.dataset.qAction;
      if (action === 'select') {
        const res = await this.api.selectQueue({ queueId: Number(el.dataset.queueId) });
        this.applyQueueAndPlay(res.queue, true);
      } else if (action === 'remove') {
        const res = await this.api.removeQueueItem(el.dataset.queueId);
        this.state.queue = res.queue;
        this.views.queue.render(this.state.queue);
      } else if (action === 'up') {
        const idx = Number(el.dataset.idx);
        if (idx > 0) {
          const res = await this.api.reorderQueue(idx, idx - 1);
          this.state.queue = res.queue;
          this.views.queue.render(this.state.queue);
        }
      } else if (action === 'down') {
        const idx = Number(el.dataset.idx);
        if (idx < this.state.queue.items.length - 1) {
          const res = await this.api.reorderQueue(idx, idx + 1);
          this.state.queue = res.queue;
          this.views.queue.render(this.state.queue);
        }
      }
    };

    document.getElementById('queue-list')?.addEventListener('click', handleQueueClick);
    document.getElementById('drawer-queue-list')?.addEventListener('click', handleQueueClick);

    const shuffleQueueHandler = async () => {
      const res = await this.api.shuffleQueue(this.state.settings.shuffle_mode);
      this.state.queue = res.queue;
      this.views.queue.render(this.state.queue);
      this.showToast('Đã trộn lại danh sách đang phát theo ưu tiên ít nghe nhất.');
    };
    document.getElementById('btn-queue-smart-shuffle')?.addEventListener('click', shuffleQueueHandler);
    document.getElementById('btn-drawer-shuffle')?.addEventListener('click', shuffleQueueHandler);

    document.getElementById('btn-queue-clear')?.addEventListener('click', async () => {
      const res = await this.api.clearQueue();
      this.state.queue = res.queue;
      this.views.queue.render(this.state.queue);
      this._activeVideoId = null;
      this._streamRetryCount = 0;
      this.views.player.audio.pause();
      this.views.player.audio.removeAttribute('src');
      this.views.player.audio.load();
      this.views.player.hideIframeFallback();
      this.views.player.renderTrack(null);
    });

    document.getElementById('btn-queue-save-pl')?.addEventListener('click', async () => {
      const res = await this.api.saveQueueAsPlaylist();
      this.showToast(`Đã lưu hàng đợi thành playlist "${res.playlist.name}" (${res.added} bài)`);
      await this.refreshPlaylistsOnly();
    });
  }

  async applyQueueAndPlay(queue, autoPlay = true) {
    this.state.queue = queue;
    this.views.queue.render(queue);
    if (autoPlay && queue.currentItem) {
      await this.playTrack(queue.currentItem);
    }
  }

  async playTrack(track) {
    let activeTrack = track;
    if (!activeTrack.youtube_video_id && activeTrack.source !== 'youtube') {
      try {
        const resolved = await this.api.resolveTrack(activeTrack.id);
        activeTrack = resolved.track || activeTrack;
      } catch {
        // Keep original
      }
    }

    const videoId = activeTrack.youtube_video_id || (activeTrack.source === 'youtube' ? activeTrack.source_id : null);
    this._countedCurrentSession = false;
    this._completionSent = false;
    this._lastHeartbeatAt = 0;

    let session = { sessionId: null, historyId: null, ytSynced: false, track: activeTrack };
    try {
      session = await this.api.startPlayback({ trackId: activeTrack.id, track: activeTrack });
    } catch {
      // Continue local playback even if tracking request fails
    }

    this.state.playbackSession = session;
    this.views.player.renderTrack(session.track || activeTrack, { ytSynced: session.ytSynced, completedFullBar: false });
    this.views.player.hideIframeFallback();

    if (!videoId) {
      this.showToast('Không tìm thấy luồng phát cho bài hát này.');
      return;
    }

    const audio = this.views.player.audio;
    this._activeVideoId = videoId;
    this._streamRetryCount = 0;
    audio.src = `/api/stream/${encodeURIComponent(videoId)}`;
    audio.volume = Number(this.views.player.volInput.value || 0.9);
    audio.playbackRate = this._playbackSpeed;
    try {
      await audio.play();
      this.views.player.setPlaying(true);
    } catch (err) {
      if (err?.name !== 'AbortError') {
        this.views.player.setPlaying(false);
      }
    }

    if (this._mvEnabled) {
      this._loadMvForCurrentTrack(activeTrack);
    }

    this.views.player.setupMediaSession(activeTrack, {
      onPlay: () => audio.play(),
      onPause: () => audio.pause(),
      onPrev: () => this.prevTrack(),
      onNext: () => this.nextTrack()
    });
  }

  _loadMvForCurrentTrack(track, { forceReload = false } = {}) {
    const p = this.views.player;
    const video = p.mvVideo;
    const audio = p.audio;
    if (!video || !this._activeVideoId) return;
    const vid = this._activeVideoId;
    p.setMvTitle(track?.title || this.state.queue.currentItem?.title || '');
    const mvSrc = `/api/stream/${encodeURIComponent(vid)}?type=video&quality=${encodeURIComponent(this._mvQualityPref || 'max')}`;
    if (forceReload || video.getAttribute('src') !== mvSrc) {
      video.src = mvSrc;
      video.load();
    }
    const syncTime = () => {
      try {
        video.playbackRate = this._playbackSpeed;
        if (Number.isFinite(audio.currentTime)) video.currentTime = audio.currentTime;
      } catch {}
      if (!audio.paused) video.play().catch(() => {});
    };
    if (video.readyState >= 1) syncTime();
    else video.addEventListener('loadedmetadata', syncTime, { once: true });

    // Populate available MV resolutions (up to 4K 2160p) asynchronously
    this.api.getVideoQualities(vid).then((res) => {
      if (this._activeVideoId === vid) {
        p.renderMvQualities(res.qualities || [], this._mvQualityPref);
      }
    }).catch(() => {});
  }

  toggleMvMode(forceState) {
    const p = this.views.player;
    const next = typeof forceState === 'boolean' ? forceState : !this._mvEnabled;
    if (next && !this._activeVideoId) {
      this.showToast('Hãy chọn phát 1 bài hát trước khi bật MV.');
      return;
    }
    this._mvEnabled = next;
    p.setMvActive(next);
    if (next) {
      this._loadMvForCurrentTrack(this.state.queue.currentItem);
    } else if (p.mvVideo) {
      p.mvVideo.pause();
      p.mvVideo.removeAttribute('src');
      p.mvVideo.load();
    }
  }

  async nextTrack() {
    if (this.state.repeatMode === 'one' && this.state.queue.currentItem) {
      return this.playTrack(this.state.queue.currentItem);
    }
    const res = await this.api.nextQueue(this.state.repeatMode === 'all');
    if (res.queue.ended) {
      this.views.player.setPlaying(false);
      return;
    }
    await this.applyQueueAndPlay(res.queue, true);
  }

  async prevTrack() {
    const res = await this.api.prevQueue(this.state.repeatMode === 'all');
    await this.applyQueueAndPlay(res.queue, true);
  }

  _bindPlayerEvents() {
    const p = this.views.player;
    const audio = p.audio;

    p.playPauseBtn?.addEventListener('click', () => {
      if (!audio.src && this.state.queue.currentItem) {
        this.playTrack(this.state.queue.currentItem);
        return;
      }
      if (audio.paused) audio.play().catch(() => {});
      else audio.pause();
    });

    p.prevBtn?.addEventListener('click', () => this.prevTrack());
    p.nextBtn?.addEventListener('click', () => this.nextTrack());

    p.shuffleBtn?.addEventListener('click', async () => {
      if (this.state.queue.items.length <= 1) {
        this.showToast('Hàng đợi cần ít nhất 2 bài để xáo trộn.');
        return;
      }
      const res = await this.api.shuffleQueue(this.state.settings.shuffle_mode);
      this.state.queue = res.queue;
      this.state.smartShuffleEnabled = true;
      p.setShuffleActive(true);
      this.views.queue.render(res.queue);
      this.showToast('Đã tạo bản xáo trộn mới theo thuật toán ưu tiên đã chọn.');
    });

    p.repeatBtn?.addEventListener('click', () => {
      const next = this.state.repeatMode === 'one' ? 'none' : 'one';
      this.state.repeatMode = next;
      p.setRepeatMode(next);
      this.showToast(next === 'one' ? 'Đã bật lặp lại bài hiện tại.' : 'Đã tắt lặp lại.');
    });

    // Sleep Timer dialog
    const dlgSleep = document.getElementById('dlg-sleep-timer');
    const sleepStatusEl = document.getElementById('sleep-timer-status');
    const sleepCancelBtn = document.getElementById('btn-sleep-cancel');
    const syncSleepDialog = () => {
      if (!sleepStatusEl) return;
      if (!this._sleepTimer.active) {
        sleepStatusEl.textContent = 'Chưa bật hẹn giờ tắt.';
      } else if (this._sleepTimer.endOfTrack) {
        sleepStatusEl.textContent = 'Đang bật: Dừng phát sau khi hết bài hiện tại.';
      } else {
        const m = Math.floor(this._sleepTimer.remainingSec / 60);
        const s = String(this._sleepTimer.remainingSec % 60).padStart(2, '0');
        sleepStatusEl.textContent = `Đang đếm ngược: còn ${m}:${s}`;
      }
      sleepCancelBtn?.classList.toggle('hidden', !this._sleepTimer.active);
    };
    const startSleepMinutes = (mins) => {
      const safe = Math.max(1, Math.min(720, Math.floor(Number(mins) || 0)));
      if (!safe) return;
      clearInterval(this._sleepInterval);
      this._sleepTimer = { active: true, remainingSec: safe * 60, endOfTrack: false };
      p.updateSleepTimer(this._sleepTimer);
      syncSleepDialog();
      this.showToast(`Đã đặt hẹn giờ tắt sau ${safe} phút.`);
      dlgSleep?.close();
      this._sleepInterval = setInterval(() => {
        if (!this._sleepTimer.active || this._sleepTimer.endOfTrack) {
          clearInterval(this._sleepInterval);
          return;
        }
        this._sleepTimer.remainingSec -= 1;
        if (this._sleepTimer.remainingSec <= 0) {
          clearInterval(this._sleepInterval);
          this._sleepTimer = { active: false, remainingSec: 0, endOfTrack: false };
          p.updateSleepTimer(this._sleepTimer);
          audio.pause();
          this.showToast('Đã tự động tắt nhạc theo hẹn giờ.');
        } else {
          p.updateSleepTimer(this._sleepTimer);
        }
      }, 1000);
    };
    p.sleepBtn?.addEventListener('click', () => {
      syncSleepDialog();
      dlgSleep?.showModal();
    });
    dlgSleep?.addEventListener('click', (e) => {
      const btn = e.target.closest('[data-sleep-min]');
      if (btn) startSleepMinutes(btn.dataset.sleepMin);
    });
    document.getElementById('btn-sleep-end-track')?.addEventListener('click', () => {
      clearInterval(this._sleepInterval);
      this._sleepTimer = { active: true, remainingSec: 0, endOfTrack: true };
      p.updateSleepTimer(this._sleepTimer);
      this.showToast('Sẽ tự động tắt nhạc sau khi hết bài hiện tại.');
      dlgSleep?.close();
    });
    document.getElementById('btn-sleep-custom-set')?.addEventListener('click', () => {
      const val = document.getElementById('input-sleep-custom')?.value;
      startSleepMinutes(val);
    });
    sleepCancelBtn?.addEventListener('click', () => {
      clearInterval(this._sleepInterval);
      this._sleepTimer = { active: false, remainingSec: 0, endOfTrack: false };
      p.updateSleepTimer(this._sleepTimer);
      this.showToast('Đã hủy hẹn giờ tắt.');
      dlgSleep?.close();
    });
    document.getElementById('btn-sleep-close')?.addEventListener('click', () => dlgSleep?.close());

    p.seekInput?.addEventListener('pointerdown', () => { p._seeking = true; });
    p.seekInput?.addEventListener('change', () => {
      const targetSec = Number(p.seekInput.value || 0);
      audio.currentTime = targetSec;
      if (this._mvEnabled && p.mvVideo && p.mvVideo.readyState >= 1) {
        try { p.mvVideo.currentTime = targetSec; } catch {}
      }
      p._seeking = false;
    });
    p.volInput?.addEventListener('input', () => {
      audio.volume = Number(p.volInput.value || 0.9);
    });
    p.closeIframeBtn?.addEventListener('click', () => p.hideIframeFallback());
    p.mvBtn?.addEventListener('click', () => this.toggleMvMode());
    p.mvCloseBtn?.addEventListener('click', () => this.toggleMvMode(false));
    p.mvQualitySelect?.addEventListener('change', (e) => {
      this._mvQualityPref = e.target.value || 'max';
      if (this._mvEnabled) {
        this._loadMvForCurrentTrack(this.state.queue.currentItem, { forceReload: true });
        this.showToast(`Đã đổi chất lượng MV sang ${e.target.options[e.target.selectedIndex]?.text || this._mvQualityPref}`);
      }
    });
    const applySpeed = (raw) => {
      const spd = Math.max(0.25, Math.min(3, Number(raw) || 1));
      this._playbackSpeed = spd;
      try { localStorage.setItem('museek_speed', String(spd)); } catch {}
      audio.playbackRate = spd;
      if (p.mvVideo) p.mvVideo.playbackRate = spd;
      p.setPlaybackSpeed(spd);
      this.showToast(`Tốc độ phát: ${spd}x`);
    };
    p.speedSelect?.addEventListener('change', (e) => applySpeed(e.target.value));
    p.mvSpeedSelect?.addEventListener('change', (e) => applySpeed(e.target.value));
    p.mvFullscreenBtn?.addEventListener('click', () => {
      if (document.fullscreenElement) {
        document.exitFullscreen?.().catch(() => {});
      } else {
        (p.mvPanel?.requestFullscreen?.() || p.mvVideo?.requestFullscreen?.())?.catch?.(() => {});
      }
    });

    audio.addEventListener('play', () => {
      p.setPlaying(true);
      if (this._mvEnabled && p.mvVideo) p.mvVideo.play().catch(() => {});
    });
    audio.addEventListener('pause', () => {
      p.setPlaying(false);
      if (p.mvVideo) p.mvVideo.pause();
    });
    audio.addEventListener('error', () => {
      const rawSrc = audio.getAttribute('src') || '';
      const vid = this._activeVideoId;
      if (!vid || !rawSrc || audio.error?.code === 1) return;
      if (!rawSrc.includes(encodeURIComponent(vid))) return;

      if (this._streamRetryCount < 1) {
        this._streamRetryCount += 1;
        audio.src = `/api/stream/${encodeURIComponent(vid)}?refresh=1&t=${Date.now()}`;
        audio.load();
        audio.play().catch(() => {});
        return;
      }

      p.showIframeFallback(vid);
      this.showToast('Luồng audio trực tiếp gặp sự cố, đã bật trình phát dự phòng.');
    });

    audio.addEventListener('timeupdate', async () => {
      const cur = audio.currentTime || 0;
      const dur = Number.isFinite(audio.duration) && audio.duration > 0
        ? audio.duration
        : (this.state.queue.currentItem?.duration_sec || 0);
      p.updateProgress(cur, dur);
      if (this._mvEnabled && p.mvVideo && p.mvVideo.readyState >= 2 && Math.abs((p.mvVideo.currentTime || 0) - cur) > 0.35) {
        try { p.mvVideo.currentTime = cur; } catch {}
      }

      const session = this.state.playbackSession;
      if (!session) return;

      const countThreshold = Math.max(1, Number(this.state.settings.play_count_threshold_sec || 5));
      if (!this._countedCurrentSession && cur >= countThreshold && session.track) {
        this._countedCurrentSession = true;
        this.api.countPlay({ trackId: session.track.id, sessionId: session.sessionId }).then((res) => {
          if (res.track) {
            p.updatePlayCount(res.track.user_play_count);
            this.refreshPlaylistsOnly().catch(() => {});
            if (this.state.selectedPlaylistId) {
              this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage }).catch(() => {});
            }
          }
        }).catch(() => {});
      }

      const completionThreshold = Number(this.state.settings.yt_completion_threshold || 0.90);
      const reachedCompletion = dur > 0 && ((cur / dur) >= completionThreshold || (dur > 15 && dur - cur <= 8));
      const nowMs = Date.now();
      if ((reachedCompletion && !this._completionSent) || (nowMs - this._lastHeartbeatAt >= 25000 && cur > 1)) {
        this._lastHeartbeatAt = nowMs;
        if (reachedCompletion) this._completionSent = true;
        this.api.reportProgress({
          sessionId: session.sessionId,
          historyId: session.historyId,
          currentTimeSec: cur,
          durationSec: dur,
          state: reachedCompletion ? 'ended' : 'playing'
        }).then((syncRes) => {
          p.updateSyncBadge({
            ytSynced: Boolean(session.ytSynced || syncRes.synced),
            completedFullBar: Boolean(syncRes.completedFullBar)
          });
        }).catch(() => {});
      }
    });

    audio.addEventListener('ended', async () => {
      const session = this.state.playbackSession;
      if (session?.track && !this._countedCurrentSession) {
        this._countedCurrentSession = true;
        await this.api.countPlay({ trackId: session.track.id, sessionId: session.sessionId }).then((res) => {
          if (res.track) p.updatePlayCount(res.track.user_play_count);
          this.refreshPlaylistsOnly().catch(() => {});
        }).catch(() => {});
      }
      if (session && !this._completionSent) {
        this._completionSent = true;
        const dur = Number.isFinite(audio.duration) && audio.duration > 0
          ? audio.duration
          : (this.state.queue.currentItem?.duration_sec || 0);
        await this.api.reportProgress({
          sessionId: session.sessionId,
          historyId: session.historyId,
          currentTimeSec: dur,
          durationSec: dur,
          state: 'ended'
        }).catch(() => {});
      }
      if (this._sleepTimer.active && this._sleepTimer.endOfTrack) {
        clearInterval(this._sleepInterval);
        this._sleepTimer = { active: false, remainingSec: 0, endOfTrack: false };
        p.updateSleepTimer(this._sleepTimer);
        p.setPlaying(false);
        this.showToast('Đã dừng phát sau khi hết bài (Hẹn giờ tắt).');
        return;
      }
      await this.nextTrack();
    });
  }

  _bindAccountEvents() {
    const dlgAcc = document.getElementById('dlg-connect-account');
    document.getElementById('accounts-grid')?.addEventListener('click', async (e) => {
      const btn = e.target.closest('[data-acc-action]');
      if (!btn) return;
      const platform = btn.dataset.platform;
      if (btn.dataset.accAction === 'disconnect') {
        await this.api.disconnectPlatform(platform);
        const accRes = await this.api.getAccounts();
        this.state.accounts = accRes.items || [];
        this.views.accounts.renderAccounts(this.state.accounts);
        this.showToast(`Đã ngắt kết nối ${platform.toUpperCase()}.`);
      } else if (btn.dataset.accAction === 'sync-playlists') {
        this.showToast(`Đang quét và đồng bộ các playlist từ ${platform.toUpperCase()}...`);
        await this.api.syncAccountPlaylists(platform);
        this.pollAccountSyncStatus();
      } else {
        document.getElementById('form-connect-account').reset();
        document.getElementById('input-acc-platform').value = platform;
        document.getElementById('dlg-account-title').textContent = `Kết nối tài khoản ${platform.toUpperCase()}`;
        document.getElementById('acc-yt-guide').classList.toggle('hidden', platform !== 'youtube');
        document.getElementById('acc-oauth-box')?.classList.toggle('hidden', platform !== 'youtube');
        document.getElementById('yt-oauth-code-panel')?.classList.add('hidden');
        dlgAcc.showModal();
      }
    });

    document.getElementById('btn-dismiss-sync-banner')?.addEventListener('click', () => {
      document.getElementById('global-sync-banner')?.classList.add('hidden');
    });

    document.getElementById('btn-start-yt-oauth')?.addEventListener('click', async () => {
      const panel = document.getElementById('yt-oauth-code-panel');
      const codeEl = document.getElementById('yt-oauth-code');
      const linkEl = document.getElementById('yt-oauth-link');
      const waitEl = document.getElementById('yt-oauth-wait');
      try {
        const info = await this.api.startYouTubeOAuth();
        panel?.classList.remove('hidden');
        codeEl.textContent = info.user_code;
        linkEl.href = info.verification_url || 'https://www.google.com/device';
        linkEl.textContent = info.verification_url || 'https://www.google.com/device';
        waitEl.textContent = 'Đang chờ bạn nhập mã trên Google và bấm Tiếp tục...';

        clearInterval(this._oauthPollTimer);
        this._oauthPollTimer = setInterval(async () => {
          try {
            const st = await this.api.getYouTubeOAuthStatus();
            if (st.state === 'connected') {
              clearInterval(this._oauthPollTimer);
              dlgAcc.close();
              const accRes = await this.api.getAccounts();
              this.state.accounts = accRes.items || [];
              this.views.accounts.renderAccounts(this.state.accounts);
              this.showToast('Đã đăng nhập Google OAuth cho YouTube! Đang tự động nhập các playlist...');
              this.pollAccountSyncStatus();
            } else if (st.state === 'error') {
              clearInterval(this._oauthPollTimer);
              waitEl.textContent = `Lỗi: ${st.error || 'Xác thực thất bại'}`;
            }
          } catch {
            clearInterval(this._oauthPollTimer);
          }
        }, 2500);
      } catch (err) {
        this.showToast(`Không tạo được mã OAuth: ${err.message}`);
      }
    });

    dlgAcc?.addEventListener('close', () => {
      clearInterval(this._oauthPollTimer);
    });

    document.getElementById('form-connect-account')?.addEventListener('submit', async (e) => {
      if (e.submitter?.value !== 'confirm') return;
      const platform = document.getElementById('input-acc-platform').value;
      const displayName = document.getElementById('input-acc-name').value.trim();
      const secret = document.getElementById('input-acc-secret').value.trim();
      if (!secret) return;
      try {
        let res;
        if (platform === 'youtube') {
          res = await this.api.connectYouTubeCookies(secret);
        } else {
          res = await this.api.connectPlatform(platform, { displayName, token: secret, cookie: secret });
        }
        const accRes = await this.api.getAccounts();
        this.state.accounts = accRes.items || [];
        this.views.accounts.renderAccounts(this.state.accounts);
        this.showToast(`Đã kết nối ${platform.toUpperCase()}! Đang tự động nhập các playlist có sẵn...`);
        if (res?.autoImport) {
          this.views.accounts.renderSyncStatus(res.autoImport);
          this.pollAccountSyncStatus();
        }
      } catch (err) {
        this.showToast(`Lỗi kết nối: ${err.message}`);
      }
    });

    window.addEventListener('message', (event) => {
      if (event.data?.type === 'museek-spotify-connected') {
        this.refreshAll().catch(() => {});
        this.pollAccountSyncStatus();
      }
    });

    document.getElementById('btn-refresh-history')?.addEventListener('click', async () => {
      const histRes = await this.api.getHistory();
      this.state.history = histRes.items || [];
      this.views.accounts.renderHistory(this.state.history);
    });

    document.getElementById('history-list')?.addEventListener('click', async (e) => {
      const btn = e.target.closest('[data-hist-play]');
      if (!btn) return;
      const trackId = btn.dataset.histPlay;
      if (!trackId) return;
      try {
        const res = await this.api.playNow({ trackId });
        this.applyQueueAndPlay(res.queue, true);
      } catch (err) {
        this.showToast(`Không phát được bài này: ${err.message}`);
      }
    });
  }

  pollAccountSyncStatus() {
    clearInterval(this._syncPollTimer);
    let lastCompleted = -1;
    let lastTracks = -1;
    const tick = async () => {
      try {
        const res = await this.api.getAccountSyncStatus();
        const st = res.status;
        this.views.accounts.renderSyncStatus(st);
        if (st && (st.completedPlaylists !== lastCompleted || st.totalTracksImported !== lastTracks)) {
          lastCompleted = st.completedPlaylists;
          lastTracks = st.totalTracksImported;
          await this.refreshPlaylistsOnly();
          if (this.state.selectedPlaylistId) {
            await this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage });
          }
        }
        if (!st || st.state === 'completed' || st.state === 'error' || st.state === 'idle') {
          clearInterval(this._syncPollTimer);
          await this.refreshPlaylistsOnly();
          if (this.state.selectedPlaylistId) {
            await this.openPlaylist(this.state.selectedPlaylistId, { page: this.state.playlistPage });
          }
          if (st?.state === 'completed') {
            this.showToast(`Đã đồng bộ xong ${st.importedPlaylists?.length || 0} playlist (${st.totalTracksImported} bài) từ ${(st.platform || '').toUpperCase()}!`);
          } else if (st?.state === 'error') {
            const accRes = await this.api.getAccounts();
            this.state.accounts = accRes.items || [];
            this.views.accounts.renderAccounts(this.state.accounts);
            this.showToast(st.error || 'Lỗi đồng bộ playlist.');
          }
        }
      } catch {
        clearInterval(this._syncPollTimer);
      }
    };
    tick();
    this._syncPollTimer = setInterval(tick, 1200);
  }

  _bindSettingsEvents() {
    const dlgSettings = document.getElementById('dlg-settings');
    const ytRange = document.getElementById('input-yt-threshold');
    const ytLbl = document.getElementById('lbl-yt-threshold');

    ytRange?.addEventListener('input', () => {
      ytLbl.textContent = `${Math.round(Number(ytRange.value) * 100)}%`;
    });

    document.getElementById('btn-open-settings')?.addEventListener('click', () => {
      this.views.theme.syncSettingsControl();
      document.getElementById('select-shuffle-mode').value = this.state.settings.shuffle_mode || 'least_played_tier';
      const thr = Number(this.state.settings.yt_completion_threshold || 0.90);
      ytRange.value = String(thr);
      ytLbl.textContent = `${Math.round(thr * 100)}%`;
      document.getElementById('input-play-threshold').value = this.state.settings.play_count_threshold_sec || '5';
      dlgSettings.showModal();
    });

    document.getElementById('form-settings')?.addEventListener('submit', async (e) => {
      if (e.submitter?.value !== 'confirm') return;
      const theme = document.getElementById('select-theme-mode').value;
      const shuffleMode = document.getElementById('select-shuffle-mode').value;
      const ytThreshold = document.getElementById('input-yt-threshold').value;
      const playThreshold = document.getElementById('input-play-threshold').value;

      this.views.theme.applyTheme(theme);
      const res = await this.api.updateSettings({
        theme,
        shuffle_mode: shuffleMode,
        yt_completion_threshold: ytThreshold,
        play_count_threshold_sec: playThreshold
      });
      this.state.settings = res.settings;
      this.showToast('Đã lưu cài đặt hệ thống.');
    });
  }
}
