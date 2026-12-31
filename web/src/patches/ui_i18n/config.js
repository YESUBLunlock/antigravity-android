/**
 * patches/ui_i18n/config.js - configuration, guard, and 31-locale resolution.
 * Upstream Antigravity v2.43.1 ships 30 language bundles under web/i18n/*.json;
 * Arabic (ar) is added via dict-ar.js with en.json served as the base asset.
 */
'use strict';

if (window.__agUiI18n && window.__agUiI18n.__installed) {
  return;
}

var STORAGE_KEY = 'agy_ui_lang';
var SUPPORTED_MODES = {
  auto: 1,
  ar: 1, bn: 1, cs: 1, de: 1, en: 1, es: 1, 'es-419': 1, fi: 1, fil: 1, fr: 1,
  hi: 1, id: 1, it: 1, ja: 1, kk: 1, ko: 1, ms: 1, nl: 1, pl: 1, 'pt-br': 1,
  ro: 1, ru: 1, si: 1, sv: 1, th: 1, tr: 1, uk: 1, uz: 1, vi: 1, 'zh-cn': 1, 'zh-tw': 1
};

function normalizeLangCode(raw) {
  if (!raw) return 'en';
  var s = String(raw).trim().toLowerCase().replace(/_/g, '-');
  if (s.indexOf('ar') === 0) return 'ar';
  if (s === 'es-419') return 'es-419';
  if (s.indexOf('es-') === 0) return s === 'es-es' ? 'es' : 'es-419';
  if (s === 'es') return 'es';
  if (s.indexOf('pt') === 0) return 'pt-br';
  if (s.indexOf('ru') === 0) return 'ru';
  if (s.indexOf('tl') === 0) return 'fil';
  if (s.indexOf('zh') === 0) {
    if (s.indexOf('hant') !== -1 || s.indexOf('-tw') !== -1 || s.indexOf('-hk') !== -1 || s.indexOf('-mo') !== -1) {
      return 'zh-tw';
    }
    return 'zh-cn';
  }
  if (SUPPORTED_MODES[s] && s !== 'auto') return s;
  var dash = s.indexOf('-');
  if (dash > 0) {
    var base = s.slice(0, dash);
    if (SUPPORTED_MODES[base] && base !== 'auto') return base;
  }
  return 'en';
}

var BOOT_SYSTEM_LANG = (function() {
  try {
    if (window.__AG_LANG__ === 'auto' && typeof window.__AG_RESOLVED_LANG__ === 'string' && window.__AG_RESOLVED_LANG__) {
      return normalizeLangCode(window.__AG_RESOLVED_LANG__);
    }
  } catch (_) {}
  try {
    var nav0 = (navigator.languages && navigator.languages[0]) || navigator.language || '';
    if (nav0) return normalizeLangCode(nav0);
  } catch (_) {}
  return '';
})();

function detectSystemLang() {
  var navLang = '';
  try {
    var nav = (navigator.languages && navigator.languages[0]) || navigator.language || '';
    if (nav) navLang = normalizeLangCode(nav);
  } catch (_) {}
  var specificFallback = BOOT_SYSTEM_LANG || navLang;
  try {
    if (window.Android && typeof window.Android.getResolvedAppLanguage === 'function') {
      var nat = normalizeLangCode(window.Android.getResolvedAppLanguage());
      if (nat === 'es' && specificFallback === 'es-419') {
        return 'es-419';
      }
      if (nat === 'en' && specificFallback && specificFallback !== 'en') {
        return specificFallback;
      }
      if (SUPPORTED_MODES[nat] && nat !== 'auto') {
        return nat;
      }
    }
  } catch (_) {}
  return specificFallback || 'en';
}

function normalizePersistedMode(raw) {
  if (!raw) return '';
  var m = String(raw).trim().toLowerCase().replace(/_/g, '-');
  if (SUPPORTED_MODES[m]) return m;
  if (m.indexOf('zh') === 0) return normalizeLangCode(m);
  if (m.indexOf('pt') === 0) return 'pt-br';
  if (m.indexOf('tl') === 0) return 'fil';
  if (m.indexOf('es-') === 0) return m === 'es-es' ? 'es' : 'es-419';
  var dash = m.indexOf('-');
  if (dash > 0) {
    var base = m.slice(0, dash);
    if (SUPPORTED_MODES[base]) return base;
  }
  return '';
}

function readPersistedMode() {
  try {
    if (window.Android && typeof window.Android.getAppLanguage === 'function') {
      var m = normalizePersistedMode(window.Android.getAppLanguage());
      if (m) return m;
    }
  } catch (_) {}
  try {
    var wm = normalizePersistedMode(window.__AG_LANG__);
    if (wm) return wm;
  } catch (_) {}
  try {
    var ls = normalizePersistedMode(localStorage.getItem(STORAGE_KEY));
    if (ls) return ls;
  } catch (_) {}
  return 'auto';
}

function resolveActiveLang(mode) {
  var m = SUPPORTED_MODES[mode] ? mode : 'auto';
  if (m === 'auto') return detectSystemLang();
  return normalizeLangCode(m);
}

var currentMode = readPersistedMode();
var currentLang = resolveActiveLang(currentMode);
