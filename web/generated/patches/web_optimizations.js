(function(){
/**
 * patches/web_optimizations/taps.js - kill the 300ms double-tap delay.
 */
'use strict';

function installTaps(doc) {
  try {
    var style = doc.createElement('style');
    style.setAttribute('data-agy', 'web-optimizations');
    style.textContent =
      'button,a,[role="button"],input,select,textarea{touch-action:manipulation;}';
    (doc.head || doc.documentElement).appendChild(style);
  } catch (e) {}
}

/**
 * patches/web_optimizations/viewport.js - keep --agy-vvh honest while the
 * soft keyboard opens.
 */
function installViewport(global, doc) {
  try {
    if (global.visualViewport) {
      global.visualViewport.addEventListener('resize', function () {
        var vv = global.visualViewport;
        if (vv && vv.height && doc.documentElement) {
          doc.documentElement.style.setProperty(
            '--agy-vvh', Math.round(vv.height) + 'px');
        }
      }, { passive: true });
    }
  } catch (e) {}
}

/**
 * patches/web_optimizations/gpu.js - GPU-accelerate scroll/animation surfaces
 * and isolate layout for lists.
 */
function installGpu(doc) {
  try {
    if (!doc.querySelector('style[data-agy="gpu-acceleration"]')) {
      var gpu = doc.createElement('style');
      gpu.setAttribute('data-agy', 'gpu-acceleration');
      // Promote ONLY the real scroll containers. Never inline <code>/<pre>:
      // per-element layers explode on Mali and saturate RenderThread.
      gpu.textContent =
        'main, [data-testid="chat-container"], .scrollable {' +
        ' transform: translateZ(0);' +
        ' -webkit-overflow-scrolling: touch; }' +
        '[role="listitem"], .message-row, .artifact-viewer {' +
        ' contain: layout style; }' +
        '*{ -webkit-tap-highlight-color: transparent; }';
      (doc.head || doc.documentElement).appendChild(gpu);
    }
  } catch (e) {}
}

/**
 * patches/web_optimizations/toolbar-prefs.js - Persisted chat input toolbar
 * visibility preferences (hide permissions preset selector / hide Voice mode
 * button). Applied before main.js mounts so hidden controls never flash.
 */
var TOOLBAR_PREF_KEYS = {
  hidePermissions: 'agy_hide_permissions_selector',
  hideVoice: 'agy_hide_voice_button'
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
        'html[data-agy-hide-voice="1"] span:has(> [data-testid="voice-live-pill"]) { display: none !important; }'
      ].join('\n');
      (doc.head || doc.documentElement).appendChild(st);
    }
    applyToolbarPrefAttrs(doc);
    global.__agToolbarPrefs = {
      get: function() {
        return {
          hidePermissions: readToolbarBool(TOOLBAR_PREF_KEYS.hidePermissions),
          hideVoice: readToolbarBool(TOOLBAR_PREF_KEYS.hideVoice)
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

/**
 * patches/web_optimizations/public-api.js - install and expose.
 */
var global = window;

if (global.__AG_WEB_OPTIMIZATIONS__) return;
global.__AG_WEB_OPTIMIZATIONS__ = true;

var doc = global.document;
if (!doc) return;

installTaps(doc);
installViewport(global, doc);
installGpu(doc);
installToolbarPrefs(global, doc);

global.__agWebOptimizations = { installed: true };


})();
