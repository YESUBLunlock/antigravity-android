/**
 * patches/web_optimizations/viewport.js - keep --agy-vvh honest while the
 * soft keyboard opens.
 */
function installViewport(global, doc) {
  try {
    function syncViewportHeight() {
      var vv = global.visualViewport;
      var h = (vv && vv.height) ? vv.height : (global.innerHeight || 0);
      if (h > 0 && doc.documentElement) {
        doc.documentElement.style.setProperty('--agy-vvh', Math.round(h) + 'px');
      }
    }
    syncViewportHeight();
    if (global.visualViewport) {
      global.visualViewport.addEventListener('resize', syncViewportHeight, { passive: true });
    }
    global.addEventListener('resize', syncViewportHeight, { passive: true });
  } catch (e) {}
}
