/**
 * core/polyfills-process.js - window.process & older Android WebView ES2022+ polyfills.
 *
 * 1. main.js assumes an Electron-ish `process`. Provide a POSIX-shaped stub
 *    without clobbering a real one.
 * 2. Older Android 10/11 AOSP System WebViews (Chromium < 97–120) lack
 *    Object.hasOwn, Array.prototype.{at,findLast,findLastIndex}, String.prototype.{at,replaceAll},
 *    Promise.withResolvers, URL.canParse, and structuredClone. Define non-enumerable
 *    spec-compliant fallbacks before main.js executes.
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

try {
  if (typeof Object.hasOwn !== 'function') {
    Object.defineProperty(Object, 'hasOwn', {
      value: function (obj, prop) {
        if (obj == null) throw new TypeError('Cannot convert undefined or null to object');
        return Object.prototype.hasOwnProperty.call(Object(obj), prop);
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof Array.prototype.at !== 'function') {
    Object.defineProperty(Array.prototype, 'at', {
      value: function (n) {
        var O = Object(this);
        var len = O.length >>> 0;
        var k = Math.trunc ? Math.trunc(n) : (n < 0 ? Math.ceil(n) : Math.floor(n));
        if (isNaN(k)) k = 0;
        if (k < 0) k += len;
        return (k < 0 || k >= len) ? undefined : O[k];
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof String.prototype.at !== 'function') {
    Object.defineProperty(String.prototype, 'at', {
      value: function (n) {
        var S = String(this);
        var len = S.length;
        var k = Math.trunc ? Math.trunc(n) : (n < 0 ? Math.ceil(n) : Math.floor(n));
        if (isNaN(k)) k = 0;
        if (k < 0) k += len;
        return (k < 0 || k >= len) ? undefined : S.charAt(k);
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof Array.prototype.findLast !== 'function') {
    Object.defineProperty(Array.prototype, 'findLast', {
      value: function (predicate, thisArg) {
        if (this == null) throw new TypeError('Array.prototype.findLast called on null or undefined');
        if (typeof predicate !== 'function') throw new TypeError('predicate must be a function');
        var O = Object(this);
        var len = O.length >>> 0;
        for (var k = len - 1; k >= 0; k--) {
          var kValue = O[k];
          if (predicate.call(thisArg, kValue, k, O)) return kValue;
        }
        return undefined;
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof Array.prototype.findLastIndex !== 'function') {
    Object.defineProperty(Array.prototype, 'findLastIndex', {
      value: function (predicate, thisArg) {
        if (this == null) throw new TypeError('Array.prototype.findLastIndex called on null or undefined');
        if (typeof predicate !== 'function') throw new TypeError('predicate must be a function');
        var O = Object(this);
        var len = O.length >>> 0;
        for (var k = len - 1; k >= 0; k--) {
          if (predicate.call(thisArg, O[k], k, O)) return k;
        }
        return -1;
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof String.prototype.replaceAll !== 'function') {
    Object.defineProperty(String.prototype, 'replaceAll', {
      value: function (searchValue, replaceValue) {
        var str = String(this);
        if (searchValue instanceof RegExp) {
          if ((searchValue.flags || '').indexOf('g') === -1) {
            throw new TypeError('String.prototype.replaceAll called with a non-global RegExp argument');
          }
          return str.replace(searchValue, replaceValue);
        }
        var search = String(searchValue);
        if (typeof replaceValue === 'function') {
          var out = '';
          var idx = 0;
          var step = search.length;
          if (step === 0) {
            out += replaceValue('', 0, str);
            for (var i = 0; i < str.length; i++) {
              out += str.charAt(i) + replaceValue('', i + 1, str);
            }
            return out;
          }
          var matchIdx;
          while ((matchIdx = str.indexOf(search, idx)) !== -1) {
            out += str.slice(idx, matchIdx) + replaceValue(search, matchIdx, str);
            idx = matchIdx + step;
          }
          return out + str.slice(idx);
        }
        return str.split(search).join(String(replaceValue));
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof Promise !== 'undefined' && typeof Promise.withResolvers !== 'function') {
    Object.defineProperty(Promise, 'withResolvers', {
      value: function () {
        var resolve, reject;
        var promise = new this(function (res, rej) { resolve = res; reject = rej; });
        return { promise: promise, resolve: resolve, reject: reject };
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof URL !== 'undefined' && typeof URL.canParse !== 'function') {
    Object.defineProperty(URL, 'canParse', {
      value: function (url, base) {
        try {
          if (base !== undefined) new URL(url, base);
          else new URL(url);
          return true;
        } catch (_e) {
          return false;
        }
      },
      writable: true,
      configurable: true,
      enumerable: false
    });
  }
  if (typeof window.structuredClone !== 'function') {
    window.structuredClone = function (val) {
      if (val === undefined || val === null || typeof val !== 'object') return val;
      return JSON.parse(JSON.stringify(val));
    };
  }
  if (typeof AbortSignal !== 'undefined' && typeof AbortController !== 'undefined') {
    if (typeof AbortSignal.timeout !== 'function') {
      Object.defineProperty(AbortSignal, 'timeout', {
        value: function (ms) {
          var ac = new AbortController();
          var timer = setTimeout(function () {
            try {
              ac.abort(typeof DOMException === 'function'
                ? new DOMException('The operation timed out.', 'TimeoutError')
                : new Error('TimeoutError'));
            } catch (_e) {
              ac.abort();
            }
          }, Math.max(0, Number(ms) || 0));
          if (timer && typeof timer.unref === 'function') timer.unref();
          return ac.signal;
        },
        writable: true,
        configurable: true,
        enumerable: false
      });
    }
    if (typeof AbortSignal.any !== 'function') {
      Object.defineProperty(AbortSignal, 'any', {
        value: function (signals) {
          var ac = new AbortController();
          var list = Array.prototype.slice.call(signals || []);
          var cleanups = [];
          function cleanup() {
            for (var j = 0; j < cleanups.length; j++) {
              try { cleanups[j](); } catch (_e) {}
            }
            cleanups.length = 0;
          }
          function abortFrom(sig) {
            cleanup();
            try { ac.abort(sig && sig.reason); } catch (_e) { ac.abort(); }
          }
          for (var i = 0; i < list.length; i++) {
            var s = list[i];
            if (!s) continue;
            if (s.aborted) {
              abortFrom(s);
              return ac.signal;
            }
            (function (sig) {
              var onAbort = function () { abortFrom(sig); };
              sig.addEventListener('abort', onAbort, { once: true });
              cleanups.push(function () { sig.removeEventListener('abort', onAbort); });
            })(s);
          }
          return ac.signal;
        },
        writable: true,
        configurable: true,
        enumerable: false
      });
    }
  }
} catch (e) { warn('es2022 polyfills', e); }
