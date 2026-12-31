/**
 * patches/web_optimizations/media-zoom.js - touch pinch-to-zoom, 1-finger
 * 2D pan/slide, and double-tap zoom for Antigravity images and videos on Android:
 *   1. File Explorer & Artifact image viewers (gnd / [data-testid="zoomable-media-viewport"]):
 *      drives gnd's own React wheel/pan state so toolbar %, Fit/1:1, clamping,
 *      and annotation overlays stay synchronized.
 *   2. Video players (XLd <video controls>, CEb modal video, inline-video-player):
 *      CSS transform zoom (1x-5x) with clipped stage, 1-finger pan while zoomed,
 *      double-tap zoom/reset, and a compact floating zoom pill (only when zoomed).
 *      Excludes live agent WebRTC browser streams (video[data-agy-video]).
 *   3. Image Lightbox Modal (LEb / [data-testid="media-modal-image"]):
 *      leaves LEb's native pinch/pan untouched and fixes double-tap reset to 100%
 *      on Android WebView where pointerdown preventDefault blocks dblclick.
 */
function installMediaZoom(global, doc) {
  try {
    if (!doc || !global || global.__AG_MEDIA_ZOOM_INSTALLED__) return;
    global.__AG_MEDIA_ZOOM_INSTALLED__ = true;

    var MIN_VIDEO_ZOOM = 1;
    var MAX_VIDEO_ZOOM = 5;
    var DOUBLE_TAP_MS = 300;
    var DOUBLE_TAP_DIST_PX = 28;
    var DOUBLE_TAP_ZOOM = 2.25;
    var DRAG_THRESHOLD_PX = 6;
    var MODAL_DRAG_THRESHOLD_PX = 8;
    var MULTI_TOUCH_COOLDOWN_MS = 400;
    var WHEEL_MAX_STEP = 25;
    var WHEEL_MAX_STEPS = 16;
    var NATIVE_CONTROLS_BOTTOM_GUARD_PX = 56;

    var INTERACTIVE_SELECTOR =
      'button, a, input, textarea, select, [role="toolbar"], [role="dialog"], ' +
      '[data-testid="media-viewport-toolbar"], [data-testid="media-zoom-controls"], ' +
      '[data-agy-mz-pill]';

    injectStyles(doc);

    var rAF = global.requestAnimationFrame
      ? function (fn) { return global.requestAnimationFrame(fn); }
      : function (fn) { return global.setTimeout(fn, 16); };

    function clamp(val, min, max) {
      if (val < min) return min;
      if (val > max) return max;
      return val;
    }

    function nowMs() {
      return Date.now();
    }

    function dist2(t1, t2) {
      var dx = t2.clientX - t1.clientX;
      var dy = t2.clientY - t1.clientY;
      return Math.sqrt(dx * dx + dy * dy);
    }

    function midpoint(t1, t2) {
      return {
        x: (t1.clientX + t2.clientX) / 2,
        y: (t1.clientY + t2.clientY) / 2
      };
    }

    function closestEl(node, selector) {
      if (!node) return null;
      var el = node.nodeType === 1 ? node : node.parentElement;
      if (!el || typeof el.closest !== 'function') return null;
      return el.closest(selector);
    }

    function parseScale(transformStr) {
      if (!transformStr || transformStr === 'none') return 1;
      var m = transformStr.match(/scale\(\s*([0-9.eE+-]+)/);
      if (m) {
        var s = parseFloat(m[1]);
        if (isFinite(s) && s > 0) return s;
      }
      var mat = transformStr.match(/matrix\(\s*([0-9.eE+-]+)/);
      if (mat) {
        var a = parseFloat(mat[1]);
        if (isFinite(a) && a > 0) return a;
      }
      return 1;
    }

    function injectStyles(documentRef) {
      if (documentRef.getElementById('agy-media-zoom-style')) return;
      var style = documentRef.createElement('style');
      style.id = 'agy-media-zoom-style';
      style.setAttribute('data-agy', 'media-zoom');
      style.textContent = [
        '[data-testid="zoomable-media-viewport"]:has([data-testid="media-viewport-toolbar"]) [data-testid="media-viewport-stage"],',
        '[data-testid="zoomable-media-viewport"] [data-testid="media-viewport-stage"][data-agy-mz-stage="stage"],',
        '[data-testid="zoomable-media-viewport"] [data-testid="media-viewport-stage"][data-agy-zoomed="1"] {',
        '  touch-action: none !important;',
        '}',
        '[data-testid="zoomable-media-viewport"] [data-testid="media-viewport-stage"]:not([data-agy-zoomed="1"]):not([data-agy-mz-stage="stage"]) {',
        '  touch-action: pan-y;',
        '}',
        '.agy-mz-video-stage {',
        '  overflow: hidden !important;',
        '  position: relative !important;',
        '}',
        'video[data-agy-video-zoomed="1"] {',
        '  touch-action: none !important;',
        '}',
        '[data-testid="inline-video-player"] video:not([data-agy-video-zoomed="1"]) {',
        '  touch-action: pan-y;',
        '}',
        '.agy-mz-pill {',
        '  position: absolute;',
        '  top: 10px;',
        '  left: 50%;',
        '  transform: translateX(-50%);',
        '  z-index: 40;',
        '  display: inline-flex;',
        '  align-items: center;',
        '  gap: 2px;',
        '  padding: 3px;',
        '  border-radius: 9999px;',
        '  border: 1px solid var(--border, rgba(255, 255, 255, 0.16));',
        '  background: var(--card, rgba(18, 23, 38, 0.88));',
        '  color: var(--foreground, #f1f5f9);',
        '  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.35);',
        '  backdrop-filter: blur(8px);',
        '  -webkit-backdrop-filter: blur(8px);',
        '  touch-action: manipulation;',
        '  user-select: none;',
        '  -webkit-user-select: none;',
        '  font-size: 12px;',
        '  line-height: 1;',
        '  font-variant-numeric: tabular-nums;',
        '  pointer-events: auto;',
        '}',
        '.agy-mz-btn {',
        '  appearance: none;',
        '  -webkit-appearance: none;',
        '  border: 0;',
        '  background: transparent;',
        '  color: inherit;',
        '  min-width: 30px;',
        '  height: 30px;',
        '  padding: 0 7px;',
        '  border-radius: 9999px;',
        '  display: inline-flex;',
        '  align-items: center;',
        '  justify-content: center;',
        '  cursor: pointer;',
        '  font: inherit;',
        '  font-weight: 500;',
        '  touch-action: manipulation;',
        '  -webkit-tap-highlight-color: transparent;',
        '}',
        '.agy-mz-btn:active {',
        '  background: rgba(128, 128, 128, 0.25);',
        '}',
        '.agy-mz-btn:disabled {',
        '  opacity: 0.4;',
        '  cursor: default;',
        '}',
        '.agy-mz-btn-pct {',
        '  min-width: 48px;',
        '  padding: 0 8px;',
        '}',
        '.agy-mz-sep {',
        '  width: 1px;',
        '  height: 16px;',
        '  background: var(--border, rgba(255, 255, 255, 0.16));',
        '  margin: 0 1px;',
        '}'
      ].join('\n');
      (documentRef.head || documentRef.documentElement).appendChild(style);
    }

    /* --------------------------------------------------------------------
     * Surface 1: Image File Viewer & Artifact Image Viewer (gnd)
     * ------------------------------------------------------------------ */

    function isStageVariant(viewport) {
      return !!(viewport && viewport.querySelector('[data-testid="media-viewport-toolbar"]'));
    }

    function isPanModePressed(viewport) {
      return !!(viewport && viewport.querySelector('[data-testid="media-mode-pan"][aria-pressed="true"]'));
    }

    function getStageZoom(viewport) {
      if (!viewport) return 1;
      var layer = viewport.querySelector('[data-testid="media-transform-layer"]');
      if (layer && layer.style && layer.style.transform) {
        var s = parseScale(layer.style.transform);
        if (isFinite(s) && s > 0) return s;
      }
      var pctEl = viewport.querySelector('[data-testid="media-zoom-percent"]');
      if (pctEl && pctEl.textContent) {
        var digits = pctEl.textContent.replace(/[^0-9.,]/g, '').replace(',', '.');
        var num = parseFloat(digits);
        if (isFinite(num) && num > 0) return num / 100;
      }
      return 1;
    }

    function syncStageAttrs(viewport, stage) {
      if (!viewport || !stage) return;
      if (isStageVariant(viewport)) {
        if (stage.getAttribute('data-agy-mz-stage') !== 'stage') {
          stage.setAttribute('data-agy-mz-stage', 'stage');
        }
      } else if (stage.hasAttribute('data-agy-mz-stage')) {
        stage.removeAttribute('data-agy-mz-stage');
      }
      var z = getStageZoom(viewport);
      if (z > 1.01) {
        if (stage.getAttribute('data-agy-zoomed') !== '1') {
          stage.setAttribute('data-agy-zoomed', '1');
        }
      } else if (stage.hasAttribute('data-agy-zoomed')) {
        stage.removeAttribute('data-agy-zoomed');
      }
    }

    function syncAllStages() {
      var stages = doc.querySelectorAll('[data-testid="media-viewport-stage"]');
      for (var i = 0; i < stages.length; i++) {
        var st = stages[i];
        var vp = closestEl(st, '[data-testid="zoomable-media-viewport"]');
        if (vp) syncStageAttrs(vp, st);
      }
    }

    function scheduleSyncStage(viewport, stage) {
      rAF(function () {
        syncStageAttrs(viewport, stage);
        rAF(function () {
          syncStageAttrs(viewport, stage);
        });
      });
    }

    function dispatchZoomDelta(stage, ratio, midX, midY) {
      if (!stage || !isFinite(ratio) || ratio <= 0 || Math.abs(Math.log(ratio)) <= 0.0005) {
        return;
      }
      var remaining = -Math.log(ratio) * 100;
      var steps = 0;
      while (Math.abs(remaining) > 0.05 && steps < WHEEL_MAX_STEPS) {
        var step = clamp(remaining, -WHEEL_MAX_STEP, WHEEL_MAX_STEP);
        remaining -= step;
        steps++;
        try {
          stage.dispatchEvent(new global.WheelEvent('wheel', {
            ctrlKey: true,
            deltaX: 0,
            deltaY: step,
            deltaMode: 0,
            clientX: midX,
            clientY: midY,
            bubbles: true,
            cancelable: true
          }));
        } catch (err) {
          break;
        }
      }
    }

    function dispatchPanDelta(stage, dx, dy, cx, cy) {
      if (!stage || (Math.abs(dx) < 0.01 && Math.abs(dy) < 0.01)) return;
      try {
        stage.dispatchEvent(new global.WheelEvent('wheel', {
          ctrlKey: false,
          shiftKey: false,
          altKey: false,
          deltaX: -dx,
          deltaY: -dy,
          deltaMode: 0,
          clientX: cx,
          clientY: cy,
          bubbles: true,
          cancelable: true
        }));
      } catch (err) {}
    }

    var stageGesture = {
      viewport: null,
      stage: null,
      mode: 'none', // 'none' | 'pinch' | 'pan' | 'tap'
      lastDist: 0,
      lastMid: null,
      startX: 0,
      startY: 0,
      lastX: 0,
      lastY: 0,
      moved: false,
      lastPinchAt: 0,
      suppressClickUntil: 0,
      lastTap: null
    };

    function resetStageGesture() {
      stageGesture.mode = 'none';
      stageGesture.lastDist = 0;
      stageGesture.lastMid = null;
      stageGesture.moved = false;
    }

    function handleStageTouchStart(e) {
      var stage = closestEl(e.target, '[data-testid="media-viewport-stage"]');
      if (!stage) return;
      if (closestEl(e.target, INTERACTIVE_SELECTOR)) return;
      var viewport = closestEl(stage, '[data-testid="zoomable-media-viewport"]');
      if (!viewport) return;

      syncStageAttrs(viewport, stage);
      stageGesture.viewport = viewport;
      stageGesture.stage = stage;

      if (e.touches.length >= 2) {
        if (e.cancelable) e.preventDefault();
        var d = dist2(e.touches[0], e.touches[1]);
        if (!isFinite(d) || d < 1) return;
        stageGesture.mode = 'pinch';
        stageGesture.lastDist = d;
        stageGesture.lastMid = midpoint(e.touches[0], e.touches[1]);
        stageGesture.moved = true;
        stageGesture.lastPinchAt = nowMs();
        return;
      }

      if (e.touches.length === 1) {
        var t = e.touches[0];
        stageGesture.startX = t.clientX;
        stageGesture.startY = t.clientY;
        stageGesture.lastX = t.clientX;
        stageGesture.lastY = t.clientY;
        stageGesture.moved = false;

        if (getStageZoom(viewport) > 1.01 || isPanModePressed(viewport)) {
          stageGesture.mode = 'pan';
        } else {
          stageGesture.mode = 'tap';
        }
      }
    }

    function handleStageTouchMove(e) {
      if (stageGesture.mode === 'none' || !stageGesture.stage || !stageGesture.viewport) return;

      var viewport = stageGesture.viewport;
      var stage = stageGesture.stage;

      if (e.touches.length >= 2) {
        if (e.cancelable) e.preventDefault();
        var d = dist2(e.touches[0], e.touches[1]);
        if (!isFinite(d) || d < 1) return;
        var mid = midpoint(e.touches[0], e.touches[1]);
        if (stageGesture.mode !== 'pinch' || stageGesture.lastDist < 1 || !stageGesture.lastMid) {
          stageGesture.mode = 'pinch';
          stageGesture.lastDist = d;
          stageGesture.lastMid = mid;
          stageGesture.moved = true;
          stageGesture.lastPinchAt = nowMs();
          return;
        }
        var ratio = d / stageGesture.lastDist;
        var panDx = mid.x - stageGesture.lastMid.x;
        var panDy = mid.y - stageGesture.lastMid.y;
        if (Math.abs(Math.log(ratio)) > 0.0005) {
          dispatchZoomDelta(stage, ratio, mid.x, mid.y);
        }
        if (Math.abs(panDx) > 0.1 || Math.abs(panDy) > 0.1) {
          dispatchPanDelta(stage, panDx, panDy, mid.x, mid.y);
        }
        stageGesture.lastDist = d;
        stageGesture.lastMid = mid;
        stageGesture.moved = true;
        stageGesture.lastPinchAt = nowMs();
        scheduleSyncStage(viewport, stage);
        return;
      }

      if (e.touches.length === 1 && stageGesture.mode === 'pan') {
        if (e.cancelable) e.preventDefault();
        var t = e.touches[0];
        var dx = t.clientX - stageGesture.lastX;
        var dy = t.clientY - stageGesture.lastY;
        if (!stageGesture.moved &&
            Math.hypot(t.clientX - stageGesture.startX, t.clientY - stageGesture.startY) > DRAG_THRESHOLD_PX) {
          stageGesture.moved = true;
        }
        if (stageGesture.moved) {
          dispatchPanDelta(stage, dx, dy, t.clientX, t.clientY);
        }
        stageGesture.lastX = t.clientX;
        stageGesture.lastY = t.clientY;
        return;
      }

      if (e.touches.length === 1 && stageGesture.mode === 'tap') {
        var tt = e.touches[0];
        if (Math.hypot(tt.clientX - stageGesture.startX, tt.clientY - stageGesture.startY) > DRAG_THRESHOLD_PX) {
          stageGesture.moved = true;
        }
      }
    }

    function handleStageTouchEnd(e) {
      if (stageGesture.mode === 'none') return;
      var viewport = stageGesture.viewport;
      var stage = stageGesture.stage;
      var mode = stageGesture.mode;
      var moved = stageGesture.moved;
      var now = nowMs();

      if (mode === 'pinch') {
        stageGesture.lastPinchAt = now;
        stageGesture.suppressClickUntil = now + 350;
        if (e.touches.length === 1) {
          var remain = e.touches[0];
          stageGesture.startX = remain.clientX;
          stageGesture.startY = remain.clientY;
          stageGesture.lastX = remain.clientX;
          stageGesture.lastY = remain.clientY;
          stageGesture.moved = false;
          stageGesture.mode = (viewport && (getStageZoom(viewport) > 1.01 || isPanModePressed(viewport)))
            ? 'pan'
            : 'none';
          scheduleSyncStage(viewport, stage);
          return;
        }
        if (e.touches.length === 0) {
          resetStageGesture();
          scheduleSyncStage(viewport, stage);
        }
        return;
      }

      if (e.touches.length === 0) {
        if (moved) {
          stageGesture.suppressClickUntil = now + 350;
          stageGesture.lastTap = null;
        } else if (stage && viewport && (now - stageGesture.lastPinchAt) > MULTI_TOUCH_COOLDOWN_MS) {
          var tapX = stageGesture.startX;
          var tapY = stageGesture.startY;
          var prev = stageGesture.lastTap;
          if (prev && prev.stage === stage &&
              (now - prev.time) <= DOUBLE_TAP_MS &&
              Math.hypot(tapX - prev.x, tapY - prev.y) <= DOUBLE_TAP_DIST_PX) {
            stageGesture.lastTap = null;
            stageGesture.suppressClickUntil = now + 350;
            var curZoom = getStageZoom(viewport);
            if (curZoom > 1.05) {
              var resetBtn = viewport.querySelector('[data-testid="media-zoom-fit"]') ||
                viewport.querySelector('[data-testid="media-zoom-reset"]');
              if (resetBtn && typeof resetBtn.click === 'function') {
                resetBtn.click();
              } else {
                dispatchZoomDelta(stage, 1 / curZoom, tapX, tapY);
              }
            } else {
              dispatchZoomDelta(stage, DOUBLE_TAP_ZOOM, tapX, tapY);
            }
            scheduleSyncStage(viewport, stage);
          } else {
            stageGesture.lastTap = { stage: stage, x: tapX, y: tapY, time: now };
          }
        }
        resetStageGesture();
        scheduleSyncStage(viewport, stage);
      }
    }

    /* --------------------------------------------------------------------
     * Surface 2: Video Players (XLd, CEb modal video, inline-video-player)
     * ------------------------------------------------------------------ */

    var videoStates = typeof WeakMap === 'function' ? new WeakMap() : null;

    function isZoomableVideo(el) {
      if (!el || el.tagName !== 'VIDEO') return false;
      if (el.hasAttribute('data-agy-video')) return false;
      if (closestEl(el, '[data-testid="media-modal-video-player"]')) return true;
      if (closestEl(el, '[data-testid="inline-video-player"]')) return true;
      return el.hasAttribute('controls');
    }

    function isNativeControlsVideo(video) {
      if (!video) return false;
      if (closestEl(video, '[data-testid="media-modal-video-player"]')) return false;
      if (closestEl(video, '[data-testid="inline-video-player"]')) return false;
      return video.hasAttribute('controls');
    }

    function isModalVideo(video) {
      return !!closestEl(video, '[data-testid="media-modal-video-player"]');
    }

    function getVideoStage(video) {
      var modal = closestEl(video, '[data-testid="media-modal-video-player"]');
      if (modal) return modal;
      return video ? video.parentElement : null;
    }

    function currentVideoSrc(video) {
      if (!video) return '';
      return video.currentSrc || video.getAttribute('src') || '';
    }

    function getVideoState(video) {
      if (!videoStates) return null;
      var st = videoStates.get(video);
      if (!st) {
        st = {
          zoom: 1,
          x: 0,
          y: 0,
          src: currentVideoSrc(video),
          stage: null,
          pill: null,
          pctBtn: null,
          playBtn: null,
          minusBtn: null,
          plusBtn: null,
          suppressClickUntil: 0,
          suppressDblClickUntil: 0,
          lastPinchAt: 0,
          lastTap: null
        };
        videoStates.set(video, st);
      }
      var curSrc = currentVideoSrc(video);
      if (st.src && curSrc && st.src !== curSrc) {
        st.src = curSrc;
        resetVideoZoom(video, st);
      } else if (!st.src && curSrc) {
        st.src = curSrc;
      }
      return st;
    }

    function stopEventProp(e) {
      e.stopPropagation();
    }

    function updatePillPlayIcon(video, st) {
      if (!st || !st.playBtn) return;
      var paused = video.paused || video.ended;
      st.playBtn.textContent = paused ? '\u25b6' : '\u275a\u275a';
      st.playBtn.setAttribute('aria-label', paused ? 'Play video' : 'Pause video');
    }

    function ensureVideoPill(video, st, stage) {
      if (st.pill && st.pill.parentNode === stage) return st.pill;
      if (st.pill && st.pill.parentNode) {
        try { st.pill.parentNode.removeChild(st.pill); } catch (err) {}
      }

      var pill = doc.createElement('div');
      pill.className = 'agy-mz-pill';
      pill.setAttribute('data-agy-mz-pill', '1');
      pill.setAttribute('role', 'toolbar');
      pill.setAttribute('aria-label', 'Video zoom controls');

      var guardEvents = ['touchstart', 'touchmove', 'touchend', 'touchcancel', 'mousedown', 'pointerdown', 'dblclick'];
      for (var i = 0; i < guardEvents.length; i++) {
        pill.addEventListener(guardEvents[i], stopEventProp, false);
      }
      pill.addEventListener('click', function (e) {
        e.stopPropagation();
      }, false);

      var playBtn = null;
      if (isNativeControlsVideo(video)) {
        playBtn = doc.createElement('button');
        playBtn.type = 'button';
        playBtn.className = 'agy-mz-btn';
        playBtn.setAttribute('data-testid', 'agy-video-zoom-play');
        playBtn.addEventListener('click', function (e) {
          e.preventDefault();
          e.stopPropagation();
          if (video.paused || video.ended) {
            var pr = video.play();
            if (pr && typeof pr.catch === 'function') pr.catch(function () {});
          } else {
            video.pause();
          }
          updatePillPlayIcon(video, st);
        }, false);
        pill.appendChild(playBtn);

        var sep = doc.createElement('span');
        sep.className = 'agy-mz-sep';
        pill.appendChild(sep);
      }

      var minusBtn = doc.createElement('button');
      minusBtn.type = 'button';
      minusBtn.className = 'agy-mz-btn';
      minusBtn.setAttribute('aria-label', 'Zoom out');
      minusBtn.setAttribute('data-testid', 'agy-video-zoom-out');
      minusBtn.textContent = '\u2212';
      minusBtn.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        var stageEl = getVideoStage(video);
        if (!stageEl) return;
        var sr = stageEl.getBoundingClientRect();
        applyVideoZoom(video, st, st.zoom / 1.35, sr.left + sr.width / 2, sr.top + sr.height / 2, 0, 0);
      }, false);

      var pctBtn = doc.createElement('button');
      pctBtn.type = 'button';
      pctBtn.className = 'agy-mz-btn agy-mz-btn-pct';
      pctBtn.setAttribute('aria-label', 'Reset zoom');
      pctBtn.setAttribute('data-testid', 'agy-video-zoom-reset');
      pctBtn.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        resetVideoZoom(video, st);
      }, false);

      var plusBtn = doc.createElement('button');
      plusBtn.type = 'button';
      plusBtn.className = 'agy-mz-btn';
      plusBtn.setAttribute('aria-label', 'Zoom in');
      plusBtn.setAttribute('data-testid', 'agy-video-zoom-in');
      plusBtn.textContent = '+';
      plusBtn.addEventListener('click', function (e) {
        e.preventDefault();
        e.stopPropagation();
        var stageEl = getVideoStage(video);
        if (!stageEl) return;
        var sr = stageEl.getBoundingClientRect();
        applyVideoZoom(video, st, st.zoom * 1.35, sr.left + sr.width / 2, sr.top + sr.height / 2, 0, 0);
      }, false);

      pill.appendChild(minusBtn);
      pill.appendChild(pctBtn);
      pill.appendChild(plusBtn);

      st.pill = pill;
      st.playBtn = playBtn;
      st.minusBtn = minusBtn;
      st.pctBtn = pctBtn;
      st.plusBtn = plusBtn;
      updatePillPlayIcon(video, st);
      stage.appendChild(pill);
      return pill;
    }

    function removeVideoPill(st) {
      if (st && st.pill && st.pill.parentNode) {
        try { st.pill.parentNode.removeChild(st.pill); } catch (err) {}
      }
      if (st) {
        st.pill = null;
        st.playBtn = null;
        st.minusBtn = null;
        st.pctBtn = null;
        st.plusBtn = null;
      }
    }

    function resetVideoZoom(video, st) {
      if (!st) return;
      st.zoom = 1;
      st.x = 0;
      st.y = 0;
      video.style.transform = '';
      video.style.willChange = '';
      video.style.transformOrigin = '';
      video.removeAttribute('data-agy-video-zoomed');
      removeVideoPill(st);
    }

    function applyVideoZoom(video, st, nextZoom, midX, midY, panDx, panDy) {
      var stage = getVideoStage(video);
      if (!stage) return;
      if (stage.classList && !stage.classList.contains('agy-mz-video-stage')) {
        stage.classList.add('agy-mz-video-stage');
      }
      st.stage = stage;

      var prevZoom = st.zoom > 0 ? st.zoom : 1;
      var z = clamp(nextZoom, MIN_VIDEO_ZOOM, MAX_VIDEO_ZOOM);
      if (z <= 1.02) {
        resetVideoZoom(video, st);
        return;
      }

      var rect = video.getBoundingClientRect();
      var stageRect = stage.getBoundingClientRect();
      var baseW = prevZoom > 0 ? rect.width / prevZoom : rect.width;
      var baseH = prevZoom > 0 ? rect.height / prevZoom : rect.height;
      var maxX = Math.max(0, (baseW * z - stageRect.width) / 2);
      var maxY = Math.max(0, (baseH * z - stageRect.height) / 2);

      var cx = stageRect.left + stageRect.width / 2;
      var cy = stageRect.top + stageRect.height / 2;
      var ox = (isFinite(midX) ? midX : cx) - cx;
      var oy = (isFinite(midY) ? midY : cy) - cy;
      var ratio = prevZoom > 0 ? z / prevZoom : 1;

      var nx = clamp(ox - (ox - st.x) * ratio + (panDx || 0), -maxX, maxX);
      var ny = clamp(oy - (oy - st.y) * ratio + (panDy || 0), -maxY, maxY);

      st.zoom = z;
      st.x = nx;
      st.y = ny;

      video.style.transformOrigin = 'center center';
      video.style.willChange = 'transform';
      video.style.transform =
        'translate3d(' + nx.toFixed(1) + 'px, ' + ny.toFixed(1) + 'px, 0) scale(' + z.toFixed(4) + ')';
      video.setAttribute('data-agy-video-zoomed', '1');

      ensureVideoPill(video, st, stage);
      if (st.pctBtn) {
        st.pctBtn.textContent = Math.round(z * 100) + '%';
      }
      if (st.minusBtn) st.minusBtn.disabled = z <= MIN_VIDEO_ZOOM;
      if (st.plusBtn) st.plusBtn.disabled = z >= MAX_VIDEO_ZOOM;
      updatePillPlayIcon(video, st);
    }

    var videoGesture = {
      video: null,
      state: null,
      mode: 'none', // 'none' | 'pinch' | 'pan' | 'tap'
      lastDist: 0,
      lastMid: null,
      startX: 0,
      startY: 0,
      lastX: 0,
      lastY: 0,
      moved: false
    };

    function resetVideoGesture() {
      videoGesture.video = null;
      videoGesture.state = null;
      videoGesture.mode = 'none';
      videoGesture.lastDist = 0;
      videoGesture.lastMid = null;
      videoGesture.moved = false;
    }

    function handleVideoTouchStart(e) {
      var video = closestEl(e.target, 'video');
      if (!video || !isZoomableVideo(video)) return;
      if (closestEl(e.target, '[data-agy-mz-pill]')) return;
      var st = getVideoState(video);
      if (!st) return;

      videoGesture.video = video;
      videoGesture.state = st;

      if (e.touches.length >= 2) {
        if (e.cancelable) e.preventDefault();
        var d = dist2(e.touches[0], e.touches[1]);
        if (!isFinite(d) || d < 1) return;
        videoGesture.mode = 'pinch';
        videoGesture.lastDist = d;
        videoGesture.lastMid = midpoint(e.touches[0], e.touches[1]);
        videoGesture.moved = true;
        st.lastPinchAt = nowMs();
        return;
      }

      if (e.touches.length === 1) {
        var t = e.touches[0];
        videoGesture.startX = t.clientX;
        videoGesture.startY = t.clientY;
        videoGesture.lastX = t.clientX;
        videoGesture.lastY = t.clientY;
        videoGesture.moved = false;
        videoGesture.mode = st.zoom > 1.01 ? 'pan' : 'tap';
      }
    }

    function handleVideoTouchMove(e) {
      if (videoGesture.mode === 'none' || !videoGesture.video || !videoGesture.state) return;
      var video = videoGesture.video;
      var st = videoGesture.state;

      if (e.touches.length >= 2) {
        if (e.cancelable) e.preventDefault();
        var d = dist2(e.touches[0], e.touches[1]);
        if (!isFinite(d) || d < 1) return;
        var mid = midpoint(e.touches[0], e.touches[1]);
        if (videoGesture.mode !== 'pinch' || videoGesture.lastDist < 1 || !videoGesture.lastMid) {
          videoGesture.mode = 'pinch';
          videoGesture.lastDist = d;
          videoGesture.lastMid = mid;
          videoGesture.moved = true;
          st.lastPinchAt = nowMs();
          return;
        }
        var ratio = d / videoGesture.lastDist;
        var panDx = mid.x - videoGesture.lastMid.x;
        var panDy = mid.y - videoGesture.lastMid.y;
        applyVideoZoom(video, st, st.zoom * ratio, mid.x, mid.y, panDx, panDy);
        videoGesture.lastDist = d;
        videoGesture.lastMid = mid;
        videoGesture.moved = true;
        st.lastPinchAt = nowMs();
        return;
      }

      if (e.touches.length === 1 && videoGesture.mode === 'pan') {
        var t = e.touches[0];
        var dx = t.clientX - videoGesture.lastX;
        var dy = t.clientY - videoGesture.lastY;
        if (!videoGesture.moved &&
            Math.hypot(t.clientX - videoGesture.startX, t.clientY - videoGesture.startY) > DRAG_THRESHOLD_PX) {
          videoGesture.moved = true;
        }
        if (e.cancelable) e.preventDefault();
        if (videoGesture.moved) {
          applyVideoZoom(video, st, st.zoom, t.clientX, t.clientY, dx, dy);
        }
        videoGesture.lastX = t.clientX;
        videoGesture.lastY = t.clientY;
        return;
      }

      if (e.touches.length === 1 && videoGesture.mode === 'tap') {
        var tt = e.touches[0];
        if (Math.hypot(tt.clientX - videoGesture.startX, tt.clientY - videoGesture.startY) > DRAG_THRESHOLD_PX) {
          videoGesture.moved = true;
        }
      }
    }

    function handleVideoTouchEnd(e) {
      if (videoGesture.mode === 'none' || !videoGesture.video || !videoGesture.state) return;
      var video = videoGesture.video;
      var st = videoGesture.state;
      var mode = videoGesture.mode;
      var moved = videoGesture.moved;
      var now = nowMs();

      if (mode === 'pinch') {
        st.lastPinchAt = now;
        st.suppressClickUntil = now + 350;
        if (e.touches.length === 1) {
          var rem = e.touches[0];
          videoGesture.startX = rem.clientX;
          videoGesture.startY = rem.clientY;
          videoGesture.lastX = rem.clientX;
          videoGesture.lastY = rem.clientY;
          videoGesture.moved = false;
          videoGesture.mode = st.zoom > 1.01 ? 'pan' : 'none';
          return;
        }
        if (e.touches.length === 0) {
          resetVideoGesture();
        }
        return;
      }

      if (e.touches.length === 0) {
        if (moved) {
          st.suppressClickUntil = now + 350;
          st.lastTap = null;
        } else if ((now - st.lastPinchAt) > MULTI_TOUCH_COOLDOWN_MS) {
          var tapX = videoGesture.startX;
          var tapY = videoGesture.startY;
          var vr = video.getBoundingClientRect();
          var inBottomControls = isNativeControlsVideo(video) &&
            (vr.bottom - tapY) <= NATIVE_CONTROLS_BOTTOM_GUARD_PX;
          if (!inBottomControls) {
            var prev = st.lastTap;
            if (prev && (now - prev.time) <= DOUBLE_TAP_MS &&
                Math.hypot(tapX - prev.x, tapY - prev.y) <= DOUBLE_TAP_DIST_PX) {
              st.lastTap = null;
              if (isModalVideo(video)) {
                if (st.zoom > 1.01) {
                  st.suppressClickUntil = now + 350;
                  st.suppressDblClickUntil = now + 450;
                  resetVideoZoom(video, st);
                }
              } else {
                st.suppressClickUntil = now + 350;
                if (st.zoom > 1.01) {
                  resetVideoZoom(video, st);
                } else {
                  applyVideoZoom(video, st, DOUBLE_TAP_ZOOM, tapX, tapY, 0, 0);
                }
              }
            } else {
              st.lastTap = { x: tapX, y: tapY, time: now };
            }
          } else {
            st.lastTap = null;
          }
        }
        resetVideoGesture();
      }
    }

    // Optional desktop/mouse support on videos (Ctrl+Wheel zoom & left-drag pan while zoomed)
    var videoMouseDrag = null;

    function handleVideoWheel(e) {
      if (!(e.ctrlKey || e.metaKey)) return;
      var video = closestEl(e.target, 'video');
      if (!video || !isZoomableVideo(video)) return;
      var st = getVideoState(video);
      if (!st) return;
      e.preventDefault();
      var delta = clamp(e.deltaY, -100, 100);
      var factor = Math.exp(-delta * 0.008);
      applyVideoZoom(video, st, st.zoom * factor, e.clientX, e.clientY, 0, 0);
    }

    function handleVideoMouseDown(e) {
      if (e.button !== 0) return;
      var video = closestEl(e.target, 'video');
      if (!video || !isZoomableVideo(video)) return;
      if (closestEl(e.target, '[data-agy-mz-pill]')) return;
      var st = getVideoState(video);
      if (!st || st.zoom <= 1.01) return;
      var vr = video.getBoundingClientRect();
      if (isNativeControlsVideo(video) && (vr.bottom - e.clientY) <= NATIVE_CONTROLS_BOTTOM_GUARD_PX) {
        return;
      }
      videoMouseDrag = {
        video: video,
        state: st,
        startX: e.clientX,
        startY: e.clientY,
        lastX: e.clientX,
        lastY: e.clientY,
        moved: false
      };
    }

    function handleVideoMouseMove(e) {
      if (!videoMouseDrag) return;
      var d = videoMouseDrag;
      var dx = e.clientX - d.lastX;
      var dy = e.clientY - d.lastY;
      if (!d.moved && Math.hypot(e.clientX - d.startX, e.clientY - d.startY) > DRAG_THRESHOLD_PX) {
        d.moved = true;
      }
      if (d.moved) {
        e.preventDefault();
        applyVideoZoom(d.video, d.state, d.state.zoom, e.clientX, e.clientY, dx, dy);
      }
      d.lastX = e.clientX;
      d.lastY = e.clientY;
    }

    function handleVideoMouseUp() {
      if (!videoMouseDrag) return;
      if (videoMouseDrag.moved) {
        videoMouseDrag.state.suppressClickUntil = nowMs() + 300;
      }
      videoMouseDrag = null;
    }

    /* --------------------------------------------------------------------
     * Surface 3: Image Lightbox Modal (LEb) double-tap reset fix
     * ------------------------------------------------------------------ */

    var modalTap = {
      img: null,
      startX: 0,
      startY: 0,
      moved: false,
      lastMultiTouchAt: 0,
      lastTap: null
    };

    function handleModalImgTouchStart(e) {
      var img = closestEl(e.target, '[data-testid="media-modal-image"]');
      if (!img) return;
      if (e.touches.length >= 2) {
        modalTap.lastMultiTouchAt = nowMs();
        modalTap.moved = true;
        modalTap.lastTap = null;
        return;
      }
      if (e.touches.length === 1) {
        var t = e.touches[0];
        modalTap.img = img;
        modalTap.startX = t.clientX;
        modalTap.startY = t.clientY;
        modalTap.moved = false;
      }
    }

    function handleModalImgTouchMove(e) {
      if (!modalTap.img) return;
      if (e.touches.length >= 2) {
        modalTap.lastMultiTouchAt = nowMs();
        modalTap.moved = true;
        modalTap.lastTap = null;
        return;
      }
      if (e.touches.length === 1) {
        var t = e.touches[0];
        if (Math.hypot(t.clientX - modalTap.startX, t.clientY - modalTap.startY) > MODAL_DRAG_THRESHOLD_PX) {
          modalTap.moved = true;
        }
      }
    }

    function handleModalImgTouchEnd(e) {
      if (!modalTap.img) return;
      if (e.touches.length > 0) return;
      var img = modalTap.img;
      var moved = modalTap.moved;
      var startX = modalTap.startX;
      var startY = modalTap.startY;
      var now = nowMs();
      modalTap.img = null;

      if (moved || (now - modalTap.lastMultiTouchAt) <= MULTI_TOUCH_COOLDOWN_MS) {
        modalTap.lastTap = null;
        return;
      }

      var scale = parseScale(img.style && img.style.transform ? img.style.transform : '');
      if (scale <= 1.05) {
        modalTap.lastTap = null;
        return;
      }

      var prev = modalTap.lastTap;
      if (prev && prev.img === img &&
          (now - prev.time) <= DOUBLE_TAP_MS &&
          Math.hypot(startX - prev.x, startY - prev.y) <= DOUBLE_TAP_DIST_PX) {
        modalTap.lastTap = null;
        var modalRoot = closestEl(img, '[data-testid="media-modal"]') || doc;
        var resetBtn = modalRoot.querySelector('[data-testid="media-modal-zoom-reset"]');
        if (resetBtn && typeof resetBtn.click === 'function') {
          resetBtn.click();
        }
      } else {
        modalTap.lastTap = { img: img, x: startX, y: startY, time: now };
      }
    }

    /* --------------------------------------------------------------------
     * Global delegated listeners (capture phase)
     * ------------------------------------------------------------------ */

    doc.addEventListener('touchstart', function (e) {
      handleStageTouchStart(e);
      handleVideoTouchStart(e);
      handleModalImgTouchStart(e);
    }, { capture: true, passive: false });

    doc.addEventListener('touchmove', function (e) {
      handleStageTouchMove(e);
      handleVideoTouchMove(e);
      handleModalImgTouchMove(e);
    }, { capture: true, passive: false });

    doc.addEventListener('touchend', function (e) {
      handleStageTouchEnd(e);
      handleVideoTouchEnd(e);
      handleModalImgTouchEnd(e);
    }, { capture: true, passive: true });

    doc.addEventListener('touchcancel', function (e) {
      handleStageTouchEnd(e);
      handleVideoTouchEnd(e);
      modalTap.img = null;
    }, { capture: true, passive: true });

    doc.addEventListener('click', function (e) {
      if (closestEl(e.target, '[data-agy-mz-pill]')) return;
      var now = nowMs();

      var stage = closestEl(e.target, '[data-testid="media-viewport-stage"]');
      if (stage && now < stageGesture.suppressClickUntil) {
        e.preventDefault();
        e.stopPropagation();
        return;
      }

      var video = closestEl(e.target, 'video');
      if (video && videoStates) {
        var vst = videoStates.get(video);
        if (vst && now < vst.suppressClickUntil) {
          e.preventDefault();
          e.stopPropagation();
          return;
        }
      }

      var zoomBtn = closestEl(
        e.target,
        '[data-testid="media-zoom-in"], [data-testid="media-zoom-out"], ' +
        '[data-testid="media-zoom-fit"], [data-testid="media-zoom-reset"], ' +
        '[data-testid="media-zoom-actual"], [data-testid="media-mode-pan"], ' +
        '[data-testid="media-mode-annotate"]'
      );
      if (zoomBtn) {
        var vp = closestEl(zoomBtn, '[data-testid="zoomable-media-viewport"]');
        var st = vp ? vp.querySelector('[data-testid="media-viewport-stage"]') : null;
        if (vp && st) scheduleSyncStage(vp, st);
      }
    }, true);

    doc.addEventListener('dblclick', function (e) {
      var video = closestEl(e.target, 'video');
      if (video && videoStates) {
        var vst = videoStates.get(video);
        if (vst && nowMs() < vst.suppressDblClickUntil) {
          e.preventDefault();
          e.stopPropagation();
        }
      }
    }, true);

    doc.addEventListener('wheel', handleVideoWheel, { capture: true, passive: false });
    doc.addEventListener('mousedown', handleVideoMouseDown, true);
    doc.addEventListener('mousemove', handleVideoMouseMove, false);
    doc.addEventListener('mouseup', handleVideoMouseUp, false);

    doc.addEventListener('emptied', function (e) {
      var video = e.target;
      if (video && video.tagName === 'VIDEO' && videoStates) {
        var vst = videoStates.get(video);
        if (vst) resetVideoZoom(video, vst);
      }
    }, true);

    function syncVideoPlayEvent(e) {
      var video = e.target;
      if (video && video.tagName === 'VIDEO' && videoStates) {
        var vst = videoStates.get(video);
        if (vst && vst.playBtn) updatePillPlayIcon(video, vst);
      }
    }

    doc.addEventListener('play', syncVideoPlayEvent, true);
    doc.addEventListener('pause', syncVideoPlayEvent, true);
    doc.addEventListener('ended', syncVideoPlayEvent, true);

    // Ensure data-agy-mz-stage="stage" is set before the first touch on older WebViews lacking :has()
    syncAllStages();
    if (typeof global.MutationObserver === 'function') {
      var syncTimer = null;
      var observer = new global.MutationObserver(function (mutations) {
        var needSync = false;
        for (var i = 0; i < mutations.length; i++) {
          var added = mutations[i].addedNodes;
          if (!added) continue;
          for (var j = 0; j < added.length; j++) {
            var n = added[j];
            if (n && n.nodeType === 1) {
              if ((n.getAttribute && (n.getAttribute('data-testid') === 'zoomable-media-viewport' ||
                  n.getAttribute('data-testid') === 'media-viewport-stage')) ||
                  (n.querySelector && n.querySelector('[data-testid="media-viewport-stage"]'))) {
                needSync = true;
                break;
              }
            }
          }
          if (needSync) break;
        }
        if (needSync && syncTimer === null) {
          syncTimer = global.setTimeout(function () {
            syncTimer = null;
            syncAllStages();
          }, 150);
        }
      });
      if (doc.documentElement) {
        observer.observe(doc.documentElement, { childList: true, subtree: true });
      }
    }
  } catch (e) {}
}
