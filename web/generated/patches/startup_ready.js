(function(){
/**
 * patches/startup_ready/signal.js - shared scope, guard and ready signal.
 *
 * First fragment: if the patch already installed, exit the whole IIFE.
 */
'use strict';

if (window.__agStartupReady && window.__agStartupReady.__installed) {
  return;
}

var global = window;
var state = { signalled: false, inputSeenAt: 0, hasEverMountedRoot: false, emptyRootTimer: null };

function signal(reason) {
  if (state.signalled) return;
  state.signalled = true;
  try {
    console.log('[AGY Startup] UI Ready triggered via: ' + (reason || 'unknown'));
    if (global.Android && typeof global.Android.onUiReady === 'function') {
      global.Android.onUiReady();
    }
  } catch (e) {
    console.warn('[AGY Startup] Android.onUiReady error:', e);
  }
}

/**
 * patches/startup_ready/error-capture.js - surface startup errors to native
 * with a bounded ring buffer so long sessions never accumulate unbounded arrays.
 */
var MAX_STARTUP_ERRORS = 50;
var MAX_ERROR_LEN = 1024;
var startupErrors = [];

function recordBoundedError(raw) {
  var text = String(raw || '');
  if (text.length > MAX_ERROR_LEN) {
    text = text.slice(0, MAX_ERROR_LEN) + '\u2026';
  }
  if (startupErrors.length > 0 && startupErrors[startupErrors.length - 1] === text) {
    return text;
  }
  if (startupErrors.length >= MAX_STARTUP_ERRORS) {
    startupErrors.shift();
  }
  startupErrors.push(text);
  return text;
}

try {
  global.addEventListener('error', function (ev) {
    var msg = ev && (ev.message || (ev.error && ev.error.message)) ? (ev.message || ev.error.message) : String(ev);
    var src = ev && ev.filename ? (ev.filename + ':' + ev.lineno + ':' + ev.colno) : '';
    var full = recordBoundedError('[JS Error ' + src + '] ' + msg);
    console.error(full);
    if (!state.signalled && global.Android && typeof global.Android.onUiError === 'function') {
      global.Android.onUiError(full);
    }
  });
  global.addEventListener('unhandledrejection', function (ev) {
    var reason = ev && ev.reason ? (ev.reason.stack || ev.reason.message || String(ev.reason)) : 'unknown rejection';
    var full = recordBoundedError('[Unhandled Rejection] ' + reason);
    console.error(full);
    if (!state.signalled && global.Android && typeof global.Android.onUiError === 'function') {
      global.Android.onUiError(full);
    }
  });
} catch (e) {}

/**
 * patches/startup_ready/console-hook.js - signal on ConversationLoad completion.
 */
try {
  var origInfo = console.info ? console.info.bind(console) : null;
  if (origInfo) {
    console.info = function () {
      var msg = arguments[0];
      if (typeof msg === 'string' && msg.indexOf('[ConversationLoad]') !== -1) {
        signal('conversation-load-completed');
      }
      return origInfo.apply(console, arguments);
    };
  }
} catch (e) {}

/**
 * patches/startup_ready/detect-ui.js - has React mounted real UI content?
 */
function isUiRendered() {
  try {
    var root = global.document && global.document.getElementById('root');
    if (!root) return false;

    // 1. Has real chat message turns or conversation content rendered?
    var hasMessages = !!root.querySelector('[data-role="user"], [data-role="assistant"], [data-turn-id], .message-row, .prose, [data-message-id]');
    if (hasMessages) {
      signal('messages-rendered');
      return true;
    }

    // 2. Has the input area appeared?
    var hasInput = !!root.querySelector('textarea, [contenteditable="true"], [role="textbox"], button[type="submit"]');
    if (hasInput) {
      if (!state.inputSeenAt) {
        state.inputSeenAt = Date.now();
      }
      // If input area has been visible for > 1000ms and no conversation load was triggered, it's an empty new chat!
      if (Date.now() - state.inputSeenAt > 1000) {
        signal('new-chat-input-settled');
        return true;
      }
    }

    // 3. Has any auth, landing, onboarding or welcome content rendered?
    var hasContent = !!(root.firstElementChild || (root.children && root.children.length > 0));
    if (hasContent) {
      signal('root-has-content');
      return true;
    }
  } catch (e) {}
  return false;
}

/**
 * patches/startup_ready/arm.js - watch for the first real UI paint.
 */
function renderEmptyRootRecoveryBanner() {
  try {
    if (!global.document || global.document.getElementById('agy-empty-root-recovery')) return;
    var wrap = global.document.createElement('div');
    wrap.id = 'agy-empty-root-recovery';
    wrap.style.cssText = 'position:fixed;inset:0;z-index:2147483647;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:12px;padding:24px;background:var(--background,#101010);color:var(--foreground,#f4f4f5);font-family:system-ui,-apple-system,sans-serif;text-align:center;';
    var title = global.document.createElement('div');
    title.style.cssText = 'font-size:16px;font-weight:600;';
    title.textContent = 'The interface stopped responding';
    var sub = global.document.createElement('div');
    sub.style.cssText = 'font-size:12px;opacity:0.75;max-width:360px;';
    sub.textContent = 'Your background tasks and agent sessions are still active.';
    var btn = global.document.createElement('button');
    btn.type = 'button';
    btn.textContent = 'Reload Interface';
    btn.style.cssText = 'margin-top:6px;padding:9px 16px;border-radius:8px;border:none;background:#3b82f6;color:#fff;font-size:13px;font-weight:500;cursor:pointer;';
    btn.onclick = function () {
      try { global.location.reload(); } catch (e) {}
    };
    wrap.appendChild(title);
    wrap.appendChild(sub);
    wrap.appendChild(btn);
    (global.document.body || global.document.documentElement).appendChild(wrap);
  } catch (e) {}
}

function installPostBootEmptyRootGuard() {
  try {
    var root = global.document && global.document.getElementById('root');
    if (!root || !global.MutationObserver) return;
    if (root.childElementCount > 0) {
      state.hasEverMountedRoot = true;
    }
    var rootGuard = new MutationObserver(function () {
      if (root.childElementCount > 0) {
        state.hasEverMountedRoot = true;
        if (state.emptyRootTimer) {
          global.clearTimeout(state.emptyRootTimer);
          state.emptyRootTimer = null;
        }
        var staleBanner = global.document && global.document.getElementById('agy-empty-root-recovery');
        if (staleBanner && staleBanner.parentNode) {
          staleBanner.parentNode.removeChild(staleBanner);
        }
        return;
      }
      if (!state.signalled || !state.hasEverMountedRoot || state.emptyRootTimer) return;
      state.emptyRootTimer = global.setTimeout(function () {
        state.emptyRootTimer = null;
        if (root.childElementCount > 0) return;
        console.warn('[AGY Startup] Post-boot empty #root detected; recovering UI');
        var canAutoReload = true;
        try {
          var lastTs = parseInt(global.sessionStorage.getItem('__ag_empty_root_reload_at') || '0', 10) || 0;
          if (Date.now() - lastTs < 25000) {
            canAutoReload = false;
          } else {
            global.sessionStorage.setItem('__ag_empty_root_reload_at', String(Date.now()));
          }
        } catch (e) {}
        try {
          if (global.history && global.location && global.location.search.indexOf('settingsOpen') !== -1) {
            var u = new URL(global.location.href);
            u.searchParams.delete('settingsOpen');
            u.searchParams.delete('settingsScreen');
            global.history.replaceState(global.history.state, '', u.pathname + u.search + u.hash);
          }
        } catch (e2) {}
        if (canAutoReload) {
          try { global.location.reload(); return; } catch (e3) {}
        }
        renderEmptyRootRecoveryBanner();
      }, 1500);
    });
    rootGuard.observe(root, { childList: true });
  } catch (e) {}
}

function arm() {
  if (!global.document) {
    signal('no-document');
    return;
  }

  installPostBootEmptyRootGuard();

  if (isUiRendered()) return;

  try {
    if (global.MutationObserver) {
      var observer = new MutationObserver(function () {
        if (isUiRendered()) {
          try { observer.disconnect(); } catch (e) {}
        }
      });
      var target = global.document.getElementById('root') || global.document.body || global.document.documentElement;
      if (target) {
        observer.observe(target, { childList: true, subtree: true });
      }
    }
  } catch (e) {}

  var poller = global.setInterval(function () {
    if (isUiRendered() || state.signalled) {
      global.clearInterval(poller);
    }
  }, 40);

  // Fallback: 5.5 seconds maximum waiting time
  global.setTimeout(function () {
    global.clearInterval(poller);
    if (isUiRendered()) {
      return;
    }
    signal('fallback-timeout');
  }, 5500);
}

/**
 * patches/startup_ready/public-api.js - expose and arm on boot.
 */
if (global.document && global.document.readyState === 'loading') {
  global.document.addEventListener('DOMContentLoaded', arm, { once: true });
} else {
  arm();
}

global.__agStartupReady = {
  __installed: true,
  signal: signal,
  isReady: function () { return !!state.signalled; }
};


})();
