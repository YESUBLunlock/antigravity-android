(function(){
/**
 * patches/touch_model_menu/config.js - config, guard and bundle scope.
 *
 * First fragment: if the patch already installed, exit the whole IIFE.
 */
'use strict';

if (window.__agTouchModelMenu && window.__agTouchModelMenu.__installed) {
  return;
}

var CONFIG = {
  // selectors
  trigger: '[data-testid="model-selector-trigger"]',
  panel: '[data-testid="model-selector-panel"]',
  effortGroup: '[data-testid="model-selector-effort-group"],[data-testid="model-selector-effort-group-row"],[data-testid="model-selector-orchestrator"],[data-testid="orchestrator-picker-row"][data-model-base]',
  effortOption: '[data-testid="model-selector-effort-option"],[data-testid="orchestrator-picker-effort"]',
  modelItem: '[data-testid="model-selector-item"]',
  menuItemRole: '[role="menuitem"]',
  // observer root (Base UI portals menu popups under document.body outside #root)
  root: 'body',
  // behaviour
  fallbackDelayMs: 60,
  retryDelayMs: 220,
  reopenGuardMs: 140
};

/**
 * patches/touch_model_menu/state.js - mutable patch state.
 */
var state = {
  installed: false,
  hasTouch: false,
  rows: 0,
  groups: 0,
  lastRow: null,
  lastOpenAt: 0,
  opens: 0,
  observer: null,
  scanTimer: 0
};

/**
 * patches/touch_model_menu/detect.js - input and submenu detection.
 */
function detectTouch() {
  try {
    if (navigator.maxTouchPoints > 0) return true;
    if ('ontouchstart' in window) return true;
    if (window.matchMedia && window.matchMedia('(pointer: coarse)').matches) return true;
    if (window.matchMedia && window.matchMedia('(any-pointer: coarse)').matches) return true;
  } catch (_) { /* ignore */ }
  return false;
}

function optionsOpen() {
  try {
    return document.querySelectorAll(CONFIG.effortOption).length > 0;
  } catch (_) {
    return false;
  }
}

function rowSubmenuOpen(row) {
  if (!row) return optionsOpen();
  try {
    if (row.getAttribute('aria-expanded') === 'true') return true;
    if (row.hasAttribute('data-popup-open')) return true;
    var ctrl = row.getAttribute('aria-controls');
    if (ctrl && document.getElementById(ctrl)) return true;
  } catch (_) {}
  return false;
}

function focusQuietly(el) {
  try { el.focus({ preventScroll: true }); } catch (_) {}
}

/**
 * patches/touch_model_menu/synth.js - synthetic pointer/mouse/key sequences.
 */
function dispatchPointerSequence(el) {
  var rect;
  try { rect = el.getBoundingClientRect(); } catch (_) { rect = null; }
  var cx = rect ? rect.left + rect.width / 2 : 0;
  var cy = rect ? rect.top + rect.height / 2 : 0;

  var hoverMouseInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, button: 0, buttons: 0
  };
  var touchDownInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, pointerId: 1, pointerType: 'touch',
    isPrimary: true, button: 0, buttons: 1
  };
  var mouseDownInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, button: 0, buttons: 1
  };
  var touchUpInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, pointerId: 1, pointerType: 'touch',
    isPrimary: true, button: 0, buttons: 0
  };

  function fire(make) {
    try {
      var ev = make();
      ev.__agTouchSynthetic = true;
      el.dispatchEvent(ev);
    } catch (_) { /* PointerEvent may be unavailable */ }
  }

  // Highlight the row in Base UI's parent menu (sets activeIndex)
  fire(function () { return new MouseEvent('mouseover', hoverMouseInit); });
  fire(function () { return new MouseEvent('mouseenter', hoverMouseInit); });
  fire(function () { return new MouseEvent('mousemove', hoverMouseInit); });
  // Open and pin the submenu via Base UI's touch press handler (without firing click/onDesktopClick)
  fire(function () { return new PointerEvent('pointerdown', touchDownInit); });
  fire(function () { return new MouseEvent('mousedown', mouseDownInit); });
  fire(function () { return new PointerEvent('pointerup', touchUpInit); });
}

function arrowRight(el) {
  try {
    var ev = new KeyboardEvent('keydown', {
      key: 'ArrowRight', code: 'ArrowRight', keyCode: 39, which: 39,
      bubbles: true, cancelable: true, composed: true
    });
    ev.__agTouchSynthetic = true;
    el.dispatchEvent(ev);
  } catch (_) {}
}

/**
 * patches/touch_model_menu/open.js - open the effort submenu on tap.
 */
function openSubmenu(row) {
  if (!row) return;
  if (row.hasAttribute('disabled') || row.getAttribute('aria-disabled') === 'true') return;
  var now = Date.now();
  if (state.lastRow === row && now - state.lastOpenAt < CONFIG.reopenGuardMs) return;
  state.lastRow = row;
  state.lastOpenAt = now;
  state.opens++;

  focusQuietly(row);
  if (!rowSubmenuOpen(row)) {
    dispatchPointerSequence(row);
  }

  // Fallback: ArrowRight opens a focused Base UI submenu trigger.
  setTimeout(function () {
    if (row.isConnected && !rowSubmenuOpen(row)) {
      focusQuietly(row);
      arrowRight(row);
    }
  }, CONFIG.fallbackDelayMs);
  setTimeout(function () {
    if (row.isConnected && !rowSubmenuOpen(row)) {
      focusQuietly(row);
      arrowRight(row);
    }
  }, CONFIG.retryDelayMs);
}

/**
 * patches/touch_model_menu/register.js - capture-phase row handlers.
 */
function makeHandler(row) {
  return function (event) {
    if (event.__agTouchSynthetic) return;
    if (typeof event.button === 'number' && event.button !== 0) return;
    if (row.hasAttribute('disabled') || row.getAttribute('aria-disabled') === 'true') return;
    // Cancel the select-default in the capture phase, before React sees it.
    event.preventDefault();
    event.stopPropagation();
    event.stopImmediatePropagation();
    openSubmenu(row);
  };
}

function registerRow(row) {
  if (!row || row.__agTouchManaged) return false;
  row.__agTouchManaged = true;
  var handler = makeHandler(row);
  row.addEventListener('pointerdown', handler, true);
  row.addEventListener('mousedown', handler, true);
  row.addEventListener('click', handler, true);
  state.rows++;
  return true;
}

/**
 * patches/touch_model_menu/scan.js - debounced DOM scan for effort groups.
 */

// Trailing debounce: DOM mutates constantly while a reply streams. A rAF scan
// would run at screen refresh (60-120 Hz); coalesce to one pass.
var SCAN_DEBOUNCE_MS = 180;

function scan() {
  var groups = [];
  try {
    groups = document.querySelectorAll(CONFIG.effortGroup);
  } catch (_) {
    groups = [];
  }
  state.groups = groups.length;
  for (var i = 0; i < groups.length; i++) {
    var group = groups[i];
    var row = group.closest ? group.closest(CONFIG.menuItemRole) : null;
    if (row) registerRow(row);
  }
}

function scheduleScan() {
  if (state.scanTimer) return;
  state.scanTimer = setTimeout(function () {
    state.scanTimer = 0;
    scan();
  }, SCAN_DEBOUNCE_MS);
}

/**
 * patches/touch_model_menu/install.js - arm the observer on touch devices.
 */
function onDelegatedCapture(event) {
  if (!event || event.__agTouchSynthetic) return;
  if (typeof event.button === 'number' && event.button !== 0) return;
  var target = event.target;
  if (!target || typeof target.closest !== 'function') return;
  var group = target.closest(CONFIG.effortGroup);
  if (!group || typeof group.closest !== 'function') return;
  var row = group.closest(CONFIG.menuItemRole);
  if (!row || row.__agTouchManaged) return;
  registerRow(row);
  if (row.hasAttribute('disabled') || row.getAttribute('aria-disabled') === 'true') return;
  event.preventDefault();
  event.stopPropagation();
  event.stopImmediatePropagation();
  openSubmenu(row);
}

function install() {
  if (state.installed) return;
  state.hasTouch = detectTouch();
  state.installed = true;

  if (!state.hasTouch) {
    console.log('[agTouchModelMenu] no touch input detected; patch is a no-op.');
    return;
  }

  document.addEventListener('pointerdown', onDelegatedCapture, true);
  document.addEventListener('mousedown', onDelegatedCapture, true);
  document.addEventListener('click', onDelegatedCapture, true);

  scan();

  var root = document.body || document.querySelector(CONFIG.root) || document.documentElement;
  if (window.MutationObserver && root) {
    state.observer = new MutationObserver(scheduleScan);
    state.observer.observe(root, { childList: true, subtree: true });
  }
  console.log('[agTouchModelMenu] active (rows=' + state.rows + ').');
}

/**
 * patches/touch_model_menu/public-api.js - expose probe and start.
 */
window.__agTouchModelMenu = {
  __installed: true,
  config: CONFIG,
  probe: function () {
    var groups = 0;
    var options = 0;
    try { groups = document.querySelectorAll(CONFIG.effortGroup).length; } catch (_) {}
    try { options = document.querySelectorAll(CONFIG.effortOption).length; } catch (_) {}
    return {
      installed: state.installed,
      hasTouch: state.hasTouch,
      rows: state.rows,
      groups: groups,
      options: options,
      submenuOpen: options > 0,
      opens: state.opens
    };
  }
};

if (document.readyState === 'loading') {
  document.addEventListener('DOMContentLoaded', install);
} else {
  install();
}


})();
