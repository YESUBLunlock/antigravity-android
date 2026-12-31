/**
 * patches/web_optimizations/toolbar-prefs.js - Persisted chat input toolbar
 * and terminal extra-keys visibility preferences. Applied before main.js mounts
 * so hidden controls never flash.
 */
var TOOLBAR_PREF_KEYS = {
  hidePermissions: 'agy_hide_permissions_selector',
  hideVoice: 'agy_hide_voice_button',
  hideTerminalExtraKeys: 'agy_hide_terminal_extrakeys'
};

function readToolbarBool(storageKey) {
  try {
    return window.localStorage && window.localStorage.getItem(storageKey) === '1';
  } catch (e) {
    return false;
  }
}

function writeToolbarBool(storageKey, val) {
  try {
    if (window.localStorage) {
      if (val) {
        window.localStorage.setItem(storageKey, '1');
      } else {
        window.localStorage.removeItem(storageKey);
      }
    }
  } catch (e) {}
}

function applyToolbarPrefAttrs(doc) {
  var root = doc && doc.documentElement;
  if (!root) return;
  var hidePerm = readToolbarBool(TOOLBAR_PREF_KEYS.hidePermissions);
  var hideVoice = readToolbarBool(TOOLBAR_PREF_KEYS.hideVoice);
  var hideEk = readToolbarBool(TOOLBAR_PREF_KEYS.hideTerminalExtraKeys);

  if (hidePerm) {
    root.setAttribute('data-agy-hide-permissions', '1');
  } else {
    root.removeAttribute('data-agy-hide-permissions');
  }
  if (hideVoice) {
    root.setAttribute('data-agy-hide-voice', '1');
  } else {
    root.removeAttribute('data-agy-hide-voice');
  }
  if (hideEk) {
    root.setAttribute('data-agy-hide-term-extrakeys', '1');
  } else {
    root.removeAttribute('data-agy-hide-term-extrakeys');
  }
}

function installToolbarPrefs(global, doc) {
  try {
    if (!doc.getElementById('agy-toolbar-prefs-style')) {
      var st = doc.createElement('style');
      st.id = 'agy-toolbar-prefs-style';
      st.setAttribute('data-agy', 'toolbar-prefs');
      // Keep the :has() wrapper rule separate so older WebViews that do not
      // support :has() still enforce the direct [data-testid] rules.
      st.textContent = [
        'html[data-agy-hide-permissions="1"] [data-testid="permissions-selector-trigger"] { display: none !important; }',
        'html[data-agy-hide-voice="1"] [data-testid="voice-live-pill"] { display: none !important; }',
        'html[data-agy-hide-voice="1"] span:has(> [data-testid="voice-live-pill"]) { display: none !important; }',
        'html[data-agy-hide-term-extrakeys="1"] [data-agy-term-extrakeys] { display: none !important; }'
      ].join('\n');
      (doc.head || doc.documentElement).appendChild(st);
    }
    applyToolbarPrefAttrs(doc);
    global.__agToolbarPrefs = {
      get: function() {
        return {
          hidePermissions: readToolbarBool(TOOLBAR_PREF_KEYS.hidePermissions),
          hideVoice: readToolbarBool(TOOLBAR_PREF_KEYS.hideVoice),
          hideTerminalExtraKeys: readToolbarBool(TOOLBAR_PREF_KEYS.hideTerminalExtraKeys)
        };
      },
      set: function(key, hidden) {
        var storageKey = TOOLBAR_PREF_KEYS[key];
        if (!storageKey) return;
        writeToolbarBool(storageKey, !!hidden);
        applyToolbarPrefAttrs(doc);
        try {
          global.dispatchEvent(new CustomEvent('agy:toolbar-prefs-changed', {
            detail: global.__agToolbarPrefs.get()
          }));
        } catch (e) {}
      }
    };
  } catch (e) {}
}
