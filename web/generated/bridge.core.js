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
    if (cur.nodeType === 1 && (cur.id === 'agy-mobile-update-pill' || cur.id === 'agy-settings-language-section' || cur.id === 'agy-settings-updates-section' || cur.id === 'agy-settings-backup-section' || cur.id === 'agy-settings-toolbar-section' || cur.id === 'agy-settings-power-section' || cur.id === 'agy-application-settings-anchor')) {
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
  return (CONFIG && CONFIG.appVersion) || VERSION || '2.41.2';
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

function renderMobileUpdatePill() {
  if (typeof document === 'undefined' || !document.body) return;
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
    existing.setAttribute('aria-label', 'Application update ready');
    existing.className = 'bg-popover text-popover-foreground border border-border rounded-xl shadow-lg';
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
      'border-radius:12px',
      'box-shadow:0 10px 28px rgba(0,0,0,0.38)',
      'backdrop-filter:blur(10px)'
    ].join(';');

    var left = document.createElement('div');
    left.style.cssText = 'display:flex;align-items:center;gap:9px;min-width:0;flex:1;';

    var dot = document.createElement('span');
    dot.style.cssText = 'width:8px;height:8px;border-radius:9999px;background:#3b82f6;flex-shrink:0;box-shadow:0 0 0 3px rgba(59,130,246,0.22);';

    var textCol = document.createElement('div');
    textCol.style.cssText = 'display:flex;flex-direction:column;min-width:0;';

    var titleEl = document.createElement('span');
    titleEl.id = 'agy-mobile-update-pill-title';
    titleEl.style.cssText = 'font-size:13px;font-weight:600;line-height:1.25;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;';

    var subEl = document.createElement('span');
    subEl.style.cssText = 'font-size:11px;opacity:0.75;line-height:1.25;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;';
    subEl.textContent = 'Downloaded & verified · keeps all data';

    textCol.appendChild(titleEl);
    textCol.appendChild(subEl);
    left.appendChild(dot);
    left.appendChild(textCol);

    var right = document.createElement('div');
    right.style.cssText = 'display:flex;align-items:center;gap:6px;flex-shrink:0;';

    var installBtn = document.createElement('button');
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
    installBtn.textContent = 'Update';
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

  setAttrIfChanged(existing, 'data-version', readyVer);
  var tNode = document.getElementById('agy-mobile-update-pill-title');
  setTextIfChanged(tNode, 'Update v' + readyVer + ' ready');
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
    setTextIfChanged(desc, 'Update v' + targetVer + ' is downloaded and ready to install.');
    if (btn.disabled !== false) btn.disabled = false;
    setTextIfChanged(btn, 'Restart to Update');
    setClassIfChanged(btn, 'px-3 py-1.5 rounded-full text-xs font-semibold cursor-pointer border-none');
    setCssIfChanged(btn, 'background:#3b82f6;color:#ffffff;border:none;border-radius:9999px;padding:6px 13px;font-size:12px;font-weight:600;cursor:pointer;');
  } else if (st.type === 'downloading' || st.type === 'available for download') {
    setTextIfChanged(badge, 'v' + installedVer);
    setTextIfChanged(desc, 'Downloading update' + (targetVer ? ' v' + targetVer : '') + ' in background\u2026');
    if (btn.disabled !== true) btn.disabled = true;
    setTextIfChanged(btn, 'Downloading\u2026');
    setClassIfChanged(btn, 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-muted-foreground border border-border opacity-70');
    setCssIfChanged(btn, '');
  } else if (st.type === 'checking for updates') {
    setTextIfChanged(badge, 'v' + installedVer);
    setTextIfChanged(desc, 'Checking GitHub Releases for updates\u2026');
    if (btn.disabled !== true) btn.disabled = true;
    setTextIfChanged(btn, 'Checking\u2026');
    setClassIfChanged(btn, 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-muted-foreground border border-border opacity-70');
    setCssIfChanged(btn, '');
  } else {
    setTextIfChanged(badge, 'v' + installedVer);
    setTextIfChanged(desc, 'Automatic GitHub Releases OTA updates enabled.');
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
  window.addEventListener('agy:host-resume', function() {
    readNativeUpdaterState();
    if (typeof readNativeBackupState === 'function') readNativeBackupState();
    scheduleUpdaterDomSync();
  });
  document.addEventListener('visibilitychange', function() {
    if (document.visibilityState === 'visible') {
      readNativeUpdaterState();
      if (typeof readNativeBackupState === 'function') readNativeBackupState();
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

/** Adapt the workbench's browser notification API to the Android host. */
(function () {
  var host = window.Android;
  if (!host || typeof host.postNotification !== 'function' ||
      typeof host.notificationsEnabled !== 'function') return;

  var active = Object.create(null);
  var sequence = 0;
  function permission() {
    try { return host.notificationsEnabled() ? 'granted' : 'denied'; }
    catch (e) { return 'denied'; }
  }
  function AndroidNotification(title, options) {
    if (!(this instanceof AndroidNotification)) throw new TypeError('Use new Notification');
    if (permission() !== 'granted') throw new TypeError('Notifications are disabled');
    options = options || {};
    this.tag = String(options.tag || ('agy_web_' + Date.now() + '_' + (++sequence)));
    this.title = String(title);
    this.body = String(options.body || '');
    this.onclose = null;
    this.onclick = null;
    this._listeners = [];
    var previous = active[this.tag];
    if (!host.postNotification(this.title, this.body, this.tag)) throw new TypeError('Notification failed');
    active[this.tag] = this;
    if (previous) previous._closed();
  }
  Object.defineProperty(AndroidNotification, 'permission', { get: permission });
  AndroidNotification.requestPermission = function (callback) {
    var result = permission();
    if (typeof callback === 'function') callback(result);
    return Promise.resolve(result);
  };
  AndroidNotification.prototype.addEventListener = function (type, fn) {
    if (type === 'close' && typeof fn === 'function') this._listeners.push(fn);
  };
  AndroidNotification.prototype.removeEventListener = function (type, fn) {
    if (type === 'close') this._listeners = this._listeners.filter(function (item) { return item !== fn; });
  };
  AndroidNotification.prototype._closed = function () {
    if (this._isClosed) return;
    this._isClosed = true;
    var event = { type: 'close', target: this };
    this._listeners.slice().forEach(function (fn) { fn.call(this, event); }, this);
    if (typeof this.onclose === 'function') this.onclose(event);
  };
  AndroidNotification.prototype.close = function () {
    if (active[this.tag] === this) {
      delete active[this.tag];
      host.cancelNotification(this.tag);
    }
    this._closed();
  };
  window.Notification = AndroidNotification;
}());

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
