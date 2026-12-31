/**
 * patches/web_optimizations/gpu.js - Conserve Chromium cc::TileManager GPU
 * tile budget on Android WebView and prevent flex/container-type:size height
 * collapse on Android 10/11 WebViews (#33, #37, #38, #39, #40).
 */
function installGpu(doc) {
  try {
    if (!doc.querySelector('style[data-agy="gpu-acceleration"]')) {
      var gpu = doc.createElement('style');
      gpu.setAttribute('data-agy', 'gpu-acceleration');
      var css =
        'main, [data-testid="chat-container"], .scrollable {' +
        ' -webkit-overflow-scrolling: touch; }' +
        '[role="listitem"], .message-row, .artifact-viewer {' +
        ' contain: layout style; }' +
        'body[data-agy-theme] .surface-glass,' +
        'body[data-agy-theme] .surface-composer > .surface-composer-card,' +
        'body[data-agy-theme] .agy-fastpick.surface-glass,' +
        'body[data-agy-theme] .quick-input-widget.surface-glass,' +
        'body[data-agy-theme].dark .surface-composer > .surface-composer-card {' +
        ' background: var(--card);' +
        ' -webkit-backdrop-filter: none !important;' +
        ' backdrop-filter: none !important; }' +
        'body[data-agy-theme] :is(.agy-sidebar-row, [data-testid="conversation-row-history"]) .agy-row-actions:not([data-flow-actions="true"])::before,' +
        'body[data-agy-theme] .agy-sidebar-row .agy-row-shortcut-badge::before,' +
        'body[data-agy-theme] .agy-aux-tab .agy-aux-tab-title,' +
        'body[data-agy-theme] .agy-hover-row :is(.agy-hover-label.flex-1, .agy-hover-label ~ span.basis-0) {' +
        ' -webkit-mask-image: none !important;' +
        ' mask-image: none !important; }' +
        '[data-testid="conversation-view"] > .flex-grow {' +
        ' display: flex !important; flex-direction: column !important; }' +
        '[data-autoscroll-overlay-host] {' +
        ' display: flex !important; flex-direction: column !important;' +
        ' flex: 1 1 0% !important; min-height: 0 !important; }' +
        '*{ -webkit-tap-highlight-color: transparent; }';

      var resetSizeContainment = false;
      try {
        var sdk = (typeof window !== 'undefined' && typeof window.__AG_SDK_INT__ === 'number')
          ? window.__AG_SDK_INT__ : 0;
        var noCqh = (typeof CSS === 'undefined' || typeof CSS.supports !== 'function'
          || !CSS.supports('height', '100cqh'));
        var oldUa = (typeof navigator !== 'undefined'
          && /Android (?:7|8|9|10|11)\b/.test(navigator.userAgent || ''));
        resetSizeContainment = (sdk > 0 && sdk <= 30) || noCqh || oldUa;
      } catch (e2) {
        resetSizeContainment = true;
      }
      if (resetSizeContainment) {
        css +=
          ' [data-testid="autoscroll-viewport"] {' +
          ' container-type: normal !important;' +
          ' flex: 1 1 0% !important; min-height: 0 !important; }';
      }

      gpu.textContent = css;
      (doc.head || doc.documentElement).appendChild(gpu);
    }
  } catch (e) {}
}
