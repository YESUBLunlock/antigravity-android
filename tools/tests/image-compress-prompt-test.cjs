#!/usr/bin/env node
'use strict';

const assert = require('assert');
const fs = require('fs');
const path = require('path');
const vm = require('vm');

const repoRoot = path.resolve(__dirname, '../..');
const patchedMainPath = process.argv[2];
const promptSrcPath = path.join(repoRoot, 'web/src/core/image-compress-prompt.js');

// 1. Verify patched main.js hooks & execute real extracted e5b/o5a/zy functions
if (patchedMainPath) {
  const mainJs = fs.readFileSync(patchedMainPath, 'utf8');
  const hooks = [
    ['fSb', 'else f=Array.from(f);(typeof window!=="undefined"&&typeof window.__agHandleImageFiles==="function"?window.__agHandleImageFiles(f,a):a(f));d.value=""'],
    ['k5b_paste', 'window.__agHandlePastedImage(v,'],
    ['e5b_fastpath', 'var _agImgFp=b.toLowerCase();if((_agImgFp==="image/png"&&/^data:image\\/png;base64,iVBORw0KGgo/i.test(a)||(_agImgFp==="image/jpeg"||_agImgFp==="image/jpg")&&/^data:image\\/jpe?g;base64,\\/9j\\//i.test(a)||_agImgFp==="image/webp"&&/^data:image\\/webp;base64,UklGR/i.test(a))&&k<=d&&l<=d&&a.length<=c*c5b)f({dataUrl:a,mimeType:_agImgFp==="image/jpg"?"image/jpeg":_agImgFp});else{'],
    ['e5b_thumb_fast', 'var _agThumbFast=c<=20480&&b!=="image/svg+xml";if(_agThumbFast&&n&&(b==="image/png"||b==="image/webp"))'],
    ['o5a_canvas', 'let g=document.createElement("canvas"),_agVidSc=Math.min(1,320/Math.max(f.videoWidth||1,f.videoHeight||1,1));'],
    ['zy_btoa', 'function zy(a){var b=[],c=a.byteLength;for(let _agZyChunk=0;_agZyChunk<c;_agZyChunk+=8192)b.push(String.fromCharCode.apply(null,a.subarray(_agZyChunk,Math.min(_agZyChunk+8192,c))));return window.btoa(b.join(""))}'],
  ];
  for (const [name, hook] of hooks) {
    const count = mainJs.split(hook).length - 1;
    assert.strictEqual(count, 1, `Expected ${name} hook once in ${patchedMainPath}, got ${count}`);
  }

  // Extract & execute patched zy()
  const zyStart = mainJs.indexOf('function zy(a){var b=[],c=a.byteLength;');
  assert.ok(zyStart >= 0, 'zy() start not found');
  const zyEnd = mainJs.indexOf('}', zyStart) + 1;
  const zyCode = mainJs.slice(zyStart, zyEnd);
  const zyCtx = {
    window: { btoa: (str) => Buffer.from(str, 'binary').toString('base64') },
    Uint8Array
  };
  vm.runInNewContext(zyCode, zyCtx);
  const sample = new Uint8Array(25003);
  for (let i = 0; i < sample.length; i++) sample[i] = (i * 73 + 17) & 0xff;
  assert.strictEqual(zyCtx.zy(sample), Buffer.from(sample).toString('base64'), 'Chunked zy() output mismatch');

  // Extract & execute patched e5b()
  const e5bStart = mainJs.indexOf('e5b=(a,b,c,d)=>');
  const e5bEnd = mainJs.indexOf(',f5b=', e5bStart);
  assert.ok(e5bStart >= 0 && e5bEnd > e5bStart, 'e5b() bounds not found');
  const e5bCode = 'var c5b=4/3,' + mainJs.slice(e5bStart, e5bEnd) + ';';

  async function runE5b(dataUrl, mime, maxBytes, maxDim, w, h, toDataUrlImpl) {
    let canvasCount = 0;
    const ops = [];
    const ctxObj = {
      globalCompositeOperation: 'source-over',
      fillStyle: '',
      save() { ops.push('save'); },
      restore() { ops.push('restore'); },
      drawImage() { ops.push('drawImage'); },
      fillRect() { ops.push(`fillRect:${this.globalCompositeOperation}:${this.fillStyle}`); }
    };
    const e5bCtx = {
      document: {
        createElement(tag) {
          assert.strictEqual(tag, 'canvas');
          canvasCount++;
          return {
            width: 0,
            height: 0,
            getContext() { return ctxObj; },
            toDataURL(t, q) {
              ops.push(`toDataURL:${t}:${q ?? 'def'}`);
              return toDataUrlImpl(t, q);
            }
          };
        }
      },
      Image: class {
        constructor() { this.width = w; this.height = h; }
        set src(_v) { setImmediate(() => this.onload && this.onload()); }
      }
    };
    vm.runInNewContext(e5bCode, e5bCtx);
    const out = await e5bCtx.e5b(dataUrl, mime, maxBytes, maxDim);
    return { out, canvasCount, ops };
  }

  // Extract & execute patched o5a()
  const o5aStart = mainJs.indexOf('o5a=(a,b)=>');
  const o5aEnd = mainJs.indexOf(',m5a=', o5aStart);
  assert.ok(o5aStart >= 0 && o5aEnd > o5aStart, 'o5a() bounds not found');
  const o5aCode = 'var ' + mainJs.slice(o5aStart, o5aEnd) + ';';

  async function runO5a(vw, vh) {
    let createdCanvas = null;
    const o5aCtx = {
      document: {
        createElement(tag) {
          if (tag === 'video') {
            return {
              preload: '',
              playsInline: false,
              muted: false,
              videoWidth: vw,
              videoHeight: vh,
              currentTime: -1,
              set src(_v) { setImmediate(() => this.onloadeddata && this.onloadeddata()); },
              remove() {}
            };
          }
          createdCanvas = {
            width: 0,
            height: 0,
            getContext() { return { drawImage() {} }; },
            toBlob(cb) { cb({ arrayBuffer: async () => new Uint8Array([1, 2, 3]).buffer }); }
          };
          return createdCanvas;
        }
      },
      Uint8Array,
      Error
    };
    // Trigger onseeked when currentTime is assigned to 0
    const origCreate = o5aCtx.document.createElement;
    o5aCtx.document.createElement = (tag) => {
      const el = origCreate(tag);
      if (tag === 'video') {
        Object.defineProperty(el, 'currentTime', {
          set(_v) { setImmediate(() => el.onseeked && el.onseeked()); },
          get() { return 0; }
        });
      }
      return el;
    };
    vm.runInNewContext(o5aCode, o5aCtx);
    await o5aCtx.o5a((v) => { v.src = 'blob:fake'; }, () => {});
    return createdCanvas;
  }

  // Export async behavioral checks to run inside main IIFE
  global.__agMainBehaviorTests = async () => {
    // JPEG valid signature in-limit bypasses canvas
    const jpgOk = await runE5b('data:image/jpeg;base64,/9j/AAAA', 'image/jpeg', 100000, 2000, 1280, 720, () => 'unused');
    assert.strictEqual(jpgOk.canvasCount, 0, 'Valid in-limit JPEG must bypass canvas');
    assert.strictEqual(jpgOk.out.mimeType, 'image/jpeg');

    // WebP valid signature in-limit bypasses canvas
    const webpOk = await runE5b('data:image/webp;base64,UklGRAAA', 'image/webp', 100000, 2000, 800, 600, () => 'unused');
    assert.strictEqual(webpOk.canvasCount, 0, 'Valid in-limit WebP must bypass canvas');

    // Mislabeled JPEG (missing /9j/ signature) must NOT bypass canvas
    const badJpg = await runE5b('data:image/jpeg;base64,NOTJPEG==', 'image/jpeg', 100000, 2000, 800, 600, () => 'data:image/jpeg;base64,/9j/FIX');
    assert.strictEqual(badJpg.canvasCount, 1, 'Mislabeled JPEG must go through canvas');

    // Over-limit JPEG triggers canvas
    const bigJpg = await runE5b('data:image/jpeg;base64,/9j/' + 'A'.repeat(200), 'image/jpeg', 50, 2000, 800, 600, () => 'data:image/jpeg;base64,/9j/OK');
    assert.strictEqual(bigJpg.canvasCount, 1, 'Over-limit JPEG must go through canvas');

    // Transparent PNG thumbnail paints white matte and falls back to binary search if q=0.65 exceeds limit
    const thumb = await runE5b(
      'data:image/png;base64,iVBORw0KGgoAAA',
      'image/png',
      10240,
      320,
      1000,
      1000,
      (_t, q) => q === 0.65 ? 'data:image/jpeg;base64,' + 'B'.repeat(20000) : 'data:image/jpeg;base64,' + 'C'.repeat(500)
    );
    assert.strictEqual(thumb.canvasCount, 1);
    assert.ok(thumb.ops.includes('fillRect:destination-over:#ffffff'), `Expected white matte for transparent PNG thumbnail, got ${thumb.ops}`);
    assert.ok(thumb.ops.some(o => o.startsWith('toDataURL:image/jpeg:0.65')), 'Expected fast JPEG 0.65 attempt');
    assert.ok(thumb.ops.length > 5, 'Expected binary-search fallback when fast JPEG exceeds limit');

    // 4K video thumbnail scales to 320x180 preserving aspect ratio
    const vidCanvas = await runO5a(3840, 2160);
    assert.strictEqual(vidCanvas.width, 320);
    assert.strictEqual(vidCanvas.height, 180);
  };
}

// 2. Minimal DOM sandbox
function createSandbox() {
  let urlSeq = 0;
  const revokedUrls = [];
  const docListeners = new Map();

  class FakeEl {
    constructor(tag) {
      this.tagName = String(tag).toUpperCase();
      this.children = [];
      this.parentNode = null;
      this.attrs = {};
      this.listeners = new Map();
      this.className = '';
      this.textContent = '';
      this.id = '';
      this.type = '';
      this.disabled = false;
      this.src = '';
      this.alt = '';
    }
    setAttribute(k, v) { this.attrs[k] = String(v); }
    getAttribute(k) { return this.attrs[k] ?? null; }
    appendChild(child) {
      child.parentNode = this;
      this.children.push(child);
      return child;
    }
    removeChild(child) {
      const idx = this.children.indexOf(child);
      if (idx >= 0) {
        this.children.splice(idx, 1);
        child.parentNode = null;
      }
      return child;
    }
    addEventListener(type, fn) {
      if (!this.listeners.has(type)) this.listeners.set(type, []);
      this.listeners.get(type).push(fn);
    }
    dispatchClick(targetOverride) {
      const fns = (this.listeners.get('click') || []).slice();
      for (const fn of fns) fn({ target: targetOverride || this, preventDefault() {} });
    }
    findByTestId(tid) {
      if (this.attrs['data-testid'] === tid) return this;
      for (const c of this.children) {
        const hit = c.findByTestId(tid);
        if (hit) return hit;
      }
      return null;
    }
  }

  const head = new FakeEl('head');
  const body = new FakeEl('body');
  const document = {
    head,
    body,
    documentElement: { lang: 'zh-CN' },
    createElement(tag) { return new FakeEl(tag); },
    getElementById(id) {
      return [...head.children, ...body.children].find(c => c.id === id) || null;
    },
    addEventListener(type, fn) {
      if (!docListeners.has(type)) docListeners.set(type, []);
      docListeners.get(type).push(fn);
    },
    removeEventListener(type, fn) {
      const arr = docListeners.get(type);
      if (!arr) return;
      const idx = arr.indexOf(fn);
      if (idx >= 0) arr.splice(idx, 1);
    },
    dispatchKeydown(key) {
      const fns = (docListeners.get('keydown') || []).slice();
      for (const fn of fns) fn({ key, preventDefault() {} });
    }
  };

  class FakeDataTransfer {
    constructor() {
      this._list = [];
      this.items = { add: (f) => { this._list.push(f); } };
    }
    get files() {
      return this._list;
    }
  }

  const sandbox = {
    window: null,
    document,
    navigator: { language: 'zh-CN' },
    DataTransfer: FakeDataTransfer,
    URL: {
      createObjectURL() { return `blob:mock-${++urlSeq}`; },
      revokeObjectURL(u) { revokedUrls.push(u); }
    },
    console,
    Promise,
    setTimeout,
    clearTimeout
  };
  sandbox.window = sandbox;
  vm.runInNewContext(fs.readFileSync(promptSrcPath, 'utf8'), sandbox, { filename: promptSrcPath });
  return { window: sandbox, document, revokedUrls };
}

function flush() {
  return new Promise(r => setImmediate(r));
}

(async () => {
  if (global.__agMainBehaviorTests) {
    await global.__agMainBehaviorTests();
  }

  const { window, document, revokedUrls } = createSandbox();
  assert.strictEqual(typeof window.__agHandleImageFiles, 'function');
  assert.strictEqual(typeof window.__agHandlePastedImage, 'function');

  // Test A: non-image and GIF bypass prompt cleanly
  {
    const delivered = [];
    const batch = [
      { name: 'doc.pdf', type: 'application/pdf', size: 500000 },
      { name: 'anim.gif', type: 'image/gif', size: 900000 },
      { name: 'clip.mp4', type: 'video/mp4', size: 4000000 }
    ];
    await window.__agHandleImageFiles(batch, f => delivered.push(f));
    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0].length, batch.length);
    for (let i = 0; i < batch.length; i++) assert.strictEqual(delivered[0][i], batch[i]);
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
  }

  // Test B: image opens modal, updates compressed size, and Original Upload delivers untouched original
  {
    const origPng = { name: 'photo.png', type: 'image/png', size: 4 * 1024 * 1024 };
    const smallJpg = { name: 'photo.jpg', type: 'image/jpeg', size: 160 * 1024 };
    window.__agImageCompressor = async () => smallJpg;

    const delivered = [];
    const p = window.__agHandleImageFiles([origPng], f => delivered.push(f));
    assert.strictEqual(delivered.length, 0, 'Must not deliver before user choice');

    const modal = document.body.findByTestId('agy-img-compress-modal');
    assert.ok(modal, 'Modal should be mounted');
    await flush();
    const compressBtn = modal.findByTestId('agy-img-compress-upload');
    const origBtn = modal.findByTestId('agy-img-original-upload');
    assert.ok(compressBtn.textContent.includes('160 KB'), `Expected compressed size in "${compressBtn.textContent}"`);
    assert.ok(compressBtn.textContent.includes('-96%'), `Expected savings % in "${compressBtn.textContent}"`);
    assert.ok(origBtn.textContent.includes('4.00 MB'), `Expected original size in "${origBtn.textContent}"`);

    const revokedBefore = revokedUrls.length;
    origBtn.dispatchClick();
    await p;
    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0][0], origPng, 'Original upload must deliver original untouched');
    assert.strictEqual(document.body.findByTestId('agy-img-compress-modal'), null);
    assert.ok(revokedUrls.length > revokedBefore, 'Preview blob URLs must be revoked on close');
  }

  // Test C: Compress & Upload in mixed batch compresses image and preserves PDF untouched
  {
    const origPng = { name: 'screen.png', type: 'image/png', size: 2 * 1024 * 1024 };
    const pdfFile = { name: 'spec.pdf', type: 'application/pdf', size: 300 * 1024 };
    const compressedJpg = { name: 'screen.jpg', type: 'image/jpeg', size: 120 * 1024 };
    window.__agImageCompressor = async () => compressedJpg;

    const delivered = [];
    const p = window.__agHandleImageFiles([origPng, pdfFile], f => delivered.push(f));
    await flush();
    document.body.findByTestId('agy-img-compress-upload').dispatchClick();
    await p;

    assert.strictEqual(delivered.length, 1);
    assert.strictEqual(delivered[0].length, 2);
    assert.strictEqual(delivered[0][0], compressedJpg);
    assert.strictEqual(delivered[0][1], pdfFile);
  }

  // Test D: Sequential precompression stops decoding remaining files after Cancel
  {
    const f1 = { name: '1.png', type: 'image/png', size: 2 * 1024 * 1024 };
    const f2 = { name: '2.png', type: 'image/png', size: 2 * 1024 * 1024 };
    const started = [];
    let releaseFirst;
    window.__agImageCompressor = (f) => {
      started.push(f.name);
      return new Promise(r => { if (f.name === '1.png') releaseFirst = r; else r(f); });
    };
    const delivered = [];
    const p = window.__agHandleImageFiles([f1, f2], f => delivered.push(f));
    await flush();
    assert.strictEqual(started.length, 1);
    assert.strictEqual(started[0], '1.png', 'Must compress sequentially, not eagerly start file 2');
    document.body.findByTestId('agy-img-cancel-upload').dispatchClick();
    await p;
    releaseFirst({ name: '1.jpg', type: 'image/jpeg', size: 100 * 1024 });
    await flush();
    await flush();
    assert.strictEqual(started.length, 1, 'Must NOT decode file 2 after Cancel');
    assert.strictEqual(delivered.length, 0);
  }

  // Test E: Overlapping prompts are QUEUED (no silent drop)
  {
    const img1 = { name: 'a.png', type: 'image/png', size: 1024 * 1024 };
    const img2 = { name: 'b.png', type: 'image/png', size: 512 * 1024 };
    window.__agImageCompressor = async (f) => ({ name: f.name + '.jpg', type: 'image/jpeg', size: 50 * 1024 });

    const d1 = [];
    const d2 = [];
    const p1 = window.__agHandleImageFiles([img1], f => d1.push(f));
    const p2 = window.__agHandleImageFiles([img2], f => d2.push(f));
    await flush();

    // First modal is open for img1; cancel it
    document.body.findByTestId('agy-img-cancel-upload').dispatchClick();
    await p1;
    assert.strictEqual(d1.length, 0);

    // Second modal must automatically appear for img2
    await flush();
    assert.ok(document.body.findByTestId('agy-img-compress-modal'), 'Queued second prompt must open after first closes');
    document.body.findByTestId('agy-img-original-upload').dispatchClick();
    await p2;
    assert.strictEqual(d2.length, 1);
    assert.strictEqual(d2[0][0], img2);
  }

  // Test F: Same-tick multi-image clipboard paste groups into ONE modal, awaits async deliver, and propagates rejection
  {
    const pImg1 = { name: 'p1.png', type: 'image/png', size: 1024 * 1024 };
    const pImg2 = { name: 'p2.png', type: 'image/png', size: 1024 * 1024 };
    const c1 = { name: 'p1.jpg', type: 'image/jpeg', size: 90 * 1024 };
    const c2 = { name: 'p2.jpg', type: 'image/jpeg', size: 80 * 1024 };
    window.__agImageCompressor = async (f) => f === pImg1 ? c1 : c2;

    const batches = [];
    const deliverOk = async (files) => {
      await flush();
      batches.push(Array.from(files));
      return 'OK_VAL';
    };
    const r1 = window.__agHandlePastedImage(pImg1, deliverOk);
    const r2 = window.__agHandlePastedImage(pImg2, deliverOk);
    await flush();
    await flush();

    const modal = document.body.findByTestId('agy-img-compress-modal');
    assert.ok(modal, 'Multi-paste must open one modal');
    modal.findByTestId('agy-img-compress-upload').dispatchClick();
    const vals = await Promise.all([r1, r2]);
    assert.strictEqual(vals[0], 'OK_VAL');
    assert.strictEqual(vals[1], 'OK_VAL');
    assert.strictEqual(batches.length, 1, 'Same-tick pasted images must deliver as ONE batch');
    assert.strictEqual(batches[0].length, 2);
    assert.strictEqual(batches[0][0], c1);
    assert.strictEqual(batches[0][1], c2);

    // Non-image paste bypasses modal immediately
    const pdf = { name: 'note.pdf', type: 'application/pdf', size: 1000 };
    const pdfBatches = [];
    await window.__agHandlePastedImage(pdf, async (f) => { pdfBatches.push(f); });
    assert.strictEqual(pdfBatches.length, 1);
    assert.strictEqual(pdfBatches[0][0], pdf);

    // Rejection from deliver propagates to caller
    const pErr = window.__agHandlePastedImage(pImg1, async () => { throw new Error('BOOM'); });
    await flush();
    await flush();
    document.body.findByTestId('agy-img-original-upload').dispatchClick();
    let caught = null;
    try { await pErr; } catch (e) { caught = e; }
    assert.ok(caught && caught.message === 'BOOM', 'Deliver rejection must propagate through paste promise');
  }

  console.log('image-compress-prompt-test: PASS');
})().catch(err => {
  console.error(err);
  process.exit(1);
});
