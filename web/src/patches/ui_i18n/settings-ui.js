/**
 * patches/ui_i18n/settings-ui.js - delegates language selection to upstream
 * Antigravity v2.43.1 Settings -> Appearance (#appearance-language) and syncs
 * Android's native AppLanguageManager + DOM translation dictionaries live.
 * The duplicate #agy-settings-language-section in General is intentionally removed.
 */

function setLanguageMode(nextMode, persist) {
  var shouldPersist = persist !== false;
  var m = normalizePersistedMode(nextMode) || 'auto';

  if (shouldPersist) {
    try {
      localStorage.setItem(STORAGE_KEY, m);
    } catch (_) {}
    try {
      if (window.Android && typeof window.Android.setAppLanguage === 'function') {
        window.Android.setAppLanguage(m);
      }
    } catch (_) {}
    currentMode = m;
    window.__AG_LANG__ = m;
  }

  var nextResolved = resolveActiveLang(m);
  currentLang = nextResolved;
  window.__AG_RESOLVED_LANG__ = nextResolved;

  applyLangDocumentStyles();
  syncObserverState();

  if (typeof document !== 'undefined' && document.body && hasActiveOverlay(currentLang)) {
    translateSubtree(document.body);
  }

  try {
    if (typeof window.__agRefreshApplicationBridgeSections === 'function') {
      window.__agRefreshApplicationBridgeSections();
    }
  } catch (_) {}

  try {
    window.dispatchEvent(new CustomEvent('agy:lang-changed', {
      detail: { mode: currentMode, lang: currentLang }
    }));
  } catch (_) {}
}

function renderSettingsLanguageSection() {
  // Language selection now lives exclusively in upstream Settings -> Appearance (#appearance-language).
  if (typeof document === 'undefined') return;
  var legacy = document.getElementById('agy-settings-language-section');
  if (legacy && legacy.parentNode) {
    legacy.parentNode.removeChild(legacy);
  }
}

window.__agOnUpstreamLocaleChanged = function(upstreamLocale, upstreamPreference, persist) {
  try {
    var shouldPersist = !!persist;
    var pref = (upstreamPreference === null || upstreamPreference === undefined || upstreamPreference === '')
      ? 'auto'
      : String(upstreamPreference);
    var normPref = normalizePersistedMode(pref) || 'auto';

    if (shouldPersist) {
      try {
        localStorage.setItem(STORAGE_KEY, normPref);
      } catch (_) {}
      try {
        if (window.Android && typeof window.Android.setAppLanguage === 'function') {
          window.Android.setAppLanguage(normPref);
        }
      } catch (_) {}
      currentMode = normPref;
      window.__AG_LANG__ = normPref;
      return;
    }

    var resolved = normalizeLangCode(upstreamLocale || normPref);
    currentLang = resolved;
    window.__AG_RESOLVED_LANG__ = resolved;

    applyLangDocumentStyles();
    syncObserverState();

    if (typeof document !== 'undefined' && document.body && hasActiveOverlay(currentLang)) {
      translateSubtree(document.body);
    }

    try {
      if (typeof window.__agRefreshApplicationBridgeSections === 'function') {
        window.__agRefreshApplicationBridgeSections();
      }
    } catch (_) {}

    try {
      window.dispatchEvent(new CustomEvent('agy:lang-changed', {
        detail: { mode: currentMode, lang: currentLang, upstreamLocale: upstreamLocale || resolved }
      }));
    } catch (_) {}
  } catch (_) {}
};

function bootUiI18n() {
  applyLangDocumentStyles();
  if (typeof document === 'undefined') return;
  if (!document.body) {
    document.addEventListener('DOMContentLoaded', bootUiI18n, { once: true });
    return;
  }
  renderSettingsLanguageSection();
  syncObserverState();
  if (hasActiveOverlay(currentLang)) {
    translateSubtree(document.body);
  }
}

bootUiI18n();
