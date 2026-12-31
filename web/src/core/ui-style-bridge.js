// The official theme writes inline colors. Keep the most recent values, including
// custom themes and missing properties, rather than resetting to fixed defaults.
(function () {
  'use strict';
  var root = document.documentElement;
  var modes = ['official', 'upstream'];
  var selected = getUiStyle();
  var saved = Object.create(null);
  var applying = false;
  var timer;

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
      Object.keys(saved).forEach(function (name) {
        var value = css.getPropertyValue(name);
        var priority = css.getPropertyPriority(name);
        var prev = saved[name];
        var ours = prev && value === prev.applied && priority === 'important';
        if (prev && value === prev.applied && priority === 'important') {
          if (prev.value) css.setProperty(name, prev.value, prev.priority);
          else css.removeProperty(name);
        }
        delete saved[name];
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
    var row = 'html:is([data-agy-ui-style="official"],[data-agy-ui-style="upstream"]) #agy-ui-style-row';
    sheet.textContent = `
      ${row} { display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:12px; padding:10px 12px; color:var(--foreground); }
      ${row} > div:first-child { flex:1 1 14rem; }
      ${row} small { display:block; margin-top:3px; color:var(--secondary-foreground); line-height:1.5; }
      ${row} [role="group"] { display:flex; flex:0 1 19rem; gap:3px; padding:3px; background:var(--muted); border:1px solid var(--border); border-radius:12px; }
      ${row} button { flex:1; min-height:32px; padding:4px 10px; border-radius:9px; color:var(--secondary-foreground); cursor:pointer; }
      ${row} button[aria-pressed="true"] { background:var(--primary); color:var(--primary-foreground); }
      ${row} button:focus-visible { outline:2px solid var(--link); outline-offset:2px; }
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
        ? ['介面風格', '上游調整觸控範圍。深淺模式另行設定。', '原版', '上游']
        : /^zh/.test(lang)
          ? ['界面风格', '上游调整触控范围。深浅模式单独设置。', '原版', '上游']
          : ['Interface style', 'Upstream adjusts touch targets. Light and dark modes are separate.', 'Original', 'Upstream'];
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
