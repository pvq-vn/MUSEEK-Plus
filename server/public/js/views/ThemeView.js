export class ThemeView {
  constructor() {
    this.metaEl = document.querySelector('meta[name="color-scheme"]');
    this.toggleBtn = document.getElementById('btn-theme-toggle');
    this.settingsSelect = document.getElementById('select-theme-mode');
    this.mql = window.matchMedia('(prefers-color-scheme: dark)');
  }

  getSystemPreference() {
    return this.mql.matches ? 'dark' : 'light';
  }

  getStoredTheme() {
    try {
      const v = localStorage.getItem('color-scheme');
      return (v === 'light' || v === 'dark') ? v : null;
    } catch {
      return null;
    }
  }

  getEffectiveTheme() {
    return this.getStoredTheme() || this.getSystemPreference();
  }

  applyTheme(mode) {
    // mode: 'system' | 'light' | 'dark'
    try {
      if (mode === 'light' || mode === 'dark') {
        localStorage.setItem('color-scheme', mode);
        this.metaEl.content = mode;
      } else {
        localStorage.removeItem('color-scheme');
        this.metaEl.content = 'light dark';
      }
    } catch {
      this.metaEl.content = (mode === 'light' || mode === 'dark') ? mode : 'light dark';
    }
    this.syncSettingsControl();
  }

  toggleTwoState() {
    const currentRendered = this.getEffectiveTheme();
    const target = currentRendered === 'dark' ? 'light' : 'dark';
    const systemPref = this.getSystemPreference();

    // Per dark-mode-toggle guidance: if target matches current system pref, remove override
    if (target === systemPref) {
      this.applyTheme('system');
    } else {
      this.applyTheme(target);
    }
    return this.getStoredTheme() || 'system';
  }

  syncSettingsControl() {
    if (!this.settingsSelect) return;
    const stored = this.getStoredTheme();
    this.settingsSelect.value = stored || 'system';
  }

  bind(onThemeChanged) {
    this.syncSettingsControl();

    this.toggleBtn?.addEventListener('click', () => {
      const nextMode = this.toggleTwoState();
      onThemeChanged?.(nextMode);
    });

    window.addEventListener('storage', (event) => {
      if (event.key === 'color-scheme') {
        const val = (event.newValue === 'light' || event.newValue === 'dark') ? event.newValue : 'light dark';
        this.metaEl.content = val;
        this.syncSettingsControl();
      }
    });

    // Never clear stored override inside matchMedia change; only update settings label if needed
    this.mql.addEventListener('change', () => {
      this.syncSettingsControl();
    });
  }
}
