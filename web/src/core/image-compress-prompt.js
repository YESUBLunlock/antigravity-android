/**
 * core/image-compress-prompt.js - User-controlled image compression modal on selection.
 *
 * Intercepts chat file selection via window.__agHandleImageFiles(files, deliver)
 * so the user can choose "Compress & Upload" or "Upload Original" (or Cancel)
 * before images enter language_server / media_cas (applies to official & custom APIs).
 */
(function () {
  'use strict';

  var MAX_DIM = 1280;
  var JPEG_QUALITY = 0.82;
  var COMPRESSIBLE_MIME_RE = /^image\/(png|jpe?g|webp|bmp|heic|heif|avif)$/i;
  var COMPRESSIBLE_EXT_RE = /\.(png|jpe?g|webp|bmp|heic|heif|avif)$/i;
  var activeClose = null;

  function detectLocale() {
    try {
      var l = (window.__agUiI18n && typeof window.__agUiI18n.getResolvedLang === 'function'
        && window.__agUiI18n.getResolvedLang())
        || (typeof document !== 'undefined' && document.documentElement && document.documentElement.lang)
        || window.__AG_RESOLVED_LANG__
        || window.__AG_LANG__
        || (typeof navigator !== 'undefined' && navigator.language)
        || 'en';
      l = String(l || 'en').toLowerCase();
      if (l.indexOf('zh-tw') === 0 || l.indexOf('zh-hk') === 0 || l.indexOf('zh-hant') === 0) return 'zh-TW';
      if (l.indexOf('zh') === 0) return 'zh-CN';
      return 'en';
    } catch (_) {
      return 'en';
    }
  }

  function getStrings() {
    var loc = detectLocale();
    if (loc === 'zh-CN') {
      return {
        titleOne: '上传图片',
        titleMany: function (n) { return '上传 ' + n + ' 张图片'; },
        subtitle: function (orig, extra) {
          return '原图 ' + orig + (extra > 0 ? '（另含 ' + extra + ' 个其他文件）' : '') + ' · 压缩可减少 Token 消耗与等待时间';
        },
        compressMeasuring: '压缩后上传（计算大小中...）',
        compressReady: function (size, pct) {
          return pct > 0 ? ('压缩后上传 · ' + size + ' (-' + pct + '%)') : ('压缩后上传 · ' + size + ' (已最优)');
        },
        compressing: '正在压缩并上传...',
        original: function (size) { return '原图上传 · ' + size; },
        cancel: '取消'
      };
    }
    if (loc === 'zh-TW') {
      return {
        titleOne: '上傳圖片',
        titleMany: function (n) { return '上傳 ' + n + ' 張圖片'; },
        subtitle: function (orig, extra) {
          return '原圖 ' + orig + (extra > 0 ? '（另含 ' + extra + ' 個其他檔案）' : '') + ' · 壓縮可減少 Token 消耗與等待時間';
        },
        compressMeasuring: '壓縮後上傳（計算大小中...）',
        compressReady: function (size, pct) {
          return pct > 0 ? ('壓縮後上傳 · ' + size + ' (-' + pct + '%)') : ('壓縮後上傳 · ' + size + ' (已最優)');
        },
        compressing: '正在壓縮並上傳...',
        original: function (size) { return '原圖上傳 · ' + size; },
        cancel: '取消'
      };
    }
    return {
      titleOne: 'Upload Image',
      titleMany: function (n) { return 'Upload ' + n + ' Images'; },
      subtitle: function (orig, extra) {
        return 'Original ' + orig + (extra > 0 ? ' (+' + extra + ' other file' + (extra > 1 ? 's' : '') + ')' : '')
          + ' · Compress to save tokens and speed up replies';
      },
      compressMeasuring: 'Compress & Upload (calculating...)',
      compressReady: function (size, pct) {
        return pct > 0 ? ('Compress & Upload · ' + size + ' (-' + pct + '%)') : ('Compress & Upload · ' + size + ' (already optimal)');
      },
      compressing: 'Compressing...',
      original: function (size) { return 'Upload Original · ' + size; },
      cancel: 'Cancel'
    };
  }

  function formatBytes(bytes) {
    var n = Number(bytes) || 0;
    if (n < 1024) return n + ' B';
    if (n < 1024 * 1024) return (n / 1024).toFixed(n < 10 * 1024 ? 1 : 0) + ' KB';
    return (n / (1024 * 1024)).toFixed(2) + ' MB';
  }

  function isCompressibleImage(file) {
    if (!file || typeof file !== 'object') return false;
    var mime = String(file.type || '').trim().toLowerCase();
    if (mime) {
      if (mime === 'image/gif' || mime === 'image/svg+xml') return false;
      return COMPRESSIBLE_MIME_RE.test(mime);
    }
    var name = String(file.name || '');
    return COMPRESSIBLE_EXT_RE.test(name);
  }

  function toJpegName(name) {
    var base = String(name || 'image').trim() || 'image';
    if (/\.jpe?g$/i.test(base)) return base;
    if (/\.[a-z0-9]{2,5}$/i.test(base)) return base.replace(/\.[a-z0-9]{2,5}$/i, '.jpg');
    return base + '.jpg';
  }

  function toFileList(fileArray) {
    try {
      if (typeof DataTransfer !== 'undefined') {
        var dt = new DataTransfer();
        for (var i = 0; i < fileArray.length; i++) {
          dt.items.add(fileArray[i]);
        }
        return dt.files;
      }
    } catch (_) {}
    return fileArray;
  }

  function defaultCompressOne(file) {
    return new Promise(function (resolve) {
      var origSize = Number(file && file.size) || 0;
      if (typeof document === 'undefined' || typeof Image === 'undefined'
        || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') {
        resolve({ file: file, origSize: origSize, newSize: origSize, compressed: false });
        return;
      }
      var objUrl = null;
      var done = false;
      function finish(res) {
        if (done) return;
        done = true;
        if (objUrl) {
          try { URL.revokeObjectURL(objUrl); } catch (_) {}
        }
        resolve(res);
      }
      try {
        objUrl = URL.createObjectURL(file);
        var img = new Image();
        img.onload = function () {
          try {
            var srcW = img.naturalWidth || img.width || 0;
            var srcH = img.naturalHeight || img.height || 0;
            if (!srcW || !srcH) {
              finish({ file: file, origSize: origSize, newSize: origSize, compressed: false });
              return;
            }
            var dstW = srcW;
            var dstH = srcH;
            var maxSide = Math.max(srcW, srcH);
            if (maxSide > MAX_DIM) {
              var ratio = MAX_DIM / maxSide;
              dstW = Math.max(1, Math.round(srcW * ratio));
              dstH = Math.max(1, Math.round(srcH * ratio));
            }
            var canvas = document.createElement('canvas');
            canvas.width = dstW;
            canvas.height = dstH;
            var ctx = canvas.getContext('2d');
            if (!ctx || typeof canvas.toBlob !== 'function') {
              finish({ file: file, origSize: origSize, newSize: origSize, compressed: false });
              return;
            }
            // White matte prevents transparent PNG alpha from turning black in JPEG.
            ctx.fillStyle = '#ffffff';
            ctx.fillRect(0, 0, dstW, dstH);
            ctx.drawImage(img, 0, 0, dstW, dstH);
            canvas.toBlob(function (blob) {
              try {
                if (blob && blob.size > 0 && (origSize === 0 || blob.size < origSize)) {
                  var outFile = blob;
                  if (typeof File === 'function') {
                    outFile = new File([blob], toJpegName(file.name), {
                      type: 'image/jpeg',
                      lastModified: file.lastModified || Date.now()
                    });
                  }
                  finish({
                    file: outFile,
                    origSize: origSize,
                    newSize: outFile.size || blob.size,
                    compressed: true
                  });
                  return;
                }
              } catch (_) {}
              finish({ file: file, origSize: origSize, newSize: origSize, compressed: false });
            }, 'image/jpeg', JPEG_QUALITY);
          } catch (_) {
            finish({ file: file, origSize: origSize, newSize: origSize, compressed: false });
          }
        };
        img.onerror = function () {
          finish({ file: file, origSize: origSize, newSize: origSize, compressed: false });
        };
        img.src = objUrl;
      } catch (_) {
        finish({ file: file, origSize: origSize, newSize: origSize, compressed: false });
      }
    });
  }

  function compressOne(file) {
    var override = typeof window !== 'undefined' && typeof window.__agImageCompressor === 'function'
      ? window.__agImageCompressor
      : null;
    if (override) {
      return Promise.resolve().then(function () {
        return override(file, { maxDim: MAX_DIM, quality: JPEG_QUALITY });
      }).then(function (res) {
        var origSize = Number(file && file.size) || 0;
        if (!res) return { file: file, origSize: origSize, newSize: origSize, compressed: false };
        var candidate = res.file || res;
        var newSize = Number(candidate && candidate.size) || origSize;
        if (candidate && newSize > 0 && (origSize === 0 || newSize < origSize)) {
          return { file: candidate, origSize: origSize, newSize: newSize, compressed: true };
        }
        return { file: file, origSize: origSize, newSize: origSize, compressed: false };
      }, function () {
        var origSize = Number(file && file.size) || 0;
        return { file: file, origSize: origSize, newSize: origSize, compressed: false };
      });
    }
    return defaultCompressOne(file);
  }

  var activePrompt = null;
  var promptQueue = [];
  var pendingPasteBatches = [];
  var pasteFlushScheduled = false;

  function prepareCompressedBatch(allFiles, isCancelled) {
    var items = [];
    var idx = 0;

    function next() {
      if (isCancelled()) {
        return Promise.resolve(null);
      }
      if (idx >= allFiles.length) {
        var outFiles = [];
        var origImageBytes = 0;
        var newImageBytes = 0;
        var anyCompressed = false;
        for (var j = 0; j < items.length; j++) {
          var it = items[j];
          outFiles.push(it.file);
          if (!it.nonImage) {
            origImageBytes += it.origSize;
            newImageBytes += it.newSize;
            if (it.compressed) anyCompressed = true;
          }
        }
        var pct = origImageBytes > 0 && newImageBytes < origImageBytes
          ? Math.max(1, Math.round((1 - newImageBytes / origImageBytes) * 100))
          : 0;
        return Promise.resolve({
          files: outFiles,
          origImageBytes: origImageBytes,
          newImageBytes: newImageBytes,
          savedPercent: pct,
          anyCompressed: anyCompressed
        });
      }
      var f = allFiles[idx++];
      var step;
      if (isCompressibleImage(f)) {
        step = compressOne(f);
      } else {
        var sz = Number(f && f.size) || 0;
        step = Promise.resolve({ file: f, origSize: sz, newSize: sz, compressed: false, nonImage: true });
      }
      return step.then(function (res) {
        items.push(res);
        return next();
      });
    }

    return next();
  }

  function installStyles() {
    if (typeof document === 'undefined' || !document.head) return;
    if (document.getElementById('agy-img-compress-css')) return;
    var st = document.createElement('style');
    st.id = 'agy-img-compress-css';
    st.textContent = [
      '.agy-img-backdrop{position:fixed;inset:0;z-index:2147483640;display:flex;align-items:center;justify-content:center;padding:16px;background:rgba(0,0,0,.52);backdrop-filter:blur(4px);-webkit-backdrop-filter:blur(4px);box-sizing:border-box;font-family:system-ui,-apple-system,sans-serif;}',
      '.agy-img-card{width:100%;max-width:380px;border-radius:16px;padding:18px;box-sizing:border-box;background:var(--popover,var(--card,var(--background,#1c1c20)));color:var(--popover-foreground,var(--foreground,#f4f4f5));border:1px solid var(--border,rgba(128,128,128,.28));box-shadow:0 16px 40px rgba(0,0,0,.35);display:flex;flex-direction:column;gap:14px;}',
      'body.theme-light .agy-img-card{background:var(--popover,var(--card,var(--background,#ffffff)));color:var(--popover-foreground,var(--foreground,#18181b));border-color:var(--border,rgba(0,0,0,.14));}',
      '.agy-img-title{margin:0;font-size:16px;font-weight:600;line-height:1.3;}',
      '.agy-img-sub{margin:4px 0 0;font-size:12px;line-height:1.45;color:var(--muted-foreground,var(--secondary-foreground,#a1a1aa));}',
      'body.theme-light .agy-img-sub{color:var(--muted-foreground,var(--secondary-foreground,#52525b));}',
      '.agy-img-thumbs{display:flex;align-items:center;gap:8px;overflow:hidden;}',
      '.agy-img-thumb{width:54px;height:54px;border-radius:10px;object-fit:cover;border:1px solid var(--border,rgba(128,128,128,.25));background:var(--muted,rgba(128,128,128,.12));flex-shrink:0;}',
      '.agy-img-more{width:54px;height:54px;border-radius:10px;display:flex;align-items:center;justify-content:center;font-size:13px;font-weight:600;background:var(--muted,rgba(128,128,128,.18));color:var(--foreground,inherit);flex-shrink:0;}',
      '.agy-img-actions{display:flex;flex-direction:column;gap:8px;margin-top:2px;}',
      '.agy-img-btn{width:100%;min-height:44px;padding:10px 14px;border-radius:11px;font-size:14px;font-weight:500;cursor:pointer;border:1px solid transparent;transition:opacity .15s ease;box-sizing:border-box;text-align:center;}',
      '.agy-img-btn:disabled{opacity:.65;cursor:wait;}',
      '.agy-img-btn-primary{background:var(--primary,#2563eb);color:var(--primary-foreground,#ffffff);}',
      '.agy-img-btn-secondary{background:var(--secondary,rgba(128,128,128,.16));color:var(--secondary-foreground,var(--foreground,inherit));border-color:var(--border,rgba(128,128,128,.26));}',
      '.agy-img-btn-cancel{background:transparent;color:var(--muted-foreground,var(--secondary-foreground,#a1a1aa));min-height:38px;font-size:13px;}'
    ].join('\n');
    document.head.appendChild(st);
  }

  function invokeDeliver(deliver, payload) {
    try {
      return Promise.resolve(deliver(payload));
    } catch (err) {
      return Promise.reject(err);
    }
  }

  function pumpQueue() {
    if (activePrompt || promptQueue.length === 0) return;
    var entry = promptQueue.shift();
    activePrompt = entry;
    showPrompt(entry);
  }

  function showPrompt(entry) {
    var allFiles = entry.allFiles;
    var imageFiles = entry.imageFiles;
    var deliver = entry.deliver;
    var resolveOuter = entry.resolve;
    var rejectOuter = entry.reject;

    installStyles();
    var S = getStrings();
    var settled = false;
    var decodeCancelled = false;
    var previewUrls = [];
    var origImageBytes = 0;
    for (var i = 0; i < imageFiles.length; i++) {
      origImageBytes += Number(imageFiles[i] && imageFiles[i].size) || 0;
    }
    var extraCount = allFiles.length - imageFiles.length;

    var backdrop = document.createElement('div');
    backdrop.className = 'agy-img-backdrop';
    backdrop.setAttribute('data-testid', 'agy-img-compress-modal');
    backdrop.setAttribute('role', 'dialog');
    backdrop.setAttribute('aria-modal', 'true');

    var card = document.createElement('div');
    card.className = 'agy-img-card';

    var header = document.createElement('div');
    var title = document.createElement('h3');
    title.className = 'agy-img-title';
    title.textContent = imageFiles.length === 1 ? S.titleOne : S.titleMany(imageFiles.length);
    var sub = document.createElement('p');
    sub.className = 'agy-img-sub';
    sub.textContent = S.subtitle(formatBytes(origImageBytes), extraCount);
    header.appendChild(title);
    header.appendChild(sub);
    card.appendChild(header);

    if (typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function') {
      var thumbs = document.createElement('div');
      thumbs.className = 'agy-img-thumbs';
      var showMax = Math.min(imageFiles.length, 4);
      var hasThumb = false;
      for (var t = 0; t < showMax; t++) {
        try {
          var u = URL.createObjectURL(imageFiles[t]);
          if (u) {
            previewUrls.push(u);
            var im = document.createElement('img');
            im.className = 'agy-img-thumb';
            im.src = u;
            im.alt = String(imageFiles[t].name || 'image');
            thumbs.appendChild(im);
            hasThumb = true;
          }
        } catch (_) {}
      }
      if (imageFiles.length > showMax) {
        var more = document.createElement('div');
        more.className = 'agy-img-more';
        more.textContent = '+' + (imageFiles.length - showMax);
        thumbs.appendChild(more);
      }
      if (hasThumb) card.appendChild(thumbs);
    }

    var actions = document.createElement('div');
    actions.className = 'agy-img-actions';

    var compressBtn = document.createElement('button');
    compressBtn.type = 'button';
    compressBtn.className = 'agy-img-btn agy-img-btn-primary';
    compressBtn.setAttribute('data-testid', 'agy-img-compress-upload');
    compressBtn.textContent = S.compressMeasuring;

    var originalBtn = document.createElement('button');
    originalBtn.type = 'button';
    originalBtn.className = 'agy-img-btn agy-img-btn-secondary';
    originalBtn.setAttribute('data-testid', 'agy-img-original-upload');
    originalBtn.textContent = S.original(formatBytes(origImageBytes));

    var cancelBtn = document.createElement('button');
    cancelBtn.type = 'button';
    cancelBtn.className = 'agy-img-btn agy-img-btn-cancel';
    cancelBtn.setAttribute('data-testid', 'agy-img-cancel-upload');
    cancelBtn.textContent = S.cancel;

    actions.appendChild(compressBtn);
    actions.appendChild(originalBtn);
    actions.appendChild(cancelBtn);
    card.appendChild(actions);
    backdrop.appendChild(card);

    function cleanup() {
      try { document.removeEventListener('keydown', onKeyDown, true); } catch (_) {}
      for (var p = 0; p < previewUrls.length; p++) {
        try { URL.revokeObjectURL(previewUrls[p]); } catch (_) {}
      }
      previewUrls.length = 0;
      try {
        if (backdrop.parentNode) backdrop.parentNode.removeChild(backdrop);
      } catch (_) {}
      if (activePrompt === entry) {
        activePrompt = null;
        pumpQueue();
      }
    }

    function cancel() {
      if (settled) return;
      settled = true;
      decodeCancelled = true;
      cleanup();
      resolveOuter(undefined);
    }

    function finishWithDelivery(payload) {
      cleanup();
      invokeDeliver(deliver, payload).then(resolveOuter, rejectOuter);
    }

    function onKeyDown(ev) {
      if (ev && ev.key === 'Escape') {
        ev.preventDefault();
        cancel();
      }
    }

    var batchReady = null;
    var batchPromise = prepareCompressedBatch(allFiles, function () {
      return decodeCancelled;
    }).then(function (result) {
      if (!result) return null;
      batchReady = result;
      if (!settled && !compressBtn.disabled) {
        compressBtn.textContent = S.compressReady(formatBytes(result.newImageBytes), result.savedPercent);
      }
      return result;
    });

    compressBtn.addEventListener('click', function () {
      if (settled) return;
      if (batchReady) {
        settled = true;
        finishWithDelivery(toFileList(batchReady.files));
        return;
      }
      compressBtn.disabled = true;
      originalBtn.disabled = true;
      compressBtn.textContent = S.compressing;
      batchPromise.then(function (result) {
        if (settled) return;
        settled = true;
        finishWithDelivery(result ? toFileList(result.files) : toFileList(allFiles));
      }, function () {
        if (settled) return;
        settled = true;
        finishWithDelivery(toFileList(allFiles));
      });
    });

    originalBtn.addEventListener('click', function () {
      if (settled) return;
      settled = true;
      decodeCancelled = true;
      finishWithDelivery(toFileList(allFiles));
    });

    cancelBtn.addEventListener('click', cancel);
    backdrop.addEventListener('click', function (ev) {
      if (ev && ev.target === backdrop) cancel();
    });
    document.addEventListener('keydown', onKeyDown, true);

    document.body.appendChild(backdrop);
  }

  function enqueuePrompt(allFiles, imageFiles, deliver) {
    return new Promise(function (resolve, reject) {
      promptQueue.push({
        allFiles: allFiles,
        imageFiles: imageFiles,
        deliver: deliver,
        resolve: resolve,
        reject: reject
      });
      pumpQueue();
    });
  }

  function handleImageFiles(files, deliver) {
    if (typeof deliver !== 'function') return Promise.resolve();
    if (!files || !files.length) {
      return invokeDeliver(deliver, files);
    }
    var allFiles = Array.prototype.slice.call(files);
    var imageFiles = [];
    for (var i = 0; i < allFiles.length; i++) {
      if (isCompressibleImage(allFiles[i])) {
        imageFiles.push(allFiles[i]);
      }
    }
    if (imageFiles.length === 0 || typeof document === 'undefined' || !document.body) {
      return invokeDeliver(deliver, allFiles);
    }
    return enqueuePrompt(allFiles, imageFiles, deliver);
  }

  function flushPendingPastes() {
    pasteFlushScheduled = false;
    var batches = pendingPasteBatches.slice();
    pendingPasteBatches.length = 0;
    for (var i = 0; i < batches.length; i++) {
      (function (batch) {
        handleImageFiles(batch.files, batch.deliver).then(function (val) {
          for (var j = 0; j < batch.waiters.length; j++) batch.waiters[j].resolve(val);
        }, function (err) {
          for (var j = 0; j < batch.waiters.length; j++) batch.waiters[j].reject(err);
        });
      })(batches[i]);
    }
  }

  function handlePastedImage(file, deliver) {
    if (typeof deliver !== 'function') return Promise.resolve();
    if (!file || !isCompressibleImage(file) || typeof document === 'undefined' || !document.body) {
      return invokeDeliver(deliver, [file]);
    }
    var batch = null;
    for (var i = 0; i < pendingPasteBatches.length; i++) {
      if (pendingPasteBatches[i].deliver === deliver) {
        batch = pendingPasteBatches[i];
        break;
      }
    }
    if (!batch) {
      batch = { deliver: deliver, files: [], waiters: [] };
      pendingPasteBatches.push(batch);
    }
    batch.files.push(file);
    var p = new Promise(function (resolve, reject) {
      batch.waiters.push({ resolve: resolve, reject: reject });
    });
    if (!pasteFlushScheduled) {
      pasteFlushScheduled = true;
      Promise.resolve().then(flushPendingPastes);
    }
    return p;
  }

  window.__agHandleImageFiles = handleImageFiles;
  window.__agHandlePastedImage = handlePastedImage;
  window.__agIsCompressibleImage = isCompressibleImage;
})();
