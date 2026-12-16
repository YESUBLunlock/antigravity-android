(function(){
/**
 * patches/resume_stream_recovery/recovery.js - Recover stalled ConnectRPC
 * server-streaming calls (StreamAgentStateUpdates, Subscribe*, etc.) when
 * Android resumes from background / screen-off after WebView.pauseTimers().
 */
'use strict';

if (window.__AG_STREAM_RECOVERY__) {
  return;
}
window.__AG_STREAM_RECOVERY__ = true;

var global = window;
var activeStreamClosers = new Set();
var lastResumeTs = 0;
var lastHostResumeTs = 0;
var pendingVisibilityTimer = null;

var origSetTimeout = global.setTimeout.bind(global);
var origClearTimeout = global.clearTimeout.bind(global);

// Fast-forward 1000ms ConnectRPC reconnect backoff right after foreground resume
try {
  global.setTimeout = function (fn, delay) {
    if (delay === 1000 && (Date.now() - lastResumeTs) < 3000) {
      delay = 40;
    }
    var args = Array.prototype.slice.call(arguments, 2);
    return origSetTimeout(function () {
      if (typeof fn === 'function') {
        fn.apply(global, args);
      }
    }, delay);
  };
} catch (e) {}

function triggerStreamRecovery(reason, force) {
  try {
    var now = Date.now();
    if (!force && (now - lastResumeTs) < 300) {
      return;
    }
    lastResumeTs = now;
    if (activeStreamClosers.size > 0) {
      console.log('[AGY StreamRecovery] ' + reason + ': rotating ' + activeStreamClosers.size + ' stream(s)');
      Array.from(activeStreamClosers).forEach(function (entry) {
        if (entry && entry.openedAt <= now) {
          activeStreamClosers.delete(entry);
          try { entry.close(); } catch (e) {}
        }
      });
    }
    try { global.dispatchEvent(new Event('online')); } catch (e) {}
    try { global.dispatchEvent(new Event('focus')); } catch (e) {}
  } catch (e) {}
}

try {
  global.addEventListener('agy:host-resume', function () {
    lastHostResumeTs = Date.now();
    if (pendingVisibilityTimer) {
      try { origClearTimeout(pendingVisibilityTimer); } catch (e) {}
      pendingVisibilityTimer = null;
    }
    triggerStreamRecovery('agy:host-resume', true);
  });

  if (global.document && global.document.addEventListener) {
    global.document.addEventListener('visibilitychange', function () {
      if (global.document.visibilityState === 'visible') {
        if (pendingVisibilityTimer) {
          try { origClearTimeout(pendingVisibilityTimer); } catch (e) {}
        }
        pendingVisibilityTimer = origSetTimeout(function () {
          pendingVisibilityTimer = null;
          if ((Date.now() - lastHostResumeTs) > 500) {
            triggerStreamRecovery('visibilitychange:visible', false);
          }
        }, 150);
      }
    });
  }
} catch (e) {}

function isLoopbackStreamingRpc(resource) {
  var url = '';
  if (typeof resource === 'string') {
    url = resource;
  } else if (resource && typeof resource === 'object' && typeof resource.url === 'string') {
    url = resource.url;
  }
  if (!url) return false;
  var isLoopback = url.charAt(0) === '/'
    || /^https?:\/\/(127\.0\.0\.1|localhost)(:\d+)?\//i.test(url);
  if (!isLoopback) return false;
  var isRpc = url.indexOf('/exa.') !== -1
    || url.indexOf('/jetski.') !== -1
    || url.indexOf('Service/') !== -1;
  return isRpc && (url.indexOf('Stream') !== -1 || url.indexOf('Subscribe') !== -1);
}

if (typeof global.fetch === 'function' && typeof ReadableStream !== 'undefined') {
  var origFetch = global.fetch.bind(global);

  global.fetch = function (resource, init) {
    if (!isLoopbackStreamingRpc(resource)) {
      return origFetch(resource, init);
    }

    var callerSignal = (init && init.signal)
      || (resource && typeof resource === 'object' && resource.signal)
      || null;
    var streamCtrl = typeof AbortController !== 'undefined' ? new AbortController() : null;
    var closedByResume = false;
    var realReader = null;
    var entry = {
      openedAt: Date.now(),
      close: function () {
        closedByResume = true;
        activeStreamClosers.delete(entry);
        if (realReader) {
          try { realReader.cancel('agy:host-resume'); } catch (e) {}
        }
        if (streamCtrl) {
          try { streamCtrl.abort(); } catch (e) {}
        }
      }
    };

    if (callerSignal) {
      var onAbort = function () {
        activeStreamClosers.delete(entry);
        if (streamCtrl) {
          try { streamCtrl.abort(callerSignal.reason); } catch (e) {}
        }
      };
      if (callerSignal.aborted) {
        onAbort();
      } else if (callerSignal.addEventListener) {
        callerSignal.addEventListener('abort', onAbort, { once: true });
      }
    }

    activeStreamClosers.add(entry);

    var fetchResource = resource;
    var fetchInit = {};
    if (init) {
      for (var k in init) {
        if (Object.prototype.hasOwnProperty.call(init, k)) fetchInit[k] = init[k];
      }
    }
    if (streamCtrl) {
      if (resource && typeof resource === 'object' && typeof Request !== 'undefined' && resource instanceof Request) {
        try {
          fetchResource = new Request(resource, { signal: streamCtrl.signal });
        } catch (e) {
          fetchInit.signal = streamCtrl.signal;
        }
      } else {
        fetchInit.signal = streamCtrl.signal;
      }
    }

    return origFetch(fetchResource, fetchInit).then(function (response) {
      if (!response || !response.body || typeof response.body.getReader !== 'function') {
        activeStreamClosers.delete(entry);
        return response;
      }
      var realBody = response.body;
      var wrappedStream = new ReadableStream({
        start: function () {
          realReader = realBody.getReader();
        },
        pull: function (controller) {
          if (closedByResume) {
            try { controller.close(); } catch (e) {}
            return;
          }
          return realReader.read().then(function (res) {
            if (closedByResume || !res || res.done) {
              activeStreamClosers.delete(entry);
              try { controller.close(); } catch (e) {}
              return;
            }
            controller.enqueue(res.value);
          }, function (err) {
            activeStreamClosers.delete(entry);
            if (closedByResume) {
              try { controller.close(); } catch (e) {}
              return;
            }
            try { controller.error(err); } catch (e) {}
          });
        },
        cancel: function (reason) {
          activeStreamClosers.delete(entry);
          if (realReader) {
            try { return realReader.cancel(reason); } catch (e) {}
          }
        }
      });

      return new Response(wrappedStream, {
        status: response.status,
        statusText: response.statusText,
        headers: response.headers
      });
    }, function (err) {
      activeStreamClosers.delete(entry);
      throw err;
    });
  };
}

global.__agStreamRecovery = {
  installed: true,
  trigger: triggerStreamRecovery
};


})();
