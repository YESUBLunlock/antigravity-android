(function(){
/**
 * core/namespace.js - bridge.core bundle scope.
 *
 * Runs first in the bridge.core.js IIFE. Declares the shared scope every other
 * core fragment attaches to: `global`, `CONFIG`, `VERSION`, `warn`, plus the
 * idempotency guard. Window globals stay compatible with the original
 * (`window.__agBridgeCore` is the public API, `window.__AG_BRIDGE_CORE__` the
 * guard).
 */
'use strict';

var AG = (window.__agCore = window.__agCore || {});

if (window.__AG_BRIDGE_CORE__) return;
window.__AG_BRIDGE_CORE__ = true;

var global = window;
var VERSION = '1.0.0';

// Live config: filled by config.js, then kept in sync by csrf.js/endpoints.js.
var CONFIG = window.__APP_CONFIG__ || {};

function warn(where, err) {
  try {
    console.warn('[AGY bridge.core] ' + where + ':', err && err.message ? err.message : err);
  } catch (e) {}
}

/**
 * core/polyfills-process.js - window.process polyfill.
 *
 * main.js assumes an Electron-ish `process`. Provide a POSIX-shaped stub
 * without clobbering a real one.
 */
try {
  if (!window.process || typeof window.process !== 'object') window.process = {};
  var p = window.process;
  if (!p.platform) p.platform = 'linux';
  if (!p.arch) p.arch = 'arm64';
  if (!p.type) p.type = 'renderer';
  p.browser = p.browser !== undefined ? p.browser : true;
  if (!p.env || typeof p.env !== 'object') p.env = {};
  if (!p.versions || typeof p.versions !== 'object') p.versions = {};
  if (typeof p.cwd !== 'function') p.cwd = function () { return CONFIG.workspaceRoot || '/'; };
  if (typeof p.nextTick !== 'function') {
    p.nextTick = function (cb) {
      var args = Array.prototype.slice.call(arguments, 1);
      if (typeof queueMicrotask === 'function') queueMicrotask(function () { cb.apply(null, args); });
      else Promise.resolve().then(function () { cb.apply(null, args); });
    };
  }
} catch (e) { warn('process polyfill', e); }

/**
 * core/config.js - window.__APP_CONFIG__ fill.
 *
 * Fill only missing keys, then publish the merged object back and rebind
 * CONFIG so later fragments see the resolved values.
 */
var appConfig = {
  productName: 'Antigravity',
  appName: 'AGY',
  appVersion: VERSION,
  version: VERSION,
  isStandalone: true,
  platform: 'android',
  arch: 'arm64',
  enginePort: null,
  engineReady: false,
  apiPrefix: '',
  csrfToken: '',
  workspaceRoot: (CONFIG.workspaceRoot || (window.process && window.process.env && window.process.env.HOME) || '/storage/emulated/0'),
  activeCascadeId: null,
  devMode: false
};

try {
  var injected = window.__APP_CONFIG__ || {};
  for (var k in injected) {
    if (Object.prototype.hasOwnProperty.call(injected, k)) appConfig[k] = injected[k];
  }
  window.__APP_CONFIG__ = appConfig;
  CONFIG = appConfig;
} catch (e) { warn('__APP_CONFIG__', e); }

/**
 * core/csrf.js - CSRF token resolution and cookie sync.
 *
 * Sources (first hit wins): explicit global, meta tag, generated fallback.
 * Publishes `csrfToken`/`csrf_token` cookies that main.js and native read.
 */
function readCsrf() {
  try {
    if (window.__AG_CSRF__) return String(window.__AG_CSRF__);
    var m = document.querySelector('meta[name="csrf-token"], meta[name="csrfToken"]');
    if (m && m.getAttribute('content')) return m.getAttribute('content');
  } catch (e) {}
  return CONFIG.csrfToken || 'agy-standalone-token';
}

function syncCsrf() {
  var token = readCsrf();
  CONFIG.csrfToken = token;
  CONFIG.csrf_token = token;
  try {
    if (global.__APP_CONFIG__ && typeof global.__APP_CONFIG__ === 'object') {
      global.__APP_CONFIG__.csrfToken = token;
    }
    if (global.localStorage) {
      global.localStorage.setItem('agy_session_csrf_token', token);
    }
  } catch (e) {}
  try {
    if (document && document.cookie !== undefined) {
      document.cookie = 'csrfToken=' + token + '; path=/; SameSite=Lax';
      document.cookie = 'csrf_token=' + token + '; path=/; SameSite=Lax';
    }
  } catch (e) {}
  return token;
}

syncCsrf();

/**
 * core/endpoints.js - endpoint discovery + core origin resolution.
 *
 * Endpoints come from window.__AG_ENDPOINTS__ or the ?endpoints= query param.
 * `baseOrigin()` prefers a full injected URL, then a bare port mapped to
 * https. Also owns the CSRF header/query helpers shared with fetch-rewrite.
 */
function parseEndpointSpec(raw) {
  var out = {};
  if (!raw) return out;
  if (typeof raw === 'object') {
    for (var k in raw) { if (Object.prototype.hasOwnProperty.call(raw, k)) out[k] = String(raw[k]); }
    return out;
  }
  var s = String(raw).trim();
  if (!s) return out;
  // base64(JSON) or raw JSON
  if (s.charAt(0) === '{') {
    try { return parseEndpointSpec(JSON.parse(s)); } catch (e) {}
  }
  if (/^[A-Za-z0-9+/=]+$/.test(s) && s.length % 4 === 0) {
    try {
      var decoded = global.atob ? global.atob(s) : '';
      if (decoded && decoded.charAt(0) === '{') return parseEndpointSpec(JSON.parse(decoded));
    } catch (e) {}
  }
  // k=v,k2=v2  or k=v&k2=v2
  s.split(/[&,]/).forEach(function (pair) {
    var i = pair.indexOf('=');
    if (i > 0) {
      var k = decodeURIComponent(pair.slice(0, i).trim());
      var v = decodeURIComponent(pair.slice(i + 1).trim());
      if (k) out[k] = v;
    }
  });
  return out;
}

var ENDPOINTS = {};
try {
  ENDPOINTS = parseEndpointSpec(global.__AG_ENDPOINTS__);
  if (global.location && global.location.search) {
    var qp = new URLSearchParams(global.location.search);
    var q = qp.get('endpoints') || qp.get('ag_endpoints');
    if (q) {
      var fromQuery = parseEndpointSpec(q);
      for (var qk in fromQuery) { if (Object.prototype.hasOwnProperty.call(fromQuery, qk)) ENDPOINTS[qk] = fromQuery[qk]; }
    }
    var port = qp.get('port') || qp.get('enginePort');
    if (port) { ENDPOINTS.core_http = 'http://127.0.0.1:' + port; ENDPOINTS.enginePort = port; }
  }
} catch (e) { warn('endpoint parse', e); }
global.__AG_ENDPOINTS__ = ENDPOINTS;

function endpoint(name) {
  if (!name) return null;
  if (ENDPOINTS[name]) return ENDPOINTS[name];
  if (name === 'core' || name === 'core_http' || name === 'engine') return baseOrigin();
  return null;
}

function setEndpoint(name, value) {
  if (!name || value === undefined || value === null) return;
  ENDPOINTS[name] = String(value);
  global.__AG_ENDPOINTS__ = ENDPOINTS;
  return ENDPOINTS[name];
}

// The base origin of the core server. Prefer full injected URLs (the core
// serves ConnectRPC over TLS) over a bare port, which must map to https.
function baseOrigin() {
  if (CONFIG.engineBaseUrl) return String(CONFIG.engineBaseUrl).replace(/\/$/, '');
  if (ENDPOINTS.core) return String(ENDPOINTS.core).replace(/\/$/, '');
  if (ENDPOINTS.core_https) return String(ENDPOINTS.core_https).replace(/\/$/, '');
  if (CONFIG.apiPrefix) return String(CONFIG.apiPrefix).replace(/\/$/, '');
  if (ENDPOINTS.core_http) return String(ENDPOINTS.core_http).replace(/\/$/, '');
  if (CONFIG.enginePort) return 'https://127.0.0.1:' + CONFIG.enginePort;
  if (ENDPOINTS.enginePort) return 'https://127.0.0.1:' + ENDPOINTS.enginePort;
  return '';
}

function coreBase() {
  var p = (CONFIG.enginePort || ENDPOINTS.enginePort || (global.__APP_CONFIG__ && global.__APP_CONFIG__.enginePort) || (global.__AG_ENDPOINTS__ && global.__AG_ENDPOINTS__.enginePort) || 45157);
  return (baseOrigin() || ('https://127.0.0.1:' + p)).replace(/\/$/, '');
}

function ensureCsrf(headers) {
  try {
    if (headers && typeof headers.set === 'function'
        && typeof headers.has === 'function'
        && !headers.has('x-codeium-csrf-token')) {
      headers.set('x-codeium-csrf-token', syncCsrf());
    }
  } catch (e) {}
  return headers;
}

function appendCsrfQuery(url) {
  try {
    if (url.indexOf('csrf_token=') === -1) {
      url += (url.indexOf('?') === -1 ? '?' : '&')
          + 'csrf_token=' + encodeURIComponent(syncCsrf());
    }
  } catch (e) {}
  return url;
}

/**
 * core/fetch-rewrite.js - file:// / relative WebView -> core origin fetch rewrite.
 *
 * Rewrite file:// or relative ConnectRPC URLs onto the core origin, preserving
 * Request + init override precedence, headers, body, and signal while attaching
 * the CSRF token. Idempotent and a no-op for non-RPC / absolute http(s) URLs.
 */
var RPC_MARKERS = ['exa.language_server_pb.', 'exa.host_bridge_pb.', '/exa.'];

function rpcPathFrom(url) {
  if (!url) return null;
  var s = String(url);
  if (/^(https?|blob|data|wss?|chrome-extension):/i.test(s)) return null;
  var best = -1;
  for (var i = 0; i < RPC_MARKERS.length; i++) {
    var at = s.indexOf(RPC_MARKERS[i]);
    if (at >= 0 && (best === -1 || at < best)) best = at;
  }
  if (best === -1) return null;
  return s.slice(best).replace(/^\/+/, '') || null;
}

function isStartupComplete() {
  return !!(
    (CONFIG && CONFIG.engineReady) ||
    (global.__agStartupReady && typeof global.__agStartupReady.isReady === 'function' && global.__agStartupReady.isReady())
  );
}

function isFetchAborted(err, opts) {
  if (opts && opts.signal && opts.signal.aborted) return true;
  if (err && (err.name === 'AbortError' || err.code === 20)) return true;
  return false;
}

function installFetchRewrite() {
  if (global.__AG_FETCH_REWRITE__ || typeof global.fetch !== 'function') return;
  var origFetch = global.fetch.bind(global);

  function fetchWithStartupRetry(u, opts, retries) {
    return origFetch(u, opts).then(function (res) {
      if (CONFIG) CONFIG.engineReady = true;
      return res;
    }).catch(function (err) {
      if (retries > 0 && !isFetchAborted(err, opts)) {
        return new Promise(function (resolve) {
          setTimeout(function () {
            resolve(fetchWithStartupRetry(u, opts, retries - 1));
          }, 120);
        });
      }
      throw err;
    });
  }

  global.fetch = function (resource, init) {
    try {
      // Request object: rebuild against the core origin, respecting init overrides.
      if (resource && typeof resource === 'object' && typeof resource.url === 'string') {
        var rpath = rpcPathFrom(resource.url);
        if (rpath) {
          var targetUrl = appendCsrfQuery(coreBase() + '/' + rpath);
          var reqMethod = ((init && init.method) || resource.method || 'POST').toUpperCase();
          var reqHeaders = new Headers((init && init.headers) || resource.headers || {});
          ensureCsrf(reqHeaders);
          var reqSignal = (init && init.signal) || resource.signal;

          var bodyPromise;
          if (init && init.body !== undefined) {
            bodyPromise = Promise.resolve(init.body);
          } else if (reqMethod === 'GET' || reqMethod === 'HEAD') {
            bodyPromise = Promise.resolve(undefined);
          } else {
            bodyPromise = resource.clone().arrayBuffer().then(function (buf) {
              return buf.byteLength > 0 ? buf : undefined;
            });
          }

          return bodyPromise.then(function (bodyData) {
            var nextOpts = {
              method: reqMethod,
              headers: reqHeaders,
              body: bodyData,
              credentials: (init && init.credentials) || resource.credentials || 'omit'
            };
            if (reqSignal) nextOpts.signal = reqSignal;
            var maxRetries = isStartupComplete() ? 2 : 30;
            return fetchWithStartupRetry(targetUrl, nextOpts, maxRetries);
          });
        }
        return origFetch(resource, init);
      }

      // String URL: the Connect/grpc-web transport's common path.
      if (typeof resource === 'string') {
        var path = rpcPathFrom(resource);
        if (path) {
          var url = appendCsrfQuery(coreBase() + '/' + path);
          var headers = new Headers((init && init.headers) || {});
          ensureCsrf(headers);
          var next = {};
          if (init) {
            for (var k in init) {
              if (Object.prototype.hasOwnProperty.call(init, k)) next[k] = init[k];
            }
          }
          next.headers = headers;

          var maxRetriesStr = isStartupComplete() ? 2 : 30;
          return fetchWithStartupRetry(url, next, maxRetriesStr);
        }
      }
    } catch (e) { warn('fetch rewrite', e); }
    return origFetch(resource, init);
  };
  global.__AG_FETCH_REWRITE__ = true;
}

installFetchRewrite();

/**
 * core/ws-resume.js - StreamAgentStateUpdates & /connect-websocket resume guard.
 *
 * In standalone mode (`liblanguage_server.so --standalone`), ConnectRPC runs
 * over HTTP/2 `fetch` (`https://127.0.0.1:<port>/exa.../StreamAgentStateUpdates`)
 * rather than `/connect-websocket`. When Android backgrounds the Activity (user
 * switches to another app or locks the screen), Chromium freezes the WebView
 * renderer while the Go backend keeps executing tools and saving steps; if updates
 * accumulate for >5s (`pubsub.go`) or the stream stalls while frozen, the pending
 * `reader.read()` can remain stuck in "Working..." upon returning.
 *
 * This module wraps ConnectRPC state streams on complete 5-byte gRPC-Web /
 * Connect envelope boundaries with demand-driven `pull()` backpressure, O(N)
 * chunk queuing, and a linked child AbortController.
 */
var trackedConnectSockets = [];
var trackedStateStreams = [];
var lastResumeProbeAt = 0;
var lastStreamRecycleAt = 0;
var lastHiddenAt = 0;
var lastBlurredAt = 0;
var lastLiveCascadeActivityAt = 0;
var lastNativeActivityReportAt = 0;
var summaryWatchdogTimer = null;

function notifyNativeAgentActivity() {
  var now = Date.now();
  if (now - lastNativeActivityReportAt < 10000) return;
  lastNativeActivityReportAt = now;
  try {
    if (global.Android && typeof global.Android.reportAgentActivity === 'function') {
      global.Android.reportAgentActivity();
    }
  } catch (e) {}
}

var streamResumeStats = {
  activeStreams: 0,
  totalOpened: 0,
  recycledCount: 0,
  summaryWatchdogRecycles: 0,
  lastRecycleReason: null,
  lastRecycleAt: 0
};
global.__agStreamResumeStats = streamResumeStats;

function isConnectWebSocketUrl(url) {
  if (!url) return false;
  return String(url).indexOf('/connect-websocket') !== -1;
}

function isAgentStateStreamUrl(url) {
  if (!url) return false;
  return /\/(?:streamagentstateupdates|jetboxsubscribetosummaries|jetboxsubscribetostate|subscribetomcpserverstates|subscribetosidecars)(?:\?|$)/i.test(String(url));
}

function classifyStreamKind(url) {
  var s = String(url || '');
  if (/\/streamagentstateupdates(?:\?|$)/i.test(s)) return 'agent';
  if (/\/jetboxsubscribetosummaries(?:\?|$)/i.test(s)) return 'summaries';
  return 'other';
}

function isCascadeMutationUrl(url) {
  if (!url) return false;
  return /\/(?:startcascade|sendusercascademessage|cancelcascadeinvocation|forcestopcascadetree)(?:\?|$)/i.test(String(url));
}

function scheduleStaleSummaryCheck() {
  lastLiveCascadeActivityAt = Date.now();
  notifyNativeAgentActivity();
  if (summaryWatchdogTimer) return;
  summaryWatchdogTimer = setTimeout(function () {
    summaryWatchdogTimer = null;
    var now = Date.now();
    var targetTs = lastLiveCascadeActivityAt;
    if (!targetTs) return;
    var snapshot = trackedStateStreams.slice();
    for (var i = 0; i < snapshot.length; i++) {
      var entry = snapshot[i];
      if (!entry || entry.closed || entry.kind !== 'summaries') continue;
      if (now - entry.startedAt < 9000) continue;
      if (entry.lastChunkAt < targetTs - 1500) {
        streamResumeStats.summaryWatchdogRecycles++;
        entry.recycle('stale-summary-sync');
      }
    }
  }, 8500);
}

function buildGrpcWebOkTrailer() {
  // 0x80 = gRPC-Web trailer frame, 16-byte payload "grpc-status: 0\r\n"
  var text = 'grpc-status: 0\r\n';
  var out = new Uint8Array(5 + text.length);
  out[0] = 0x80;
  out[1] = 0;
  out[2] = 0;
  out[3] = 0;
  out[4] = text.length;
  for (var i = 0; i < text.length; i++) {
    out[5 + i] = text.charCodeAt(i) & 0xff;
  }
  return out;
}

function buildConnectEndFrame() {
  // 0x02 = Connect end-of-stream flag, 2-byte payload "{}"
  return new Uint8Array([0x02, 0, 0, 0, 2, 0x7b, 0x7d]);
}

function createChunkQueue() {
  var chunks = [];
  var headOffset = 0;
  var totalBytes = 0;

  return {
    byteLength: function () {
      return totalBytes;
    },
    push: function (u8) {
      if (!u8 || u8.byteLength === 0) return;
      chunks.push(u8);
      totalBytes += u8.byteLength;
    },
    peekUint32At1: function () {
      if (totalBytes < 5) return -1;
      var first = chunks[0];
      if (first.byteLength - headOffset >= 5) {
        var dv = new DataView(first.buffer, first.byteOffset + headOffset, 5);
        return dv.getUint32(1, false);
      }
      var hdr = new Uint8Array(5);
      var copied = 0;
      var ci = 0;
      var off = headOffset;
      while (copied < 5 && ci < chunks.length) {
        var c = chunks[ci];
        var avail = c.byteLength - off;
        var take = Math.min(5 - copied, avail);
        hdr.set(c.subarray(off, off + take), copied);
        copied += take;
        ci++;
        off = 0;
      }
      return new DataView(hdr.buffer, 0, 5).getUint32(1, false);
    },
    readBytes: function (n) {
      if (n <= 0 || totalBytes === 0) return new Uint8Array(0);
      var count = Math.min(n, totalBytes);
      var first = chunks[0];
      if (first.byteLength - headOffset >= count) {
        var slice = first.slice(headOffset, headOffset + count);
        headOffset += count;
        totalBytes -= count;
        if (headOffset >= first.byteLength) {
          chunks.shift();
          headOffset = 0;
        }
        return slice;
      }
      var out = new Uint8Array(count);
      var written = 0;
      while (written < count && chunks.length > 0) {
        var cur = chunks[0];
        var avail = cur.byteLength - headOffset;
        var take = Math.min(count - written, avail);
        out.set(cur.subarray(headOffset, headOffset + take), written);
        written += take;
        headOffset += take;
        totalBytes -= take;
        if (headOffset >= cur.byteLength) {
          chunks.shift();
          headOffset = 0;
        }
      }
      return out;
    },
    drainAll: function () {
      return this.readBytes(totalBytes);
    }
  };
}

function syncStreamCount() {
  streamResumeStats.activeStreams = trackedStateStreams.length;
}

function recycleTrackedStateStreams(reason, awayDurationMs) {
  var now = Date.now();
  if (now - lastStreamRecycleAt < 450) return;
  if (reason !== 'agy:host-resume' && awayDurationMs < 1500) return;
  lastStreamRecycleAt = now;

  var snapshot = trackedStateStreams.slice();
  for (var i = 0; i < snapshot.length; i++) {
    var entry = snapshot[i];
    if (!entry || entry.closed) continue;
    // Do not interrupt a brand-new stream opened less than 1.2s ago.
    if (now - entry.startedAt < 1200) continue;
    entry.recycle(reason || 'resume');
  }
}

function probeTrackedSockets(reason, explicitAwayMs) {
  var now = Date.now();
  var hiddenDurationMs = lastHiddenAt > 0 ? Math.max(0, now - lastHiddenAt) : 0;
  var awayDurationMs = Math.max(hiddenDurationMs, explicitAwayMs || 0);
  if (!global.document || global.document.visibilityState === 'visible') {
    lastHiddenAt = 0;
  }

  recycleTrackedStateStreams(reason, awayDurationMs);

  if (now - lastResumeProbeAt < 250) return;
  lastResumeProbeAt = now;

  for (var i = trackedConnectSockets.length - 1; i >= 0; i--) {
    (function (entry) {
      var ws = entry.ws;
      if (!ws || ws.readyState === 2 || ws.readyState === 3) {
        var idx = trackedConnectSockets.indexOf(entry);
        if (idx !== -1) trackedConnectSockets.splice(idx, 1);
        return;
      }
      if (ws.readyState !== 1) return;

      if (entry.probeTimer) {
        clearTimeout(entry.probeTimer);
        entry.probeTimer = null;
      }
      var seqBefore = entry.inboundSeq;
      try {
        ws.send(JSON.stringify({
          streamId: 'agy-resume-' + now + '-' + Math.random().toString(36).slice(2, 8),
          type: 'ping'
        }));
      } catch (e) {
        try { ws.close(4000, 'agy-resume-send-failed'); } catch (closeErr) {}
        return;
      }

      entry.probeTimer = setTimeout(function () {
        entry.probeTimer = null;
        if (ws.readyState === 1 && entry.inboundSeq === seqBefore) {
          try {
            console.warn('[AGY ws-resume] zombie /connect-websocket after ' + (reason || 'resume') + '; forcing reconnect');
            ws.close(4000, 'agy-resume-probe-timeout');
          } catch (e) {}
        }
      }, 1200);
    })(trackedConnectSockets[i]);
  }
}

function installFetchStreamResumeGuard() {
  if (global.__AG_STREAM_RESUME_GUARD__ || typeof global.fetch !== 'function'
      || typeof global.ReadableStream !== 'function' || typeof global.Response !== 'function') {
    return;
  }
  var prevFetch = global.fetch.bind(global);

  global.fetch = function (resource, init) {
    var urlStr = '';
    try {
      if (typeof resource === 'string') urlStr = resource;
      else if (resource && typeof resource.url === 'string') urlStr = resource.url;
    } catch (e) {}

    if (isCascadeMutationUrl(urlStr)) {
      scheduleStaleSummaryCheck();
    }

    if (!isAgentStateStreamUrl(urlStr) || typeof AbortController !== 'function') {
      return prevFetch(resource, init);
    }

    var parentSignal = (init && init.signal) || (resource && typeof resource === 'object' ? resource.signal : null);
    var childAc = new AbortController();
    var onParentAbort = null;
    var parentListenerCleaned = false;

    function cleanupParentAbort() {
      if (parentListenerCleaned) return;
      parentListenerCleaned = true;
      if (parentSignal && onParentAbort && typeof parentSignal.removeEventListener === 'function') {
        try { parentSignal.removeEventListener('abort', onParentAbort); } catch (e) {}
      }
      onParentAbort = null;
    }

    if (parentSignal) {
      if (parentSignal.aborted) {
        try { childAc.abort(); } catch (e) {}
      } else if (typeof parentSignal.addEventListener === 'function') {
        onParentAbort = function () {
          parentListenerCleaned = true;
          try { childAc.abort(); } catch (e) {}
        };
        parentSignal.addEventListener('abort', onParentAbort, { once: true });
      }
    }

    var nextInit = {};
    try {
      if (init && typeof init === 'object') {
        for (var k in init) {
          if (Object.prototype.hasOwnProperty.call(init, k)) nextInit[k] = init[k];
        }
      }
      nextInit.signal = childAc.signal;
    } catch (syncErr) {
      cleanupParentAbort();
      throw syncErr;
    }

    var fetchPromise;
    try {
      fetchPromise = prevFetch(resource, nextInit);
    } catch (syncFetchErr) {
      cleanupParentAbort();
      throw syncFetchErr;
    }

    return fetchPromise.then(function (res) {
      if (!res || !res.ok || !res.body || typeof res.body.getReader !== 'function') {
        cleanupParentAbort();
        return res;
      }

      var contentType = '';
      try {
        contentType = String((res.headers && res.headers.get('content-type')) || '').toLowerCase();
      } catch (e) {}
      var isConnectProto = contentType.indexOf('application/connect+') !== -1;

      var reader = res.body.getReader();
      var queue = createChunkQueue();
      var streamCtrl = null;
      var pumping = false;
      var entry = {
        kind: classifyStreamKind(urlStr),
        startedAt: Date.now(),
        lastChunkAt: Date.now(),
        closed: false,
        recycle: null
      };

      function detachEntry() {
        if (entry.closed) return;
        entry.closed = true;
        var idx = trackedStateStreams.indexOf(entry);
        if (idx !== -1) trackedStateStreams.splice(idx, 1);
        syncStreamCount();
        cleanupParentAbort();
      }

      function drainCompleteEnvelopes() {
        while (queue.byteLength() >= 5) {
          var len = queue.peekUint32At1();
          if (len > 67108864) {
            streamCtrl.enqueue(queue.drainAll());
            break;
          }
          if (queue.byteLength() < 5 + len) break;
          var frame = queue.readBytes(5 + len);
          var nowChunk = Date.now();
          entry.lastChunkAt = nowChunk;
          if (entry.kind === 'agent' && nowChunk - entry.startedAt >= 2000) {
            scheduleStaleSummaryCheck();
          }
          streamCtrl.enqueue(frame);
        }
      }

      function pumpIfNeeded() {
        if (pumping || entry.closed || !streamCtrl) return;
        if (typeof streamCtrl.desiredSize === 'number' && streamCtrl.desiredSize <= 0) {
          return;
        }
        pumping = true;
        reader.read().then(function (chunk) {
          pumping = false;
          if (entry.closed) return;
          if (chunk.done) {
            detachEntry();
            try {
              if (queue.byteLength() > 0) streamCtrl.enqueue(queue.drainAll());
              streamCtrl.close();
            } catch (e) {}
            return;
          }
          if (chunk.value && chunk.value.byteLength > 0) {
            queue.push(chunk.value);
            try {
              drainCompleteEnvelopes();
            } catch (e) {
              detachEntry();
              try { reader.cancel().catch(function () {}); } catch (ce) {}
              try { streamCtrl.error(e); } catch (err2) {}
              return;
            }
          }
          pumpIfNeeded();
        }).catch(function (err) {
          pumping = false;
          if (entry.closed) return;
          detachEntry();
          try { streamCtrl.error(err); } catch (e) {}
        });
      }

      entry.recycle = function (reason) {
        if (entry.closed) return;
        detachEntry();
        streamResumeStats.recycledCount++;
        streamResumeStats.lastRecycleReason = reason;
        streamResumeStats.lastRecycleAt = Date.now();
        try {
          if (streamCtrl) {
            streamCtrl.enqueue(isConnectProto ? buildConnectEndFrame() : buildGrpcWebOkTrailer());
            streamCtrl.close();
          }
        } catch (e) {}
        try { childAc.abort(); } catch (e) {}
        try { reader.cancel().catch(function () {}); } catch (e) {}
      };

      trackedStateStreams.push(entry);
      streamResumeStats.totalOpened++;
      syncStreamCount();

      var wrappedBody = new ReadableStream({
        start: function (controller) {
          streamCtrl = controller;
          pumpIfNeeded();
        },
        pull: function (controller) {
          streamCtrl = controller;
          pumpIfNeeded();
        },
        cancel: function (reason) {
          detachEntry();
          try { childAc.abort(); } catch (e) {}
          try { return reader.cancel(reason); } catch (e) {}
        }
      }, { highWaterMark: 8 });

      return new Response(wrappedBody, {
        status: res.status,
        statusText: res.statusText,
        headers: res.headers
      });
    }, function (fetchErr) {
      cleanupParentAbort();
      throw fetchErr;
    });
  };

  global.__AG_STREAM_RESUME_GUARD__ = true;
}

function installWebSocketResumeGuard() {
  if (global.__AG_WS_RESUME_GUARD__) return;

  if (typeof global.WebSocket === 'function') {
    var NativeWebSocket = global.WebSocket;

    function WrappedWebSocket(url, protocols) {
      var ws = (arguments.length > 1 && protocols !== undefined)
        ? new NativeWebSocket(url, protocols)
        : new NativeWebSocket(url);

      if (isConnectWebSocketUrl(url)) {
        var entry = { ws: ws, inboundSeq: 0, probeTimer: null };
        trackedConnectSockets.push(entry);
        ws.addEventListener('message', function () {
          entry.inboundSeq++;
          if (entry.probeTimer) {
            clearTimeout(entry.probeTimer);
            entry.probeTimer = null;
          }
        });
        var cleanup = function () {
          if (entry.probeTimer) {
            clearTimeout(entry.probeTimer);
            entry.probeTimer = null;
          }
          var idx = trackedConnectSockets.indexOf(entry);
          if (idx !== -1) trackedConnectSockets.splice(idx, 1);
        };
        ws.addEventListener('close', cleanup);
        ws.addEventListener('error', cleanup);
      }
      return ws;
    }

    WrappedWebSocket.prototype = NativeWebSocket.prototype;
    WrappedWebSocket.CONNECTING = NativeWebSocket.CONNECTING;
    WrappedWebSocket.OPEN = NativeWebSocket.OPEN;
    WrappedWebSocket.CLOSING = NativeWebSocket.CLOSING;
    WrappedWebSocket.CLOSED = NativeWebSocket.CLOSED;
    try {
      Object.setPrototypeOf(WrappedWebSocket, NativeWebSocket);
    } catch (e) {}

    global.WebSocket = WrappedWebSocket;
  }

  installFetchStreamResumeGuard();

  global.addEventListener('agy:host-resume', function () {
    probeTrackedSockets('agy:host-resume');
  });
  if (global.document && typeof global.document.addEventListener === 'function') {
    global.document.addEventListener('visibilitychange', function () {
      if (global.document.visibilityState === 'hidden') {
        lastHiddenAt = Date.now();
      } else if (global.document.visibilityState === 'visible') {
        probeTrackedSockets('visibilitychange');
      }
    });
  }
  global.addEventListener('pagehide', function () {
    lastHiddenAt = Date.now();
  });
  global.addEventListener('pageshow', function (ev) {
    if (ev && ev.persisted) probeTrackedSockets('pageshow', 2000);
  });
  global.addEventListener('blur', function () {
    lastBlurredAt = Date.now();
  });
  global.addEventListener('focus', function () {
    var blurMs = lastBlurredAt > 0 ? Math.max(0, Date.now() - lastBlurredAt) : 0;
    lastBlurredAt = 0;
    if (blurMs >= 2000) {
      probeTrackedSockets('window-focus', blurMs);
    }
  });

  global.__AG_WS_RESUME_GUARD__ = true;
}

installWebSocketResumeGuard();

/**
 * core/updater-bridge.js - exposes window.electronUpdater backed by Android's
 * native AppUpdateManager, plus:
 *   1. Mobile floating update banner (#agy-mobile-update-pill) when state is
 *      "ready" and the desktop header AppUpdateButton is not mounted/visible
 *      (e.g. mobileLayout on viewports < 640px).
 *   2. Native-styled "Application Updates" section inside Settings -> Application
 *      (#agy-settings-updates-section) for manual Check for Updates / Restart
 *      to Update on all screen sizes.
 */

var updaterListeners = [];
var lastUpdaterState = { type: 'idle' };
var dismissedBannerVersion = null;
var updaterDomSyncQueued = false;

function setTextIfChanged(el, text) {
  var localized = (typeof window.__agTranslateString === 'function')
    ? window.__agTranslateString(text)
    : text;
  if (el && el.textContent !== localized) {
    el.textContent = localized;
  }
}

function setAttrIfChanged(el, name, val) {
  if (el && el.getAttribute(name) !== val) {
    el.setAttribute(name, val);
  }
}

function setClassIfChanged(el, cls) {
  if (el && el.className !== cls) {
    el.className = cls;
  }
}

function setCssIfChanged(el, css) {
  if (!el) return;
  if (el.getAttribute('data-agy-css') !== css) {
    el.style.cssText = css;
    el.setAttribute('data-agy-css', css);
  }
}

function isOwnedUpdaterNode(node) {
  var cur = node;
  while (cur && cur !== document.body && cur !== document.documentElement) {
    if (cur.nodeType === 1 && (cur.id === 'agy-mobile-update-pill' || cur.id === 'agy-settings-language-section' || cur.id === 'agy-settings-updates-section' || cur.id === 'agy-settings-backup-section' || cur.id === 'agy-settings-toolbar-section' || cur.id === 'agy-settings-power-section' || cur.id === 'agy-settings-custom-api-section' || cur.id === 'agy-settings-permissions-section' || cur.id === 'agy-application-settings-anchor')) {
      return true;
    }
    cur = cur.parentNode;
  }
  return false;
}

function getInstalledAppVersion() {
  try {
    if (window.Android && typeof window.Android.getAppVersion === 'function') {
      var v = window.Android.getAppVersion();
      if (v) return String(v);
    }
  } catch (e) {}
  return (CONFIG && CONFIG.appVersion) || VERSION || '2.41.1';
}

function readNativeUpdaterState() {
  try {
    if (window.Android && typeof window.Android.getUpdateStateJson === 'function') {
      var raw = window.Android.getUpdateStateJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed.type === 'string') {
          lastUpdaterState = parsed;
        }
      }
    }
  } catch (e) {
    warn('updater.getState', e);
  }
  return lastUpdaterState;
}

function isNativeUpdateButtonVisible() {
  if (typeof document === 'undefined') return false;
  var btn = document.querySelector('[data-testid="app-update-button"]');
  if (!btn) return false;
  if (btn.offsetWidth <= 0 || btn.offsetHeight <= 0) return false;
  try {
    var st = window.getComputedStyle(btn);
    if (st && (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0')) {
      return false;
    }
  } catch (e) {}
  return true;
}

function isLightThemeActive() {
  try {
    if (document && document.documentElement) {
      if (document.documentElement.classList.contains('light')) return true;
      if (document.documentElement.classList.contains('dark')) return false;
    }
    if (window.Android && typeof window.Android.getTheme === 'function') {
      return window.Android.getTheme() === 'light';
    }
  } catch (e) {}
  return false;
}

function applyMobileUpdatePillTheme(pill) {
  if (!pill) return;
  var light = isLightThemeActive();
  pill.style.backgroundColor = light ? '#ffffff' : '#1c1c1e';
  pill.style.color = light ? '#18181b' : '#f4f4f5';
  pill.style.border = light ? '1px solid #d4d4d8' : '1px solid #323236';
  pill.style.boxShadow = light
    ? '0 4px 16px rgba(0,0,0,0.12)'
    : '0 4px 16px rgba(0,0,0,0.55)';
}

function ensureNoPulseStyle() {
  if (typeof document === 'undefined' || !document.head) return;
  if (document.getElementById('agy-updater-no-pulse')) return;
  var style = document.createElement('style');
  style.id = 'agy-updater-no-pulse';
  style.textContent = [
    '[data-testid="app-update-button"], [data-testid="app-update-button"] * { animation: none !important; }',
    '[data-testid="app-update-button"].animate-bg-color-pulse { background-color: var(--primary, #3b82f6) !important; }',
    '[data-testid="app-update-button"].animate-color-pulse { color: #3b82f6 !important; }'
  ].join('\n');
  document.head.appendChild(style);
}

function renderMobileUpdatePill() {
  if (typeof document === 'undefined' || !document.body) return;
  ensureNoPulseStyle();
  var existing = document.getElementById('agy-mobile-update-pill');
  var st = lastUpdaterState || { type: 'idle' };
  var readyVer = st.type === 'ready' && st.update && st.update.version ? String(st.update.version) : '';

  if (!readyVer || dismissedBannerVersion === readyVer || isNativeUpdateButtonVisible()) {
    if (existing && existing.parentNode) {
      existing.parentNode.removeChild(existing);
    }
    return;
  }

  if (!existing) {
    existing = document.createElement('div');
    existing.id = 'agy-mobile-update-pill';
    existing.setAttribute('role', 'region');
    existing.setAttribute('aria-label', 'Application update available');
    existing.style.cssText = [
      'position:fixed',
      'top:54px',
      'left:12px',
      'right:12px',
      'max-width:440px',
      'margin:0 auto',
      'z-index:9998',
      'padding:10px 12px',
      'display:flex',
      'align-items:center',
      'justify-content:space-between',
      'gap:10px',
      'border-radius:10px',
      'opacity:1'
    ].join(';');
    applyMobileUpdatePillTheme(existing);

    var left = document.createElement('div');
    left.style.cssText = 'display:flex;align-items:center;min-width:0;flex:1;';

    var textCol = document.createElement('div');
    textCol.style.cssText = 'display:flex;flex-direction:column;min-width:0;';

    var titleEl = document.createElement('span');
    titleEl.id = 'agy-mobile-update-pill-title';
    titleEl.style.cssText = 'font-size:13px;font-weight:600;line-height:1.25;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;';

    var subEl = document.createElement('span');
    subEl.id = 'agy-mobile-update-pill-sub';
    subEl.style.cssText = 'font-size:11px;opacity:0.75;line-height:1.25;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;';
    setTextIfChanged(subEl, 'Ready to install');

    textCol.appendChild(titleEl);
    textCol.appendChild(subEl);
    left.appendChild(textCol);

    var right = document.createElement('div');
    right.style.cssText = 'display:flex;align-items:center;gap:6px;flex-shrink:0;';

    var installBtn = document.createElement('button');
    installBtn.id = 'agy-mobile-update-pill-btn';
    installBtn.type = 'button';
    installBtn.setAttribute('data-testid', 'agy-mobile-update-install');
    installBtn.style.cssText = [
      'background:#3b82f6',
      'color:#ffffff',
      'border:none',
      'border-radius:9999px',
      'padding:6px 12px',
      'font-size:12px',
      'font-weight:600',
      'line-height:1.2',
      'cursor:pointer'
    ].join(';');
    setTextIfChanged(installBtn, 'Install');
    installBtn.addEventListener('click', function() {
      window.electronUpdater.applyUpdate();
    });

    var closeBtn = document.createElement('button');
    closeBtn.type = 'button';
    closeBtn.setAttribute('aria-label', 'Dismiss update banner');
    closeBtn.style.cssText = [
      'background:transparent',
      'color:inherit',
      'opacity:0.65',
      'border:none',
      'border-radius:6px',
      'padding:4px 6px',
      'font-size:14px',
      'line-height:1',
      'cursor:pointer'
    ].join(';');
    closeBtn.textContent = '\u2715';
    closeBtn.addEventListener('click', function() {
      var curVer = existing.getAttribute('data-version') || readyVer;
      dismissedBannerVersion = curVer;
      if (existing.parentNode) {
        existing.parentNode.removeChild(existing);
      }
    });

    right.appendChild(installBtn);
    right.appendChild(closeBtn);
    existing.appendChild(left);
    existing.appendChild(right);
    document.body.appendChild(existing);
  }

  applyMobileUpdatePillTheme(existing);
  setAttrIfChanged(existing, 'data-version', readyVer);
  var tNode = document.getElementById('agy-mobile-update-pill-title');
  var sNode = document.getElementById('agy-mobile-update-pill-sub');
  var bNode = document.getElementById('agy-mobile-update-pill-btn');
  setTextIfChanged(tNode, 'New version v' + readyVer);
  setTextIfChanged(sNode, 'Ready to install');
  setTextIfChanged(bNode, 'Install');
}

function renderSettingsUpdatesSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var sec = document.getElementById('agy-settings-updates-section');
  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-updates-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.className = 'm-0 font-medium';
    h3.textContent = 'Application Updates';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    var row = document.createElement('div');
    row.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-4 items-center';

    var left = document.createElement('div');
    left.className = 'flex-1 flex flex-col gap-0.5';

    var titleLine = document.createElement('div');
    titleLine.className = 'flex items-center gap-1.5 flex-wrap';

    var labelSpan = document.createElement('span');
    labelSpan.textContent = 'Antigravity for Android';

    var badgeSpan = document.createElement('span');
    badgeSpan.id = 'agy-settings-updates-badge';
    badgeSpan.className = 'text-[10px] font-semibold leading-none bg-secondary text-secondary-foreground px-1.5 py-0.5 rounded-full select-none border border-border';

    titleLine.appendChild(labelSpan);
    titleLine.appendChild(badgeSpan);

    var descSpan = document.createElement('span');
    descSpan.id = 'agy-settings-updates-desc';
    descSpan.className = 'text-sm text-muted-foreground';

    left.appendChild(titleLine);
    left.appendChild(descSpan);

    var right = document.createElement('div');
    right.className = 'shrink-0';

    var actionBtn = document.createElement('button');
    actionBtn.id = 'agy-settings-updates-btn';
    actionBtn.type = 'button';
    actionBtn.setAttribute('data-testid', 'agy-settings-updates-btn');
    actionBtn.addEventListener('click', function() {
      var stNow = lastUpdaterState || { type: 'idle' };
      if (stNow.type === 'ready') {
        window.electronUpdater.applyUpdate();
      } else if (stNow.type !== 'checking for updates' && stNow.type !== 'downloading') {
        window.electronUpdater.checkForUpdates();
      }
    });

    right.appendChild(actionBtn);
    row.appendChild(left);
    row.appendChild(right);
    card.appendChild(row);
    sec.appendChild(hdrWrap);
    sec.appendChild(card);

    var langSec0 = document.getElementById('agy-settings-language-section');
    var afterLang0 = (langSec0 && langSec0.parentElement === container) ? langSec0.nextSibling : container.firstChild;
    container.insertBefore(sec, afterLang0);
  } else {
    var langSec1 = document.getElementById('agy-settings-language-section');
    var validLang = (langSec1 && langSec1.parentElement === container) ? langSec1 : null;
    var desiredPos = validLang ? validLang.nextSibling : container.firstChild;
    if (sec.parentElement !== container || (validLang && sec.previousSibling !== validLang)) {
      container.insertBefore(sec, desiredPos);
    }
  }

  var installedVer = getInstalledAppVersion();
  var st = lastUpdaterState || { type: 'idle' };
  var targetVer = st.update && st.update.version ? String(st.update.version) : '';

  var badge = document.getElementById('agy-settings-updates-badge');
  var desc = document.getElementById('agy-settings-updates-desc');
  var btn = document.getElementById('agy-settings-updates-btn');
  if (!badge || !desc || !btn) return;

  if (st.type === 'ready' && targetVer) {
    setTextIfChanged(badge, 'v' + installedVer + ' \u2192 v' + targetVer);
    setTextIfChanged(desc, 'v' + targetVer + ' is ready to install.');
    if (btn.disabled !== false) btn.disabled = false;
    setTextIfChanged(btn, 'Install Update');
    setClassIfChanged(btn, 'px-3 py-1.5 rounded-full text-xs font-semibold cursor-pointer border-none');
    setCssIfChanged(btn, 'background:#3b82f6;color:#ffffff;border:none;border-radius:9999px;padding:6px 13px;font-size:12px;font-weight:600;cursor:pointer;');
  } else if (st.type === 'downloading' || st.type === 'available for download') {
    setTextIfChanged(badge, 'v' + installedVer);
    setTextIfChanged(desc, targetVer ? ('Downloading v' + targetVer + '\u2026') : 'Downloading update\u2026');
    if (btn.disabled !== true) btn.disabled = true;
    setTextIfChanged(btn, 'Downloading\u2026');
    setClassIfChanged(btn, 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-muted-foreground border border-border opacity-70');
    setCssIfChanged(btn, '');
  } else if (st.type === 'checking for updates') {
    setTextIfChanged(badge, 'v' + installedVer);
    setTextIfChanged(desc, 'Checking for updates\u2026');
    if (btn.disabled !== true) btn.disabled = true;
    setTextIfChanged(btn, 'Checking\u2026');
    setClassIfChanged(btn, 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-muted-foreground border border-border opacity-70');
    setCssIfChanged(btn, '');
  } else {
    setTextIfChanged(badge, 'v' + installedVer);
    setTextIfChanged(desc, 'Checks for updates on startup.');
    if (btn.disabled !== false) btn.disabled = false;
    setTextIfChanged(btn, 'Check for Updates');
    setClassIfChanged(btn, 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground hover:opacity-90 border border-border cursor-pointer');
    setCssIfChanged(btn, '');
  }
}

function scheduleUpdaterDomSync() {
  if (updaterDomSyncQueued || typeof window === 'undefined') return;
  updaterDomSyncQueued = true;
  var raf = window.requestAnimationFrame || function(fn) { return setTimeout(fn, 16); };
  raf(function() {
    updaterDomSyncQueued = false;
    try {
      renderMobileUpdatePill();
      renderSettingsUpdatesSection();
      if (typeof renderSettingsBackupSection === 'function') {
        renderSettingsBackupSection();
      }
      if (typeof renderSettingsToolbarSection === 'function') {
        renderSettingsToolbarSection();
      }
      if (typeof renderSettingsPowerSection === 'function') {
        renderSettingsPowerSection();
      }
      if (typeof renderSettingsCustomApiSection === 'function') {
        renderSettingsCustomApiSection();
      }
      if (typeof renderSettingsPermissionsSection === 'function') {
        renderSettingsPermissionsSection();
      }
    } catch (e) {
      warn('updater.domSync', e);
    }
  });
}

window.__agRefreshApplicationBridgeSections = scheduleUpdaterDomSync;

readNativeUpdaterState();

window.__agOnUpdaterStateChanged = function(nextState) {
  try {
    var parsed = typeof nextState === 'string' ? JSON.parse(nextState) : nextState;
    if (!parsed || typeof parsed.type !== 'string') {
      return;
    }
    lastUpdaterState = parsed;
    var snapshot = updaterListeners.slice();
    for (var i = 0; i < snapshot.length; i++) {
      try {
        snapshot[i](parsed);
      } catch (cbErr) {
        warn('updater.listener', cbErr);
      }
    }
    scheduleUpdaterDomSync();
  } catch (e) {
    warn('updater.onStateChanged', e);
  }
};

window.electronUpdater = {
  onStateChanged: function(callback) {
    if (typeof callback !== 'function') {
      return function() {};
    }
    updaterListeners.push(callback);
    var cur = readNativeUpdaterState();
    if (cur && cur.type && cur.type !== 'idle') {
      Promise.resolve().then(function() {
        try {
          callback(cur);
        } catch (e) {}
      });
    }
    scheduleUpdaterDomSync();
    return function() {
      var idx = updaterListeners.indexOf(callback);
      if (idx >= 0) {
        updaterListeners.splice(idx, 1);
      }
    };
  },
  getState: function() {
    var st = readNativeUpdaterState();
    scheduleUpdaterDomSync();
    return Promise.resolve(st);
  },
  checkForUpdates: function() {
    try {
      if (window.Android && typeof window.Android.checkForAppUpdates === 'function') {
        window.Android.checkForAppUpdates(true);
      }
    } catch (e) {
      warn('updater.checkForUpdates', e);
    }
    return Promise.resolve();
  },
  applyUpdate: function() {
    try {
      if (window.Android && typeof window.Android.applyAppUpdate === 'function') {
        window.Android.applyAppUpdate();
      }
    } catch (e) {
      warn('updater.applyUpdate', e);
    }
    return Promise.resolve();
  },
  quitAndInstall: function() {
    try {
      if (window.Android && typeof window.Android.applyAppUpdate === 'function') {
        window.Android.applyAppUpdate();
      }
    } catch (e) {
      warn('updater.quitAndInstall', e);
    }
    return Promise.resolve();
  }
};

function installUpdaterDomWatchers() {
  if (typeof document === 'undefined' || typeof window === 'undefined') return;
  if (!document.body) {
    document.addEventListener('DOMContentLoaded', installUpdaterDomWatchers, { once: true });
    return;
  }
  scheduleUpdaterDomSync();
  window.addEventListener('resize', scheduleUpdaterDomSync, { passive: true });
  window.addEventListener('__ag_theme_change', scheduleUpdaterDomSync);
  window.addEventListener('agy:host-resume', function() {
    readNativeUpdaterState();
    if (typeof readNativeBackupState === 'function') readNativeBackupState();
    if (typeof readNativePermissionsState === 'function') readNativePermissionsState();
    scheduleUpdaterDomSync();
  });
  document.addEventListener('visibilitychange', function() {
    if (document.visibilityState === 'visible') {
      readNativeUpdaterState();
      if (typeof readNativeBackupState === 'function') readNativeBackupState();
      if (typeof readNativePermissionsState === 'function') readNativePermissionsState();
      scheduleUpdaterDomSync();
    }
  });
  if (typeof MutationObserver !== 'undefined') {
    var obs = new MutationObserver(function(mutations) {
      if (!mutations || mutations.length === 0) return;
      var hasExternalChange = false;
      for (var i = 0; i < mutations.length; i++) {
        if (!isOwnedUpdaterNode(mutations[i].target)) {
          hasExternalChange = true;
          break;
        }
      }
      if (hasExternalChange) {
        scheduleUpdaterDomSync();
      }
    });
    obs.observe(document.body, { childList: true, subtree: true });
  }
}

installUpdaterDomWatchers();

setTimeout(function() {
  try {
    if (window.Android && typeof window.Android.checkForAppUpdates === 'function') {
      window.Android.checkForAppUpdates(false);
    }
  } catch (e) {}
}, 9000);

setInterval(function() {
  try {
    if (window.Android && typeof window.Android.checkForAppUpdates === 'function') {
      window.Android.checkForAppUpdates(false);
    }
  } catch (e) {}
}, 60 * 60 * 1000);

/**
 * core/backup-bridge.js - mounts the native "Backup & Restore" section inside
 * Settings -> Application (#agy-settings-backup-section) directly beneath
 * #agy-settings-updates-section, backed by com.agy.backup.BackupManager.
 */

var lastBackupState = {
  type: 'idle',
  message: '',
  percent: 0,
  conversations: true,
  skillsPlugins: true,
  projects: true,
  statsReady: false,
  convBytes: 0,
  convFiles: 0,
  skillsBytes: 0,
  skillsFiles: 0,
  projBytes: 0,
  projFiles: 0
};
var backupStatsRequestedOnMount = false;

function formatBackupBytes(bytes) {
  var b = Number(bytes) || 0;
  if (b <= 0) return '0 B';
  if (b < 1024) return b + ' B';
  var kb = b / 1024;
  if (kb < 1024) return kb.toFixed(1) + ' KB';
  var mb = kb / 1024;
  if (mb < 1024) return mb.toFixed(1) + ' MB';
  return (mb / 1024).toFixed(2) + ' GB';
}

function readNativeBackupState() {
  try {
    if (window.Android && typeof window.Android.getBackupStateJson === 'function') {
      var raw = window.Android.getBackupStateJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed.type === 'string') {
          lastBackupState = parsed;
        }
      }
    }
  } catch (e) {
    warn('backup.getState', e);
  }
  return lastBackupState;
}

function createScopeCheckbox(id, labelSpanId, labelText, initialChecked, onChange) {
  var lbl = document.createElement('label');
  lbl.setAttribute('for', id);
  lbl.className = 'inline-flex items-center gap-2 text-xs select-none cursor-pointer py-1 pr-2';

  var inp = document.createElement('input');
  inp.type = 'checkbox';
  inp.id = id;
  inp.checked = !!initialChecked;
  inp.style.cssText = 'width:15px;height:15px;accent-color:#3b82f6;cursor:pointer;margin:0;';
  inp.addEventListener('change', onChange);

  var span = document.createElement('span');
  span.id = labelSpanId;
  span.textContent = labelText;

  lbl.appendChild(inp);
  lbl.appendChild(span);
  return lbl;
}

function syncBackupOptionsToNative() {
  var cEl = document.getElementById('agy-backup-opt-conv');
  var sEl = document.getElementById('agy-backup-opt-skills');
  var pEl = document.getElementById('agy-backup-opt-proj');
  var c = cEl ? !!cEl.checked : true;
  var s = sEl ? !!sEl.checked : true;
  var p = pEl ? !!pEl.checked : true;

  lastBackupState.conversations = c;
  lastBackupState.skillsPlugins = s;
  lastBackupState.projects = p;
  if (lastBackupState.type === 'success' || lastBackupState.type === 'error') {
    lastBackupState.type = 'idle';
    lastBackupState.message = '';
    lastBackupState.percent = 0;
  }
  renderSettingsBackupSection();

  try {
    if (window.Android && typeof window.Android.setBackupOptions === 'function') {
      window.Android.setBackupOptions(c, s, p);
    }
  } catch (e) {
    warn('backup.setOptions', e);
  }
}

function renderSettingsBackupSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) {
    backupStatsRequestedOnMount = false;
    return;
  }
  if (!backupStatsRequestedOnMount) {
    backupStatsRequestedOnMount = true;
    try {
      if (window.Android && typeof window.Android.refreshBackupStats === 'function') {
        window.Android.refreshBackupStats(false);
      }
    } catch (e) {}
  }

  var updatesSec = document.getElementById('agy-settings-updates-section');
  var sec = document.getElementById('agy-settings-backup-section');
  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-backup-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.className = 'm-0 font-medium';
    h3.textContent = 'Backup & Restore';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    // Top row: summary + Export / Restore buttons
    var topRow = document.createElement('div');
    topRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-wrap justify-between gap-3 items-center';

    var left = document.createElement('div');
    left.className = 'flex-1 min-w-[200px] flex flex-col gap-0.5';

    var titleLine = document.createElement('div');
    titleLine.className = 'flex items-center gap-1.5 flex-wrap';

    var labelSpan = document.createElement('span');
    labelSpan.textContent = 'Portable User Data';

    var badgeSpan = document.createElement('span');
    badgeSpan.id = 'agy-settings-backup-badge';
    badgeSpan.className = 'text-[10px] font-semibold leading-none bg-secondary text-secondary-foreground px-1.5 py-0.5 rounded-full select-none border border-border';
    badgeSpan.textContent = '.zip';

    titleLine.appendChild(labelSpan);
    titleLine.appendChild(badgeSpan);

    var descSpan = document.createElement('span');
    descSpan.id = 'agy-settings-backup-desc';
    descSpan.className = 'text-sm text-muted-foreground';

    var progWrap = document.createElement('div');
    progWrap.id = 'agy-settings-backup-prog-wrap';
    progWrap.style.cssText = 'display:none;width:100%;height:4px;border-radius:9999px;background:rgba(128,128,128,0.2);overflow:hidden;margin-top:4px;';
    var progBar = document.createElement('div');
    progBar.id = 'agy-settings-backup-prog-bar';
    progBar.style.cssText = 'width:0%;height:100%;background:#3b82f6;border-radius:9999px;';
    progWrap.appendChild(progBar);

    left.appendChild(titleLine);
    left.appendChild(descSpan);
    left.appendChild(progWrap);

    var btnGroup = document.createElement('div');
    btnGroup.className = 'flex items-center gap-2 flex-wrap shrink-0';

    var exportBtn = document.createElement('button');
    exportBtn.id = 'agy-settings-backup-export-btn';
    exportBtn.type = 'button';
    exportBtn.setAttribute('data-testid', 'agy-settings-backup-export-btn');
    exportBtn.textContent = 'Export Backup';
    exportBtn.addEventListener('click', function() {
      var cEl = document.getElementById('agy-backup-opt-conv');
      var sEl = document.getElementById('agy-backup-opt-skills');
      var pEl = document.getElementById('agy-backup-opt-proj');
      var c = cEl ? !!cEl.checked : false;
      var s = sEl ? !!sEl.checked : false;
      var p = pEl ? !!pEl.checked : false;
      if (!c && !s && !p) return;
      try {
        if (window.Android && typeof window.Android.exportBackup === 'function') {
          window.Android.exportBackup(c, s, p);
        }
      } catch (e) {
        warn('backup.export', e);
      }
    });

    var restoreBtn = document.createElement('button');
    restoreBtn.id = 'agy-settings-backup-restore-btn';
    restoreBtn.type = 'button';
    restoreBtn.setAttribute('data-testid', 'agy-settings-backup-restore-btn');
    restoreBtn.textContent = 'Restore Backup';
    restoreBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.restoreBackup === 'function') {
          window.Android.restoreBackup();
        }
      } catch (e) {
        warn('backup.restore', e);
      }
    });

    btnGroup.appendChild(exportBtn);
    btnGroup.appendChild(restoreBtn);
    topRow.appendChild(left);
    topRow.appendChild(btnGroup);

    // Bottom row: scope toggles + security notice
    var bottomRow = document.createElement('div');
    bottomRow.className = 'py-2 px-3 w-full bg-transparent flex flex-col gap-1.5';

    var checksWrap = document.createElement('div');
    checksWrap.className = 'flex items-center gap-3 flex-wrap';
    checksWrap.appendChild(createScopeCheckbox(
      'agy-backup-opt-conv',
      'agy-backup-opt-conv-lbl',
      'Conversations & Artifacts',
      lastBackupState.conversations !== false,
      syncBackupOptionsToNative
    ));
    checksWrap.appendChild(createScopeCheckbox(
      'agy-backup-opt-skills',
      'agy-backup-opt-skills-lbl',
      'Skills, Rules & Plugins',
      lastBackupState.skillsPlugins !== false,
      syncBackupOptionsToNative
    ));
    checksWrap.appendChild(createScopeCheckbox(
      'agy-backup-opt-proj',
      'agy-backup-opt-proj-lbl',
      'Projects & Settings',
      lastBackupState.projects !== false,
      syncBackupOptionsToNative
    ));

    var secNote = document.createElement('span');
    secNote.className = 'text-xs text-muted-foreground opacity-80';
    secNote.textContent = 'OAuth sign-in tokens, private keys (.jks, .netrc, SSH/ADB), and scratch caches are excluded.';

    bottomRow.appendChild(checksWrap);
    bottomRow.appendChild(secNote);

    card.appendChild(topRow);
    card.appendChild(bottomRow);
    sec.appendChild(hdrWrap);
    sec.appendChild(card);
  }

  // Ensure #agy-settings-backup-section stays directly after #agy-settings-updates-section
  var validUpdatesSec = (updatesSec && updatesSec.parentElement === container) ? updatesSec : null;
  var desiredNext = validUpdatesSec ? validUpdatesSec.nextSibling : container.firstChild;
  if (sec.parentElement !== container || (validUpdatesSec && sec.previousSibling !== validUpdatesSec)) {
    container.insertBefore(sec, desiredNext);
  }

  var st = lastBackupState || { type: 'idle' };
  var isBusy = st.type === 'exporting' || st.type === 'restoring';

  var descEl = document.getElementById('agy-settings-backup-desc');
  var badgeEl = document.getElementById('agy-settings-backup-badge');
  var expEl = document.getElementById('agy-settings-backup-export-btn');
  var resEl = document.getElementById('agy-settings-backup-restore-btn');
  var pWrap = document.getElementById('agy-settings-backup-prog-wrap');
  var pBar = document.getElementById('agy-settings-backup-prog-bar');
  var cInput = document.getElementById('agy-backup-opt-conv');
  var sInput = document.getElementById('agy-backup-opt-skills');
  var pInput = document.getElementById('agy-backup-opt-proj');
  var cLbl = document.getElementById('agy-backup-opt-conv-lbl');
  var sLbl = document.getElementById('agy-backup-opt-skills-lbl');
  var pLbl = document.getElementById('agy-backup-opt-proj-lbl');

  if (!descEl || !expEl || !resEl) return;

  if (cInput && typeof st.conversations === 'boolean' && cInput.checked !== st.conversations) {
    cInput.checked = st.conversations;
  }
  if (sInput && typeof st.skillsPlugins === 'boolean' && sInput.checked !== st.skillsPlugins) {
    sInput.checked = st.skillsPlugins;
  }
  if (pInput && typeof st.projects === 'boolean' && pInput.checked !== st.projects) {
    pInput.checked = st.projects;
  }

  var cChecked = cInput ? !!cInput.checked : (st.conversations !== false);
  var sChecked = sInput ? !!sInput.checked : (st.skillsPlugins !== false);
  var pChecked = pInput ? !!pInput.checked : (st.projects !== false);
  var noneSelected = !cChecked && !sChecked && !pChecked;

  if (st.statsReady) {
    setTextIfChanged(cLbl, 'Conversations & Artifacts (' + formatBackupBytes(st.convBytes) + ')');
    setTextIfChanged(sLbl, 'Skills, Rules & Plugins (' + formatBackupBytes(st.skillsBytes) + ')');
    setTextIfChanged(pLbl, 'Projects & Settings (' + formatBackupBytes(st.projBytes) + ')');
  } else {
    setTextIfChanged(cLbl, 'Conversations & Artifacts');
    setTextIfChanged(sLbl, 'Skills, Rules & Plugins');
    setTextIfChanged(pLbl, 'Projects & Settings');
  }

  if (isBusy) {
    setTextIfChanged(descEl, st.message || (st.type === 'exporting' ? 'Exporting backup\u2026' : 'Restoring backup\u2026'));
    setClassIfChanged(descEl, 'text-sm text-muted-foreground');
    setTextIfChanged(badgeEl, st.type === 'exporting' ? 'Exporting' : 'Restoring');
  } else if (st.type === 'error' && st.message) {
    setTextIfChanged(descEl, String(st.message));
    setClassIfChanged(descEl, 'text-sm text-destructive');
    setTextIfChanged(badgeEl, 'Error');
  } else if (st.type === 'success' && st.message && !noneSelected) {
    setTextIfChanged(descEl, String(st.message));
    setClassIfChanged(descEl, 'text-sm text-muted-foreground');
    setTextIfChanged(badgeEl, 'Done');
  } else if (noneSelected) {
    setTextIfChanged(descEl, 'Select at least one category below to export.');
    setClassIfChanged(descEl, 'text-sm text-muted-foreground');
    setTextIfChanged(badgeEl, '0 B');
  } else if (st.statsReady) {
    var selBytes = (cChecked ? (Number(st.convBytes) || 0) : 0)
                 + (sChecked ? (Number(st.skillsBytes) || 0) : 0)
                 + (pChecked ? (Number(st.projBytes) || 0) : 0);
    var selFiles = (cChecked ? (Number(st.convFiles) || 0) : 0)
                 + (sChecked ? (Number(st.skillsFiles) || 0) : 0)
                 + (pChecked ? (Number(st.projFiles) || 0) : 0);
    setTextIfChanged(descEl, 'Selected: ' + formatBackupBytes(selBytes) + ' uncompressed (' + selFiles + ' files) \u00b7 compressed into .zip on save.');
    setClassIfChanged(descEl, 'text-sm text-muted-foreground');
    setTextIfChanged(badgeEl, '.zip \u00b7 ' + formatBackupBytes(selBytes));
  } else {
    setTextIfChanged(descEl, 'Calculating category sizes\u2026');
    setClassIfChanged(descEl, 'text-sm text-muted-foreground');
    setTextIfChanged(badgeEl, '.zip');
  }

  if (pWrap && pBar) {
    if (isBusy) {
      var pct = Math.max(2, Math.min(100, Number(st.percent) || 5));
      setCssIfChanged(pWrap, 'display:block;width:100%;height:4px;border-radius:9999px;background:rgba(128,128,128,0.2);overflow:hidden;margin-top:4px;');
      setCssIfChanged(pBar, 'width:' + pct + '%;height:100%;background:#3b82f6;border-radius:9999px;');
    } else {
      setCssIfChanged(pWrap, 'display:none;');
    }
  }

  var btnActiveCls = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground hover:opacity-90 border border-border cursor-pointer';
  var btnDisabledCls = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-muted-foreground border border-border opacity-50 cursor-not-allowed';

  var exportDisabled = isBusy || noneSelected;
  if (expEl.disabled !== exportDisabled) expEl.disabled = exportDisabled;
  if (resEl.disabled !== isBusy) resEl.disabled = isBusy;
  if (cInput && cInput.disabled !== isBusy) cInput.disabled = isBusy;
  if (sInput && sInput.disabled !== isBusy) sInput.disabled = isBusy;
  if (pInput && pInput.disabled !== isBusy) pInput.disabled = isBusy;

  setClassIfChanged(expEl, exportDisabled ? btnDisabledCls : btnActiveCls);
  setClassIfChanged(resEl, isBusy ? btnDisabledCls : btnActiveCls);
  setTextIfChanged(expEl, st.type === 'exporting' ? 'Exporting\u2026' : 'Export Backup');
  setTextIfChanged(resEl, st.type === 'restoring' ? 'Restoring\u2026' : 'Restore Backup');
}

readNativeBackupState();

window.__agOnBackupStateChanged = function(nextState) {
  try {
    var parsed = typeof nextState === 'string' ? JSON.parse(nextState) : nextState;
    if (!parsed || typeof parsed.type !== 'string') return;
    lastBackupState = parsed;
    scheduleUpdaterDomSync();
  } catch (e) {
    warn('backup.onStateChanged', e);
  }
};

/**
 * core/toolbar-prefs-bridge.js - mounts the "Chat Input Bar" settings section
 * inside Settings -> Application (#agy-settings-toolbar-section) directly
 * beneath #agy-settings-backup-section, letting users hide the Permissions
 * preset selector and/or Live Voice mode button independently.
 */

function getToolbarPrefsState() {
  try {
    if (window.__agToolbarPrefs && typeof window.__agToolbarPrefs.get === 'function') {
      return window.__agToolbarPrefs.get();
    }
  } catch (e) {}
  try {
    return {
      hidePermissions: !!(window.localStorage && window.localStorage.getItem('agy_hide_permissions_selector') === '1'),
      hideVoice: !!(window.localStorage && window.localStorage.getItem('agy_hide_voice_button') === '1')
    };
  } catch (e) {
    return { hidePermissions: false, hideVoice: false };
  }
}

function setToolbarPrefValue(key, hidden) {
  try {
    if (window.__agToolbarPrefs && typeof window.__agToolbarPrefs.set === 'function') {
      window.__agToolbarPrefs.set(key, !!hidden);
      return;
    }
  } catch (e) {}
  try {
    var storageKey = key === 'hidePermissions' ? 'agy_hide_permissions_selector' : 'agy_hide_voice_button';
    var attr = key === 'hidePermissions' ? 'data-agy-hide-permissions' : 'data-agy-hide-voice';
    if (window.localStorage) {
      if (hidden) {
        window.localStorage.setItem(storageKey, '1');
      } else {
        window.localStorage.removeItem(storageKey);
      }
    }
    if (document.documentElement) {
      if (hidden) {
        document.documentElement.setAttribute(attr, '1');
      } else {
        document.documentElement.removeAttribute(attr);
      }
    }
  } catch (e) {}
}

function styleToolbarSwitch(btn, checked) {
  if (!btn) return;
  var on = !!checked;
  setAttrIfChanged(btn, 'aria-checked', on ? 'true' : 'false');
  setCssIfChanged(btn, [
    'width:38px',
    'height:22px',
    'border-radius:9999px',
    'padding:2px',
    'display:inline-flex',
    'align-items:center',
    'direction:ltr',
    'cursor:pointer',
    'flex-shrink:0',
    'transition:background-color 150ms ease,border-color 150ms ease',
    on ? 'background:#3b82f6;border:1px solid #3b82f6' : 'background:rgba(128,128,128,0.28);border:1px solid rgba(128,128,128,0.35)'
  ].join(';'));
  var thumb = btn.firstChild;
  if (thumb && thumb.nodeType === 1) {
    setCssIfChanged(thumb, [
      'display:block',
      'width:16px',
      'height:16px',
      'border-radius:9999px',
      'background:#ffffff',
      'box-shadow:0 1px 2px rgba(0,0,0,0.35)',
      'transition:transform 150ms ease',
      on ? 'transform:translateX(16px)' : 'transform:translateX(0)'
    ].join(';'));
  }
}

function createToolbarToggleRow(opts) {
  var row = document.createElement('div');
  row.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-4 items-center';

  var left = document.createElement('div');
  left.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';

  var titleEl = document.createElement('span');
  titleEl.id = opts.titleId;
  titleEl.textContent = opts.title;

  var descEl = document.createElement('span');
  descEl.id = opts.descId;
  descEl.className = 'text-sm text-muted-foreground';
  descEl.textContent = opts.desc;

  left.appendChild(titleEl);
  left.appendChild(descEl);

  var right = document.createElement('div');
  right.className = 'shrink-0';

  var btn = document.createElement('button');
  btn.id = opts.btnId;
  btn.type = 'button';
  btn.setAttribute('role', 'switch');
  btn.setAttribute('data-testid', opts.testId);
  btn.setAttribute('aria-labelledby', opts.titleId);

  var thumb = document.createElement('span');
  thumb.setAttribute('aria-hidden', 'true');
  btn.appendChild(thumb);

  btn.addEventListener('click', function() {
    var cur = getToolbarPrefsState();
    setToolbarPrefValue(opts.prefKey, !cur[opts.prefKey]);
    renderSettingsToolbarSection();
  });

  right.appendChild(btn);
  row.appendChild(left);
  row.appendChild(right);
  return row;
}

function renderSettingsToolbarSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var backupSec = document.getElementById('agy-settings-backup-section');
  var updatesSec = document.getElementById('agy-settings-updates-section');
  var sec = document.getElementById('agy-settings-toolbar-section');

  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-toolbar-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-toolbar-h3';
    h3.className = 'm-0 font-medium';
    h3.textContent = 'Chat Input Bar';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    card.appendChild(createToolbarToggleRow({
      prefKey: 'hidePermissions',
      btnId: 'agy-toggle-hide-permissions',
      testId: 'agy-toggle-hide-permissions',
      titleId: 'agy-toolbar-perm-title',
      descId: 'agy-toolbar-perm-desc',
      title: 'Hide Permissions Selector',
      desc: 'Hide the agent permissions preset button from the chat input toolbar.'
    }));

    card.appendChild(createToolbarToggleRow({
      prefKey: 'hideVoice',
      btnId: 'agy-toggle-hide-voice',
      testId: 'agy-toggle-hide-voice',
      titleId: 'agy-toolbar-voice-title',
      descId: 'agy-toolbar-voice-desc',
      title: 'Hide Voice Mode Button',
      desc: 'Hide the live voice mode button from the chat input toolbar.'
    }));

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
  }

  var prevAnchor = (backupSec && backupSec.parentElement === container)
    ? backupSec
    : ((updatesSec && updatesSec.parentElement === container) ? updatesSec : null);
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  var state = getToolbarPrefsState();
  setTextIfChanged(document.getElementById('agy-settings-toolbar-h3'), 'Chat Input Bar');
  setTextIfChanged(document.getElementById('agy-toolbar-perm-title'), 'Hide Permissions Selector');
  setTextIfChanged(document.getElementById('agy-toolbar-perm-desc'), 'Hide the agent permissions preset button from the chat input toolbar.');
  setTextIfChanged(document.getElementById('agy-toolbar-voice-title'), 'Hide Voice Mode Button');
  setTextIfChanged(document.getElementById('agy-toolbar-voice-desc'), 'Hide the live voice mode button from the chat input toolbar.');
  styleToolbarSwitch(document.getElementById('agy-toggle-hide-permissions'), state.hidePermissions);
  styleToolbarSwitch(document.getElementById('agy-toggle-hide-voice'), state.hideVoice);
}

/**
 * core/power-bridge.js - mounts the "Power & Background" settings section
 * inside Settings -> Application (#agy-settings-power-section) beneath
 * #agy-settings-toolbar-section, backed by PowerPrefs & CoreServerService.
 */

var cachedPowerSettings = {
  keepAwakeAlways: false,
  stopOnSwipe: false,
  idleTimeoutMinutes: 15
};

function readNativePowerSettings() {
  try {
    if (window.Android && typeof window.Android.getPowerSettingsJson === 'function') {
      var raw = window.Android.getPowerSettingsJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          cachedPowerSettings = {
            keepAwakeAlways: !!parsed.keepAwakeAlways,
            stopOnSwipe: !!parsed.stopOnSwipe,
            idleTimeoutMinutes: Number(parsed.idleTimeoutMinutes) || 0
          };
        }
      }
    }
  } catch (e) {
    warn('power.getSettings', e);
  }
  return cachedPowerSettings;
}

function saveNativePowerSettings(next) {
  cachedPowerSettings = {
    keepAwakeAlways: !!next.keepAwakeAlways,
    stopOnSwipe: !!next.stopOnSwipe,
    idleTimeoutMinutes: Number(next.idleTimeoutMinutes) || 0
  };
  try {
    if (window.Android && typeof window.Android.setPowerSettings === 'function') {
      window.Android.setPowerSettings(
        cachedPowerSettings.keepAwakeAlways,
        cachedPowerSettings.stopOnSwipe,
        cachedPowerSettings.idleTimeoutMinutes
      );
    }
  } catch (e) {
    warn('power.setSettings', e);
  }
}

function stylePowerSwitch(btn, checked) {
  if (!btn) return;
  var on = !!checked;
  setAttrIfChanged(btn, 'aria-checked', on ? 'true' : 'false');
  setCssIfChanged(btn, [
    'width:38px',
    'height:22px',
    'border-radius:9999px',
    'padding:2px',
    'display:inline-flex',
    'align-items:center',
    'direction:ltr',
    'cursor:pointer',
    'flex-shrink:0',
    'transition:background-color 150ms ease,border-color 150ms ease',
    on ? 'background:#3b82f6;border:1px solid #3b82f6' : 'background:rgba(128,128,128,0.28);border:1px solid rgba(128,128,128,0.35)'
  ].join(';'));
  var thumb = btn.firstChild;
  if (thumb && thumb.nodeType === 1) {
    setCssIfChanged(thumb, [
      'display:block',
      'width:16px',
      'height:16px',
      'border-radius:9999px',
      'background:#ffffff',
      'box-shadow:0 1px 2px rgba(0,0,0,0.35)',
      'transition:transform 150ms ease',
      on ? 'transform:translateX(16px)' : 'transform:translateX(0)'
    ].join(';'));
  }
}

function createPowerSwitchRow(opts) {
  var row = document.createElement('div');
  row.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-4 items-center';

  var left = document.createElement('div');
  left.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';

  var titleEl = document.createElement('span');
  titleEl.id = opts.titleId;
  titleEl.textContent = opts.title;

  var descEl = document.createElement('span');
  descEl.id = opts.descId;
  descEl.className = 'text-sm text-muted-foreground';
  descEl.textContent = opts.desc;

  left.appendChild(titleEl);
  left.appendChild(descEl);

  var right = document.createElement('div');
  right.className = 'shrink-0';

  var btn = document.createElement('button');
  btn.id = opts.btnId;
  btn.type = 'button';
  btn.setAttribute('role', 'switch');
  btn.setAttribute('data-testid', opts.testId);
  btn.setAttribute('aria-labelledby', opts.titleId);

  var thumb = document.createElement('span');
  thumb.setAttribute('aria-hidden', 'true');
  btn.appendChild(thumb);

  btn.addEventListener('click', function() {
    var cur = readNativePowerSettings();
    var next = {
      keepAwakeAlways: cur.keepAwakeAlways,
      stopOnSwipe: cur.stopOnSwipe,
      idleTimeoutMinutes: cur.idleTimeoutMinutes
    };
    next[opts.prefKey] = !cur[opts.prefKey];
    saveNativePowerSettings(next);
    renderSettingsPowerSection();
  });

  right.appendChild(btn);
  row.appendChild(left);
  row.appendChild(right);
  return row;
}

function renderSettingsPowerSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var toolbarSec = document.getElementById('agy-settings-toolbar-section');
  var backupSec = document.getElementById('agy-settings-backup-section');
  var sec = document.getElementById('agy-settings-power-section');

  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-power-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-power-h3';
    h3.className = 'm-0 font-medium';
    h3.textContent = 'Power & Background';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    // Row 1: Idle auto-shutdown selector
    var idleRow = document.createElement('div');
    idleRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-wrap justify-between gap-3 items-center';

    var idleLeft = document.createElement('div');
    idleLeft.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';
    var idleTitle = document.createElement('span');
    idleTitle.id = 'agy-power-idle-title';
    idleTitle.textContent = 'Auto-Stop When Idle';
    var idleDesc = document.createElement('span');
    idleDesc.id = 'agy-power-idle-desc';
    idleDesc.className = 'text-sm text-muted-foreground';
    idleDesc.textContent = 'Automatically stop the local engine after being idle in the background with no active agent runs.';
    idleLeft.appendChild(idleTitle);
    idleLeft.appendChild(idleDesc);

    var idleRight = document.createElement('div');
    idleRight.className = 'shrink-0';
    var sel = document.createElement('select');
    sel.id = 'agy-power-idle-select';
    sel.setAttribute('data-testid', 'agy-power-idle-select');
    sel.className = 'px-3 py-1.5 rounded-lg text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer outline-none';
    sel.style.cssText = 'min-width:130px;';

    var idleOpts = [
      { value: '0', id: 'agy-power-idle-opt-0', text: 'Never' },
      { value: '5', id: 'agy-power-idle-opt-5', text: '5 minutes' },
      { value: '15', id: 'agy-power-idle-opt-15', text: '15 minutes' },
      { value: '30', id: 'agy-power-idle-opt-30', text: '30 minutes' },
      { value: '60', id: 'agy-power-idle-opt-60', text: '1 hour' }
    ];
    for (var i = 0; i < idleOpts.length; i++) {
      var opt = document.createElement('option');
      opt.value = idleOpts[i].value;
      opt.id = idleOpts[i].id;
      opt.textContent = idleOpts[i].text;
      sel.appendChild(opt);
    }
    sel.addEventListener('change', function() {
      var cur = readNativePowerSettings();
      saveNativePowerSettings({
        keepAwakeAlways: cur.keepAwakeAlways,
        stopOnSwipe: cur.stopOnSwipe,
        idleTimeoutMinutes: parseInt(sel.value, 10) || 0
      });
      renderSettingsPowerSection();
    });
    idleRight.appendChild(sel);
    idleRow.appendChild(idleLeft);
    idleRow.appendChild(idleRight);
    card.appendChild(idleRow);

    // Row 2: Stop when swiped from Recents
    card.appendChild(createPowerSwitchRow({
      prefKey: 'stopOnSwipe',
      btnId: 'agy-toggle-stop-on-swipe',
      testId: 'agy-toggle-stop-on-swipe',
      titleId: 'agy-power-swipe-title',
      descId: 'agy-power-swipe-desc',
      title: 'Stop When Swiped Away',
      desc: 'Stop the local engine when Antigravity is swiped from Recents (if idle).'
    }));

    // Row 3: Hold CPU Wake Lock 24/7
    card.appendChild(createPowerSwitchRow({
      prefKey: 'keepAwakeAlways',
      btnId: 'agy-toggle-keep-awake',
      testId: 'agy-toggle-keep-awake',
      titleId: 'agy-power-wake-title',
      descId: 'agy-power-wake-desc',
      title: 'Hold CPU Wake Lock 24/7',
      desc: 'Keep the CPU awake even while idle in the background. Leave off to save battery.'
    }));

    // Row 4: Clean Stop & Exit button
    var stopRow = document.createElement('div');
    stopRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-wrap justify-between gap-3 items-center';

    var stopLeft = document.createElement('div');
    stopLeft.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';
    var stopTitle = document.createElement('span');
    stopTitle.id = 'agy-power-stop-title';
    stopTitle.textContent = 'Local Engine Control';
    var stopDesc = document.createElement('span');
    stopDesc.id = 'agy-power-stop-desc';
    stopDesc.className = 'text-sm text-muted-foreground';
    stopDesc.textContent = 'Cleanly shut down the background engine and close the app without force-stopping.';
    stopLeft.appendChild(stopTitle);
    stopLeft.appendChild(stopDesc);

    var stopRight = document.createElement('div');
    stopRight.className = 'shrink-0';
    var stopBtn = document.createElement('button');
    stopBtn.id = 'agy-power-stop-btn';
    stopBtn.type = 'button';
    stopBtn.setAttribute('data-testid', 'agy-power-stop-btn');
    stopBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground hover:opacity-90 border border-border cursor-pointer';
    stopBtn.textContent = 'Stop & Exit';
    stopBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.stopCoreAndExit === 'function') {
          window.Android.stopCoreAndExit();
        }
      } catch (e) {
        warn('power.stopCoreAndExit', e);
      }
    });
    stopRight.appendChild(stopBtn);
    stopRow.appendChild(stopLeft);
    stopRow.appendChild(stopRight);
    card.appendChild(stopRow);

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
  }

  var prevAnchor = (toolbarSec && toolbarSec.parentElement === container)
    ? toolbarSec
    : ((backupSec && backupSec.parentElement === container) ? backupSec : null);
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  var st = readNativePowerSettings();
  setTextIfChanged(document.getElementById('agy-settings-power-h3'), 'Power & Background');
  setTextIfChanged(document.getElementById('agy-power-idle-title'), 'Auto-Stop When Idle');
  setTextIfChanged(document.getElementById('agy-power-idle-desc'), 'Automatically stop the local engine after being idle in the background with no active agent runs.');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-0'), 'Never');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-5'), '5 minutes');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-15'), '15 minutes');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-30'), '30 minutes');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-60'), '1 hour');
  setTextIfChanged(document.getElementById('agy-power-swipe-title'), 'Stop When Swiped Away');
  setTextIfChanged(document.getElementById('agy-power-swipe-desc'), 'Stop the local engine when Antigravity is swiped from Recents (if idle).');
  setTextIfChanged(document.getElementById('agy-power-wake-title'), 'Hold CPU Wake Lock 24/7');
  setTextIfChanged(document.getElementById('agy-power-wake-desc'), 'Keep the CPU awake even while idle in the background. Leave off to save battery.');
  setTextIfChanged(document.getElementById('agy-power-stop-title'), 'Local Engine Control');
  setTextIfChanged(document.getElementById('agy-power-stop-desc'), 'Cleanly shut down the background engine and close the app without force-stopping.');
  setTextIfChanged(document.getElementById('agy-power-stop-btn'), 'Stop & Exit');

  var selEl = document.getElementById('agy-power-idle-select');
  var valStr = String(st.idleTimeoutMinutes);
  if (selEl && selEl.value !== valStr) {
    selEl.value = valStr;
  }
  stylePowerSwitch(document.getElementById('agy-toggle-stop-on-swipe'), st.stopOnSwipe);
  stylePowerSwitch(document.getElementById('agy-toggle-keep-awake'), st.keepAwakeAlways);
}

// Custom API / Relay settings section mounted in Settings -> Application.

function customApiLang() {
  try {
    var l = '';
    if (window.Android && typeof window.Android.getResolvedAppLanguage === 'function') {
      l = String(window.Android.getResolvedAppLanguage() || '').toLowerCase();
    } else if (typeof window.__AG_RESOLVED_LANG__ === 'string') {
      l = window.__AG_RESOLVED_LANG__.toLowerCase();
    }
    if (l.indexOf('zh-tw') === 0 || l.indexOf('zh-hk') === 0 || l.indexOf('zh-hant') === 0) return 'zh-tw';
    if (l.indexOf('zh') === 0) return 'zh-cn';
  } catch (e) {}
  return 'en';
}

function customApiT(en, zhCn, zhTw) {
  var l = customApiLang();
  if (l === 'zh-tw') return zhTw;
  if (l === 'zh-cn') return zhCn;
  return en;
}

function readNativeCustomApiSettings() {
  var fallback = {
    enabled: false,
    protocol: 'auto',
    resolvedProtocol: 'openai',
    baseUrl: '',
    hasApiKey: false,
    apiKeyPreview: '',
    modelOverride: '',
    thinkingLevel: 'medium',
    orchestratorMode: 'custom_api',
    orchestratorModel: '',
    orchestratorThinking: 'high',
    proxyActive: false,
    effectiveEndpoint: 'https://generativelanguage.googleapis.com'
  };
  try {
    if (window.Android && typeof window.Android.getCustomApiSettingsJson === 'function') {
      var raw = window.Android.getCustomApiSettingsJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          fallback.enabled = !!parsed.enabled;
          fallback.protocol = String(parsed.protocol || 'auto');
          fallback.resolvedProtocol = String(parsed.resolvedProtocol || 'openai');
          fallback.baseUrl = String(parsed.baseUrl || '');
          fallback.hasApiKey = !!parsed.hasApiKey;
          fallback.apiKeyPreview = String(parsed.apiKeyPreview || '');
          fallback.modelOverride = String(parsed.modelOverride || '');
          fallback.thinkingLevel = String(parsed.thinkingLevel || 'medium');
          fallback.orchestratorMode = String(parsed.orchestratorMode || 'custom_api');
          fallback.orchestratorModel = String(parsed.orchestratorModel || '');
          fallback.orchestratorThinking = String(parsed.orchestratorThinking || 'high');
          fallback.proxyActive = !!parsed.proxyActive;
          fallback.effectiveEndpoint = String(parsed.effectiveEndpoint || fallback.effectiveEndpoint);
        }
      }
    }
  } catch (e) {
    warn('customApi.getSettings', e);
  }
  return fallback;
}

function readNativeCustomApiModels() {
  try {
    if (window.Android && typeof window.Android.getCustomApiModelsJson === 'function') {
      var raw = window.Android.getCustomApiModelsJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') return parsed;
      }
    }
  } catch (e) {}
  return { fetching: false, ok: false, models: [], error: '', baseUrl: '' };
}

function styleCustomApiSwitch(btn, on) {
  if (!btn) return;
  var state = on ? 'checked' : 'unchecked';
  if (btn.getAttribute('data-state') === state) return;
  btn.setAttribute('aria-checked', on ? 'true' : 'false');
  btn.setAttribute('data-state', state);
  btn.style.cssText = 'position:relative;display:inline-flex;align-items:center;width:40px;height:22px;border-radius:9999px;border:none;cursor:pointer;flex-shrink:0;transition:background-color 150ms ease;background-color:' + (on ? 'var(--primary, #2563eb)' : 'rgba(128,128,128,0.38)') + ';';
  var thumb = btn.firstElementChild;
  if (thumb) {
    thumb.style.cssText = 'display:block;width:18px;height:18px;border-radius:9999px;background:#ffffff;box-shadow:0 1px 2px rgba(0,0,0,0.35);transition:transform 150ms ease;transform:' + (on ? 'translateX(20px)' : 'translateX(2px)') + ';';
  }
}

function protectCustomApiInput(el, sec) {
  if (!el) return;
  var stop = function(ev) {
    ev.stopPropagation();
  };
  el.addEventListener('keydown', stop);
  el.addEventListener('keyup', stop);
  el.addEventListener('keypress', stop);
  el.addEventListener('beforeinput', stop);
  el.addEventListener('paste', stop);
  el.addEventListener('focus', function(ev) {
    ev.stopPropagation();
    if (sec) sec.setAttribute('data-focused', '1');
  });
  el.addEventListener('blur', function() {
    if (sec) sec.removeAttribute('data-focused');
  });
  el.addEventListener('input', function(ev) {
    ev.stopPropagation();
    if (sec) sec.setAttribute('data-dirty', '1');
  });
}

var customApiModelPollTimer = null;
var customApiAutoFetchedUrl = '';

function populateCustomApiModelDropdown(models, currentVal) {
  var sel = document.getElementById('agy-custom-api-model-select');
  if (!sel) return;
  var sec = document.getElementById('agy-settings-custom-api-section');
  if (sec && document.activeElement && sec.contains(document.activeElement) && document.activeElement !== sel) {
    // Avoid DOM churn while another input inside the card is actively focused
    return;
  }
  var prev = currentVal !== undefined ? String(currentVal || '') : (document.getElementById('agy-custom-api-model') ? document.getElementById('agy-custom-api-model').value : '');
  while (sel.firstChild) sel.removeChild(sel.firstChild);

  var defOpt = document.createElement('option');
  defOpt.value = '';
  defOpt.textContent = models && models.length > 0
    ? customApiT('— Keep default / Select fetched model (' + models.length + ') —', '— 不覆盖 / 从已获取模型中选择 (' + models.length + ') —', '— 不覆蓋 / 從已取得模型中選擇 (' + models.length + ') —')
    : customApiT('— Tap "Fetch Models" to load list —', '— 点击“获取模型”自动拉取列表 —', '— 點擊「取得模型」自動拉取列表 —');
  sel.appendChild(defOpt);

  var matched = false;
  if (models && models.length > 0) {
    for (var i = 0; i < models.length; i++) {
      var id = String(models[i] || '');
      if (!id) continue;
      var opt = document.createElement('option');
      opt.value = id;
      opt.textContent = id;
      if (id === prev) matched = true;
      sel.appendChild(opt);
    }
  }
  sel.value = matched ? prev : '';
}

function triggerCustomApiModelFetch(isAuto) {
  var urlEl = document.getElementById('agy-custom-api-base-url');
  var protoEl = document.getElementById('agy-custom-api-protocol');
  var keyEl = document.getElementById('agy-custom-api-key');
  var fetchBtn = document.getElementById('agy-custom-api-fetch-btn');
  var modelDesc = document.getElementById('agy-custom-api-model-desc');

  var baseUrl = urlEl ? String(urlEl.value || '').trim() : '';
  if (!baseUrl) {
    if (!isAuto && modelDesc) {
      modelDesc.textContent = customApiT('Enter API Base URL first, then fetch models.', '请先填写 API Base URL 再获取模型列表。', '請先填寫 API Base URL 再取得模型列表。');
    }
    return;
  }
  var protocol = protoEl ? String(protoEl.value || 'auto') : 'auto';
  var apiKey = keyEl ? String(keyEl.value || '').trim() : '';
  var keepExistingKey = apiKey.length === 0;

  if (!window.Android || typeof window.Android.fetchCustomApiModels !== 'function') {
    return;
  }
  customApiAutoFetchedUrl = baseUrl;
  if (fetchBtn) {
    fetchBtn.disabled = true;
    fetchBtn.textContent = customApiT('Fetching...', '获取中...', '取得中...');
  }
  if (modelDesc) {
    modelDesc.textContent = customApiT('Fetching available models from relay...', '正在从接口自动获取可用模型列表...', '正在從介面自動取得可用模型列表...');
  }
  try {
    window.Android.fetchCustomApiModels(protocol, baseUrl, apiKey, keepExistingKey);
  } catch (e) {
    warn('customApi.fetchModels', e);
  }

  if (customApiModelPollTimer) {
    clearInterval(customApiModelPollTimer);
    customApiModelPollTimer = null;
  }
  var ticks = 0;
  customApiModelPollTimer = setInterval(function() {
    ticks++;
    var res = readNativeCustomApiModels();
    if (!res.fetching || ticks > 80) {
      clearInterval(customApiModelPollTimer);
      customApiModelPollTimer = null;
      var btn = document.getElementById('agy-custom-api-fetch-btn');
      if (btn) {
        btn.disabled = false;
        btn.textContent = customApiT('Fetch Models', '获取模型', '取得模型');
      }
      var desc = document.getElementById('agy-custom-api-model-desc');
      if (res.ok && Array.isArray(res.models) && res.models.length > 0) {
        populateCustomApiModelDropdown(res.models);
        if (desc) {
          desc.textContent = customApiT(
            'Loaded ' + res.models.length + ' model(s). Pick from dropdown or type manually.',
            '已自动获取 ' + res.models.length + ' 个模型，可直接从下拉选择或手动输入。',
            '已自動取得 ' + res.models.length + ' 個模型，可直接從下拉選擇或手動輸入。'
          );
        }
      } else {
        populateCustomApiModelDropdown([]);
        if (desc) {
          desc.textContent = customApiT(
            'Could not fetch models: ' + (res.error || 'empty list') + '. You can still type a model ID manually.',
            '自动获取失败：' + (res.error || '列表为空') + '（仍可手动输入模型 ID）。',
            '自動取得失敗：' + (res.error || '列表為空') + '（仍可手動輸入模型 ID）。'
          );
        }
      }
    }
  }, 250);
}

function renderSettingsCustomApiSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var sec = document.getElementById('agy-settings-custom-api-section');
  // Never move or re-sync the section while the user is focused inside it (prevents Android IME dismissal)
  if (sec && sec.parentElement === container) {
    var active = document.activeElement;
    if ((active && sec.contains(active)) || sec.getAttribute('data-focused') === '1') {
      return;
    }
  }

  var permSec = document.getElementById('agy-settings-permissions-section');
  var powerSec = document.getElementById('agy-settings-power-section');
  var isNew = !sec;

  if (isNew) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-custom-api-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between gap-2';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-custom-api-h3';
    h3.className = 'm-0 font-medium';
    hdrRow.appendChild(h3);

    var badge = document.createElement('span');
    badge.id = 'agy-custom-api-status-badge';
    badge.className = 'text-xs text-muted-foreground';
    badge.style.cssText = 'font-size:11px;opacity:0.85;';
    hdrRow.appendChild(badge);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    var fieldStyle = 'box-sizing:border-box;width:100%;padding:8px 10px;border-radius:8px;font-size:13px;line-height:1.4;outline:none;';

    // Row 1: Enable toggle
    var enableRow = document.createElement('div');
    enableRow.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-3 items-center';
    var enableLeft = document.createElement('div');
    enableLeft.className = 'flex-1 min-w-0 flex flex-col gap-0.5';
    var enableTitle = document.createElement('span');
    enableTitle.id = 'agy-custom-api-enable-title';
    var enableDesc = document.createElement('span');
    enableDesc.id = 'agy-custom-api-enable-desc';
    enableDesc.className = 'text-sm text-muted-foreground';
    enableLeft.appendChild(enableTitle);
    enableLeft.appendChild(enableDesc);

    var toggleBtn = document.createElement('button');
    toggleBtn.id = 'agy-custom-api-enable-toggle';
    toggleBtn.type = 'button';
    toggleBtn.setAttribute('role', 'switch');
    var thumb = document.createElement('span');
    toggleBtn.appendChild(thumb);
    toggleBtn.addEventListener('click', function() {
      var next = toggleBtn.getAttribute('aria-checked') !== 'true';
      styleCustomApiSwitch(toggleBtn, next);
      sec.setAttribute('data-dirty', '1');
      sec.setAttribute('data-toggle-touched', '1');
    });
    enableRow.appendChild(enableLeft);
    enableRow.appendChild(toggleBtn);
    card.appendChild(enableRow);

    // Row 2: Protocol selector
    var protoRow = document.createElement('div');
    protoRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2';
    var protoTitle = document.createElement('span');
    protoTitle.id = 'agy-custom-api-proto-title';
    var protoDesc = document.createElement('span');
    protoDesc.id = 'agy-custom-api-proto-desc';
    protoDesc.className = 'text-sm text-muted-foreground';
    var protoSel = document.createElement('select');
    protoSel.id = 'agy-custom-api-protocol';
    protoSel.className = 'bg-secondary text-secondary-foreground border border-border cursor-pointer';
    protoSel.style.cssText = fieldStyle;
    var opts = [
      { v: 'auto', t: 'Auto-Detect / 自动识别' },
      { v: 'openai', t: 'OpenAI Chat (/v1/chat/completions)' },
      { v: 'openai_responses', t: 'OpenAI Responses (/v1/responses)' },
      { v: 'anthropic', t: 'Anthropic Messages (/v1/messages)' },
      { v: 'gemini', t: 'Gemini Native (/v1beta)' }
    ];
    for (var i = 0; i < opts.length; i++) {
      var o = document.createElement('option');
      o.value = opts[i].v;
      o.textContent = opts[i].t;
      protoSel.appendChild(o);
    }
    protoSel.addEventListener('change', function() {
      sec.setAttribute('data-dirty', '1');
      try {
        if (window.Android && typeof window.Android.setCustomApiProtocol === 'function') {
          window.Android.setCustomApiProtocol(protoSel.value || 'auto');
        }
      } catch (e) {}
    });
    protoRow.appendChild(protoTitle);
    protoRow.appendChild(protoSel);
    protoRow.appendChild(protoDesc);
    card.appendChild(protoRow);

    // Row 3: Base URL
    var urlRow = document.createElement('div');
    urlRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
    var urlLbl = document.createElement('label');
    urlLbl.id = 'agy-custom-api-base-url-label';
    urlLbl.htmlFor = 'agy-custom-api-base-url';
    var urlInp = document.createElement('input');
    urlInp.id = 'agy-custom-api-base-url';
    urlInp.type = 'url';
    urlInp.placeholder = 'https://your-relay.example.com/v1';
    urlInp.autocomplete = 'off';
    urlInp.spellcheck = false;
    urlInp.className = 'bg-secondary text-secondary-foreground border border-border';
    urlInp.style.cssText = fieldStyle;
    protectCustomApiInput(urlInp, sec);
    urlInp.addEventListener('input', function() {
      if (urlInp.value && urlInp.value.trim().length > 0 && sec.getAttribute('data-toggle-touched') !== '1') {
        if (toggleBtn.getAttribute('aria-checked') !== 'true') {
          styleCustomApiSwitch(toggleBtn, true);
        }
      }
    });
    var urlDesc = document.createElement('span');
    urlDesc.id = 'agy-custom-api-base-url-desc';
    urlDesc.className = 'text-sm text-muted-foreground';
    urlRow.appendChild(urlLbl);
    urlRow.appendChild(urlInp);
    urlRow.appendChild(urlDesc);
    card.appendChild(urlRow);

    // Row 4: API Key (with show/hide toggle & IME-safe input)
    var keyRow = document.createElement('div');
    keyRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-1.5';
    var keyTop = document.createElement('div');
    keyTop.className = 'flex items-center justify-between gap-2';
    var keyLbl = document.createElement('label');
    keyLbl.id = 'agy-custom-api-key-label';
    keyLbl.htmlFor = 'agy-custom-api-key';
    var keyVisBtn = document.createElement('button');
    keyVisBtn.id = 'agy-custom-api-key-vis-btn';
    keyVisBtn.type = 'button';
    keyVisBtn.className = 'px-2.5 py-0.5 rounded-full text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer shrink-0';
    keyVisBtn.textContent = customApiT('Show', '显示', '顯示');
    keyTop.appendChild(keyLbl);
    keyTop.appendChild(keyVisBtn);

    var keyInp = document.createElement('input');
    keyInp.id = 'agy-custom-api-key';
    keyInp.type = 'password';
    keyInp.placeholder = 'sk-... / AIza...';
    keyInp.setAttribute('autocomplete', 'new-password');
    keyInp.setAttribute('autocapitalize', 'off');
    keyInp.setAttribute('autocorrect', 'off');
    keyInp.spellcheck = false;
    keyInp.className = 'bg-secondary text-secondary-foreground border border-border';
    keyInp.style.cssText = fieldStyle;
    protectCustomApiInput(keyInp, sec);
    keyVisBtn.addEventListener('click', function(ev) {
      ev.preventDefault();
      ev.stopPropagation();
      var show = keyInp.type === 'password';
      keyInp.type = show ? 'text' : 'password';
      keyVisBtn.textContent = show ? customApiT('Hide', '隐藏', '隱藏') : customApiT('Show', '显示', '顯示');
    });

    var keyDesc = document.createElement('span');
    keyDesc.id = 'agy-custom-api-key-desc';
    keyDesc.className = 'text-sm text-muted-foreground';
    keyRow.appendChild(keyTop);
    keyRow.appendChild(keyInp);
    keyRow.appendChild(keyDesc);
    card.appendChild(keyRow);

    // Row 5: Model Override + Auto Fetch Models
    var modelRow = document.createElement('div');
    modelRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2';
    var modelTop = document.createElement('div');
    modelTop.className = 'flex items-center justify-between gap-2';
    var modelLbl = document.createElement('label');
    modelLbl.id = 'agy-custom-api-model-label';
    modelLbl.htmlFor = 'agy-custom-api-model';
    var fetchBtn = document.createElement('button');
    fetchBtn.id = 'agy-custom-api-fetch-btn';
    fetchBtn.type = 'button';
    fetchBtn.className = 'px-3 py-1 rounded-full text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer shrink-0';
    fetchBtn.addEventListener('click', function() {
      triggerCustomApiModelFetch(false);
    });
    modelTop.appendChild(modelLbl);
    modelTop.appendChild(fetchBtn);

    var modelSel = document.createElement('select');
    modelSel.id = 'agy-custom-api-model-select';
    modelSel.className = 'bg-secondary text-secondary-foreground border border-border cursor-pointer';
    modelSel.style.cssText = fieldStyle;
    modelSel.addEventListener('change', function() {
      var mInp = document.getElementById('agy-custom-api-model');
      if (mInp) {
        mInp.value = modelSel.value || '';
      }
      sec.setAttribute('data-dirty', '1');
    });

    var modelInp = document.createElement('input');
    modelInp.id = 'agy-custom-api-model';
    modelInp.type = 'text';
    modelInp.autocomplete = 'off';
    modelInp.spellcheck = false;
    modelInp.placeholder = 'gpt-4o / claude-sonnet-4-20250514 / deepseek-chat';
    modelInp.className = 'bg-secondary text-secondary-foreground border border-border';
    modelInp.style.cssText = fieldStyle;
    protectCustomApiInput(modelInp, sec);

    var modelDesc = document.createElement('span');
    modelDesc.id = 'agy-custom-api-model-desc';
    modelDesc.className = 'text-sm text-muted-foreground';

    modelRow.appendChild(modelTop);
    modelRow.appendChild(modelSel);
    modelRow.appendChild(modelInp);
    modelRow.appendChild(modelDesc);
    card.appendChild(modelRow);

    // Row 6: Feedback + Action Buttons
    var actRow = document.createElement('div');
    actRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2.5';
    var msgEl = document.createElement('span');
    msgEl.id = 'agy-custom-api-feedback';
    msgEl.className = 'text-sm text-muted-foreground';

    var btnGroup = document.createElement('div');
    btnGroup.className = 'flex items-center justify-end gap-2';
    btnGroup.style.cssText = 'display:flex;justify-content:flex-end;gap:8px;flex-wrap:wrap;';

    var resetBtn = document.createElement('button');
    resetBtn.id = 'agy-custom-api-reset-btn';
    resetBtn.type = 'button';
    resetBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer';
    resetBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.resetCustomApiSettings === 'function') {
          window.Android.resetCustomApiSettings();
        }
        sec.removeAttribute('data-dirty');
        msgEl.textContent = customApiT('Reset to default. Relaunching engine...', '已恢复默认配置，正在重启引擎...', '已恢復預設設定，正在重啟引擎...');
        if (window.Android && typeof window.Android.relaunchApp === 'function') {
          window.Android.relaunchApp();
        }
      } catch (e) {
        warn('customApi.reset', e);
      }
    });

    var saveBtn = document.createElement('button');
    saveBtn.id = 'agy-custom-api-save-btn';
    saveBtn.type = 'button';
    saveBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-primary text-primary-foreground cursor-pointer';
    saveBtn.style.cssText = 'background-color:var(--primary, #2563eb);color:#ffffff;border:none;';
    saveBtn.addEventListener('click', function() {
      try {
        var enabled = toggleBtn.getAttribute('aria-checked') === 'true';
        var protocol = protoSel.value || 'auto';
        var baseUrl = (document.getElementById('agy-custom-api-base-url').value || '').trim();
        var apiKeyInput = (document.getElementById('agy-custom-api-key').value || '').trim();
        var modelOverride = (document.getElementById('agy-custom-api-model').value || '').trim();
        var keepExistingKey = apiKeyInput.length === 0;
        if (enabled && !baseUrl) {
          msgEl.textContent = customApiT('Please enter an API Base URL first.', '请先填写 API Base URL。', '請先填寫 API Base URL。');
          return;
        }
        if (window.Android && typeof window.Android.setCustomApiSettings === 'function') {
          window.Android.setCustomApiSettings(enabled, protocol, baseUrl, apiKeyInput, keepExistingKey, modelOverride);
        }
        sec.removeAttribute('data-dirty');
        document.getElementById('agy-custom-api-key').value = '';
        msgEl.textContent = customApiT('Saved. Relaunching engine...', '已保存，正在重启本地引擎...', '已儲存，正在重啟本地引擎...');
        if (window.Android && typeof window.Android.relaunchApp === 'function') {
          window.Android.relaunchApp();
        }
      } catch (e) {
        warn('customApi.save', e);
      }
    });

    btnGroup.appendChild(resetBtn);
    btnGroup.appendChild(saveBtn);
    actRow.appendChild(msgEl);
    actRow.appendChild(btnGroup);
    card.appendChild(actRow);

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
    populateCustomApiModelDropdown([], '');
  }

  // Mount AFTER permissions section (never competing with permissions-bridge.js for powerSec.nextSibling)
  var prevAnchor = (permSec && permSec.parentElement === container)
    ? permSec
    : ((powerSec && powerSec.parentElement === container) ? powerSec : null);
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  setTextIfChanged(document.getElementById('agy-settings-custom-api-h3'), customApiT('Custom API / Relay', '自定义 API / 中转站', '自訂 API / 中轉站'));
  setTextIfChanged(document.getElementById('agy-custom-api-enable-title'), customApiT('Enable Custom API Endpoint', '启用自定义 API 接入点', '啟用自訂 API 接入點'));
  setTextIfChanged(document.getElementById('agy-custom-api-enable-desc'), customApiT('Route requests through your own relay or provider (OpenAI, Claude, Gemini, Responses).', '通过自己的中转站或服务商转发请求（兼容 OpenAI、Claude、Gemini、Responses）。', '透過自己的中轉站或服務商轉發請求（相容 OpenAI、Claude、Gemini、Responses）。'));
  setTextIfChanged(document.getElementById('agy-custom-api-proto-title'), customApiT('API Protocol', '接口协议', '介面協定'));
  setTextIfChanged(document.getElementById('agy-custom-api-proto-desc'), customApiT('Auto-detects from URL or translates requests to the selected protocol.', '可根据 URL 自动识别，或手动指定中转站协议进行自动转换。', '可依 URL 自動辨識，或手動指定中轉站協定進行自動轉換。'));
  setTextIfChanged(document.getElementById('agy-custom-api-base-url-label'), customApiT('API Base URL', 'API 接入地址 (Base URL)', 'API 接入網址 (Base URL)'));
  setTextIfChanged(document.getElementById('agy-custom-api-base-url-desc'), customApiT('Accepts root domain, /v1, /v1beta, or full endpoint URL.', '支持根域名、/v1、/v1beta 或完整接口地址。', '支援根網域、/v1、/v1beta 或完整介面網址。'));
  setTextIfChanged(document.getElementById('agy-custom-api-key-label'), customApiT('API Key (Optional)', 'API 密钥 (可选)', 'API 金鑰 (選填)'));
  setTextIfChanged(document.getElementById('agy-custom-api-model-label'), customApiT('Model Override (Optional)', '模型覆盖 (可选)', '模型覆蓋 (選填)'));
  setTextIfChanged(document.getElementById('agy-custom-api-reset-btn'), customApiT('Reset', '恢复默认', '恢復預設'));
  setTextIfChanged(document.getElementById('agy-custom-api-save-btn'), customApiT('Save & Relaunch', '保存并重启引擎', '儲存並重啟引擎'));

  var fetchBtnEl = document.getElementById('agy-custom-api-fetch-btn');
  if (fetchBtnEl && !fetchBtnEl.disabled) {
    setTextIfChanged(fetchBtnEl, customApiT('Fetch Models', '获取模型', '取得模型'));
  }

  var st = readNativeCustomApiSettings();
  var badgeEl = document.getElementById('agy-custom-api-status-badge');
  if (badgeEl) {
    var statusText = st.enabled
      ? customApiT('Enabled', '已启用', '已啟用')
      : customApiT('Default', '官方默认', '官方預設');
    setTextIfChanged(badgeEl, statusText);
  }

  if (sec.getAttribute('data-dirty') !== '1') {
    styleCustomApiSwitch(document.getElementById('agy-custom-api-enable-toggle'), st.enabled);
    var pEl = document.getElementById('agy-custom-api-protocol');
    if (pEl && pEl.value !== st.protocol) pEl.value = st.protocol;
    var uEl = document.getElementById('agy-custom-api-base-url');
    if (uEl && document.activeElement !== uEl && uEl.value !== st.baseUrl) uEl.value = st.baseUrl;
    var mEl = document.getElementById('agy-custom-api-model');
    if (mEl && document.activeElement !== mEl && mEl.value !== st.modelOverride) mEl.value = st.modelOverride;
    var kDesc = document.getElementById('agy-custom-api-key-desc');
    if (kDesc) {
      setTextIfChanged(kDesc, st.hasApiKey
        ? customApiT('Saved: ' + st.apiKeyPreview + ' (leave blank to keep).', '已保存密钥：' + st.apiKeyPreview + '（留空保持不变）。', '已儲存金鑰：' + st.apiKeyPreview + '（留空保持不變）。')
        : customApiT('Stored locally on device and sent to your relay.', '仅保存在本机，自动随请求发送给中转站。', '僅儲存在本機，自動隨請求傳送給中轉站。'));
    }
    var fbEl = document.getElementById('agy-custom-api-feedback');
    if (fbEl && !fbEl.textContent) {
      fbEl.textContent = customApiT('Changes apply after relaunching the local engine.', '修改后点击“保存并重启引擎”生效。', '修改後點擊「儲存並重啟引擎」生效。');
    }
    var cachedModels = readNativeCustomApiModels();
    if (cachedModels.ok && Array.isArray(cachedModels.models) && cachedModels.models.length > 0 && cachedModels.baseUrl === st.baseUrl) {
      populateCustomApiModelDropdown(cachedModels.models, st.modelOverride);
    } else if (st.enabled && st.baseUrl && customApiAutoFetchedUrl !== st.baseUrl && !cachedModels.fetching) {
      triggerCustomApiModelFetch(true);
    }
  }
}


// ---------------------------------------------------------------------------
// Seamless Native Model Picker ("模型" / "Models") Fusion for Custom API
// ---------------------------------------------------------------------------

var customApiPickerAutoFetchUrl = '';
var customApiPickerPollTimer = null;
var customApiExpandedThinkingModel = '';
var customApiOrchestratorExpanded = false;

var SUBSCRIPTION_ORCHESTRATOR_MODELS = [
  'Gemini 4 Neon',
  'Gemini 4 Carbon',
  'Gemini 4 Hydrogen',
  'Claude Opus 5.5',
  'Claude Sonnet 5.5'
];

function thinkingShortLabel(level) {
  var l = String(level || 'medium').toLowerCase();
  if (l === 'off' || l === 'none') return customApiT('Off', '关', '關');
  if (l === 'low') return customApiT('Low', '低', '低');
  if (l === 'high') return customApiT('High', '高', '高');
  return customApiT('Med', '中', '中');
}

function makeProviderIconSvg(modelId) {
  var m = String(modelId || '').toLowerCase();
  var svgNS = 'http://www.w3.org/2000/svg';
  var svg = document.createElementNS(svgNS, 'svg');
  svg.setAttribute('width', '18');
  svg.setAttribute('height', '18');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('fill', 'none');
  svg.style.cssText = 'flex-shrink:0;display:block;';

  if (m.indexOf('claude') >= 0) {
    // Anthropic warm terracotta starburst
    var p1 = document.createElementNS(svgNS, 'path');
    p1.setAttribute('d', 'M12 2v20M2 12h20M4.93 4.93l14.14 14.14M19.07 4.93L4.93 19.07');
    p1.setAttribute('stroke', '#d97757');
    p1.setAttribute('stroke-width', '2.1');
    p1.setAttribute('stroke-linecap', 'round');
    svg.appendChild(p1);
  } else if (m.indexOf('gemini') >= 0) {
    // Gemini 4-point sparkle
    var p2 = document.createElementNS(svgNS, 'path');
    p2.setAttribute('d', 'M12 2C12.8 7.5 16.5 11.2 22 12C16.5 12.8 12.8 16.5 12 22C11.2 16.5 7.5 12.8 2 12C7.5 11.2 11.2 7.5 12 2Z');
    p2.setAttribute('fill', '#60a5fa');
    svg.appendChild(p2);
  } else {
    // Clean geometric API / OpenAI node icon
    var c1 = document.createElementNS(svgNS, 'circle');
    c1.setAttribute('cx', '12');
    c1.setAttribute('cy', '12');
    c1.setAttribute('r', '7.5');
    c1.setAttribute('stroke', '#34d399');
    c1.setAttribute('stroke-width', '2');
    var c2 = document.createElementNS(svgNS, 'circle');
    c2.setAttribute('cx', '12');
    c2.setAttribute('cy', '12');
    c2.setAttribute('r', '2.5');
    c2.setAttribute('fill', '#34d399');
    svg.appendChild(c1);
    svg.appendChild(c2);
  }
  return svg;
}

function isModelPickerHeaderText(txt) {
  var t = String(txt || '').trim();
  return t === '模型' || t === 'Models' || t === 'Model' || t === 'モデル' || t === '모델';
}

function findOpenModelPickerContainer() {
  try {
    var nodes = document.querySelectorAll('div, span, h1, h2, h3, h4, p');
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (!el || el.childElementCount > 0) continue;
      if (!isModelPickerHeaderText(el.textContent)) continue;
      var cur = el.parentElement;
      for (var depth = 0; cur && depth < 6; depth++) {
        var txt = cur.textContent || '';
        if (txt.indexOf('Gemini') >= 0 || txt.indexOf('Claude') >= 0 ||
            txt.indexOf('檢視使用量') >= 0 || txt.indexOf('查看用量') >= 0 ||
            txt.indexOf('View Usage') >= 0 || txt.indexOf('View usage') >= 0) {
          var rect = cur.getBoundingClientRect ? cur.getBoundingClientRect() : null;
          if (!rect || (rect.width > 160 && rect.height > 120)) {
            return { container: cur, headerNode: el };
          }
        }
        cur = cur.parentElement;
      }
    }
  } catch (e) {}
  return null;
}

function hookNativePickerRefreshButton(headerBar) {
  if (!headerBar) return;
  try {
    var btns = headerBar.querySelectorAll('button, [role="button"], svg');
    for (var i = 0; i < btns.length; i++) {
      var b = btns[i];
      if (b.getAttribute('data-agy-refresh-hooked') === '1') continue;
      b.setAttribute('data-agy-refresh-hooked', '1');
      b.addEventListener('click', function() {
        var curSt = readNativeCustomApiSettings();
        if (!curSt.enabled || !curSt.baseUrl) return;
        if (window.Android && typeof window.Android.fetchCustomApiModels === 'function') {
          window.Android.fetchCustomApiModels(curSt.protocol || 'auto', curSt.baseUrl, '', true);
          pollPickerCustomModels();
        }
      });
    }
  } catch (e) {}
}

function pollPickerCustomModels() {
  if (customApiPickerPollTimer) {
    clearInterval(customApiPickerPollTimer);
    customApiPickerPollTimer = null;
  }
  var ticks = 0;
  customApiPickerPollTimer = setInterval(function() {
    ticks++;
    var ms = readNativeCustomApiModels();
    if (!ms.fetching || ticks > 60) {
      clearInterval(customApiPickerPollTimer);
      customApiPickerPollTimer = null;
      var wrap = document.getElementById('agy-model-picker-fused-list');
      if (wrap) {
        renderFusedModelPicker(wrap, readNativeCustomApiSettings(), ms);
      }
    }
  }, 250);
}

function makeEffortPillBar(currentLevel, onSelect) {
  var bar = document.createElement('div');
  bar.style.cssText = 'display:flex;align-items:center;gap:6px;padding:4px 16px 10px 42px;';
  var levels = [
    { v: 'off', t: customApiT('Off', '关闭', '關閉') },
    { v: 'low', t: customApiT('Low', '低', '低') },
    { v: 'medium', t: customApiT('Medium', '中', '中') },
    { v: 'high', t: customApiT('High', '高', '高') }
  ];
  var norm = String(currentLevel || 'medium').toLowerCase();
  for (var i = 0; i < levels.length; i++) {
    (function(lv) {
      var active = (lv.v === norm);
      var pill = document.createElement('button');
      pill.type = 'button';
      pill.textContent = lv.t;
      pill.style.cssText = 'padding:4px 10px;border-radius:9999px;font-size:12px;line-height:1.2;cursor:pointer;border:1px solid '
        + (active ? 'rgba(96,165,250,0.75)' : 'rgba(148,163,184,0.28)')
        + ';background:' + (active ? 'rgba(59,130,246,0.22)' : 'transparent')
        + ';color:inherit;font-weight:' + (active ? '600' : '400') + ';';
      pill.addEventListener('click', function(ev) {
        ev.preventDefault();
        ev.stopPropagation();
        onSelect(lv.v);
      });
      bar.appendChild(pill);
    })(levels[i]);
  }
  return bar;
}

function renderFusedModelPicker(wrap, st, modelsState) {
  if (!wrap) return;
  while (wrap.firstChild) wrap.removeChild(wrap.firstChild);

  var list = [];
  var seen = {};
  var activeModel = String(st.modelOverride || '').trim();
  if (activeModel) {
    seen[activeModel] = true;
    list.push(activeModel);
  }
  if (modelsState && modelsState.ok && Array.isArray(modelsState.models)) {
    for (var i = 0; i < modelsState.models.length; i++) {
      var id = String(modelsState.models[i] || '').trim();
      if (!id || seen[id]) continue;
      seen[id] = true;
      list.push(id);
    }
  }

  // 1. Custom API model rows fused directly in native row style
  if (list.length === 0) {
    var emptyRow = document.createElement('div');
    emptyRow.style.cssText = 'padding:10px 16px;font-size:13px;opacity:0.65;';
    emptyRow.textContent = modelsState && modelsState.fetching
      ? customApiT('Loading custom API models...', '正在拉取自定义 API 模型...', '正在拉取自訂 API 模型...')
      : customApiT('No models returned from custom API (tap ↻ to retry).', '自定义 API 未返回模型列表（点击右上角刷新重试）。', '自訂 API 未回傳模型列表（點擊右上角重新整理重試）。');
    wrap.appendChild(emptyRow);
  } else {
    var listScroller = document.createElement('div');
    listScroller.style.cssText = 'max-height:260px;overflow-y:auto;';
    for (var j = 0; j < list.length; j++) {
      (function(modelId) {
        var isSelected = activeModel ? (modelId === activeModel) : (j === 0);
        var rowWrap = document.createElement('div');
        rowWrap.style.cssText = 'display:flex;flex-direction:column;';

        var row = document.createElement('div');
        row.setAttribute('role', 'button');
        row.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:10px;padding:11px 16px;cursor:pointer;user-select:none;';

        var left = document.createElement('div');
        left.style.cssText = 'display:flex;align-items:center;gap:10px;min-width:0;flex:1;';
        left.appendChild(makeProviderIconSvg(modelId));

        var nameSpan = document.createElement('span');
        nameSpan.style.cssText = 'font-size:15px;line-height:1.35;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-weight:' + (isSelected ? '500' : '400') + ';';
        nameSpan.textContent = modelId;
        left.appendChild(nameSpan);

        var effBtn = document.createElement('button');
        effBtn.type = 'button';
        effBtn.textContent = thinkingShortLabel(st.thinkingLevel);
        effBtn.style.cssText = 'padding:1px 6px;border-radius:6px;border:none;background:transparent;color:inherit;opacity:0.68;font-size:13px;cursor:pointer;flex-shrink:0;';
        effBtn.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          customApiExpandedThinkingModel = (customApiExpandedThinkingModel === modelId) ? '' : modelId;
          renderFusedModelPicker(wrap, readNativeCustomApiSettings(), readNativeCustomApiModels());
        });
        left.appendChild(effBtn);

        var right = document.createElement('div');
        right.style.cssText = 'display:flex;align-items:center;gap:10px;flex-shrink:0;';
        if (isSelected) {
          var chk = document.createElement('span');
          chk.style.cssText = 'font-size:15px;font-weight:600;opacity:0.95;';
          chk.textContent = '✓';
          right.appendChild(chk);
        }
        var chev = document.createElement('span');
        chev.style.cssText = 'font-size:16px;opacity:0.55;padding:0 2px;cursor:pointer;';
        chev.textContent = (customApiExpandedThinkingModel === modelId) ? '⌄' : '›';
        chev.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          customApiExpandedThinkingModel = (customApiExpandedThinkingModel === modelId) ? '' : modelId;
          renderFusedModelPicker(wrap, readNativeCustomApiSettings(), readNativeCustomApiModels());
        });
        right.appendChild(chev);

        row.appendChild(left);
        row.appendChild(right);

        row.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          try {
            if (window.Android && typeof window.Android.setCustomApiModelOverride === 'function') {
              window.Android.setCustomApiModelOverride(modelId);
            }
            var mInp = document.getElementById('agy-custom-api-model');
            if (mInp) mInp.value = modelId;
            var nextSt = readNativeCustomApiSettings();
            nextSt.modelOverride = modelId;
            renderFusedModelPicker(wrap, nextSt, readNativeCustomApiModels());
          } catch (e) {
            warn('customApi.selectModel', e);
          }
        });

        rowWrap.appendChild(row);

        // Inline Thinking Effort selector when expanded
        if (customApiExpandedThinkingModel === modelId) {
          rowWrap.appendChild(makeEffortPillBar(st.thinkingLevel, function(newLevel) {
            try {
              if (window.Android && typeof window.Android.setCustomApiThinkingLevel === 'function') {
                window.Android.setCustomApiThinkingLevel(newLevel);
              }
              if (window.Android && typeof window.Android.setCustomApiModelOverride === 'function') {
                window.Android.setCustomApiModelOverride(modelId);
              }
              customApiExpandedThinkingModel = '';
              var nextSt = readNativeCustomApiSettings();
              nextSt.modelOverride = modelId;
              nextSt.thinkingLevel = newLevel;
              renderFusedModelPicker(wrap, nextSt, readNativeCustomApiModels());
            } catch (e) {
              warn('customApi.setThinking', e);
            }
          }));
        }

        listScroller.appendChild(rowWrap);
      })(list[j]);
    }
    wrap.appendChild(listScroller);
  }

  // 2. Native-styled Orchestrator row with strict 2-choice (Custom API model vs Subscription model)
  var orchMode = st.orchestratorMode === 'subscription' ? 'subscription' : 'custom_api';
  var orchModel = st.orchestratorModel || (orchMode === 'subscription' ? SUBSCRIPTION_ORCHESTRATOR_MODELS[0] : (activeModel || (list[0] || '')));
  var orchThinking = st.orchestratorThinking || 'high';

  var orchRow = document.createElement('div');
  orchRow.setAttribute('role', 'button');
  orchRow.style.cssText = 'display:flex;align-items:center;justify-content:space-between;gap:10px;padding:11px 16px 11px 44px;cursor:pointer;user-select:none;';

  var orchLeft = document.createElement('div');
  orchLeft.style.cssText = 'display:flex;align-items:center;gap:8px;min-width:0;flex:1;';
  var orchTitle = document.createElement('span');
  orchTitle.style.cssText = 'font-size:15px;opacity:0.9;white-space:nowrap;';
  orchTitle.textContent = customApiT('Orchestrator', '编排器', '編排器');

  var orchName = document.createElement('span');
  orchName.style.cssText = 'font-size:15px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;';
  orchName.textContent = orchModel || customApiT('Not set', '未选择', '未選擇');

  var orchEff = document.createElement('span');
  orchEff.style.cssText = 'font-size:13px;opacity:0.65;flex-shrink:0;';
  orchEff.textContent = thinkingShortLabel(orchThinking);

  var orchBadge = document.createElement('span');
  orchBadge.style.cssText = 'font-size:11px;padding:1px 6px;border-radius:9999px;border:1px solid rgba(148,163,184,0.32);opacity:0.8;flex-shrink:0;';
  orchBadge.textContent = orchMode === 'subscription'
    ? customApiT('Sub', '订阅', '訂閱')
    : 'API';

  orchLeft.appendChild(orchTitle);
  orchLeft.appendChild(orchName);
  orchLeft.appendChild(orchEff);
  orchLeft.appendChild(orchBadge);

  var orchChev = document.createElement('span');
  orchChev.style.cssText = 'font-size:16px;opacity:0.55;flex-shrink:0;';
  orchChev.textContent = customApiOrchestratorExpanded ? '⌄' : '›';

  orchRow.appendChild(orchLeft);
  orchRow.appendChild(orchChev);
  orchRow.addEventListener('click', function(ev) {
    ev.preventDefault();
    ev.stopPropagation();
    customApiOrchestratorExpanded = !customApiOrchestratorExpanded;
    renderFusedModelPicker(wrap, readNativeCustomApiSettings(), readNativeCustomApiModels());
  });
  wrap.appendChild(orchRow);

  // Expanded Orchestrator 2-choice (二选一) panel
  if (customApiOrchestratorExpanded) {
    var orchPanel = document.createElement('div');
    orchPanel.style.cssText = 'margin:2px 16px 10px 44px;padding:10px;border-radius:10px;border:1px solid rgba(148,163,184,0.22);background:rgba(148,163,184,0.06);display:flex;flex-direction:column;gap:8px;';

    // Strictly 2 mutually exclusive tabs: Custom API Models vs Subscription Models
    var tabBar = document.createElement('div');
    tabBar.style.cssText = 'display:flex;gap:6px;';
    var modes = [
      { id: 'custom_api', label: customApiT('API Models', 'API 内模型', 'API 內模型') },
      { id: 'subscription', label: customApiT('Subscription', '订阅内模型', '訂閱內模型') }
    ];
    for (var mIdx = 0; mIdx < modes.length; mIdx++) {
      (function(md) {
        var active = (orchMode === md.id);
        var tb = document.createElement('button');
        tb.type = 'button';
        tb.textContent = md.label;
        tb.style.cssText = 'flex:1;padding:6px 8px;border-radius:8px;font-size:12px;cursor:pointer;border:1px solid '
          + (active ? 'rgba(96,165,250,0.7)' : 'rgba(148,163,184,0.25)')
          + ';background:' + (active ? 'rgba(59,130,246,0.2)' : 'transparent')
          + ';color:inherit;font-weight:' + (active ? '600' : '400') + ';';
        tb.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          var defModel = md.id === 'subscription'
            ? SUBSCRIPTION_ORCHESTRATOR_MODELS[0]
            : (list[0] || activeModel || '');
          if (window.Android && typeof window.Android.setCustomApiOrchestrator === 'function') {
            window.Android.setCustomApiOrchestrator(md.id, defModel, orchThinking);
          }
          var ns = readNativeCustomApiSettings();
          ns.orchestratorMode = md.id;
          ns.orchestratorModel = defModel;
          renderFusedModelPicker(wrap, ns, readNativeCustomApiModels());
        });
        tabBar.appendChild(tb);
      })(modes[mIdx]);
    }
    orchPanel.appendChild(tabBar);

    // Candidate models strictly scoped to the selected mode (2选1)
    var candidates = (orchMode === 'subscription') ? SUBSCRIPTION_ORCHESTRATOR_MODELS : list;
    var candWrap = document.createElement('div');
    candWrap.style.cssText = 'display:flex;flex-direction:column;gap:2px;max-height:150px;overflow-y:auto;';
    for (var cIdx = 0; cIdx < candidates.length; cIdx++) {
      (function(cModel) {
        var cSel = (cModel === orchModel);
        var cBtn = document.createElement('button');
        cBtn.type = 'button';
        cBtn.style.cssText = 'display:flex;align-items:center;justify-content:space-between;width:100%;padding:7px 8px;border:none;border-radius:7px;background:'
          + (cSel ? 'rgba(59,130,246,0.16)' : 'transparent')
          + ';color:inherit;font-size:13px;text-align:left;cursor:pointer;';
        var cLbl = document.createElement('span');
        cLbl.style.cssText = 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap;';
        cLbl.textContent = cModel;
        var cChk = document.createElement('span');
        cChk.style.cssText = 'font-size:13px;font-weight:600;flex-shrink:0;';
        cChk.textContent = cSel ? '✓' : '';
        cBtn.appendChild(cLbl);
        cBtn.appendChild(cChk);
        cBtn.addEventListener('click', function(ev) {
          ev.preventDefault();
          ev.stopPropagation();
          if (window.Android && typeof window.Android.setCustomApiOrchestrator === 'function') {
            window.Android.setCustomApiOrchestrator(orchMode, cModel, orchThinking);
          }
          var ns = readNativeCustomApiSettings();
          ns.orchestratorMode = orchMode;
          ns.orchestratorModel = cModel;
          renderFusedModelPicker(wrap, ns, readNativeCustomApiModels());
        });
        candWrap.appendChild(cBtn);
      })(candidates[cIdx]);
    }
    orchPanel.appendChild(candWrap);

    // Orchestrator thinking effort selector
    var orchEffWrap = makeEffortPillBar(orchThinking, function(newEff) {
      if (window.Android && typeof window.Android.setCustomApiOrchestrator === 'function') {
        window.Android.setCustomApiOrchestrator(orchMode, orchModel, newEff);
      }
      var ns = readNativeCustomApiSettings();
      ns.orchestratorThinking = newEff;
      renderFusedModelPicker(wrap, ns, readNativeCustomApiModels());
    });
    orchEffWrap.style.padding = '2px 0 0 0';
    orchPanel.appendChild(orchEffWrap);

    wrap.appendChild(orchPanel);
  }

  // Subtle native separator between Custom API models and official subscription models below
  var sep = document.createElement('div');
  sep.style.cssText = 'height:1px;margin:4px 16px;background:rgba(148,163,184,0.18);';
  wrap.appendChild(sep);
}

function injectCustomApiIntoModelPicker() {
  try {
    var st = readNativeCustomApiSettings();
    var existing = document.getElementById('agy-model-picker-fused-list');
    if (!st.enabled || !st.baseUrl) {
      if (existing && existing.parentElement) existing.parentElement.removeChild(existing);
      return;
    }

    var found = findOpenModelPickerContainer();
    if (!found || !found.container) return;

    var container = found.container;
    var headerBar = found.headerNode.parentElement;
    hookNativePickerRefreshButton(headerBar);

    var wrap = container.querySelector('#agy-model-picker-fused-list');
    if (!wrap) {
      wrap = document.createElement('div');
      wrap.id = 'agy-model-picker-fused-list';
      wrap.style.cssText = 'display:flex;flex-direction:column;';
      if (headerBar && headerBar.parentElement && container.contains(headerBar)) {
        headerBar.parentElement.insertBefore(wrap, headerBar.nextSibling);
      } else {
        container.insertBefore(wrap, container.firstChild);
      }
    }

    var modelsState = readNativeCustomApiModels();
    if ((!modelsState.ok || !Array.isArray(modelsState.models) || modelsState.models.length === 0 || modelsState.baseUrl !== st.baseUrl)
        && !modelsState.fetching && customApiPickerAutoFetchUrl !== st.baseUrl) {
      customApiPickerAutoFetchUrl = st.baseUrl;
      if (window.Android && typeof window.Android.fetchCustomApiModels === 'function') {
        window.Android.fetchCustomApiModels(st.protocol || 'auto', st.baseUrl, '', true);
        pollPickerCustomModels();
      }
    }

    renderFusedModelPicker(wrap, st, readNativeCustomApiModels());
  } catch (e) {
    warn('customApi.modelPicker', e);
  }
}

(function installCustomApiModelPickerObserver() {
  if (typeof window === 'undefined' || window.__AG_CUSTOM_API_PICKER_OBS__) return;
  window.__AG_CUSTOM_API_PICKER_OBS__ = true;
  var scheduled = false;
  function scheduleCheck() {
    if (scheduled) return;
    scheduled = true;
    setTimeout(function() {
      scheduled = false;
      injectCustomApiIntoModelPicker();
    }, 150);
  }
  try {
    var obs = new MutationObserver(function(mutations) {
      for (var i = 0; i < mutations.length; i++) {
        if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
          scheduleCheck();
          return;
        }
      }
    });
    if (document.body) {
      obs.observe(document.body, { childList: true, subtree: true });
    } else {
      document.addEventListener('DOMContentLoaded', function() {
        if (document.body) obs.observe(document.body, { childList: true, subtree: true });
      });
    }
  } catch (e) {}
})();

/**
 * core/permissions-bridge.js - mounts the "Permissions" settings section
 * inside Settings -> Application (#agy-settings-permissions-section) beneath
 * #agy-settings-power-section, backed by com.agy.ui.permissions.AppPermissionManager.
 *
 * Uses data-no-i18n="0" (preserving Arabic RTL while avoiding redundant WeakMap
 * DOM rewrites) and provides native 6-language copy (EN, ES, AR, ZH-CN, ZH-TW, RU).
 */

var PERM_ORDER = [
  'storage',
  'notifications',
  'battery',
  'install_packages',
  'microphone',
  'camera',
  'root',
  'shizuku'
];

var PERM_UI_TEXT = {
  en: {
    sectionTitle: 'Permissions',
    overviewTitle: 'App Permissions & Privileges',
    overviewDesc: 'Grant or review Android storage, background, notification, media, and elevated shell permissions anytime.',
    grantAll: 'Grant All',
    allStandardDone: 'Standard Granted',
    openGuide: 'Permission Guide',
    systemSettings: 'System Settings',
    grant: 'Grant',
    granted: '✓ Granted',
    checking: 'Checking…',
    shellRoot: 'Shell: Root',
    shellShizuku: 'Shell: Shizuku',
    shellStandard: 'Shell: Standard',
    items: {
      storage: ['All Files Access', 'Read and edit projects, repositories, and files in shared device storage.'],
      notifications: ['Notifications', 'Keep the local engine service visible and receive agent alerts and update notices.'],
      battery: ['Unrestricted Background', 'Prevent Android from freezing the local engine or killing background agent tasks.'],
      install_packages: ['Install Unknown Apps', 'Allow seamless in-app OTA updates and installing APKs built on this device.'],
      microphone: ['Microphone', 'Enable Live Voice Mode and voice dictation in chat.'],
      camera: ['Camera', 'Capture photos or control the device flashlight when requested.'],
      root: ['Root Access (su)', 'Magisk / KernelSU / APatch: highest shell privilege for system diagnostics and silent updates.'],
      shizuku: ['Shizuku / Sui', 'ADB-level shell (uid=2000) without Root for APK installs, logs, and Android/data access.']
    }
  },
  es: {
    sectionTitle: 'Permisos',
    overviewTitle: 'Permisos y privilegios',
    overviewDesc: 'Concede o revisa en cualquier momento los permisos de almacenamiento, segundo plano, notificaciones, multimedia y shell.',
    grantAll: 'Conceder todos',
    allStandardDone: 'Estándar listos',
    openGuide: 'Guía de permisos',
    systemSettings: 'Ajustes del sistema',
    grant: 'Conceder',
    granted: '✓ Listo',
    checking: 'Comprobando…',
    shellRoot: 'Shell: Root',
    shellShizuku: 'Shell: Shizuku',
    shellStandard: 'Shell: Estándar',
    items: {
      storage: ['Acceso a todos los archivos', 'Leer y editar proyectos, repositorios y archivos en el almacenamiento compartido.'],
      notifications: ['Notificaciones', 'Mantener visible el servicio local y recibir alertas del agente y avisos de actualización.'],
      battery: ['Sin optimización de batería', 'Evitar que Android congele el motor local o cierre tareas del agente en segundo plano.'],
      install_packages: ['Instalar apps desconocidas', 'Permitir actualizaciones OTA dentro de la app e instalar APKs compilados aquí.'],
      microphone: ['Micrófono', 'Activar el modo de voz en vivo y el dictado por voz en el chat.'],
      camera: ['Cámara', 'Capturar fotos o controlar la linterna del dispositivo cuando se solicite.'],
      root: ['Acceso Root (su)', 'Magisk / KernelSU / APatch: máximo privilegio de shell para diagnóstico y actualizaciones silenciosas.'],
      shizuku: ['Shizuku / Sui', 'Shell nivel ADB (uid=2000) sin Root para instalar APKs, ver logs y acceder a Android/data.']
    }
  },
  ru: {
    sectionTitle: 'Разрешения',
    overviewTitle: 'Разрешения и привилегии',
    overviewDesc: 'Управляйте правами доступа к файлам, фоновой работе, уведомлениям, медиа и привилегированной оболочке в любое время.',
    grantAll: 'Выдать все',
    allStandardDone: 'Основные выданы',
    openGuide: 'Экран разрешений',
    systemSettings: 'Системные настройки',
    grant: 'Выдать',
    granted: '✓ Выдано',
    checking: 'Проверка…',
    shellRoot: 'Режим: Root',
    shellShizuku: 'Режим: Shizuku',
    shellStandard: 'Режим: Обычный',
    items: {
      storage: ['Доступ ко всем файлам', 'Чтение и редактирование проектов, репозиториев и файлов в общей памяти.'],
      notifications: ['Уведомления', 'Отображение фоновой службы движка, оповещений агента и уведомлений об обновлениях.'],
      battery: ['Работа без ограничений батареи', 'Защита локального движка и фоновых задач агента от принудительной остановки системой.'],
      install_packages: ['Установка неизвестных приложений', 'Обновление приложения внутри него и установка собранных APK-файлов.'],
      microphone: ['Микрофон', 'Голосовой режим в реальном времени и голосовой ввод в чате.'],
      camera: ['Камера', 'Съёмка фото и управление фонариком устройства по запросу.'],
      root: ['Root-доступ (su)', 'Magisk / KernelSU / APatch: максимальные права для системных задач и тихих обновлений.'],
      shizuku: ['Shizuku / Sui', 'Права уровня ADB (uid=2000) без Root для установки APK, логов и доступа к Android/data.']
    }
  },
  ar: {
    sectionTitle: 'الأذونات',
    overviewTitle: 'أذونات وصلاحيات التطبيق',
    overviewDesc: 'امنح أو راجع أذونات التخزين، الخلفية، الإشعارات، الوسائط وصلاحيات الشل المتقدمة في أي وقت.',
    grantAll: 'منح الكل',
    allStandardDone: 'الأساسية ممنوحة',
    openGuide: 'صفحة الأذونات',
    systemSettings: 'إعدادات النظام',
    grant: 'منح',
    granted: '✓ ممنوح',
    checking: 'جارٍ الفحص…',
    shellRoot: 'الوضع: Root',
    shellShizuku: 'الوضع: Shizuku',
    shellStandard: 'الوضع: قياسي',
    items: {
      storage: ['الوصول إلى جميع الملفات', 'قراءة وتعديل المشاريع والمستودعات والملفات في وحدة التخزين المشتركة.'],
      notifications: ['الإشعارات', 'إبقاء خدمة المحرك المحلي مرئية واستقبال تنبيهات الوكيل وإشعارات التحديث.'],
      battery: ['تجاهل تحسين البطارية', 'منع Android من تجميد المحرك المحلي أو إيقاف مهام الوكيل في الخلفية.'],
      install_packages: ['تثبيت التطبيقات غير المعروفة', 'السماح بالتحديثات المباشرة داخل التطبيق وتثبيت ملفات APK المبنية محليًا.'],
      microphone: ['الميكروفون', 'تفعيل وضع الصوت المباشر والإملاء الصوتي في المحادثة.'],
      camera: ['الكاميرا', 'التقاط الصور أو التحكم في مصباح الجهاز عند الطلب.'],
      root: ['صلاحية Root (su)', 'Magisk / KernelSU / APatch: أعلى صلاحيات الشل للتشخيص والتحديث الصامت.'],
      shizuku: ['Shizuku / Sui', 'صلاحية ADB (uid=2000) بدون Root لتثبيت APK وقراءة السجلات والوصول إلى Android/data.']
    }
  },
  'zh-cn': {
    sectionTitle: '权限管理',
    overviewTitle: '应用权限与提权状态',
    overviewDesc: '随时查看并授予本地文件访问、后台保活、通知、语音媒体以及 Root / Shizuku 高级权限。',
    grantAll: '一键授予',
    allStandardDone: '常规权限已授予',
    openGuide: '权限引导页',
    systemSettings: '系统设置',
    grant: '授予',
    granted: '✓ 已授予',
    checking: '检测中…',
    shellRoot: '提权：Root',
    shellShizuku: '提权：Shizuku',
    shellStandard: '提权：标准模式',
    items: {
      storage: ['所有文件访问权限', '读取和编辑共享存储中的项目、代码仓库与本地文件。'],
      notifications: ['通知权限', '保持本地引擎前台服务通知，接收代理提醒与版本更新推送。'],
      battery: ['忽略电池优化', '防止系统在后台冻结本地引擎或查杀定时守护任务。'],
      install_packages: ['安装未知应用', '支持应用内一键更新升级，以及安装本地编译生成的 APK。'],
      microphone: ['麦克风权限', '用于实时语音模式与聊天语音听写输入。'],
      camera: ['相机权限', '用于拍照上传视觉素材或控制设备手电筒。'],
      root: ['Root 超级用户权限 (su)', 'Magisk / KernelSU / APatch：最高级 Shell 权限，支持深度系统操作与静默更新。'],
      shizuku: ['Shizuku / Sui 权限', '免 Root 获取 ADB 级权限（uid=2000），支持安装 APK、查看日志与访问 Android/data。']
    }
  },
  'zh-tw': {
    sectionTitle: '權限管理',
    overviewTitle: '應用程式權限與提權狀態',
    overviewDesc: '隨時檢視並授予本機檔案存取、背景保活、通知、語音媒體以及 Root / Shizuku 進階權限。',
    grantAll: '一鍵授予',
    allStandardDone: '常規權限已授予',
    openGuide: '權限引導頁',
    systemSettings: '系統設定',
    grant: '授予',
    granted: '✓ 已授予',
    checking: '偵測中…',
    shellRoot: '提權：Root',
    shellShizuku: '提權：Shizuku',
    shellStandard: '提權：標準模式',
    items: {
      storage: ['所有檔案存取權限', '讀取與編輯共享儲存空間中的專案、程式碼倉庫與本機檔案。'],
      notifications: ['通知權限', '維持本機引擎前景服務通知，接收代理提醒與版本更新通知。'],
      battery: ['忽略電池最佳化', '防止系統在背景凍結本機引擎或中止定時守護任務。'],
      install_packages: ['安裝未知應用程式', '支援應用內一鍵更新升級，以及安裝本機編譯產生的 APK。'],
      microphone: ['麥克風權限', '用於即時語音模式與聊天語音聽寫輸入。'],
      camera: ['相機權限', '用於拍照上傳視覺素材或控制裝置手電筒。'],
      root: ['Root 超級使用者權限 (su)', 'Magisk / KernelSU / APatch：最高級 Shell 權限，支援深度系統操作與靜默更新。'],
      shizuku: ['Shizuku / Sui 權限', '免 Root 取得 ADB 級權限（uid=2000），支援安裝 APK、檢視日誌與存取 Android/data。']
    }
  }
};

var lastPermissionsState = {
  grantedCount: 0,
  totalCount: 8,
  standardGrantedCount: 0,
  standardTotalCount: 6,
  privilegeMode: 'standard',
  items: []
};

function getPermissionsCopy() {
  var lang = 'en';
  try {
    if (window.__agUiI18n && typeof window.__agUiI18n.getResolvedLang === 'function') {
      lang = window.__agUiI18n.getResolvedLang() || 'en';
    } else if (typeof window.__AG_RESOLVED_LANG__ === 'string' && window.__AG_RESOLVED_LANG__) {
      lang = window.__AG_RESOLVED_LANG__;
    } else if (window.Android && typeof window.Android.getResolvedAppLanguage === 'function') {
      lang = window.Android.getResolvedAppLanguage() || 'en';
    }
  } catch (e) {}
  return PERM_UI_TEXT[lang] || PERM_UI_TEXT.en;
}

function setPermRawText(el, text) {
  if (el && el.textContent !== text) {
    el.textContent = text;
  }
}

function readNativePermissionsState() {
  try {
    if (window.Android && typeof window.Android.getPermissionsStateJson === 'function') {
      var raw = window.Android.getPermissionsStateJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object' && Array.isArray(parsed.items)) {
          lastPermissionsState = parsed;
        }
      }
    }
  } catch (e) {
    warn('permissions.getState', e);
  }
  return lastPermissionsState;
}

function createPermissionItemRow(id) {
  var row = document.createElement('div');
  row.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-3 items-center';

  var left = document.createElement('div');
  left.className = 'flex-1 min-w-[160px] flex flex-col gap-0.5';

  var titleEl = document.createElement('span');
  titleEl.id = 'agy-perm-title-' + id;

  var descEl = document.createElement('span');
  descEl.id = 'agy-perm-desc-' + id;
  descEl.className = 'text-xs text-muted-foreground';

  left.appendChild(titleEl);
  left.appendChild(descEl);

  var right = document.createElement('div');
  right.className = 'shrink-0';

  var btn = document.createElement('button');
  btn.id = 'agy-perm-btn-' + id;
  btn.type = 'button';
  btn.setAttribute('data-testid', 'agy-perm-btn-' + id);
  btn.addEventListener('click', function() {
    try {
      if (window.Android && typeof window.Android.requestPermission === 'function') {
        window.Android.requestPermission(id);
      }
    } catch (e) {
      warn('permissions.request.' + id, e);
    }
  });

  right.appendChild(btn);
  row.appendChild(left);
  row.appendChild(right);
  return row;
}

function renderSettingsPermissionsSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var powerSec = document.getElementById('agy-settings-power-section');
  var toolbarSec = document.getElementById('agy-settings-toolbar-section');
  var backupSec = document.getElementById('agy-settings-backup-section');
  var sec = document.getElementById('agy-settings-permissions-section');

  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-permissions-section';
    sec.setAttribute('data-no-i18n', '0');
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-permissions-h3';
    h3.className = 'm-0 font-medium';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    // Top overview & quick action bar
    var topRow = document.createElement('div');
    topRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-col gap-2.5';

    var topInfo = document.createElement('div');
    topInfo.className = 'flex flex-col gap-0.5';

    var titleLine = document.createElement('div');
    titleLine.className = 'flex items-center gap-1.5 flex-wrap';

    var overTitle = document.createElement('span');
    overTitle.id = 'agy-perm-overview-title';

    var countBadge = document.createElement('span');
    countBadge.id = 'agy-perm-count-badge';
    countBadge.className = 'text-[10px] font-semibold leading-none bg-secondary text-secondary-foreground px-1.5 py-0.5 rounded-full select-none border border-border';

    var privBadge = document.createElement('span');
    privBadge.id = 'agy-perm-priv-badge';
    privBadge.className = 'text-[10px] font-semibold leading-none px-1.5 py-0.5 rounded-full select-none';

    titleLine.appendChild(overTitle);
    titleLine.appendChild(countBadge);
    titleLine.appendChild(privBadge);

    var overDesc = document.createElement('span');
    overDesc.id = 'agy-perm-overview-desc';
    overDesc.className = 'text-sm text-muted-foreground';

    topInfo.appendChild(titleLine);
    topInfo.appendChild(overDesc);

    var btnGroup = document.createElement('div');
    btnGroup.className = 'flex items-center gap-2 flex-wrap';

    var grantAllBtn = document.createElement('button');
    grantAllBtn.id = 'agy-perm-grant-all-btn';
    grantAllBtn.type = 'button';
    grantAllBtn.setAttribute('data-testid', 'agy-perm-grant-all-btn');
    grantAllBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.requestAllPermissions === 'function') {
          window.Android.requestAllPermissions();
        }
      } catch (e) {
        warn('permissions.grantAll', e);
      }
    });

    var guideBtn = document.createElement('button');
    guideBtn.id = 'agy-perm-open-guide-btn';
    guideBtn.type = 'button';
    guideBtn.setAttribute('data-testid', 'agy-perm-open-guide-btn');
    guideBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground hover:opacity-90 border border-border cursor-pointer';
    guideBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.openPermissionSetup === 'function') {
          window.Android.openPermissionSetup();
        }
      } catch (e) {
        warn('permissions.openGuide', e);
      }
    });

    var sysBtn = document.createElement('button');
    sysBtn.id = 'agy-perm-sys-settings-btn';
    sysBtn.type = 'button';
    sysBtn.setAttribute('data-testid', 'agy-perm-sys-settings-btn');
    sysBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground hover:opacity-90 border border-border cursor-pointer';
    sysBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.openAppSettings === 'function') {
          window.Android.openAppSettings();
        }
      } catch (e) {
        warn('permissions.openAppSettings', e);
      }
    });

    btnGroup.appendChild(grantAllBtn);
    btnGroup.appendChild(guideBtn);
    btnGroup.appendChild(sysBtn);
    topRow.appendChild(topInfo);
    topRow.appendChild(btnGroup);
    card.appendChild(topRow);

    for (var i = 0; i < PERM_ORDER.length; i++) {
      card.appendChild(createPermissionItemRow(PERM_ORDER[i]));
    }

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
  }

  var prevAnchor = (powerSec && powerSec.parentElement === container)
    ? powerSec
    : ((toolbarSec && toolbarSec.parentElement === container)
      ? toolbarSec
      : ((backupSec && backupSec.parentElement === container) ? backupSec : null));
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  var st = readNativePermissionsState();
  var copy = getPermissionsCopy();
  var light = typeof isLightThemeActive === 'function' ? isLightThemeActive() : false;

  setPermRawText(document.getElementById('agy-settings-permissions-h3'), copy.sectionTitle);
  setPermRawText(document.getElementById('agy-perm-overview-title'), copy.overviewTitle);
  setPermRawText(document.getElementById('agy-perm-overview-desc'), copy.overviewDesc);
  setPermRawText(document.getElementById('agy-perm-count-badge'), (Number(st.grantedCount) || 0) + ' / ' + (Number(st.totalCount) || 8));

  var privBadgeEl = document.getElementById('agy-perm-priv-badge');
  if (privBadgeEl) {
    var mode = st.privilegeMode || 'standard';
    var privTxt = mode === 'root' ? copy.shellRoot : (mode === 'shizuku' ? copy.shellShizuku : copy.shellStandard);
    setPermRawText(privBadgeEl, privTxt);
    var elevated = mode === 'root' || mode === 'shizuku';
    setCssIfChanged(privBadgeEl, elevated
      ? (light
        ? 'background:rgba(22,163,74,0.12);color:#15803d;border:1px solid rgba(22,163,74,0.32);'
        : 'background:rgba(34,197,94,0.16);color:#4ade80;border:1px solid rgba(34,197,94,0.38);')
      : (light
        ? 'background:rgba(113,113,122,0.1);color:#52525b;border:1px solid rgba(113,113,122,0.25);'
        : 'background:rgba(161,161,170,0.12);color:#a1a1aa;border:1px solid rgba(161,161,170,0.28);'));
  }

  var allStdDone = (Number(st.standardGrantedCount) || 0) >= (Number(st.standardTotalCount) || 6);
  var grantAllEl = document.getElementById('agy-perm-grant-all-btn');
  if (grantAllEl) {
    setPermRawText(grantAllEl, allStdDone ? copy.allStandardDone : copy.grantAll);
    if (allStdDone) {
      setClassIfChanged(grantAllEl, 'px-3 py-1.5 rounded-full text-xs font-medium cursor-pointer');
      setCssIfChanged(grantAllEl, light
        ? 'background:rgba(22,163,74,0.1);color:#15803d;border:1px solid rgba(22,163,74,0.32);'
        : 'background:rgba(34,197,94,0.14);color:#4ade80;border:1px solid rgba(34,197,94,0.35);');
    } else {
      setClassIfChanged(grantAllEl, 'px-3 py-1.5 rounded-full text-xs font-semibold cursor-pointer border-none');
      setCssIfChanged(grantAllEl, 'background:#3b82f6;color:#ffffff;border:none;');
    }
  }
  setPermRawText(document.getElementById('agy-perm-open-guide-btn'), copy.openGuide);
  setPermRawText(document.getElementById('agy-perm-sys-settings-btn'), copy.systemSettings);

  var itemMap = {};
  if (Array.isArray(st.items)) {
    for (var j = 0; j < st.items.length; j++) {
      if (st.items[j] && st.items[j].id) {
        itemMap[st.items[j].id] = st.items[j];
      }
    }
  }

  for (var k = 0; k < PERM_ORDER.length; k++) {
    var id = PERM_ORDER[k];
    var pair = (copy.items && copy.items[id]) || [id, ''];
    setPermRawText(document.getElementById('agy-perm-title-' + id), pair[0]);
    setPermRawText(document.getElementById('agy-perm-desc-' + id), pair[1]);

    var btnEl = document.getElementById('agy-perm-btn-' + id);
    if (!btnEl) continue;
    var info = itemMap[id] || { granted: false, busy: false };

    if (info.busy) {
      if (btnEl.disabled !== true) btnEl.disabled = true;
      setPermRawText(btnEl, copy.checking);
      setClassIfChanged(btnEl, 'px-3 py-1.5 rounded-full text-xs font-medium cursor-default');
      setCssIfChanged(btnEl, light
        ? 'background:rgba(37,99,235,0.1);color:#2563eb;border:1px solid rgba(37,99,235,0.28);min-width:74px;'
        : 'background:rgba(59,130,246,0.16);color:#60a5fa;border:1px solid rgba(59,130,246,0.35);min-width:74px;');
    } else if (info.granted) {
      if (btnEl.disabled !== true) btnEl.disabled = true;
      setPermRawText(btnEl, copy.granted);
      setClassIfChanged(btnEl, 'px-3 py-1.5 rounded-full text-xs font-medium cursor-default');
      setCssIfChanged(btnEl, light
        ? 'background:rgba(22,163,74,0.1);color:#15803d;border:1px solid rgba(22,163,74,0.3);min-width:74px;'
        : 'background:rgba(34,197,94,0.14);color:#4ade80;border:1px solid rgba(34,197,94,0.35);min-width:74px;');
    } else {
      if (btnEl.disabled !== false) btnEl.disabled = false;
      setPermRawText(btnEl, copy.grant);
      setClassIfChanged(btnEl, 'px-3 py-1.5 rounded-full text-xs font-semibold cursor-pointer border-none');
      setCssIfChanged(btnEl, 'background:#3b82f6;color:#ffffff;border:none;min-width:74px;');
    }
  }
}

readNativePermissionsState();

window.__agOnPermissionsStateChanged = function(nextState) {
  try {
    var parsed = typeof nextState === 'string' ? JSON.parse(nextState) : nextState;
    if (parsed && typeof parsed === 'object' && Array.isArray(parsed.items)) {
      lastPermissionsState = parsed;
    } else {
      readNativePermissionsState();
    }
    scheduleUpdaterDomSync();
  } catch (e) {
    warn('permissions.onStateChanged', e);
  }
};

if (typeof window !== 'undefined') {
  window.addEventListener('agy:lang-changed', function() {
    scheduleUpdaterDomSync();
  });
}

/**
 * core/public-api.js - expose window.__agBridgeCore.
 *
 * Dead entries listed in docs/DEADCODE.md are not ported.
 */
var api = {
  version: VERSION,
  config: CONFIG,
  endpoints: ENDPOINTS,
  endpoint: endpoint,
  setEndpoint: setEndpoint,
  baseOrigin: baseOrigin,
  syncCsrf: syncCsrf,
  parseEndpointSpec: parseEndpointSpec,
  probeSockets: probeTrackedSockets
};

window.__agBridgeCore = api;

try { console.log('[AGY bridge.core] ready (endpoints: ' + Object.keys(ENDPOINTS).length + ')'); } catch (e) {}


})();
