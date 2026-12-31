/**
 * patches/web_optimizations/terminal-extrakeys.js - Termux-style quick keys
 * toolbar mounted inside [data-agy-term-extrakeys="<terminalId>"] right below
 * xterm.js. Provides:
 *   Row 1: ESC, /, -, HOME, ↑, END, PGUP
 *   Row 2: ⇥ (TAB), CTRL, ALT, ←, ↓, →, PGDN
 *
 * Features:
 * - pointerdown/touchstart preventDefault() so the soft keyboard stays open
 * - sticky 1-shot + double-tap locked CTRL and ALT modifiers, hooked into
 *   window.__agTransformTermInput(termId, data) for soft keyboard characters
 * - press-and-hold auto-repeat (380ms delay, 65ms interval) for arrows & PGUP/PGDN
 * - toggleable via toolbar preference agy_hide_terminal_extrakeys
 */

var TERM_EXTRAKEYS_ROWS = [
  [
    { id: 'esc', label: 'ESC', seq: '\x1b', aria: 'Escape' },
    { id: 'slash', label: '/', seq: '/', aria: 'Slash' },
    { id: 'dash', label: '-', seq: '-', aria: 'Hyphen' },
    { id: 'home', label: 'HOME', seq: '\x1b[H', aria: 'Home' },
    { id: 'up', label: '\u2191', seq: '\x1b[A', repeat: true, aria: 'Up arrow' },
    { id: 'end', label: 'END', seq: '\x1b[F', aria: 'End' },
    { id: 'pgup', label: 'PGUP', seq: '\x1b[5~', repeat: true, aria: 'Page Up' }
  ],
  [
    { id: 'tab', label: '\u21e5', seq: '\t', aria: 'Tab' },
    { id: 'ctrl', label: 'CTRL', mod: 'ctrl', aria: 'Control modifier' },
    { id: 'alt', label: 'ALT', mod: 'alt', aria: 'Alt modifier' },
    { id: 'left', label: '\u2190', seq: '\x1b[D', repeat: true, aria: 'Left arrow' },
    { id: 'down', label: '\u2193', seq: '\x1b[B', repeat: true, aria: 'Down arrow' },
    { id: 'right', label: '\u2192', seq: '\x1b[C', repeat: true, aria: 'Right arrow' },
    { id: 'pgdn', label: 'PGDN', seq: '\x1b[6~', repeat: true, aria: 'Page Down' }
  ]
];

function createTermModState() {
  // 0 = off, 1 = sticky 1-shot, 2 = locked
  return { ctrl: 0, alt: 0, lastCtrlTap: 0, lastAltTap: 0 };
}

function getTermModState(stateMap, termId) {
  if (!stateMap[termId]) {
    stateMap[termId] = createTermModState();
  }
  return stateMap[termId];
}

function encodeCtrlChar(ch) {
  var code = ch.charCodeAt(0);
  if (code >= 64 && code <= 95) {
    return String.fromCharCode(code - 64);
  }
  if (code >= 97 && code <= 122) {
    return String.fromCharCode(code - 96);
  }
  if (ch === ' ') return '\x00';
  if (ch === '?') return '\x7f';
  return ch;
}

function applyModsToData(st, data, isFromBar) {
  if (!data || typeof data !== 'string') return data;
  var useCtrl = st.ctrl > 0;
  var useAlt = st.alt > 0;
  if (!useCtrl && !useAlt) return data;

  var out = data;
  if (useCtrl && out.length === 1) {
    out = encodeCtrlChar(out);
  } else if (useCtrl && isFromBar && out === '\x1b[A') {
    out = '\x1b[1;5A';
  } else if (useCtrl && isFromBar && out === '\x1b[B') {
    out = '\x1b[1;5B';
  } else if (useCtrl && isFromBar && out === '\x1b[C') {
    out = '\x1b[1;5C';
  } else if (useCtrl && isFromBar && out === '\x1b[D') {
    out = '\x1b[1;5D';
  } else if (useCtrl && isFromBar && out === '\x1b[H') {
    out = '\x1b[1;5H';
  } else if (useCtrl && isFromBar && out === '\x1b[F') {
    out = '\x1b[1;5F';
  }

  if (useAlt && out.length > 0 && out.charAt(0) !== '\x1b') {
    out = '\x1b' + out;
  }

  if (st.ctrl === 1) st.ctrl = 0;
  if (st.alt === 1) st.alt = 0;
  return out;
}

function updateModButtonsUi(mountEl, st) {
  if (!mountEl) return;
  var ctrlBtn = mountEl.querySelector('[data-agy-key="ctrl"]');
  var altBtn = mountEl.querySelector('[data-agy-key="alt"]');
  if (ctrlBtn) {
    ctrlBtn.setAttribute('data-mod-state', String(st.ctrl));
    ctrlBtn.setAttribute('aria-pressed', st.ctrl > 0 ? 'true' : 'false');
  }
  if (altBtn) {
    altBtn.setAttribute('data-mod-state', String(st.alt));
    altBtn.setAttribute('aria-pressed', st.alt > 0 ? 'true' : 'false');
  }
}

function installTerminalExtraKeys(global, doc) {
  try {
    if (!doc.getElementById('agy-term-extrakeys-style')) {
      var stEl = doc.createElement('style');
      stEl.id = 'agy-term-extrakeys-style';
      stEl.setAttribute('data-agy', 'terminal-extrakeys');
      stEl.textContent = [
        '[data-testid="terminal-active"] {',
        '  display: flex !important;',
        '  flex-direction: column !important;',
        '  min-height: 0 !important;',
        '}',
        '[data-agy-term-stage] {',
        '  flex: 1 1 0% !important;',
        '  min-height: 0 !important;',
        '  display: flex !important;',
        '  flex-direction: column !important;',
        '  position: relative !important;',
        '  overflow: hidden !important;',
        '}',
        '[data-agy-term-xterm] {',
        '  flex: 1 1 0% !important;',
        '  min-height: 0 !important;',
        '  width: 100% !important;',
        '  height: 100% !important;',
        '  position: relative !important;',
        '  touch-action: none;',
        '}',
        '[data-agy-term-xterm] .xterm,',
        '[data-agy-term-xterm] .xterm-screen {',
        '  touch-action: none;',
        '}',
        '[data-agy-term-xterm] .xterm .xterm-scrollable-element > .scrollbar.vertical {',
        '  width: 22px !important;',
        '  touch-action: none !important;',
        '  pointer-events: auto !important;',
        '}',
        '[data-agy-term-xterm] .xterm .xterm-scrollable-element > .scrollbar.vertical.invisible {',
        '  pointer-events: auto !important;',
        '}',
        '[data-agy-term-xterm] .xterm .xterm-scrollable-element > .scrollbar.vertical > .slider {',
        '  width: 8px !important;',
        '  left: auto !important;',
        '  right: 3px !important;',
        '  border-radius: 9999px !important;',
        '  touch-action: none !important;',
        '}',
        '[data-agy-term-extrakeys] {',
        '  display: flex;',
        '  flex-direction: column;',
        '  gap: 3px;',
        '  padding: 3px 4px max(3px, env(safe-area-inset-bottom, 0px)) 4px;',
        '  background: var(--background, #0d0d0f);',
        '  border-top: 1px solid var(--border, rgba(255,255,255,0.12));',
        '  user-select: none;',
        '  -webkit-user-select: none;',
        '  touch-action: manipulation;',
        '  direction: ltr;',
        '}',
        '.agy-ek-row {',
        '  display: grid;',
        '  grid-template-columns: repeat(7, minmax(0, 1fr));',
        '  gap: 3px;',
        '  width: 100%;',
        '}',
        '.agy-ek-btn {',
        '  appearance: none;',
        '  -webkit-appearance: none;',
        '  border: 1px solid transparent;',
        '  border-radius: 5px;',
        '  background: transparent;',
        '  color: var(--foreground, #e5e5e7);',
        '  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;',
        '  font-size: 11px;',
        '  font-weight: 600;',
        '  letter-spacing: 0.02em;',
        '  height: 36px;',
        '  padding: 0 2px;',
        '  display: flex;',
        '  align-items: center;',
        '  justify-content: center;',
        '  cursor: pointer;',
        '  -webkit-tap-highlight-color: transparent;',
        '}',
        '.agy-ek-btn:active {',
        '  background: rgba(128,128,128,0.28);',
        '}',
        '.agy-ek-btn[data-mod-state="1"] {',
        '  background: rgba(128,128,128,0.26);',
        '  border-color: var(--border, rgba(255,255,255,0.28));',
        '}',
        '.agy-ek-btn[data-mod-state="2"] {',
        '  background: var(--foreground, #e5e5e7);',
        '  color: var(--background, #0d0d0f);',
        '}',
        'html[data-agy-hide-term-extrakeys="1"] [data-agy-term-extrakeys] {',
        '  display: none !important;',
        '}'
      ].join('\n');
      (doc.head || doc.documentElement).appendChild(stEl);
    }

    var stateMap = Object.create(null);
    var mountByTerm = Object.create(null);

    global.__agTransformTermInput = function(termId, data) {
      if (!termId) return data;
      var st = stateMap[termId];
      if (!st || (st.ctrl === 0 && st.alt === 0)) return data;
      var next = applyModsToData(st, data, false);
      updateModButtonsUi(mountByTerm[termId], st);
      return next;
    };

    function sendToTerminal(termId, seq) {
      var reg = global.__agTermRegistry;
      var handle = reg && reg[termId];
      if (!handle || typeof handle.send !== 'function') return;
      handle.send(seq);
      if (typeof handle.focus === 'function') {
        handle.focus();
      }
    }

    function sendKeyFromBar(termId, seq) {
      // LCe's handle.send already runs __agTransformTermInput(termId, data),
      // so arrow/home/end ctrl combos are handled if needed here while single
      // chars flow through __agTransformTermInput once without double-consuming.
      var st = getTermModState(stateMap, termId);
      if (seq.length > 1 && (st.ctrl > 0 || st.alt > 0)) {
        var transformed = applyModsToData(st, seq, true);
        updateModButtonsUi(mountByTerm[termId], st);
        sendToTerminal(termId, transformed);
        return;
      }
      sendToTerminal(termId, seq);
    }

    function toggleMod(termId, mod, mountEl) {
      var st = getTermModState(stateMap, termId);
      var now = Date.now();
      var tapKey = mod === 'ctrl' ? 'lastCtrlTap' : 'lastAltTap';
      var prev = st[mod];
      if (prev === 0) {
        st[mod] = 1;
      } else if (prev === 1) {
        st[mod] = (now - st[tapKey] < 380) ? 2 : 0;
      } else {
        st[mod] = 0;
      }
      st[tapKey] = now;
      updateModButtonsUi(mountEl, st);
    }

    function findTerminalXtermHost(mountEl) {
      if (!mountEl) return null;
      var root = mountEl.closest ? mountEl.closest('[data-testid="terminal-active"]') : null;
      if (!root) {
        var cur = mountEl.parentNode;
        var depth = 0;
        while (cur && depth < 4) {
          if (cur.nodeType === 1 && cur.getAttribute && cur.getAttribute('data-testid') === 'terminal-active') {
            root = cur;
            break;
          }
          cur = cur.parentNode;
          depth++;
        }
      }
      return root && root.querySelector ? root.querySelector('[data-agy-term-xterm]') : null;
    }

    function getRowHeightPx(term, hostEl) {
      var h = 0;
      try {
        h = term && term._core && term._core._renderService && term._core._renderService.dimensions
          && term._core._renderService.dimensions.css && term._core._renderService.dimensions.css.cell
          ? Number(term._core._renderService.dimensions.css.cell.height) : 0;
      } catch (e) {}
      if (!(h > 0)) {
        try {
          if (term && term.rows > 0 && hostEl && hostEl.clientHeight > 0) {
            h = hostEl.clientHeight / term.rows;
          }
        } catch (e2) {}
      }
      if (!(h > 0)) h = 18;
      if (h < 10) return 10;
      if (h > 48) return 48;
      return h;
    }

    function shouldBypassTouchScroll(term) {
      try {
        return !!(term && term.modes && term.modes.mouseTrackingMode && term.modes.mouseTrackingMode !== 'none');
      } catch (e) {
        return false;
      }
    }

    function scrollByScrollbarClientY(term, trackEl, clientY) {
      if (!term || !trackEl || typeof term.scrollToLine !== 'function') return;
      var rect = trackEl.getBoundingClientRect ? trackEl.getBoundingClientRect() : null;
      if (!rect) return;
      var ratio = (clientY - rect.top) / Math.max(1, rect.height);
      if (ratio < 0) ratio = 0;
      if (ratio > 1) ratio = 1;
      var baseY = 0;
      try {
        baseY = (term.buffer && term.buffer.active && typeof term.buffer.active.baseY === 'number')
          ? term.buffer.active.baseY : 0;
      } catch (e) {}
      term.scrollToLine(Math.round(ratio * baseY));
    }

    function attachTouchScroll(mountEl, termId) {
      var xtermHost = findTerminalXtermHost(mountEl);
      if (!xtermHost) return;
      if (xtermHost.__agyTouchScrollState) {
        xtermHost.__agyTouchScrollState.termId = termId;
        xtermHost.setAttribute('data-agy-touch-scroll-bound', termId);
        return;
      }

      var state = {
        termId: termId,
        active: false,
        dragging: false,
        onScrollbar: false,
        trackEl: null,
        startX: 0,
        startY: 0,
        lastY: 0,
        lastTs: 0,
        accumPx: 0,
        velocity: 0,
        momentumRaf: 0,
        momentumTimer: 0
      };
      xtermHost.__agyTouchScrollState = state;
      xtermHost.setAttribute('data-agy-touch-scroll-bound', termId);

      var rafFn = global.requestAnimationFrame || function(fn) { return setTimeout(fn, 16); };
      var cancelRafFn = global.cancelAnimationFrame || function(id) { clearTimeout(id); };

      function getTerm() {
        var reg = global.__agTermRegistry;
        var handle = reg && reg[state.termId];
        return handle && typeof handle.getXterm === 'function' ? handle.getXterm() : null;
      }

      function stopMomentum() {
        if (state.momentumRaf) {
          cancelRafFn(state.momentumRaf);
          state.momentumRaf = 0;
        }
        if (state.momentumTimer) {
          clearTimeout(state.momentumTimer);
          state.momentumTimer = 0;
        }
      }

      function flushAccumLines(term) {
        if (!term || typeof term.scrollLines !== 'function') return;
        var rowH = getRowHeightPx(term, xtermHost);
        var lines = state.accumPx >= 0
          ? Math.floor(state.accumPx / rowH)
          : Math.ceil(state.accumPx / rowH);
        if (lines !== 0) {
          term.scrollLines(lines);
          state.accumPx -= lines * rowH;
        }
      }

      function startMomentum() {
        stopMomentum();
        var v = state.velocity;
        if (v > 4.5) v = 4.5;
        if (v < -4.5) v = -4.5;
        if (Math.abs(v) <= 0.18) return;
        var prevTs = Date.now();
        var step = function() {
          state.momentumRaf = 0;
          if (xtermHost.isConnected === false) return;
          var term = getTerm();
          if (!term || shouldBypassTouchScroll(term)) return;
          var now = Date.now();
          var dt = Math.min(48, Math.max(8, now - prevTs));
          prevTs = now;
          state.accumPx += v * dt;
          flushAccumLines(term);
          v *= Math.pow(0.92, dt / 16);
          if (Math.abs(v) >= 0.04) {
            state.momentumRaf = rafFn(step);
          }
        };
        state.momentumRaf = rafFn(step);
      }

      function resetTouch() {
        state.active = false;
        state.dragging = false;
        state.onScrollbar = false;
        state.trackEl = null;
        state.accumPx = 0;
      }

      xtermHost.addEventListener('touchstart', function(ev) {
        stopMomentum();
        if (!ev || !ev.touches || ev.touches.length !== 1) {
          resetTouch();
          return;
        }
        var t = ev.touches[0];
        var term = getTerm();
        if (!term) {
          resetTouch();
          return;
        }
        var trackEl = (ev.target && ev.target.closest) ? ev.target.closest('.scrollbar.vertical') : null;
        state.active = true;
        state.dragging = false;
        state.onScrollbar = !!trackEl;
        state.trackEl = trackEl;
        state.startX = t.clientX;
        state.startY = t.clientY;
        state.lastY = t.clientY;
        state.lastTs = Date.now();
        state.accumPx = 0;
        state.velocity = 0;
        if (trackEl) {
          scrollByScrollbarClientY(term, trackEl, t.clientY);
          if (ev.cancelable) ev.preventDefault();
        }
      }, { passive: false });

      xtermHost.addEventListener('touchmove', function(ev) {
        if (!state.active || !ev || !ev.touches || ev.touches.length !== 1) {
          resetTouch();
          return;
        }
        var term = getTerm();
        if (!term) {
          resetTouch();
          return;
        }
        var t = ev.touches[0];
        if (state.onScrollbar && state.trackEl) {
          scrollByScrollbarClientY(term, state.trackEl, t.clientY);
          if (ev.cancelable) ev.preventDefault();
          return;
        }
        if (shouldBypassTouchScroll(term)) {
          return;
        }
        var now = Date.now();
        if (!state.dragging) {
          var dx = Math.abs(t.clientX - state.startX);
          var dy = Math.abs(t.clientY - state.startY);
          if (dy >= 8 && dy > dx) {
            state.dragging = true;
            state.lastY = state.startY;
            state.lastTs = now;
            state.accumPx = 0;
            state.velocity = 0;
          } else {
            return;
          }
        }
        if (ev.cancelable) ev.preventDefault();
        var deltaY = state.lastY - t.clientY;
        var dt = Math.max(1, now - state.lastTs);
        state.lastY = t.clientY;
        state.lastTs = now;
        state.accumPx += deltaY;
        flushAccumLines(term);
        var instV = deltaY / dt;
        state.velocity = state.velocity * 0.4 + instV * 0.6;
      }, { passive: false });

      function onTouchEnd() {
        var shouldCoast = state.dragging && !state.onScrollbar;
        resetTouch();
        if (shouldCoast) {
          startMomentum();
        }
      }

      xtermHost.addEventListener('touchend', onTouchEnd, { passive: true });
      xtermHost.addEventListener('touchcancel', function() {
        stopMomentum();
        resetTouch();
      }, { passive: true });
    }

    function populateMount(mountEl) {
      var termId = mountEl.getAttribute('data-agy-term-extrakeys') || '';
      if (!termId) return;
      mountByTerm[termId] = mountEl;
      if (mountEl.getAttribute('data-agy-ek-ready') === termId && mountEl.firstChild) {
        updateModButtonsUi(mountEl, getTermModState(stateMap, termId));
        attachTouchScroll(mountEl, termId);
        return;
      }
      mountEl.setAttribute('data-agy-ek-ready', termId);
      mountEl.setAttribute('data-no-i18n', '1');
      while (mountEl.firstChild) mountEl.removeChild(mountEl.firstChild);

      var st = getTermModState(stateMap, termId);

      for (var r = 0; r < TERM_EXTRAKEYS_ROWS.length; r++) {
        var rowDef = TERM_EXTRAKEYS_ROWS[r];
        var rowEl = doc.createElement('div');
        rowEl.className = 'agy-ek-row';

        for (var c = 0; c < rowDef.length; c++) {
          (function(keyDef) {
            var btn = doc.createElement('button');
            btn.type = 'button';
            btn.className = 'agy-ek-btn';
            btn.textContent = keyDef.label;
            btn.setAttribute('data-agy-key', keyDef.id);
            btn.setAttribute('aria-label', keyDef.aria || keyDef.label);
            btn.setAttribute('tabindex', '-1');
            if (keyDef.mod) {
              btn.setAttribute('data-mod-state', String(st[keyDef.mod]));
              btn.setAttribute('aria-pressed', st[keyDef.mod] > 0 ? 'true' : 'false');
            }

            var delayTimer = null;
            var repeatTimer = null;

            function stopRepeat() {
              if (delayTimer) {
                clearTimeout(delayTimer);
                delayTimer = null;
              }
              if (repeatTimer) {
                clearInterval(repeatTimer);
                repeatTimer = null;
              }
            }

            function triggerPress(ev) {
              if (ev && ev.cancelable) ev.preventDefault();
              if (ev) ev.stopPropagation();
              stopRepeat();
              if (keyDef.mod) {
                toggleMod(termId, keyDef.mod, mountEl);
                return;
              }
              sendKeyFromBar(termId, keyDef.seq);
              if (keyDef.repeat) {
                delayTimer = setTimeout(function() {
                  repeatTimer = setInterval(function() {
                    if (!mountEl.isConnected) {
                      stopRepeat();
                      return;
                    }
                    sendKeyFromBar(termId, keyDef.seq);
                  }, 65);
                }, 380);
              }
            }

            btn.addEventListener('pointerdown', triggerPress);
            btn.addEventListener('pointerup', stopRepeat);
            btn.addEventListener('pointercancel', stopRepeat);
            btn.addEventListener('pointerleave', stopRepeat);
            btn.addEventListener('mousedown', function(ev) {
              if (ev && ev.cancelable) ev.preventDefault();
            });
            btn.addEventListener('touchstart', function(ev) {
              if (ev && ev.cancelable) ev.preventDefault();
            }, { passive: false });
            btn.addEventListener('click', function(ev) {
              if (ev && ev.cancelable) ev.preventDefault();
              if (ev) ev.stopPropagation();
            });

            rowEl.appendChild(btn);
          })(rowDef[c]);
        }

        mountEl.appendChild(rowEl);
      }
      attachTouchScroll(mountEl, termId);
    }

    function scanMounts() {
      var nodes = doc.querySelectorAll('[data-agy-term-extrakeys]');
      for (var i = 0; i < nodes.length; i++) {
        populateMount(nodes[i]);
      }
    }

    if (doc.body) {
      scanMounts();
    } else {
      doc.addEventListener('DOMContentLoaded', scanMounts, { once: true });
    }

    function isInsideStreamingContent(node) {
      var cur = node && node.nodeType === 3 ? node.parentNode : node;
      var depth = 0;
      while (cur && cur !== doc.body && depth < 8) {
        if (cur.nodeType === 1) {
          var tid = cur.getAttribute ? cur.getAttribute('data-testid') : '';
          if (tid === 'assistant-message' || tid === 'user-message' || tid === 'live-user-turn') {
            return true;
          }
          var cls = cur.className;
          if (typeof cls === 'string' && cls && (
            cls.indexOf('prose') !== -1 ||
            cls.indexOf('xterm') !== -1 ||
            cls.indexOf('monaco-editor') !== -1 ||
            cls.indexOf('cm-editor') !== -1
          )) {
            return true;
          }
        }
        cur = cur.parentNode;
        depth++;
      }
      return false;
    }

    if (typeof MutationObserver !== 'undefined') {
      // Trailing debounce: DOM mutates constantly while a reply streams.
      // Match touch_model_menu's 180 ms coalescing instead of scanning on rAF.
      var EK_SCAN_DEBOUNCE_MS = 180;
      var obsTimer = 0;
      var obs = new MutationObserver(function(mutations) {
        if (obsTimer) return;
        var hasRelevant = false;
        if (!mutations || mutations.length === 0) {
          hasRelevant = true;
        } else {
          for (var i = 0; i < mutations.length; i++) {
            var m = mutations[i];
            if (!m || !isInsideStreamingContent(m.target)) {
              hasRelevant = true;
              break;
            }
          }
        }
        if (!hasRelevant) return;
        obsTimer = setTimeout(function() {
          obsTimer = 0;
          scanMounts();
        }, EK_SCAN_DEBOUNCE_MS);
      });
      var startObs = function() {
        if (doc.body) {
          obs.observe(doc.body, { childList: true, subtree: true });
        }
      };
      if (doc.body) startObs();
      else doc.addEventListener('DOMContentLoaded', startObs, { once: true });
    }
  } catch (e) {}
}
