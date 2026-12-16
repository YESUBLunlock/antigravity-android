(function(){
/**
 * patches/desktop_mode/desktop_mode.js - Injects a resilient Desktop Mode toggle
 * into the core 2.41.1 Settings -> Appearance screen without patching main.js.
 */
'use strict';

if (window.__AG_DESKTOP_MODE_SHIM__) {
  return;
}
window.__AG_DESKTOP_MODE_SHIM__ = true;

var doc = window.document;
if (!doc) return;

function isDesktop() {
  try {
    if (window.Android && typeof window.Android.isDesktopMode === 'function') {
      return !!window.Android.isDesktopMode();
    }
    return window.localStorage && window.localStorage.getItem('ag_desktop_mode') === 'true';
  } catch (e) {
    return false;
  }
}

function setDesktop(enabled) {
  try {
    if (window.localStorage) {
      window.localStorage.setItem('ag_desktop_mode', String(!!enabled));
    }
  } catch (e) {}
  try {
    if (window.Android && typeof window.Android.setDesktopMode === 'function') {
      window.Android.setDesktopMode(!!enabled);
    }
  } catch (e) {}
}

function createToggleRow() {
  var enabled = isDesktop();
  var row = doc.createElement('div');
  row.setAttribute('data-agy-desktop-mode', '1');
  row.style.cssText =
    'display:flex;align-items:center;justify-content:space-between;gap:16px;' +
    'padding:14px 16px;margin-top:16px;border-radius:10px;' +
    'border:1px solid var(--border, rgba(128,128,128,0.25));' +
    'background:var(--card, rgba(128,128,128,0.06));';

  var textWrap = doc.createElement('div');
  textWrap.style.cssText = 'display:flex;flex-direction:column;gap:2px;min-width:0;';

  var lang = '';
  try { lang = String(window.__AG_RESOLVED_LANG__ || '').toLowerCase(); } catch (e) {}
  var isZhCn = lang.indexOf('zh-cn') === 0 || lang === 'zh';
  var isZhTw = lang.indexOf('zh-tw') === 0 || lang.indexOf('zh-hk') === 0;

  var title = doc.createElement('div');
  title.textContent = isZhCn ? '桌面模式' : (isZhTw ? '桌面模式' : 'Desktop Mode');
  title.style.cssText = 'font-size:14px;font-weight:500;color:var(--foreground, inherit);';

  var desc = doc.createElement('div');
  desc.textContent = isZhCn
    ? '使用桌面端视口与 User-Agent 显示工作区'
    : (isZhTw ? '使用桌面端檢視區與 User-Agent 顯示工作區' : 'Use desktop viewport and user agent for the workspace');
  desc.style.cssText = 'font-size:12px;color:var(--muted-foreground, #888);';

  textWrap.appendChild(title);
  textWrap.appendChild(desc);

  var btn = doc.createElement('button');
  btn.type = 'button';
  btn.setAttribute('role', 'switch');
  btn.setAttribute('aria-checked', String(enabled));
  btn.setAttribute('aria-label', 'Desktop Mode');
  btn.style.cssText =
    'position:relative;flex-shrink:0;width:40px;height:22px;border-radius:999px;' +
    'border:none;cursor:pointer;padding:2px;transition:background-color 150ms ease;' +
    'background-color:' + (enabled ? 'var(--primary, #3b82f6)' : 'rgba(128,128,128,0.35)') + ';';

  var knob = doc.createElement('span');
  knob.style.cssText =
    'display:block;width:18px;height:18px;border-radius:999px;background:#fff;' +
    'box-shadow:0 1px 2px rgba(0,0,0,0.3);transition:transform 150ms ease;' +
    'transform:translateX(' + (enabled ? '18px' : '0px') + ');';

  btn.appendChild(knob);
  btn.addEventListener('click', function () {
    enabled = !enabled;
    btn.setAttribute('aria-checked', String(enabled));
    btn.style.backgroundColor = enabled ? 'var(--primary, #3b82f6)' : 'rgba(128,128,128,0.35)';
    knob.style.transform = 'translateX(' + (enabled ? '18px' : '0px') + ')';
    setDesktop(enabled);
  });

  row.appendChild(textWrap);
  row.appendChild(btn);
  return row;
}

function tryInject() {
  if (!window.Android || typeof window.Android.setDesktopMode !== 'function') {
    return;
  }
  if (doc.querySelector('[data-agy-desktop-mode="1"]')) {
    return;
  }
  // Anchor inside Settings -> Appearance screen
  var anchor = doc.querySelector('[data-testid="seasonal-touches-setting-row"]');
  if (anchor && anchor.parentNode) {
    anchor.parentNode.insertBefore(createToggleRow(), anchor.nextSibling);
    return;
  }
  // Fallback: detect Appearance settings header when seasonal-touches is hidden
  var headings = doc.querySelectorAll('h1, h2');
  for (var i = 0; i < headings.length; i++) {
    var txt = (headings[i].textContent || '').trim();
    if (txt === 'Appearance' || txt === '外观' || txt === '外觀' || txt === 'Внешний вид' || txt === 'Apariencia' || txt === 'المظهر') {
      var container = headings[i].closest('section, main, [role="tabpanel"], div.space-y-6');
      if (container && container.parentNode) {
        var host = container.querySelector('.space-y-6') || container;
        host.appendChild(createToggleRow());
        return;
      }
    }
  }
}

var scheduled = false;
function scheduleInject() {
  if (scheduled) return;
  scheduled = true;
  setTimeout(function () {
    scheduled = false;
    try { tryInject(); } catch (e) {}
  }, 150);
}

function install() {
  scheduleInject();
  if (window.MutationObserver && doc.body) {
    try {
      var obs = new MutationObserver(scheduleInject);
      obs.observe(doc.body, { childList: true, subtree: true });
    } catch (e) {}
  }
}

if (doc.readyState === 'loading') {
  doc.addEventListener('DOMContentLoaded', install, { once: true });
} else {
  install();
}

window.__agDesktopMode = {
  installed: true,
  isDesktopMode: isDesktop,
  setDesktopMode: setDesktop
};


})();
