// The official theme writes inline colors. Keep the most recent values, including
// custom themes and missing properties, rather than resetting to fixed defaults.
(function () {
  'use strict';
  var root = document.documentElement;
  var modes = ['official', 'upstream', 'repo'];
  var selected = getUiStyle();
  var saved = Object.create(null);
  var applying = false;
  var timer;
  // Dark, light
  var palette = {
    '--background': ['#12191f', '#f5f8fa'],
    '--shell': ['#10161b', '#eef3f6'],
    '--content': ['var(--background)', 'var(--background)'],
    '--foreground': ['#e1ebee', '#1b3038'],
    '--primary': ['#68d5bf', '#096f65'],
    '--primary-foreground': ['#092b29', '#ffffff'],
    '--cta': ['var(--primary)', 'var(--primary)'],
    '--cta-foreground': ['var(--primary-foreground)', 'var(--primary-foreground)'],
    '--secondary': ['#1f2a33', '#e7eff3'],
    '--secondary-foreground': ['#b9ccd3', '#46606d'],
    '--muted': ['#182229', '#edf3f6'],
    '--muted-foreground': ['#8ca1aa', '#617a85'],
    '--placeholder': ['#90a7af', '#607782'],
    '--sidebar': ['#141d24', '#edf3f6'],
    '--sidebar-secondary': ['#1b2630', '#e2ebf0'],
    '--sidebar-muted': ['#162028', '#eaf1f4'],
    '--card': ['#1a252e', '#ffffff'],
    '--card-border': ['#2a3944', '#d6e2e8'],
    '--border': ['#27353f', '#d8e3e9'],
    '--glass': ['var(--card)', 'var(--card)'],
    '--glass-border': ['var(--border)', 'var(--border)'],
    '--link': ['#6fc4b8', '#0f7166'],
    '--success': ['#53b982', '#2e8b57'],
    '--warning': ['#d9a24f', '#9a6a12'],
    '--error': ['#e36a6a', '#c84040'],
    '--code-foreground': ['#d6bd84', '#96506e'],
    '--body-background': ['var(--background)', 'var(--background)'],
    '--onyx-selected': ['var(--sidebar-secondary)', 'var(--sidebar-secondary)']
  };

  function normalizeUiStyle(value) {
    return modes.indexOf(value) >= 0 ? value : 'official';
  }

  function getUiStyle() {
    try {
      var value = window.Android && window.Android.getUiStyle();
      if (modes.indexOf(value) >= 0) return value;
    } catch (_) {}
    if (modes.indexOf(window.__AG_UI_STYLE__) >= 0) return window.__AG_UI_STYLE__;
    try { return normalizeUiStyle(window.localStorage.getItem('agy_ui_style')); }
    catch (_) { return 'official'; }
  }

  function applyUiStyle() {
    if (applying) return;
    applying = true;
    try {
      if (root.dataset.agyUiStyle !== selected) root.dataset.agyUiStyle = selected;
      var css = root.style;
      var body = document.body.classList;
      var light = body.contains('theme-light') || (!body.contains('theme-dark') && root.classList.contains('light'));
      var repo = selected === 'repo';
      Object.keys(repo ? palette : saved).forEach(function (name) {
        var value = css.getPropertyValue(name);
        var priority = css.getPropertyPriority(name);
        var prev = saved[name];
        var ours = prev && value === prev.applied && priority === 'important';
        if (repo) {
          if (!ours) prev = saved[name] = { value: value, priority: priority };
          var color = palette[name][light ? 1 : 0];
          if (!ours || value !== color) {
            css.setProperty(name, color, 'important');
            prev.applied = css.getPropertyValue(name);
          }
        } else {
          if (ours) {
            if (prev.value) css.setProperty(name, prev.value, prev.priority);
            else css.removeProperty(name);
          }
          delete saved[name];
        }
      });
    } finally { applying = false; }
  }

  // The hook runs partway through the synchronous theme function. Wait for its
  // remaining writes, but apply the selected colors before the next paint.
  window.__agApplyUiStyle = function () { Promise.resolve().then(applyUiStyle); };

  function setUiStyle(value, persist) {
    selected = normalizeUiStyle(value);
    if (persist) {
      try { if (window.Android) window.Android.setUiStyle(selected); } catch (_) {}
      try { window.localStorage.setItem('agy_ui_style', selected); } catch (_) {}
      window.__AG_UI_STYLE__ = selected;
    }
    applyUiStyle();
    renderRow();
  }

  function installCss() {
    if (document.getElementById('agy-ui-style-css')) return;
    var sheet = document.createElement('style');
    sheet.id = 'agy-ui-style-css';
    var row = 'html:is([data-agy-ui-style="official"],[data-agy-ui-style="upstream"],[data-agy-ui-style="repo"]) #agy-ui-style-row';
    var touch = 'html[data-agy-ui-style="upstream"]';
    var repo = 'html[data-agy-ui-style="repo"]';
    sheet.textContent = `
      ${row} { display:flex; flex-wrap:wrap; align-items:center; gap:12px; padding:10px 12px; color:var(--foreground); }
      ${row} > div:first-child { flex:1 1 14rem; }
      ${row} small { display:block; margin-top:3px; color:var(--secondary-foreground); line-height:1.5; }
      ${row} [role="group"] { display:flex; flex:1 1 15rem; gap:3px; padding:3px; background:var(--muted); border:1px solid var(--border); border-radius:12px; }
      ${row} button { flex:1; min-height:38px; padding:4px; border-radius:9px; color:var(--secondary-foreground); cursor:pointer; }
      ${row} button[aria-pressed="true"] { background:var(--primary); color:var(--primary-foreground); }
      ${row} button:focus-visible { outline:2px solid var(--link); outline-offset:2px; }
      ${touch} #agy-mobile-update-pill { top:calc(54px + env(safe-area-inset-top, 0px)) !important; }
      ${touch} [class~="w-[600px]"] { max-width:100% !important; }
      @supports (height:100dvh) {
        ${touch} .h-screen { height:100dvh !important; }
        ${touch} .min-h-screen { min-height:100dvh !important; }
        ${touch} [class~="max-h-[70vh]"] { max-height:70dvh !important; }
        ${touch} [class~="max-h-[80vh]"] { max-height:80dvh !important; }
        ${touch} [class~="max-h-[85vh]"] { max-height:85dvh !important; }
        ${touch} [class~="max-h-[90vh]"] { max-height:90dvh !important; }
      }
      @media (hover:none) and (pointer:coarse) {
        ${touch} .opacity-0[class*="group-hover"][class*=":opacity-100"]:not(:focus-within):not(:active) { opacity:.65 !important; }
        ${touch} button:is(.h-5.w-5,.h-6.w-6):not(.absolute,.fixed,.sticky) { position:relative; }
        ${touch} button:is(.h-5.w-5,.h-6.w-6)::after { content:""; position:absolute; inset:-6px; }
      }
      ${repo} [data-testid="conversation-list-sidebar"] { background-color:var(--sidebar); }
      ${repo} [data-testid="conversation-view"] { background-color:var(--background); }
      ${repo} .agy-lexical-composer { background-color:var(--card); border-radius:12px; box-shadow:inset 0 0 0 1px var(--card-border); }
      ${repo} [id^="agy-settings-"][id$="-section"] { background-color:var(--card); border-radius:12px; border:1px solid var(--card-border); }
      ${repo} [data-testid="model-selector-panel"], ${repo} #agy-mobile-update-pill {
        background-color:var(--card); border:1px solid var(--card-border); border-radius:14px; box-shadow:0 6px 18px rgba(0,0,0,.14) !important;
      }
    `;
    document.head.appendChild(sheet);
  }

  function renderRow() {
    var mount = document.getElementById('agy-appearance-style-anchor');
    var fallback = !mount && (document.getElementById('appearance-seasonal-touches') ||
      document.querySelector('[data-testid="seasonal-touches-setting-row"]'));
    if (fallback) mount = fallback.parentNode;
    if (!mount) return;
    var row = document.getElementById('agy-ui-style-row');
    var lang = (window.__agUiI18n?.getResolvedLang?.() || window.__AG_RESOLVED_LANG__ || navigator.language || 'en').toLowerCase();
    if (!row || row.lang !== lang) {
      if (row) row.remove();
      var copy = /^zh[-_](tw|hk|mo|hant)/.test(lang)
        ? ['介面風格', '上游調整觸控範圍，本倉庫使用藍綠配色。深淺模式另行設定。', '原版', '上游', '本倉庫']
        : /^zh/.test(lang)
          ? ['界面风格', '上游调整触控范围，本仓库使用蓝绿配色。深浅模式单独设置。', '原版', '上游', '本仓库']
          : ['Interface style', 'Upstream adjusts touch targets. This repo uses a teal palette. Light and dark modes are separate.', 'Original', 'Upstream', 'This repo'];
      row = document.createElement('div');
      row.id = 'agy-ui-style-row';
      row.lang = lang;
      row.className = 'text-sm';
      var label = document.createElement('div');
      label.textContent = copy[0];
      var note = document.createElement('small');
      note.textContent = copy[1];
      label.appendChild(note);
      var group = document.createElement('div');
      group.setAttribute('role', 'group');
      group.setAttribute('aria-label', copy[0]);
      modes.forEach(function (mode, i) {
        var button = document.createElement('button');
        button.type = 'button';
        button.textContent = copy[i + 2];
        button.dataset.agyUiStyleOption = mode;
        button.addEventListener('click', function () { setUiStyle(mode, true); });
        group.appendChild(button);
      });
      row.appendChild(label);
      row.appendChild(group);
    }
    if (row.parentNode !== mount) mount.insertBefore(row, fallback || null);
    row.querySelectorAll('[data-agy-ui-style-option]').forEach(function (btn) {
      var pressed = String(btn.dataset.agyUiStyleOption === selected);
      if (btn.getAttribute('aria-pressed') !== pressed) btn.setAttribute('aria-pressed', pressed);
    });
  }

  installCss();
  setUiStyle(selected, false);
  window.addEventListener('agy:lang-changed', renderRow);
  function scheduleRefresh() {
    if (applying || timer) return;
    timer = setTimeout(function () {
      timer = null;
      applyUiStyle();
      renderRow();
    }, 50);
  }
  var observer = new MutationObserver(scheduleRefresh);
  observer.observe(root, { attributes:true, attributeFilter:['data-agy-ui-style', 'class', 'style'] });
  observer.observe(document.body, { attributes:true, attributeFilter:['class'] });
  // React may portal the dialog outside #root. Observe nodes, not descendant attributes.
  new MutationObserver(function (changes) {
    if (timer) return;
    for (var change of changes) {
      if (change.target.id === 'agy-appearance-style-anchor' ||
          Array.prototype.some.call(change.removedNodes || [], function (node) { return node.id === 'agy-ui-style-row'; }) ||
          Array.prototype.some.call(change.addedNodes, function (node) { return node.nodeType === 1; })) {
        scheduleRefresh();
        return;
      }
    }
  }).observe(document.body, { childList:true, subtree:true });
}());
